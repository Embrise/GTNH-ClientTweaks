package gtnhclienttweaks.update;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import gtnhclienttweaks.common.PropertyFiles;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;

/**
 * Update lifecycle coordinator: startup self-healing, manifest checking, verified streaming
 * download into a non-.jar .pending file, and launching UpdateApplier on exit.
 */
public final class UpdateManager {
    public static final int SCHEMA_VERSION = 1;
    public static final String MANIFEST_BASE_URL = "https://embrise.github.io/GTNH-ClientTweaks/update/";
    public static final String SIDECAR_NAME = ".gtnh-clienttweaks-pending.properties";

    public enum State {
        IDLE,
        CHECKING,
        UP_TO_DATE,
        NO_MANIFEST,
        UPDATE_AVAILABLE,
        INCOMPATIBLE_UPDATE,
        DOWNLOADING,
        READY_TO_APPLY,
        ERROR
    }

    private static final AtomicBoolean applierLaunched = new AtomicBoolean(false);
    private static final Object WORK_LOCK = new Object();
    private static volatile boolean shutdownHookRegistered = false;

    private static volatile State state = State.IDLE;
    private static volatile UpdateManifest latestManifest;
    private static volatile UpdateManifest preview;
    private static volatile UpdateManifest activeManifest;
    private static volatile String previewConflict;
    private static volatile boolean downloadError = false;
    private static volatile boolean recoveryError = false;
    private static volatile String statusDetail = "";
    private static volatile long downloadedBytes = 0L;
    private static volatile long totalBytes = 0L;

    private static volatile Path activeModsDir;
    private static volatile Path activeRunningJar;
    private static volatile String runningSha;
    private static volatile Path correctedName;
    private static final AtomicBoolean cleanupStarted = new AtomicBoolean();
    private static volatile String currentVersion = BuildVersion.VALUE;
    private static volatile Map<String, String> installedModsSnapshot = Collections.emptyMap();

    private static volatile Path pendingJarPath;
    private static volatile String pendingVersion = "";
    private static volatile String pendingSha256 = "";
    private static volatile String pendingReleaseUrl = UpdateManifest.FALLBACK_RELEASE_URL;

    private UpdateManager() {}

    public static String getCurrentVersion() { return currentVersion; }

    /** All display fields in a single observation; authorization remains in the manager. */
    public static final class View {
        public final State state;
        public final UpdateManifest stable, preview, active;
        public final String conflict, current, detail, pending, release;
        public final boolean downloadError, recoveryError, canReplace, automaticReplacementSupported;
        public final long downloaded, total;

        private View() {
            state = UpdateManager.state;
            stable = latestManifest;
            preview = UpdateManager.preview;
            active = activeManifest;
            conflict = previewConflict;
            current = currentVersion;
            detail = statusDetail;
            pending = pendingVersion;
            release = pendingReleaseUrl;
            downloadError = UpdateManager.downloadError;
            recoveryError = UpdateManager.recoveryError;
            canReplace = replacementKnown(activeModsDir, activeRunningJar);
            automaticReplacementSupported = ApplierLauncher.hasProcessHandle();
            downloaded = downloadedBytes;
            total = totalBytes;
        }

        public boolean canOfferPreview() {
            return !VersionRules.isDevelopment(current) && UpdateManager.canOfferPreview(state, preview);
        }

        public boolean hasTrackedPrereleaseUpdate() {
            return trackedPrerelease(current, state, preview) && conflict == null;
        }

        public boolean hasTrackedIncompatiblePrerelease() {
            return trackedPrerelease(current, state, preview) && conflict != null;
        }

        private UpdateManifest effectiveManifest() {
            if ((state == State.DOWNLOADING || (state == State.ERROR && downloadError)) && active != null)
                return active;
            return trackedPrerelease(current, state, preview) ? preview : stable;
        }

        public String getEffectiveTargetVersion() {
            if (state == State.READY_TO_APPLY && !pending.isEmpty()) return pending;
            UpdateManifest target = effectiveManifest();
            return target == null ? "" : target.version;
        }

        public String getEffectiveReleaseUrl() {
            UpdateManifest target = effectiveManifest();
            String url = state == State.READY_TO_APPLY ? release : target == null ? null : target.releaseUrl;
            return url == null || url.isEmpty() ? UpdateManifest.FALLBACK_RELEASE_URL : url;
        }
    }

    public static View view() {
        synchronized (WORK_LOCK) { return new View(); }
    }

    private static boolean trackedPrerelease(String current, State state, UpdateManifest preview) {
        return VersionRules.isPrerelease(current) && state == State.UP_TO_DATE && preview != null;
    }

    public enum Badge { NONE, AVAILABLE, READY }

    public static Badge badge() {
        if (VersionRules.isDevelopment(currentVersion)) return Badge.NONE;
        if (state == State.READY_TO_APPLY) return Badge.READY;
        return (state == State.UPDATE_AVAILABLE
                || (trackedPrerelease(currentVersion, state, preview) && previewConflict == null))
            ? Badge.AVAILABLE : Badge.NONE;
    }

    public static void initClient() {
        Path runningJar = locateRunningJar();
        Path modsDir = null;
        if (runningJar != null && runningJar.getParent() != null) {
            modsDir = runningJar.getParent();
        } else {
            try {
                Minecraft mc = Minecraft.getMinecraft();
                if (mc != null && mc.mcDataDir != null) {
                    modsDir = mc.mcDataDir.toPath().toAbsolutePath().normalize().resolve("mods");
                }
            } catch (RuntimeException ignored) {
            }
        }
        initializeOnStartup(modsDir, runningJar, BuildVersion.VALUE, loadInstalledModVersions());

        boolean autoCheck = true;
        try {
            autoCheck = ConfigStore.checkUpdatesEnabled(ConfigStore.load());
        } catch (IOException | IllegalArgumentException ignored) {
        }
        if (autoCheck && !VersionRules.isDevelopment(currentVersion) && state != State.READY_TO_APPLY && state != State.ERROR) {
            checkAsync(false);
        }
    }

    public static void initializeOnStartup(
        Path modsDir,
        Path runningJar,
        String curVer,
        Map<String, String> installedMods
    ) {
        synchronized (WORK_LOCK) {
            recoverOnStartup(modsDir, runningJar, curVer, installedMods);
        }
    }

    private static boolean replacementKnown(Path mods, Path jar) {
        return !VersionRules.isDevelopment(currentVersion) && mods != null && jar != null && runningSha != null
            && mods.equals(jar.getParent());
    }

    private static boolean replacementVerified(Path mods, Path jar) {
        if (!replacementKnown(mods, jar) || !jar.equals(activeRunningJar) || !mods.equals(activeModsDir)) return false;
        return UpdateFiles.verifyJar(jar, currentVersion, runningSha);
    }

    /** Only a standard name, matching version and digest can establish pending-file ownership. */
    private static final class PendingRecord {
        final byte[] bytes;
        final Properties props;
        final Path file;
        final String version, sha;

        private PendingRecord(byte[] bytes, Properties props, Path file, String version, String sha) {
            this.bytes = bytes;
            this.props = props;
            this.file = file;
            this.version = version;
            this.sha = sha;
        }

        static PendingRecord read(Path sidecar) throws IOException {
            return read(sidecar, sidecar);
        }

        static PendingRecord read(Path sidecar, Path input) throws IOException {
            byte[] bytes = UpdateApplier.recordBytes(input, 2 * 1024 * 1024);
            if (bytes == null) throw new IOException("Invalid update recovery record");
            Properties p = new Properties();
            try (Reader r = new java.io.StringReader(new String(bytes, StandardCharsets.UTF_8))) {
                p.load(r);
            }
            String version = p.getProperty("version", "").trim();
            String name = p.getProperty("fileName", "").trim();
            String sha = p.getProperty("sha256", "").trim();
            if (!VersionRules.matchesReleaseJarName(version, name) || !Sha256.isValidSha256(sha))
                throw new IOException("Invalid update recovery identity");
            return new PendingRecord(bytes, p, sidecar.resolveSibling(name + ".pending"), version, sha);
        }

        boolean owned() { return UpdateFiles.verifyJar(file, version, sha); }

        boolean unchanged(Path sidecar) throws IOException {
            return java.util.Arrays.equals(bytes, read(sidecar).bytes);
        }
    }

    private static void clearOwnedRecord(Path sidecar, PendingRecord record, Path proof,
                                         Path attemptProof, byte[] attemptBytes) {
        if (UpdateApplier.retireRecord(sidecar, proof, record.bytes))
            UpdateApplier.clearMatchingAttempt(sidecar, record.file, record.sha, attemptProof, attemptBytes);
    }

    private static void recoverOnStartup(Path modsDir, Path runningJar, String curVer,
                                         Map<String, String> installedMods) {
        activeModsDir = modsDir != null ? modsDir.toAbsolutePath().normalize() : null;
        activeRunningJar = runningJar != null ? runningJar.toAbsolutePath().normalize() : null;
        currentVersion = curVer != null ? curVer : BuildVersion.VALUE;
        installedModsSnapshot = installedMods != null ? Collections.unmodifiableMap(new LinkedHashMap<>(installedMods)) : Collections.<String, String>emptyMap();

        applierLaunched.set(false);
        latestManifest = preview = activeManifest = null;
        previewConflict = null;
        downloadError = recoveryError = false;
        downloadedBytes = 0L;
        totalBytes = 0L;
        pendingJarPath = null;
        pendingVersion = "";
        pendingSha256 = "";
        pendingReleaseUrl = UpdateManifest.FALLBACK_RELEASE_URL;
        statusDetail = "";
        state = State.IDLE;

        correctedName = null;
        runningSha = null;
        // An internal build is an isolated test target, not an update channel.
        // Leave all previous update records, payloads, temporary files and names
        // untouched. A public build can recover them on a later explicit launch.
        Parsed running = VersionRules.parse(currentVersion);
        if (running == null || !running.isTrackedRelease()
                || activeModsDir == null || !Files.isDirectory(activeModsDir)) return;
        if (activeRunningJar != null && activeModsDir.equals(activeRunningJar.getParent())
                && Files.isRegularFile(activeRunningJar, LinkOption.NOFOLLOW_LINKS)) {
            try {
                String digest = Sha256.computeSha256(activeRunningJar);
                if (!UpdateFiles.verifyJar(activeRunningJar, currentVersion, digest)) throw new IOException("Unverified running JAR");
                runningSha = digest;
                Path target = activeModsDir.resolve(running.jarFileName());
                if (!target.equals(activeRunningJar) && UpdateApplier.standardNames(activeRunningJar, target)) {
                    correctedName = target;
                    ensureShutdownHook();
                }
            } catch (IOException | SecurityException ignored) {}
        }

        Path sidecar = activeModsDir.resolve(SIDECAR_NAME);
        if (Files.notExists(sidecar, LinkOption.NOFOLLOW_LINKS)) return;

        Path sideProof = UpdateApplier.captureRecord(sidecar);
        Path attemptProof = UpdateApplier.captureRecord(UpdateApplier.failurePath(sidecar));
        try {
            recoverPendingRecord(sidecar, sideProof, attemptProof);
        } finally {
            UpdateApplier.releaseRecord(sideProof);
            UpdateApplier.releaseRecord(attemptProof);
        }
    }

    private static void recoverPendingRecord(Path sidecar, Path sideProof, Path attemptProof) {
        PendingRecord record;
        byte[] attemptBytes = null;
        try { attemptBytes = UpdateApplier.recordBytes(attemptProof, 4096); } catch (IOException ignored) {}
        try { record = PendingRecord.read(sidecar, sideProof == null ? sidecar : sideProof); }
        catch (IOException | RuntimeException invalid) { record = null; }
        if (record == null || !VersionRules.extractTrack(record.version).equals(VersionRules.extractTrack(currentVersion))) {
            pendingUnverified();
            return;
        }
        String pVer = record.version;
        String pFile = record.props.getProperty("fileName").trim();
        String pSha = record.sha;
        String pUrl = record.props.getProperty("releaseUrl", UpdateManifest.FALLBACK_RELEASE_URL).trim();
        Path pending = record.file;

        // A record without its payload cannot authorize an installation or be blocked by an obsolete attempt.
        if (Files.notExists(pending, LinkOption.NOFOLLOW_LINKS)) {
            clearOwnedRecord(sidecar, record, sideProof, attemptProof, attemptBytes);
            return;
        }
        if (!record.owned()) {
            pendingUnverified();
            return;
        }
        if (!VersionRules.isNewerOnSameTrack(pVer, currentVersion)) {
            Path proof = UpdateApplier.captureRecord(pending);
            try {
                if (proof != null && sideProof != null && Files.isSameFile(sidecar, sideProof)
                        && record.unchanged(sidecar) && UpdateFiles.verifyJar(proof, record.version, record.sha))
                    UpdateApplier.retireVerifiedFile(pending, proof, record.sha);
            } catch (IOException | RuntimeException ignored) {
            } finally { UpdateApplier.releaseRecord(proof); }
            if (Files.notExists(pending, LinkOption.NOFOLLOW_LINKS)) clearOwnedRecord(sidecar, record, sideProof, attemptProof, attemptBytes);
            return;
        }
        if (!replacementKnown(activeModsDir, activeRunningJar)) {
            recoveryError = true;
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable");
            state = State.ERROR;
            return;
        }

        try {
            String declaration = record.props.getProperty("requiredMods");
            if (declaration == null) throw new IOException("Missing compatibility declaration");
            Map<String, String[]> required = UpdateManifest.parseRequiredMods(MiniJson.parseMetadata(declaration));
            UpdateManifest recovered = new UpdateManifest(pVer, pUrl, "", pFile, pSha, 0, "", "", required);
            String conflict = recovered.checkCompatibility(installedModsSnapshot);
            if (conflict != null) {
                statusDetail = conflict;
                recoveryError = true;
                state = State.ERROR;
                return;
            }
        } catch (IOException | RuntimeException invalid) {
            pendingUnverified();
            return;
        }
        try {
            if (sideProof != null && (!Files.isSameFile(sidecar, sideProof) || !record.unchanged(sidecar))) {
                pendingUnverified();
                return;
            }
        } catch (IOException | RuntimeException changed) {
            pendingUnverified();
            return;
        }
        if (UpdateApplier.previousFailure(sidecar, activeRunningJar, runningSha, pending, pSha)) {
            recoveryError = true;
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.applyFailed");
            state = State.ERROR;
            return;
        }

        pendingJarPath = pending;
        pendingVersion = pVer;
        pendingSha256 = pSha.toLowerCase(Locale.ROOT);
        pendingReleaseUrl = pUrl.isEmpty() ? UpdateManifest.FALLBACK_RELEASE_URL : pUrl;
        statusDetail = "";
        state = State.READY_TO_APPLY;
        ensureShutdownHook();
    }

    private static void pendingUnverified() {
        recoveryError = true;
        statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified");
        state = State.ERROR;
    }

    /** Defer housekeeping until the game actually draws a screen. Never block the render thread. */
    public static void onFirstScreen() {
        if (VersionRules.isDevelopment(currentVersion) || cleanupStarted.get() || runningSha == null || !cleanupStarted.compareAndSet(false, true)) return;
        Path mods = activeModsDir;
        String version = currentVersion;
        Thread worker = new Thread(() -> UpdateFiles.pruneRollbacks(mods, version), "GTNH-Update-Cleanup");
        worker.setDaemon(true);
        worker.start();
    }

    /** No update endpoint exists without a compatibility track. */
    public static String manifestUrlForVersion(String version) {
        String track = VersionRules.extractTrack(version);
        return track.isEmpty() ? null : MANIFEST_BASE_URL + track + "/v" + SCHEMA_VERSION + ".json";
    }

    private static boolean workReserved() {
        return state == State.CHECKING || state == State.DOWNLOADING || state == State.READY_TO_APPLY;
    }

    private static boolean beginCheck(String version, boolean manual) {
        synchronized (WORK_LOCK) {
            if (!manual && (VersionRules.isDevelopment(currentVersion) || VersionRules.isDevelopment(version))) return false;
            if (workReserved()) return false;
            latestManifest = preview = activeManifest = null;
            previewConflict = null;
            downloadError = recoveryError = false;
            if (VersionRules.extractTrack(version).isEmpty()) {
                statusDetail = "";
                state = State.ERROR;
                return false;
            }
            statusDetail = "";
            state = State.CHECKING;
            return true;
        }
    }

    public static void checkAsync(final boolean manual) {
        checkAsync(manifestUrlForVersion(currentVersion), manual);
    }

    public static void checkAsync(final String manifestUrl, final boolean manual) {
        String version = currentVersion;
        if (!beginCheck(version, manual)) return;
        Thread t = new Thread(() -> runCheck(manifestUrl, version, installedModsSnapshot), "GTNH-Update-Checker");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable err) {
            synchronized (WORK_LOCK) {
                statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", err.toString());
                state = State.ERROR;
            }
            throw err;
        }
    }

    public static void checkSync(
        String manifestUrl,
        String curVer,
        Map<String, String> installedMods,
        boolean manual
    ) {
        if (!beginCheck(curVer, manual)) return;
        runCheck(manifestUrl, curVer, installedMods);
    }

    private static void runCheck(
        String manifestUrl,
        String curVer,
        Map<String, String> installedMods
    ) {
        try {
            UpdateHttp.HttpResult res = UpdateHttp.manifest(manifestUrl);
            if (res.code == 404) {
                finishCheck(State.NO_MANIFEST, null, null, null, "");
                return;
            }
            if (res.code < 200 || res.code >= 300) {
                finishCheck(State.ERROR, null, null, null,
                    L10n.tr("gtnhclienttweaks.update.mgr.httpError", res.code));
                return;
            }
            Map<String, Object> root = UpdateManifest.parseRoot(new String(res.body, StandardCharsets.UTF_8));
            UpdateManifest m = UpdateManifest.stable(root);
            Parsed published = VersionRules.parse(m.version), running = VersionRules.parse(curVer);
            if (!VersionRules.sameTrack(published, running) || !published.isStable())
                throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
            boolean newerStable = published.compareProductVersion(running) > 0;
            // A newer stable release ends the current prerelease cycle.
            UpdateManifest candidate = running.isDevelopment() || (newerStable && running.isPrerelease())
                ? null : UpdateManifest.preview(root, m.version, curVer);
            String candidateConflict = candidate == null ? null : candidate.checkCompatibility(installedMods);
            if (!newerStable) {
                finishCheck(State.UP_TO_DATE, m, candidate, candidateConflict, "");
                return;
            }
            String incompat = m.checkCompatibility(installedMods);
            if (incompat != null) {
                finishCheck(State.INCOMPATIBLE_UPDATE, m, candidate, candidateConflict, incompat);
                return;
            }
            finishCheck(State.UPDATE_AVAILABLE, m, candidate, candidateConflict, "");
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            finishCheck(State.ERROR, null, null, null, L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", msg));
        }
    }

    private static void finishCheck(State result, UpdateManifest stable, UpdateManifest candidate,
                                    String conflict, String detail) {
        synchronized (WORK_LOCK) {
            latestManifest = stable;
            preview = candidate;
            previewConflict = conflict;
            statusDetail = detail;
            downloadError = false;
            state = result;
        }
    }

    private static boolean canOfferPreview(State state, UpdateManifest preview) {
        return preview != null && (state == State.UP_TO_DATE || state == State.UPDATE_AVAILABLE
            || state == State.INCOMPATIBLE_UPDATE);
    }

    // Called under WORK_LOCK after checking the caller's eligibility.
    private static void beginDownload(UpdateManifest m) {
        activeManifest = m;
        downloadError = recoveryError = false;
        downloadedBytes = 0L;
        totalBytes = Math.max(0L, m.size);
        statusDetail = "";
        state = State.DOWNLOADING;
    }

    public static void downloadAsync(final UpdateManifest m) {
        synchronized (WORK_LOCK) {
            if (VersionRules.isDevelopment(currentVersion) || m == null || !replacementKnown(activeModsDir, activeRunningJar)) return;
            if (m == preview) {
                if (previewConflict != null || !canOfferPreview(state, preview)) return;
            } else if (m != latestManifest || state != State.UPDATE_AVAILABLE) return;
            beginDownload(m);
        }
        Thread t = new Thread(() -> {
            try {
                runDownload(m, activeModsDir, activeRunningJar);
            } catch (Exception e) {
                downloadFailed(e);
            }
        }, "GTNH-Update-Downloader");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable err) {
            downloadFailed(err);
            throw err;
        }
    }

    public static void downloadSync(UpdateManifest m, Path modsDir, Path runningJar) throws IOException {
        if (m == null) throw new IllegalArgumentException(L10n.tr("gtnhclienttweaks.update.mgr.noManifestDownload"));
        synchronized (WORK_LOCK) {
            if (VersionRules.isDevelopment(currentVersion))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.internalReadOnly"));
            if (workReserved()) throw new IllegalStateException("Update in progress or staged");
            beginDownload(m);
        }
        try {
            runDownload(m, modsDir, runningJar);
        } catch (IOException | RuntimeException e) {
            downloadFailed(e);
            throw e;
        }
    }

    private static void downloadFailed(Throwable error) {
        synchronized (WORK_LOCK) {
            String msg = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
            downloadError = true;
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed", msg);
            // Publish the terminal state last. The screen caches details on transition.
            state = State.ERROR;
        }
    }

    private static void runDownload(UpdateManifest m, Path modsDir, Path runningJar) throws IOException {
        if (VersionRules.isDevelopment(currentVersion))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.internalReadOnly"));
        if (m == null) throw new IllegalArgumentException(L10n.tr("gtnhclienttweaks.update.mgr.noManifestDownload"));
        Parsed release = VersionRules.parse(m.version), running = VersionRules.parse(currentVersion);
        if (!VersionRules.sameTrack(release, running) || !release.isTrackedRelease()
                || release.compareProductVersion(running) <= 0)
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));
        if (modsDir == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.noModsDir"));
        if (!release.jarFileName().equals(m.fileName))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidFileName", m.fileName));
        if (!Sha256.isValidSha256(m.sha256)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidSha"));
        if (!UpdateFiles.isHttpUrl(m.downloadUrl)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidUrl"));

        modsDir = modsDir.toAbsolutePath().normalize();
        runningJar = runningJar == null ? null : runningJar.toAbsolutePath().normalize();
        if (!replacementVerified(modsDir, runningJar))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));
        Path downloadDir = null, tmp = null;
        boolean ownsTmp = false;
        Path sidecar = modsDir.resolve(SIDECAR_NAME);
        Path pending = modsDir.resolve(m.fileName + ".pending");
        Path attempt = UpdateApplier.failurePath(sidecar);
        Path attemptProof = UpdateApplier.captureRecord(attempt);
        Path oldProof = UpdateApplier.captureRecord(sidecar), oldPendingProof = null;
        byte[] previousAttempt = null;
        boolean staging = false;
        try {
            previousAttempt = UpdateApplier.recordBytes(attemptProof, 4096);
        } catch (IOException ignored) {}
        try {
            byte[] oldBytes = UpdateApplier.recordBytes(oldProof, 2 * 1024 * 1024);
            if (oldBytes == null && !Files.notExists(sidecar, LinkOption.NOFOLLOW_LINKS))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
            PendingRecord old = null;
            try { if (oldProof != null) old = PendingRecord.read(sidecar, oldProof); }
            catch (IOException | RuntimeException invalid) {}
            if (old != null && !old.file.equals(pending)) oldPendingProof = UpdateApplier.captureRecord(old.file);
            downloadDir = Files.createTempDirectory(modsDir, "gtnh-update-download-");
            tmp = downloadDir.resolve("payload.tmp");
            try (OutputStream output = Files.newOutputStream(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ownsTmp = true;
                UpdateHttp.download(m, output, (received, length) -> {
                    synchronized (WORK_LOCK) {
                        if (length > 0L && totalBytes <= 0L) totalBytes = length;
                        downloadedBytes = received;
                    }
                });
            }
            if (!UpdateFiles.verifyJar(tmp, m.version, m.sha256))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));

            staging = true;
            stageDownload(m, modsDir, runningJar, tmp, pending, sidecar, old, oldProof, oldBytes, oldPendingProof);
            UpdateApplier.retireRecord(attempt, attemptProof, previousAttempt);
        } finally {
            UpdateApplier.releaseRecord(attemptProof);
            if (!staging) {
                UpdateApplier.releaseRecord(oldProof);
                UpdateApplier.releaseRecord(oldPendingProof);
            }
            // Never clean the legacy shared name or a file whose exclusive creation failed.
            try {
                if (ownsTmp) Files.deleteIfExists(tmp);
                if (downloadDir != null) Files.deleteIfExists(downloadDir);
            } catch (IOException | SecurityException ignored) {}
        }
        synchronized (WORK_LOCK) {
            if (runningJar != null) activeRunningJar = runningJar.toAbsolutePath().normalize();
            pendingJarPath = pending;
            pendingVersion = m.version;
            pendingSha256 = m.sha256.toLowerCase(Locale.ROOT);
            pendingReleaseUrl = m.releaseUrl != null && !m.releaseUrl.isEmpty() ? m.releaseUrl : UpdateManifest.FALLBACK_RELEASE_URL;
            ensureShutdownHook();
            statusDetail = "";
            state = State.READY_TO_APPLY;
        }
    }

    /** Publish recovery state without replacing an intervening independent record. */
    private static void stageDownload(UpdateManifest m, Path modsDir, Path runningJar, Path tmp,
                                      Path pending, Path sidecar, PendingRecord old, Path oldProof,
                                      byte[] oldBytes, Path oldPendingProof) throws IOException {
        Path publishedProof = null;
        boolean retired = false, published = false, completed = false;
        byte[] publishedBytes = null;
        try {
            if (oldBytes == null && !Files.notExists(sidecar, LinkOption.NOFOLLOW_LINKS))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
            boolean reuse = Files.isRegularFile(pending, LinkOption.NOFOLLOW_LINKS)
                && UpdateFiles.verifyJar(pending, m.version, m.sha256);
            if (!reuse && !Files.notExists(pending, LinkOption.NOFOLLOW_LINKS))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));
            if (!replacementVerified(modsDir, runningJar))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));
            Properties sidecarProps = new Properties();
            sidecarProps.setProperty("requiredMods", m.requiredModsJson());
            sidecarProps.setProperty("version", m.version);
            sidecarProps.setProperty("fileName", m.fileName);
            sidecarProps.setProperty("sha256", m.sha256.toLowerCase(Locale.ROOT));
            sidecarProps.setProperty("releaseUrl", m.releaseUrl != null ? m.releaseUrl : UpdateManifest.FALLBACK_RELEASE_URL);
            publishedProof = Files.createTempDirectory(modsDir, "gtnh-update-state-").resolve("proof");
            PropertyFiles.store(publishedProof, sidecarProps, "GTNH-ClientTweaks pending update");
            publishedBytes = UpdateApplier.recordBytes(publishedProof, 2 * 1024 * 1024);
            if (oldBytes != null) {
                if (!UpdateApplier.retireRecord(sidecar, oldProof, oldBytes))
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
                retired = true;
            }
            Files.createLink(sidecar, publishedProof);
            published = true;
            PendingRecord next = PendingRecord.read(sidecar, publishedProof);
            if (!next.file.equals(pending) || !next.sha.equalsIgnoreCase(m.sha256))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
            if (!reuse) {
                try { Files.createLink(pending, tmp); }
                catch (IOException | SecurityException | UnsupportedOperationException unavailable) {
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.stageUnavailable"), unavailable);
                }
            }
            if (!next.owned() || !Files.isSameFile(sidecar, publishedProof) || !next.unchanged(sidecar))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));
            if (old != null && oldPendingProof != null && UpdateFiles.verifyJar(oldPendingProof, old.version, old.sha))
                UpdateApplier.retireVerifiedFile(old.file, oldPendingProof, old.sha);
            completed = true;
        } finally {
            if (!completed) {
                if (published) UpdateApplier.retireRecord(sidecar, publishedProof, publishedBytes);
                if (retired) {
                    try {
                        Files.createLink(sidecar, oldProof);
                        retired = false;
                    } catch (IOException | RuntimeException preserve) {
                        // Another record owns the public name; keep the old proof.
                    }
                }
            }
            if (completed || !retired) UpdateApplier.releaseRecord(oldProof);
            UpdateApplier.releaseRecord(oldPendingProof);
            UpdateApplier.releaseRecord(publishedProof);
        }
    }

    public static boolean canRestart() {
        return !VersionRules.isDevelopment(currentVersion) && ApplierLauncher.prismParent(activeModsDir) != null;
    }

    public static boolean launchApplierOnce() {
        return launchApplierOnce(false);
    }

    private static boolean launchApplierOnce(boolean restart) {
        synchronized (WORK_LOCK) {
            Parsed pending = VersionRules.parse(pendingVersion);
            if (VersionRules.isDevelopment(currentVersion) || state != State.READY_TO_APPLY || pendingJarPath == null
                || pending == null || !pending.isTrackedRelease()
                || !UpdateFiles.verifyJar(pendingJarPath, pendingVersion, pendingSha256)) return false;
            if (activeModsDir == null) return false;
            long pid = ApplierLauncher.currentPid();
            Path oldJar = activeRunningJar;
            // Even an already-launched helper is not approval to quit if the actual running JAR changed.
            if (pid <= 0L || !ApplierLauncher.hasProcessHandle() || !replacementVerified(activeModsDir, oldJar)) {
                statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable");
                return false;
            }
            if (!applierLaunched.compareAndSet(false, true)) return true;
            try {
                UpdateApplier.recordAttempt(activeModsDir.resolve(SIDECAR_NAME), oldJar, runningSha,
                    pendingJarPath, pendingSha256);
                ApplierLauncher.launch(pid, oldJar, runningSha, currentVersion, pendingJarPath, pendingSha256,
                    activeModsDir.resolve(pending.jarFileName()), restart);
                return true;
            } catch (IOException | SecurityException e) {
                applierLaunched.set(false);
                recoveryError = true;
                statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.launchFailed", e.getMessage());
                state = State.ERROR;
                return false;
            }
        }
    }

    public static boolean applyAndShutdownMinecraft(boolean restart) {
        if (!launchApplierOnce(restart)) return false;
        Minecraft mc = Minecraft.getMinecraft();
        // Notify the server first. Vanilla shutdown unloads the world and saves integrated servers.
        if (mc.theWorld != null) mc.theWorld.sendQuittingDisconnectingPacket();
        mc.shutdown();
        return true;
    }

    public static Path extractApplierToTemp() throws IOException {
        return ApplierLauncher.extractApplierToTemp();
    }

    private static void onShutdown() {
        if (VersionRules.isDevelopment(currentVersion)) return;
        if (state == State.READY_TO_APPLY) {
            launchApplierOnce();
            return;
        }
        Path target = correctedName;
        long pid = ApplierLauncher.currentPid();
        if (target == null || pid <= 0L || !ApplierLauncher.hasProcessHandle()
                || !applierLaunched.compareAndSet(false, true)) return;
        try {
            ApplierLauncher.launch(pid, activeRunningJar, runningSha, currentVersion, null, "", target, false);
        } catch (IOException | SecurityException ignored) {
            // Nothing was changed. Retry on a later normal exit.
        }
    }

    private static void ensureShutdownHook() {
        if (shutdownHookRegistered) return;
        synchronized (UpdateManager.class) {
            if (shutdownHookRegistered) return;
            shutdownHookRegistered = true;
            Runtime.getRuntime().addShutdownHook(new Thread(UpdateManager::onShutdown, "GTNH-Update-ShutdownHook"));
        }
    }

    static Path locateRunningJar() {
        try {
            ModContainer mc = Loader.instance().getIndexedModList().get("gtnhclienttweaks");
            if (mc != null && mc.getSource() != null) {
                Path p = mc.getSource().toPath().toAbsolutePath().normalize();
                if (isExistingJar(p)) return p;
            }
        } catch (Throwable ignored) {
        }
        try {
            Path p = jarPathFromUrl(Plugin.class.getProtectionDomain().getCodeSource().getLocation());
            if (p != null) return p;
        } catch (Throwable ignored) {
        }
        try {
            return jarPathFromUrl(UpdateManager.class.getProtectionDomain().getCodeSource().getLocation());
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static Path jarPathFromUrl(URL url) {
        if (url == null) return null;
        try {
            String s = url.toString();
            if (s.startsWith("jar:file:")) {
                int bang = s.indexOf("!/");
                s = bang > 0 ? s.substring(4, bang) : s.substring(4);
            }
            if (!s.startsWith("file:")) return null;
            // Escape literal spaces without decoding '+' or double-encoding existing escapes.
            Path p = Paths.get(new URI(s.replace(" ", "%20")));
            p = p.toAbsolutePath().normalize();
            return isExistingJar(p) ? p : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isExistingJar(Path p) {
        return p != null
            && Files.isRegularFile(p)
            && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    private static Map<String, String> loadInstalledModVersions() {
        Map<String, String> map = new LinkedHashMap<>();
        try {
            Map<String, ModContainer> indexed = Loader.instance().getIndexedModList();
            if (indexed != null) {
                for (Map.Entry<String, ModContainer> e : indexed.entrySet()) {
                    if (e.getValue() != null) map.put(e.getKey(), e.getValue().getVersion());
                }
            }
        } catch (Throwable ignored) {
        }
        return map;
    }

}
