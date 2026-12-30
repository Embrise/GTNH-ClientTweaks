package gtnhclienttweaks.update;

import gtnhclienttweaks.update.UpdateInstallation.StagedUpdate;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.config.ConfigStore;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.Minecraft;

/**
 * Update lifecycle coordinator: startup self-healing, manifest checking, verified streaming
 * download into a non-.jar .pending file, and launching UpdateApplier on exit.
 */
public final class UpdateManager {
    public static final int SCHEMA_VERSION = 1;
    public static final String MANIFEST_BASE_URL = "https://embrise.github.io/GTNH-ClientTweaks/update/";

    public enum State {
        IDLE,
        CHECKING,
        UP_TO_DATE,
        NO_MANIFEST,
        UPDATE_AVAILABLE,
        INCOMPATIBLE_UPDATE,
        DOWNLOADING,
        READY_TO_APPLY,
        EXITING,
        CHECK_FAILED,
        DOWNLOAD_FAILED,
        RECOVERY_FAILED;

        public boolean isError() {
            return this == CHECK_FAILED || this == DOWNLOAD_FAILED || this == RECOVERY_FAILED;
        }
    }

    // Lifecycle state is read or changed only while holding this lock. Workers do I/O outside it.
    private static final Object WORK_LOCK = new Object();
    private static boolean shutdownHookRegistered = false;

    private static State state = State.IDLE;
    private static UpdateManifest latestManifest;
    private static UpdateManifest preview;
    private static UpdateManifest activeManifest;
    private static String previewConflict;
    private static String statusDetail = "";
    private static long downloadedBytes = 0L;
    private static long totalBytes = 0L;

    private static UpdateInstallation installation = new UpdateInstallation(null, null, BuildVersion.VALUE, Collections.emptyMap());
    private static boolean cleanupStarted;

    private static StagedUpdate staged;
    private static FutureTask<Boolean> applyTask;

    private UpdateManager() {}

    /** All display fields in a single observation; authorization remains in the manager. */
    public static final class View {
        public final State state;
        public final UpdateManifest stable, preview, active;
        public final String conflict, current, detail, pending, release;
        public final boolean canReplace, automaticReplacementSupported, applying;
        public final long downloaded, total;

        private View() {
            state = UpdateManager.state;
            stable = latestManifest;
            preview = UpdateManager.preview;
            active = activeManifest;
            conflict = previewConflict;
            current = installation.currentVersion;
            detail = statusDetail;
            pending = staged == null ? "" : staged.version;
            release = staged == null ? UpdateManifest.FALLBACK_RELEASE_URL : staged.release;
            applying = applyTask != null;
            canReplace = installation.canReplace();
            automaticReplacementSupported = ApplierLauncher.HAS_PROCESS_HANDLE;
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
            if ((state == State.DOWNLOADING || state == State.DOWNLOAD_FAILED) && active != null)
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
        synchronized (WORK_LOCK) {
            if (VersionRules.isDevelopment(installation.currentVersion)) return Badge.NONE;
            if (state == State.READY_TO_APPLY) return Badge.READY;
            return (state == State.UPDATE_AVAILABLE
                    || (trackedPrerelease(installation.currentVersion, state, preview) && previewConflict == null))
                ? Badge.AVAILABLE : Badge.NONE;
        }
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
            autoCheck = ConfigStore.load().enabled(ConfigStore.Toggle.UPDATES);
        } catch (IOException | IllegalArgumentException ignored) {
        }
        boolean shouldCheck;
        synchronized (WORK_LOCK) {
            shouldCheck = autoCheck && !VersionRules.isDevelopment(installation.currentVersion)
                && state != State.READY_TO_APPLY && !state.isError();
        }
        if (shouldCheck) checkAsync(false);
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
        installation = new UpdateInstallation(modsDir, runningJar, curVer, installedMods);

        latestManifest = preview = activeManifest = null;
        previewConflict = null;
        downloadedBytes = 0L;
        totalBytes = 0L;
        staged = null;
        applyTask = null;
        statusDetail = "";
        state = State.IDLE;

        if (installation.correctedName != null) ensureShutdownHook();
        try {
            StagedUpdate update = installation.recover();
            if (update != null) markReady(update);
        } catch (IOException unavailable) {
            statusDetail = unavailable.getMessage();
            state = State.RECOVERY_FAILED;
        }
    }

    private static void markReady(StagedUpdate update) {
        staged = update;
        ensureShutdownHook();
        statusDetail = "";
        state = State.READY_TO_APPLY;
    }

    /** Defer housekeeping until the game actually draws a screen. Never block the render thread. */
    public static void onFirstScreen() {
        Path mods;
        String version;
        synchronized (WORK_LOCK) {
            if (VersionRules.isDevelopment(installation.currentVersion) || installation.runningSha == null || cleanupStarted) return;
            cleanupStarted = true;
            mods = installation.activeModsDir;
            version = installation.currentVersion;
        }
        Thread worker = new Thread(() -> UpdateFiles.pruneRollbacks(mods, version), "GTNH-Update-Cleanup");
        worker.setDaemon(true);
        worker.start();
    }

    /** No update endpoint exists without a compatibility track. */
    public static String manifestUrlForVersion(String version) {
        String track = VersionRules.extractTrack(version);
        return track.isEmpty() ? null : MANIFEST_BASE_URL + track + "/v" + SCHEMA_VERSION + ".json";
    }

    public static void checkAsync(final boolean manual) {
        checkAsync(null, manual);
    }

    static void checkAsync(final String manifestUrl, final boolean manual) {
        UpdateInstallation current;
        synchronized (WORK_LOCK) {
            current = installation;
            if (!manual && VersionRules.isDevelopment(current.currentVersion)) return;
            if (state == State.CHECKING || state == State.DOWNLOADING || state == State.READY_TO_APPLY
                    || state == State.EXITING) return;
            latestManifest = preview = activeManifest = null;
            previewConflict = null;
            statusDetail = "";
            if (VersionRules.extractTrack(current.currentVersion).isEmpty()) {
                state = State.CHECK_FAILED;
                return;
            }
            state = State.CHECKING;
        }
        String url = manifestUrl == null ? manifestUrlForVersion(current.currentVersion) : manifestUrl;
        Thread t = new Thread(() -> runCheck(url, current), "GTNH-Update-Checker");
        t.setDaemon(true);
        try {
            t.start();
        } catch (RuntimeException | Error err) {
            synchronized (WORK_LOCK) {
                statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", err.toString());
                state = State.CHECK_FAILED;
            }
            throw err;
        }
    }

    private static void runCheck(String manifestUrl, UpdateInstallation current) {
        try {
            UpdateHttp.HttpResult res = UpdateHttp.manifest(manifestUrl, current.currentVersion);
            if (res.code == 404) {
                finishCheck(State.NO_MANIFEST, null, null, null, "");
                return;
            }
            if (res.code < 200 || res.code >= 300) {
                finishCheck(State.CHECK_FAILED, null, null, null,
                    L10n.tr("gtnhclienttweaks.update.mgr.httpError", res.code));
                return;
            }
            Map<String, Object> root = UpdateManifest.parseRoot(new String(res.body, StandardCharsets.UTF_8));
            UpdateManifest m = UpdateManifest.stable(root);
            Parsed published = VersionRules.parse(m.version), running = VersionRules.parse(current.currentVersion);
            if (!VersionRules.sameTrack(published, running) || !published.isStable())
                throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
            boolean newerStable = published.compareProductVersion(running) > 0;
            // A newer stable release ends the current prerelease cycle.
            UpdateManifest candidate = running.isDevelopment() || (newerStable && running.isPrerelease())
                ? null : UpdateManifest.preview(root, m.version, current.currentVersion);
            String candidateConflict = candidate == null ? null : candidate.checkCompatibility(current.installedMods);
            String incompat = newerStable ? m.checkCompatibility(current.installedMods) : null;
            State result = !newerStable ? State.UP_TO_DATE
                : incompat == null ? State.UPDATE_AVAILABLE : State.INCOMPATIBLE_UPDATE;
            finishCheck(result, m, candidate, candidateConflict, incompat == null ? "" : incompat);
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            finishCheck(State.CHECK_FAILED, null, null, null, L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", msg));
        }
    }

    private static void finishCheck(State result, UpdateManifest stable, UpdateManifest candidate,
                                    String conflict, String detail) {
        synchronized (WORK_LOCK) {
            latestManifest = stable;
            preview = candidate;
            previewConflict = conflict;
            statusDetail = detail;
            state = result;
        }
    }

    private static boolean canOfferPreview(State state, UpdateManifest preview) {
        return preview != null && (state == State.UP_TO_DATE || state == State.UPDATE_AVAILABLE
            || state == State.INCOMPATIBLE_UPDATE);
    }

    public static void downloadAsync(final UpdateManifest m) {
        UpdateInstallation current;
        synchronized (WORK_LOCK) {
            if (VersionRules.isDevelopment(installation.currentVersion) || m == null || !installation.canReplace()) return;
            if (m == preview) {
                if (previewConflict != null || !canOfferPreview(state, preview)) return;
            } else if (m != latestManifest || state != State.UPDATE_AVAILABLE) return;
            current = installation;
            activeManifest = m;
            downloadedBytes = 0L;
            totalBytes = Math.max(0L, m.size);
            statusDetail = "";
            state = State.DOWNLOADING;
        }
        Thread t = new Thread(() -> {
            try {
                runDownload(current, m);
            } catch (Exception e) {
                downloadFailed(e);
            }
        }, "GTNH-Update-Downloader");
        t.setDaemon(true);
        try {
            t.start();
        } catch (RuntimeException | Error err) {
            downloadFailed(err);
            throw err;
        }
    }

    private static void downloadFailed(Throwable error) {
        synchronized (WORK_LOCK) {
            String msg = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
            statusDetail = L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed", msg);
            state = State.DOWNLOAD_FAILED;
        }
    }

    private static void runDownload(UpdateInstallation current, UpdateManifest m) throws IOException {
        StagedUpdate update = current.download(m, (received, length) -> {
            synchronized (WORK_LOCK) {
                if (length > 0L && totalBytes <= 0L) totalBytes = length;
                downloadedBytes = received;
            }
        });
        synchronized (WORK_LOCK) {
            markReady(update);
        }
    }

    public static boolean canRestart() {
        UpdateInstallation current;
        synchronized (WORK_LOCK) { current = installation; }
        return !VersionRules.isDevelopment(current.currentVersion) && ApplierLauncher.prismParent(current.activeModsDir) != null;
    }

    private static FutureTask<Boolean> reserveApply(boolean restart) {
        if (state != State.READY_TO_APPLY || staged == null || VersionRules.isDevelopment(installation.currentVersion)) return null;
        StagedUpdate update = staged;
        UpdateInstallation current = installation;
        applyTask = new FutureTask<>(() -> current.launch(update, restart));
        return applyTask;
    }

    public static void applyAsync(boolean restart) {
        synchronized (WORK_LOCK) {
            if (applyTask != null) return;
            FutureTask<Boolean> task = reserveApply(restart);
            if (task == null) return;
            try {
                Thread worker = new Thread(task, "GTNH-Update-Apply");
                worker.setDaemon(true);
                worker.start();
            } catch (RuntimeException e) {
                applyFailed(task, e);
            }
        }
    }

    private static boolean awaitLaunch(FutureTask<Boolean> task) {
        try {
            if (task.get()) return true;
            applyFailed(task, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            applyFailed(task, e.getCause());
        }
        return false;
    }

    private static void applyFailed(FutureTask<Boolean> task, Throwable error) {
        synchronized (WORK_LOCK) {
            if (task != applyTask) return;
            applyTask = null;
            statusDetail = error == null ? L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable")
                : L10n.tr("gtnhclienttweaks.update.mgr.launchFailed", error.getMessage());
            state = State.RECOVERY_FAILED;
        }
    }

    public static void finishApplyOnClientThread() {
        FutureTask<Boolean> task;
        synchronized (WORK_LOCK) { task = applyTask; }
        if (task == null || !task.isDone() || !awaitLaunch(task)) return;
        synchronized (WORK_LOCK) {
            if (task != applyTask) return;
            if (state != State.READY_TO_APPLY) return;
            applyTask = null;
            state = State.EXITING;
        }
        Minecraft mc = Minecraft.getMinecraft();
        // Notify the server first. Vanilla shutdown unloads the world and saves integrated servers.
        if (mc.theWorld != null) mc.theWorld.sendQuittingDisconnectingPacket();
        mc.shutdown();
    }

    static void onShutdown() {
        FutureTask<Boolean> task = null;
        UpdateInstallation current;
        synchronized (WORK_LOCK) {
            current = installation;
            if (VersionRules.isDevelopment(current.currentVersion) || state == State.EXITING) return;
            if (state == State.READY_TO_APPLY) {
                task = applyTask != null ? applyTask : reserveApply(false);
                if (task == null) return;
            }
        }
        if (task != null) {
            // A simultaneous client-click worker and shutdown hook execute the same task once.
            task.run();
            awaitLaunch(task);
            return;
        }
        Path target = current.correctedName;
        long pid = ApplierLauncher.currentPid();
        if (target == null || pid <= 0L || !ApplierLauncher.HAS_PROCESS_HANDLE) return;
        try {
            ApplierLauncher.launch(pid, current.activeRunningJar, current.runningSha, current.currentVersion, null, "", target, false);
        } catch (IOException | SecurityException ignored) {
            // Nothing was changed. Retry on a later normal exit.
        }
    }

    private static void ensureShutdownHook() {
        if (shutdownHookRegistered) return;
        shutdownHookRegistered = true;
        Runtime.getRuntime().addShutdownHook(new Thread(UpdateManager::onShutdown, "GTNH-Update-ShutdownHook"));
    }

    static Path locateRunningJar() {
        try {
            ModContainer mc = Loader.instance().getIndexedModList().get("gtnhclienttweaks");
            if (mc != null && mc.getSource() != null) {
                Path p = mc.getSource().toPath().toAbsolutePath().normalize();
                if (isExistingJar(p)) return p;
            }
        } catch (RuntimeException | LinkageError ignored) {
        }
        try {
            Path p = jarPathFromUrl(Plugin.class.getProtectionDomain().getCodeSource().getLocation());
            if (p != null) return p;
        } catch (RuntimeException | LinkageError ignored) {
        }
        try {
            return jarPathFromUrl(UpdateManager.class.getProtectionDomain().getCodeSource().getLocation());
        } catch (RuntimeException | LinkageError ignored) {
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
        } catch (RuntimeException | LinkageError ignored) {
        }
        return map;
    }

}
