package gtnhclienttweaks.update;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import java.io.IOException;
import java.io.Reader;
import gtnhclienttweaks.common.PropertyFiles;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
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
    public static final String TMP_NAME = ".gtnh-clienttweaks-update.tmp";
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
    private static volatile String incompatibilityReason = "";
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

    public static State getState() { return state; }
    public static UpdateManifest getLatestManifest() { return latestManifest; }
    public static UpdateManifest getPreview() { return preview; }
    public static UpdateManifest getActiveManifest() { return activeManifest; }
    public static String getPreviewConflict() { return previewConflict; }
    public static boolean isDownloadError() { return downloadError; }
    public static String getCurrentVersion() { return currentVersion; }
    public static String getStatusDetail() { return statusDetail; }
    public static String getIncompatibilityReason() { return incompatibilityReason; }
    public static long getDownloadedBytes() { return downloadedBytes; }
    public static long getTotalBytes() { return totalBytes; }
    public static Path getActiveRunningJar() { return activeRunningJar; }
    public static String getPendingVersion() { return pendingVersion; }

    /** All display fields in a single observation; authorization remains in the manager. */
    public static final class View {
        public final State state;
        public final UpdateManifest stable, preview, active;
        public final String conflict, current, detail, incompatibility, pending, release;
        public final boolean downloadError, recoveryError;
        public final Path runningJar;
        public final long downloaded, total;

        private View() {
            state = UpdateManager.state;
            stable = latestManifest;
            preview = UpdateManager.preview;
            active = activeManifest;
            conflict = previewConflict;
            current = currentVersion;
            detail = statusDetail;
            incompatibility = incompatibilityReason;
            pending = pendingVersion;
            release = pendingReleaseUrl;
            downloadError = UpdateManager.downloadError;
            recoveryError = UpdateManager.recoveryError;
            runningJar = activeRunningJar;
            downloaded = downloadedBytes;
            total = totalBytes;
        }

        public boolean canOfferPreview() {
            return preview != null && (state == State.UP_TO_DATE || state == State.UPDATE_AVAILABLE
                || state == State.INCOMPATIBLE_UPDATE);
        }

        public boolean hasTrackedPrereleaseUpdate() {
            return !ModVersion.isStable(current) && state == State.UP_TO_DATE && preview != null && conflict == null;
        }

        public boolean hasTrackedIncompatiblePrerelease() {
            return !ModVersion.isStable(current) && state == State.UP_TO_DATE && preview != null && conflict != null;
        }

        public String getEffectiveTargetVersion() {
            if (state == State.READY_TO_APPLY && !pending.isEmpty()) return pending;
            if ((state == State.DOWNLOADING || (state == State.ERROR && downloadError)) && active != null)
                return active.version;
            if (hasTrackedPrereleaseUpdate() || hasTrackedIncompatiblePrerelease()) return preview.version;
            return stable != null ? stable.version : "";
        }

        public String getEffectiveReleaseUrl() {
            String url = state == State.READY_TO_APPLY ? release
                : (state == State.DOWNLOADING || (state == State.ERROR && downloadError)) && active != null
                    ? active.releaseUrl : hasTrackedPrereleaseUpdate() || hasTrackedIncompatiblePrerelease()
                    ? preview.releaseUrl : stable == null ? null : stable.releaseUrl;
            return url == null || url.isEmpty() ? UpdateManifest.FALLBACK_RELEASE_URL : url;
        }
    }

    public static View view() {
        synchronized (WORK_LOCK) { return new View(); }
    }

    public static boolean tracksPrerelease() {
        return !ModVersion.isStable(currentVersion);
    }

    public static boolean hasTrackedPrereleaseUpdate() {
        return tracksPrerelease() && state == State.UP_TO_DATE && preview != null && previewConflict == null;
    }

    public static boolean hasTrackedIncompatiblePrerelease() {
        return tracksPrerelease() && state == State.UP_TO_DATE && preview != null && previewConflict != null;
    }

    public enum Badge { NONE, AVAILABLE, READY }

    public static Badge badge() {
        if (state == State.READY_TO_APPLY) return Badge.READY;
        return hasBadgeUpdate() ? Badge.AVAILABLE : Badge.NONE;
    }

    public static boolean hasBadgeUpdate() {
        return state == State.UPDATE_AVAILABLE || hasTrackedPrereleaseUpdate();
    }

    public static String getEffectiveTargetVersion() { return view().getEffectiveTargetVersion(); }
    public static String getEffectiveReleaseUrl() { return view().getEffectiveReleaseUrl(); }

    public static void initClient() {
        Path runningJar = locateRunningJar();
        Path modsDir = null;
        if (runningJar != null && runningJar.getParent() != null) {
            modsDir = runningJar.getParent();
        } else {
            try {
                Minecraft mc = Minecraft.func_71410_x();
                if (mc != null && mc.field_71412_D != null) {
                    modsDir = mc.field_71412_D.toPath().toAbsolutePath().normalize().resolve("mods");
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
        if (autoCheck && state != State.READY_TO_APPLY && state != State.ERROR) {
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
        incompatibilityReason = "";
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
        if (ModVersion.extractTrack(currentVersion).isEmpty()
                || activeModsDir == null || !Files.isDirectory(activeModsDir)) return;
        if (activeRunningJar != null && activeModsDir.equals(activeRunningJar.getParent())
                && UpdateFiles.verifyJar(activeRunningJar, currentVersion, null)) {
            try {
                runningSha = Sha256.computeSha256(activeRunningJar);
                Path target = UpdateFiles.standardJar(activeModsDir, currentVersion);
                if (!target.equals(activeRunningJar) && UpdateApplier.standardNames(activeRunningJar, target)) {
                    correctedName = target;
                    ensureShutdownHook();
                }
            } catch (IOException | SecurityException ignored) {}
        }

        try { Files.deleteIfExists(activeModsDir.resolve(TMP_NAME)); } catch (IOException ignored) {}
        Path sidecar = activeModsDir.resolve(SIDECAR_NAME);
        if (!Files.isRegularFile(sidecar)) return;

        Properties p = new Properties();
        try {
            if (Files.size(sidecar) > 2 * 1024 * 1024L) throw new IOException("Oversized sidecar");
            try (Reader r = Files.newBufferedReader(sidecar, StandardCharsets.UTF_8)) {
                p.load(r);
            }
        } catch (IOException | RuntimeException e) {
            pendingUnverified();
            return;
        }

        String pVer = p.getProperty("version", "").trim();
        String pFile = p.getProperty("fileName", "").trim();
        String pSha = p.getProperty("sha256", "").trim();
        String pUrl = p.getProperty("releaseUrl", UpdateManifest.FALLBACK_RELEASE_URL).trim();

        if (!UpdateManifest.validReleaseVersion(pVer) || !UpdateFiles.isSafeJarName(pFile)
                || !Sha256.isValidSha256(pSha)
                || !ModVersion.extractTrack(pVer).equals(ModVersion.extractTrack(currentVersion))) {
            pendingUnverified();
            return;
        }

        Path pending = activeModsDir.resolve(pFile + ".pending");
        if (ModVersion.compareVersion(pVer, currentVersion) <= 0) {
            try { Files.deleteIfExists(pending); } catch (IOException ignored) {}
            try {
                Files.deleteIfExists(sidecar);
                Files.deleteIfExists(UpdateApplier.failurePath(sidecar));
            } catch (IOException ignored) {}
            return;
        }

        try {
            String declaration = p.getProperty("requiredMods");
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
        if (UpdateApplier.previousFailure(sidecar, activeRunningJar, runningSha, pending, pSha)) {
            recoveryError = true;
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.applyFailed");
            state = State.ERROR;
            return;
        }

        if (Files.isRegularFile(pending) && UpdateFiles.verifyJar(pending, pVer, pSha)) {
            pendingJarPath = pending;
            pendingVersion = pVer;
            pendingSha256 = pSha.toLowerCase(Locale.ROOT);
            pendingReleaseUrl = pUrl.isEmpty() ? UpdateManifest.FALLBACK_RELEASE_URL : pUrl;
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.ready", pVer);
            state = State.READY_TO_APPLY;
            ensureShutdownHook();
        } else {
            try { Files.deleteIfExists(pending); } catch (IOException ignored) {}
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
        }
    }

    private static void pendingUnverified() {
        recoveryError = true;
        statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified");
        state = State.ERROR;
    }

    /** Defer housekeeping until the game actually draws a screen. Never block the render thread. */
    public static void onFirstScreen() {
        if (cleanupStarted.get() || runningSha == null || !cleanupStarted.compareAndSet(false, true)) return;
        Path mods = activeModsDir;
        String version = currentVersion;
        Thread worker = new Thread(() -> UpdateFiles.pruneRollbacks(mods, version), "GTNH-Update-Cleanup");
        worker.setDaemon(true);
        worker.start();
    }

    /** No update endpoint exists without a compatibility track. */
    public static String manifestUrlForVersion(String version) {
        String track = ModVersion.extractTrack(version);
        return track.isEmpty() ? null : MANIFEST_BASE_URL + track + "/v" + SCHEMA_VERSION + ".json";
    }

    private static boolean workReserved() {
        return state == State.CHECKING || state == State.DOWNLOADING || state == State.READY_TO_APPLY;
    }

    private static boolean beginCheck(String version) {
        synchronized (WORK_LOCK) {
            if (workReserved()) return false;
            latestManifest = preview = activeManifest = null;
            previewConflict = null;
            downloadError = recoveryError = false;
            incompatibilityReason = "";
            if (ModVersion.extractTrack(version).isEmpty()) {
                statusDetail = "";
                state = State.ERROR;
                return false;
            }
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.checking");
            state = State.CHECKING;
            return true;
        }
    }

    public static void checkAsync(final boolean manual) {
        checkAsync(manifestUrlForVersion(currentVersion), manual);
    }

    public static void checkAsync(final String manifestUrl, final boolean manual) {
        String version = currentVersion;
        if (!beginCheck(version)) return;
        Thread t = new Thread(() -> runCheck(manifestUrl, version, installedModsSnapshot, manual), "GTNH-Update-Checker");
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
        if (!beginCheck(curVer)) return;
        runCheck(manifestUrl, curVer, installedMods, manual);
    }

    private static void runCheck(
        String manifestUrl,
        String curVer,
        Map<String, String> installedMods,
        boolean manual
    ) {
        try {
            UpdateHttp.HttpResult res = UpdateHttp.manifest(manifestUrl);
            if (res.code == 404) {
                finishCheck(State.NO_MANIFEST, null, null, null, "", manual
                    ? L10n.tr("gtnhclienttweaks.update.mgr.noManifestManual") : "");
                return;
            }
            if (res.code < 200 || res.code >= 300) {
                finishCheck(State.ERROR, null, null, null, "",
                    L10n.tr("gtnhclienttweaks.update.mgr.httpError", res.code));
                return;
            }
            Map<String, Object> root = UpdateManifest.parseRoot(new String(res.body, StandardCharsets.UTF_8));
            UpdateManifest m = UpdateManifest.parseEntry(root);
            if (!ModVersion.isStable(m.version)
                    || !ModVersion.extractTrack(curVer).equals(ModVersion.extractTrack(m.version)))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
            UpdateManifest candidate = UpdateManifest.preview(root, m.version, curVer);
            String candidateConflict = candidate == null ? null : candidate.checkCompatibility(installedMods);
            if (ModVersion.compareVersion(m.version, curVer) <= 0) {
                finishCheck(State.UP_TO_DATE, m, candidate, candidateConflict, "", "");
                return;
            }
            String incompat = m.checkCompatibility(installedMods);
            if (incompat != null) {
                finishCheck(State.INCOMPATIBLE_UPDATE, m, candidate, candidateConflict, incompat, incompat);
                return;
            }
            finishCheck(State.UPDATE_AVAILABLE, m, candidate, candidateConflict, "",
                L10n.tr("gtnhclienttweaks.update.mgr.available", m.version));
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            finishCheck(State.ERROR, null, null, null, "", L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", msg));
        }
    }

    private static void finishCheck(State result, UpdateManifest stable, UpdateManifest candidate,
                                    String conflict, String incompatible, String detail) {
        synchronized (WORK_LOCK) {
            latestManifest = stable;
            preview = candidate;
            previewConflict = conflict;
            incompatibilityReason = incompatible;
            statusDetail = detail;
            downloadError = false;
            state = result;
        }
    }

    public static boolean canOfferPreview() {
        return preview != null && (state == State.UP_TO_DATE || state == State.UPDATE_AVAILABLE
            || state == State.INCOMPATIBLE_UPDATE);
    }

    // Called under WORK_LOCK after checking the caller's eligibility.
    private static void beginDownload(UpdateManifest m) {
        activeManifest = m;
        downloadError = recoveryError = false;
        downloadedBytes = 0L;
        totalBytes = Math.max(0L, m.size);
        statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.downloading", m.version);
        state = State.DOWNLOADING;
    }

    public static void downloadAsync() {
        if (state == State.UPDATE_AVAILABLE) downloadAsync(latestManifest);
    }

    public static void downloadAsync(final UpdateManifest m) {
        synchronized (WORK_LOCK) {
            if (m == null) return;
            if (m == preview) {
                if (previewConflict != null || !canOfferPreview()) return;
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
        if (m == null) throw new IllegalArgumentException(L10n.tr("gtnhclienttweaks.update.mgr.noManifestDownload"));
        if (modsDir == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.noModsDir"));
        if (!UpdateFiles.isSafeJarName(m.fileName)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidFileName", m.fileName));
        if (!Sha256.isValidSha256(m.sha256)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidSha"));
        if (!UpdateFiles.isHttpUrl(m.downloadUrl)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidUrl"));

        Files.createDirectories(modsDir);
        Path tmp = modsDir.resolve(TMP_NAME);
        Files.deleteIfExists(tmp);

        boolean success = false;
        try {
            UpdateHttp.download(m, tmp, (received, length) -> {
                synchronized (WORK_LOCK) {
                    if (length > 0L && totalBytes <= 0L) totalBytes = length;
                    downloadedBytes = received;
                }
            });

            Path pending = modsDir.resolve(m.fileName + ".pending");
            Path sidecar = modsDir.resolve(SIDECAR_NAME);
            Properties sidecarProps = new Properties();
            sidecarProps.setProperty("requiredMods", m.requiredModsJson());
            sidecarProps.setProperty("version", m.version);
            sidecarProps.setProperty("fileName", m.fileName);
            sidecarProps.setProperty("sha256", m.sha256.toLowerCase(Locale.ROOT));
            sidecarProps.setProperty("releaseUrl", m.releaseUrl != null ? m.releaseUrl : UpdateManifest.FALLBACK_RELEASE_URL);
            // Publish the recovery record first. A crash can now only leave a tracked download or TMP_NAME.
            PropertyFiles.store(sidecar, sidecarProps, "GTNH-ClientTweaks pending update");
            try {
                Files.move(tmp, pending, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | SecurityException e) {
                try { Files.deleteIfExists(sidecar); } catch (IOException | SecurityException ignored) {}
                throw e;
            }

            // A newly verified explicit download is a new installation attempt.
            Files.deleteIfExists(UpdateApplier.failurePath(sidecar));
            synchronized (WORK_LOCK) {
                if (runningJar != null) activeRunningJar = runningJar.toAbsolutePath().normalize();
                pendingJarPath = pending;
                pendingVersion = m.version;
                pendingSha256 = m.sha256.toLowerCase(Locale.ROOT);
                pendingReleaseUrl = m.releaseUrl != null && !m.releaseUrl.isEmpty() ? m.releaseUrl : UpdateManifest.FALLBACK_RELEASE_URL;
                ensureShutdownHook();
                statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.ready", m.version);
                state = State.READY_TO_APPLY;
            }
            success = true;
        } finally {
            if (!success) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            }
        }
    }

    public static boolean canRestart() {
        return ApplierLauncher.prismParent(activeModsDir) != null;
    }

    public static boolean launchApplierOnce() {
        return launchApplierOnce(false);
    }

    private static boolean launchApplierOnce(boolean restart) {
        synchronized (WORK_LOCK) {
            if (state != State.READY_TO_APPLY || pendingJarPath == null || !Files.isRegularFile(pendingJarPath)) return false;
            if (activeModsDir == null) return false;
            long pid = ApplierLauncher.currentPid();
            Path oldJar = activeRunningJar;
            if (pid <= 0L || oldJar == null || !Files.isRegularFile(oldJar) || !ApplierLauncher.hasProcessHandle()) {
                statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable");
                return false;
            }
            if (!applierLaunched.compareAndSet(false, true)) return true;
            try {
                if (runningSha == null || !runningSha.equals(Sha256.computeSha256(oldJar)))
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));
                UpdateApplier.recordAttempt(activeModsDir.resolve(SIDECAR_NAME), oldJar, runningSha,
                    pendingJarPath, pendingSha256);
                ApplierLauncher.launch(pid, oldJar, runningSha, currentVersion, pendingJarPath, pendingSha256,
                    UpdateFiles.standardJar(activeModsDir, pendingVersion), restart);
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
        Minecraft mc = Minecraft.func_71410_x();
        // Notify the server first. Vanilla shutdown unloads the world and saves integrated servers.
        if (mc.field_71441_e != null) mc.field_71441_e.func_72882_A();
        mc.func_71400_g();
        return true;
    }

    public static Path extractApplierToTemp() throws IOException {
        return ApplierLauncher.extractApplierToTemp();
    }

    private static void onShutdown() {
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
