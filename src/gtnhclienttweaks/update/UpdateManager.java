package gtnhclienttweaks.update;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.management.ManagementFactory;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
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
    public static final String MANIFEST_URL = manifestUrlForVersion(BuildVersion.VALUE);
    public static final String TMP_NAME = ".gtnh-clienttweaks-update.tmp";
    public static final String SIDECAR_NAME = ".gtnh-clienttweaks-pending.properties";
    private static final long MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L;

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
    private static volatile String statusDetail = "";
    private static volatile String incompatibilityReason = "";
    private static volatile long downloadedBytes = 0L;
    private static volatile long totalBytes = 0L;

    private static volatile Path activeModsDir;
    private static volatile Path activeRunningJar;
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

    private static boolean hasDownloadTarget() {
        return (state == State.DOWNLOADING || (state == State.ERROR && downloadError)) && activeManifest != null;
    }

    public static String getEffectiveTargetVersion() {
        if (state == State.READY_TO_APPLY && !pendingVersion.isEmpty()) return pendingVersion;
        if (hasDownloadTarget()) return activeManifest.version;
        if (hasTrackedPrereleaseUpdate() || hasTrackedIncompatiblePrerelease()) return preview.version;
        return latestManifest != null ? latestManifest.version : "";
    }

    public static String getEffectiveReleaseUrl() {
        if (state == State.READY_TO_APPLY && pendingReleaseUrl != null && !pendingReleaseUrl.isEmpty()) {
            return pendingReleaseUrl;
        }
        if (hasDownloadTarget()) {
            String url = activeManifest.releaseUrl;
            return url == null || url.isEmpty() ? UpdateManifest.FALLBACK_RELEASE_URL : url;
        }
        if ((hasTrackedPrereleaseUpdate() || hasTrackedIncompatiblePrerelease()) && preview != null
            && preview.releaseUrl != null && !preview.releaseUrl.isEmpty()) {
            return preview.releaseUrl;
        }
        if (latestManifest != null && latestManifest.releaseUrl != null && !latestManifest.releaseUrl.isEmpty()) {
            return latestManifest.releaseUrl;
        }
        return UpdateManifest.FALLBACK_RELEASE_URL;
    }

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
        if (autoCheck && state != State.READY_TO_APPLY) {
            checkAsync(false);
        }
    }

    public static void initializeOnStartup(
        Path modsDir,
        Path runningJar,
        String curVer,
        Map<String, String> installedMods
    ) {
        activeModsDir = modsDir != null ? modsDir.toAbsolutePath().normalize() : null;
        activeRunningJar = runningJar != null ? runningJar.toAbsolutePath().normalize() : null;
        currentVersion = curVer != null ? curVer : BuildVersion.VALUE;
        installedModsSnapshot = installedMods != null ? installedMods : Collections.<String, String>emptyMap();

        applierLaunched.set(false);
        latestManifest = preview = activeManifest = null;
        previewConflict = null;
        downloadError = false;
        incompatibilityReason = "";
        downloadedBytes = 0L;
        totalBytes = 0L;
        pendingJarPath = null;
        pendingVersion = "";
        pendingSha256 = "";
        pendingReleaseUrl = UpdateManifest.FALLBACK_RELEASE_URL;
        statusDetail = "";
        state = State.IDLE;

        if (activeModsDir == null || !Files.isDirectory(activeModsDir)) return;

        try { Files.deleteIfExists(activeModsDir.resolve(TMP_NAME)); } catch (IOException ignored) {}
        Path sidecar = activeModsDir.resolve(SIDECAR_NAME);
        if (!Files.isRegularFile(sidecar)) return;

        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(sidecar, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException | IllegalArgumentException e) {
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
            return;
        }

        String pVer = p.getProperty("version", "").trim();
        String pFile = p.getProperty("fileName", "").trim();
        String pSha = p.getProperty("sha256", "").trim();
        String pUrl = p.getProperty("releaseUrl", UpdateManifest.FALLBACK_RELEASE_URL).trim();

        if (pVer.isEmpty() || !UpdateFiles.isSafeJarName(pFile) || !Sha256.isValidSha256(pSha)) {
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
            return;
        }

        Path pending = activeModsDir.resolve(pFile + ".pending");
        if ((!ModVersion.isStable(pVer) && !ModVersion.isPrerelease(pVer))
            || !ModVersion.extractTrack(pVer).equals(ModVersion.extractTrack(currentVersion))
            || ModVersion.compareVersion(pVer, currentVersion) <= 0) {
            try { Files.deleteIfExists(pending); } catch (IOException ignored) {}
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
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

    public static String manifestUrlForVersion(String version) {
        String track = ModVersion.extractTrack(version);
        return track.isEmpty()
            ? "https://embrise.github.io/GTNH-ClientTweaks/update.json"
            : MANIFEST_BASE_URL + track + "/v" + SCHEMA_VERSION + ".json";
    }

    public static void checkAsync(final boolean manual) {
        checkAsync(manifestUrlForVersion(currentVersion), manual);
    }

    public static void checkAsync(final String manifestUrl, final boolean manual) {
        synchronized (WORK_LOCK) {
            if (state == State.CHECKING || state == State.DOWNLOADING || state == State.READY_TO_APPLY) return;
            state = State.CHECKING;
            latestManifest = preview = activeManifest = null;
            previewConflict = null;
            downloadError = false;
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.checking");
            incompatibilityReason = "";
        }
        Thread t = new Thread(() -> runCheck(manifestUrl, currentVersion, installedModsSnapshot, manual), "GTNH-Update-Checker");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable err) {
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", err.toString());
            state = State.ERROR;
            throw err;
        }
    }

    public static void checkSync(
        String manifestUrl,
        String curVer,
        Map<String, String> installedMods,
        boolean manual
    ) {
        synchronized (WORK_LOCK) {
            if (state == State.CHECKING || state == State.DOWNLOADING || state == State.READY_TO_APPLY) return;
            state = State.CHECKING;
            latestManifest = preview = activeManifest = null;
            previewConflict = null;
            downloadError = false;
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.checking");
            incompatibilityReason = "";
        }
        runCheck(manifestUrl, curVer, installedMods, manual);
    }

    private static void runCheck(
        String manifestUrl,
        String curVer,
        Map<String, String> installedMods,
        boolean manual
    ) {
        try {
            HttpResult res = fetchUrl(manifestUrl, 5000, 10000, 2 * 1024 * 1024L);
            if (res.code == 404) {
                statusDetail = manual ? L10n.tr("gtnhclienttweaks.update.mgr.noManifestManual") : "";
                state = State.NO_MANIFEST;
                return;
            }
            if (res.code < 200 || res.code >= 300) {
                statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.httpError", res.code);
                state = State.ERROR;
                return;
            }
            Map<String, Object> root = UpdateManifest.parseRoot(new String(res.body, StandardCharsets.UTF_8));
            UpdateManifest m = UpdateManifest.parseEntry(root);
            if (!ModVersion.isStable(m.version)
                || !ModVersion.extractTrack(curVer).equals(ModVersion.extractTrack(m.version)))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
            preview = UpdateManifest.preview(root, m.version, curVer);
            previewConflict = preview == null ? null : preview.checkCompatibility(installedMods);
            latestManifest = m;
            int comparison = ModVersion.compareVersion(m.version, curVer);
            if (comparison <= 0) {
                statusDetail = "";
                state = State.UP_TO_DATE;
                return;
            }
            String incompat = m.checkCompatibility(installedMods);
            if (incompat != null) {
                incompatibilityReason = incompat;
                statusDetail = incompat;
                state = State.INCOMPATIBLE_UPDATE;
                return;
            }
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.available", m.version);
            state = State.UPDATE_AVAILABLE;
        } catch (Exception e) {
            downloadError = false;
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", msg);
            state = State.ERROR;
        }
    }

    public static boolean canOfferPreview() {
        return preview != null && (state == State.UP_TO_DATE || state == State.UPDATE_AVAILABLE
            || state == State.INCOMPATIBLE_UPDATE);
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
            activeManifest = m;
            downloadError = false;
            state = State.DOWNLOADING;
            downloadedBytes = 0L;
            totalBytes = Math.max(0L, m.size);
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.downloading", m.version);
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
            activeManifest = m;
            downloadError = false;
            state = State.DOWNLOADING;
            downloadedBytes = 0L;
            totalBytes = Math.max(0L, m.size);
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.downloading", m.version);
        }
        try {
            runDownload(m, modsDir, runningJar);
        } catch (IOException | RuntimeException e) {
            downloadFailed(e);
            throw e;
        }
    }

    private static void downloadFailed(Throwable error) {
        String msg = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
        downloadError = true;
        statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed", msg);
        // Publish the terminal state last. The screen caches details on transition.
        state = State.ERROR;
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
            HttpURLConnection conn = openWithRedirects(m.downloadUrl, 5000, 15000);
            try {
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.downloadHttpError", code));
                long contentLen = conn.getContentLengthLong();
                if (contentLen > MAX_DOWNLOAD_BYTES) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.tooLarge"));
                if (contentLen > 0L && totalBytes <= 0L) totalBytes = contentLen;

                MessageDigest md = Sha256.sha256Digest();
                byte[] buf = new byte[8192];
                try (InputStream in = conn.getInputStream();
                     OutputStream out = Files.newOutputStream(tmp)) {
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        downloadedBytes += n;
                        if (downloadedBytes > MAX_DOWNLOAD_BYTES) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.tooLargeLimit"));
                        md.update(buf, 0, n);
                        out.write(buf, 0, n);
                    }
                }
                if (!Sha256.toHex(md.digest()).equalsIgnoreCase(m.sha256)) {
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.shaMismatch"));
                }
                if (!UpdateFiles.verifyJar(tmp, m.version, m.sha256)) {
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));
                }
            } finally {
                conn.disconnect();
            }

            Path pending = modsDir.resolve(m.fileName + ".pending");
            Files.move(tmp, pending, StandardCopyOption.REPLACE_EXISTING);

            Path sidecar = modsDir.resolve(SIDECAR_NAME);
            Properties sidecarProps = new Properties();
            sidecarProps.setProperty("version", m.version);
            sidecarProps.setProperty("fileName", m.fileName);
            sidecarProps.setProperty("sha256", m.sha256.toLowerCase(Locale.ROOT));
            sidecarProps.setProperty("releaseUrl", m.releaseUrl != null ? m.releaseUrl : UpdateManifest.FALLBACK_RELEASE_URL);
            writePropertiesAtomic(sidecar, sidecarProps);

            if (runningJar != null) activeRunningJar = runningJar.toAbsolutePath().normalize();
            pendingJarPath = pending;
            pendingVersion = m.version;
            pendingSha256 = m.sha256.toLowerCase(Locale.ROOT);
            pendingReleaseUrl = m.releaseUrl != null && !m.releaseUrl.isEmpty() ? m.releaseUrl : UpdateManifest.FALLBACK_RELEASE_URL;
            ensureShutdownHook();
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.ready", m.version);
            state = State.READY_TO_APPLY;
            success = true;
        } finally {
            if (!success) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            }
        }
    }

    // Trust only the actual parent executable. Never search PATH or run a launcher from instance metadata.
    private static String prismParent() {
        try {
            Class<?> handle = Class.forName("java.lang.ProcessHandle");
            Object current = handle.getMethod("current").invoke(null);
            Object parent = ((java.util.Optional<?>) handle.getMethod("parent").invoke(current)).orElse(null);
            if (parent == null) return null;
            Object info = handle.getMethod("info").invoke(parent);
            Object command = Class.forName("java.lang.ProcessHandle$Info").getMethod("command").invoke(info);
            String executable = (String) ((java.util.Optional<?>) command).orElse(null);
            return UpdateApplier.prismCommand(activeModsDir, executable) == null ? null : executable;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    public static boolean canRestart() {
        return prismParent() != null;
    }

    public static boolean launchApplierOnce() {
        return launchApplierOnce(false);
    }

    private static boolean launchApplierOnce(boolean restart) {
        if (state != State.READY_TO_APPLY || pendingJarPath == null || !Files.isRegularFile(pendingJarPath)) return false;
        if (activeModsDir == null) return false;
        long pid = currentPid();
        Path oldJar = activeRunningJar;
        if (pid <= 0L || oldJar == null || !Files.isRegularFile(oldJar) || !hasProcessHandle()) {
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable");
            return false;
        }
        if (!applierLaunched.compareAndSet(false, true)) return true;
        try {
            Path tempDir = extractApplierToTemp();
            String javaBin = resolveJavaExecutable();
            String pendName = pendingJarPath.getFileName().toString();
            String finalName = pendName.endsWith(".pending")
                ? pendName.substring(0, pendName.length() - ".pending".length())
                : pendName;
            Path newJar = activeModsDir.resolve(finalName);
            Path sidecar = activeModsDir.resolve(SIDECAR_NAME);

            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);
            cmd.add("-cp");
            cmd.add(tempDir.toString());
            cmd.add("gtnhclienttweaks.update.UpdateApplier");
            cmd.add(Long.toString(pid));
            cmd.add(oldJar.toString());
            cmd.add(pendingJarPath.toString());
            cmd.add(newJar.toString());
            cmd.add(pendingSha256);
            cmd.add(sidecar.toString());
            cmd.add(tempDir.toString());
            String launcher = restart ? prismParent() : null;
            if (launcher != null) cmd.add(launcher);
            new ProcessBuilder(cmd).start();
            return true;
        } catch (IOException e) {
            applierLaunched.set(false);
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.launchFailed", e.getMessage());
            return false;
        }
    }

    private static boolean hasProcessHandle() {
        try {
            Class.forName("java.lang.ProcessHandle", false, null);
            return true;
        } catch (ClassNotFoundException | LinkageError | SecurityException ignored) {
            return false;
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
        Path tempDir = Files.createTempDirectory("gtnh-ct-updater");
        Path pkgDir = tempDir.resolve("gtnhclienttweaks/update");
        Files.createDirectories(pkgDir);
        try (InputStream in = UpdateManager.class.getResourceAsStream("/gtnhclienttweaks/update/UpdateApplier.class")) {
            if (in == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.missingApplier"));
            Files.copy(in, pkgDir.resolve("UpdateApplier.class"), StandardCopyOption.REPLACE_EXISTING);
        }
        return tempDir;
    }

    private static void ensureShutdownHook() {
        if (shutdownHookRegistered) return;
        synchronized (UpdateManager.class) {
            if (shutdownHookRegistered) return;
            shutdownHookRegistered = true;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> launchApplierOnce(), "GTNH-Update-ShutdownHook"));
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

    private static final class HttpResult {
        final int code;
        final byte[] body;
        HttpResult(int code, byte[] body) { this.code = code; this.body = body; }
    }

    private static HttpResult fetchUrl(String url, int connectTimeoutMs, int readTimeoutMs, long maxBytes) throws IOException {
        HttpURLConnection conn = openWithRedirects(url, connectTimeoutMs, readTimeoutMs);
        try {
            int code = conn.getResponseCode();
            if (code == 404) return new HttpResult(404, new byte[0]);
            if (code < 200 || code >= 300) return new HttpResult(code, new byte[0]);
            try (InputStream in = conn.getInputStream()) {
                return new HttpResult(code, UpdateFiles.readStream(in, maxBytes));
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String rawUrl, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String current = rawUrl;
        for (int i = 0; i <= 5; i++) {
            if (!UpdateFiles.isHttpUrl(current)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.unsupportedProtocol", current));
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("User-Agent", "GTNH-ClientTweaks/" + currentVersion);
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.trim().isEmpty()) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.missingRedirect"));
                current = new URL(new URL(current), location.trim()).toString();
                continue;
            }
            return conn;
        }
        throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.tooManyRedirects"));
    }

    private static void writePropertiesAtomic(Path target, Properties props) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, "gtnh-pending", ".tmp");
        try {
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                props.store(w, "GTNH-ClientTweaks pending update");
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static String resolveJavaExecutable() {
        String javaHome = System.getProperty("java.home");
        if (javaHome != null && !javaHome.isEmpty()) {
            Path bin = Paths.get(javaHome, "bin");
            for (String candidate : new String[]{"javaw.exe", "java.exe", "java"}) {
                Path p = bin.resolve(candidate);
                if (Files.isRegularFile(p)) return p.toString();
            }
        }
        return "java";
    }

    private static long currentPid() {
        try {
            String runtimeName = ManagementFactory.getRuntimeMXBean().getName();
            int at = runtimeName.indexOf('@');
            if (at > 0) return Long.parseLong(runtimeName.substring(0, at));
        } catch (RuntimeException ignored) {
        }
        return -1L;
    }
}
