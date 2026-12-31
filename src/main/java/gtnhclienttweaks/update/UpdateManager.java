package gtnhclienttweaks.update;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.config.ConfigStore;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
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

/** The client owns one update session. Background work never mutates a replacement session. */
public final class UpdateManager {

    public enum State {
        IDLE, CHECKING, UP_TO_DATE, NO_MANIFEST, UPDATE_AVAILABLE, INCOMPATIBLE_UPDATE,
        DOWNLOADING, READY_TO_APPLY, MANUAL_INSTALL, EXITING, CHECK_FAILED, DOWNLOAD_FAILED, RECOVERY_FAILED;

        public boolean isError() {
            return this == CHECK_FAILED || this == DOWNLOAD_FAILED || this == RECOVERY_FAILED;
        }
    }

    private static volatile Session current =
        new Session(new UpdateInstallation(null, null, BuildVersion.VALUE, Collections.emptyMap()));
    private static boolean shutdownHookRegistered;

    private UpdateManager() {}

    /** The UI and the synchronized session use the same rules. Each command checks a fresh view. */
    public record View(State state, UpdateManifest stable, UpdateManifest preview, UpdateManifest active,
                       String conflict, String current, String updateBase, String detail, String pending, String release,
                       boolean canReplace, boolean automaticReplacementSupported, boolean applying,
                       long downloaded, long total) {
        private View(Session session) {
            this(session.state, session.stable, session.preview, session.active,
                session.previewConflict, session.installation.currentVersion, session.installation.updateBase, session.detail,
                session.staged == null ? "" : session.staged.version,
                session.staged == null ? UpdateManifest.FALLBACK_RELEASE_URL : session.staged.release,
                session.installation.canReplace(), session.installation.automaticReplacementSupported, session.applyTask != null,
                session.received, session.total);
        }

        public boolean canCheck(boolean manual) {
            if (!manual) return state == State.IDLE && VersionRules.isTrackedRelease(updateBase);
            return VersionRules.manifestUrlForVersion(updateBase) != null && state != State.CHECKING
                && state != State.DOWNLOADING && state != State.READY_TO_APPLY && state != State.EXITING;
        }

        public boolean canOfferPreview() {
            return preview != null && VersionRules.isTrackedRelease(updateBase) && (state == State.UP_TO_DATE
                || state == State.UPDATE_AVAILABLE || state == State.INCOMPATIBLE_UPDATE);
        }

        /** Accept only the exact offer from this check, never a previous result for the same version. */
        public boolean canDownload(UpdateManifest target) {
            if (target == null || !canReplace || !VersionRules.isTrackedRelease(updateBase)) return false;
            if (target == preview) return canOfferPreview() && conflict == null;
            return target == stable && state == State.UPDATE_AVAILABLE;
        }

        public boolean canApply() {
            return state == State.READY_TO_APPLY && canReplace && !applying && !pending.isEmpty();
        }

        private boolean tracksPreview() {
            return state == State.UP_TO_DATE && preview != null
                && (VersionRules.isPrerelease(current) || !current.equals(updateBase));
        }

        public boolean hasTrackedPrereleaseUpdate() { return tracksPreview() && conflict == null; }
        public boolean hasTrackedIncompatiblePrerelease() { return tracksPreview() && conflict != null; }

        public UpdateManifest notesSource() {
            if (tracksPreview()) return preview;
            if (state == State.UPDATE_AVAILABLE || state == State.INCOMPATIBLE_UPDATE) return stable;
            if (state == State.DOWNLOADING || state == State.READY_TO_APPLY) return active;
            return null;
        }

        /** A manual recheck may fail or offer nothing. The verified local record still exists. */
        public boolean showManualInstall() {
            return !canReplace && !pending.isEmpty() && notesSource() == null;
        }

        private UpdateManifest effectiveManifest() {
            if (state == State.DOWNLOAD_FAILED) return active;
            return state == State.UP_TO_DATE && !tracksPreview() ? stable : notesSource();
        }

        public String getEffectiveTargetVersion() {
            if (state == State.READY_TO_APPLY || showManualInstall()) return pending;
            UpdateManifest target = effectiveManifest();
            return target == null ? "" : target.version;
        }

        public String getEffectiveReleaseUrl() {
            UpdateManifest target = effectiveManifest();
            String url = state == State.READY_TO_APPLY || showManualInstall()
                ? release : target == null ? null : target.releaseUrl;
            if (url != null && !url.isEmpty()) return url;
            return VersionRules.isTrackedRelease(current) ? UpdateManifest.FALLBACK_RELEASE_URL : UpdateManifest.RELEASES_URL;
        }
    }

    public static View view() { return current.view(); }

    public enum Badge { NONE, AVAILABLE, READY }

    public static Badge badge() {
        View view = view();
        if (!VersionRules.isTrackedRelease(view.updateBase)) return Badge.NONE;
        if (view.state == State.READY_TO_APPLY) return Badge.READY;
        return view.state == State.UPDATE_AVAILABLE || view.state == State.MANUAL_INSTALL || view.hasTrackedPrereleaseUpdate()
            ? Badge.AVAILABLE : Badge.NONE;
    }

    public static void initClient() {
        Path runningJar = locateRunningJar();
        Path modsDir = runningJar == null ? null : runningJar.getParent();
        if (modsDir == null) {
            try {
                Minecraft mc = Minecraft.getMinecraft();
                if (mc != null && mc.mcDataDir != null)
                    modsDir = mc.mcDataDir.toPath().toAbsolutePath().normalize().resolve("mods");
            } catch (RuntimeException ignored) {}
        }
        initializeOnStartup(modsDir, runningJar, BuildVersion.VALUE, loadInstalledModVersions());
        boolean autoCheck = true;
        try {
            autoCheck = ConfigStore.load().enabled(ConfigStore.Toggle.UPDATES);
        } catch (IOException | IllegalArgumentException ignored) {}
        if (autoCheck) checkAsync(false);
    }

    public static void initializeOnStartup(Path modsDir, Path runningJar, String version,
                                            Map<String, String> installedMods) {
        initializeOnStartup(new UpdateInstallation(modsDir, runningJar, version, installedMods));
    }

    static void initializeOnStartup(UpdateInstallation installation) {
        Session next = new Session(installation);
        next.recover();
        current = next;
        if (next.view().canApply() || installation.correctedName != null) ensureShutdownHook();
    }

    public static void onFirstScreen() { current.cleanup(); }

    public static void checkAsync(boolean manual) { checkAsync(null, manual); }
    static Thread checkAsync(String manifestUrl, boolean manual) { return current.check(manifestUrl, manual); }
    public static void downloadAsync(UpdateManifest manifest) { current.download(manifest); }

    public static boolean canRestart() {
        UpdateInstallation installation = current.installation;
        return installation.canReplace() && ApplierLauncher.prismParent(installation.activeModsDir) != null;
    }

    public static void applyAsync(View expected, boolean restart) { current.apply(expected, restart); }

    public static void finishApplyOnClientThread() {
        Session session = current;
        if (!session.finishApply() || session != current) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != null) mc.theWorld.sendQuittingDisconnectingPacket();
        mc.shutdown();
    }

    static void onShutdown() { current.shutdown(); }

    private static synchronized void ensureShutdownHook() {
        if (shutdownHookRegistered) return;
        Runtime.getRuntime().addShutdownHook(new Thread(UpdateManager::onShutdown, "GTNH-Update-ShutdownHook"));
        shutdownHookRegistered = true;
    }

    private static Thread startWorker(String name, Runnable operation) {
        Thread worker = new Thread(operation, name);
        worker.setDaemon(true);
        worker.start();
        return worker;
    }

    /**
     * One installation, its update offers and its pending operation. Each worker captures this
     * session instead of mutable process-wide fields. Synchronize only state changes, not I/O.
     */
    private static final class Session {
        final UpdateInstallation installation;
        State state = State.IDLE;
        UpdateManifest stable, preview, active;
        String previewConflict;
        String detail = "";
        long received, total;
        PendingRecord staged;
        FutureTask<Boolean> applyTask;
        boolean cleanupStarted;

        Session(UpdateInstallation installation) { this.installation = installation; }

        synchronized View view() { return new View(this); }

        // Called before publishing this session, so startup recovery cannot race its workers.
        void recover() {
            try {
                PendingRecord recovered = installation.recover();
                if (recovered != null) ready(recovered);
            } catch (IOException unavailable) {
                detail = unavailable.getMessage();
                state = State.RECOVERY_FAILED;
            }
        }

        private void ready(PendingRecord update) {
            staged = update;
            detail = "";
            state = installation.canReplace() ? State.READY_TO_APPLY : State.MANUAL_INSTALL;
        }

        void cleanup() {
            synchronized (this) {
                if (cleanupStarted || installation.runningSha == null) return;
                cleanupStarted = true;
            }
            startWorker("GTNH-Update-Cleanup",
                () -> UpdateFiles.pruneRollbacks(installation.activeModsDir, installation.currentVersion));
        }

        Thread check(String endpoint, boolean manual) {
            synchronized (this) {
                if (!view().canCheck(manual)) return null;
                stable = preview = active = null;
                previewConflict = null;
                detail = "";
                received = total = 0L;
                state = State.CHECKING;
            }
            String url = endpoint == null ? VersionRules.manifestUrlForVersion(installation.updateBase) : endpoint;
            try {
                return startWorker("GTNH-Update-Checker", () -> fetch(url));
            } catch (RuntimeException | Error failure) {
                checkFailed(failure);
                throw failure;
            }
        }

        private void fetch(String endpoint) {
            try {
                UpdateManifest.Offers offers = UpdateHttp.check(endpoint, installation.updateBase);
                boolean newer = offers.stable() != null && VersionRules.isNewerOnSameTrack(
                    offers.stable().version, installation.updateBase);
                String blocked = newer ? offers.stable().checkCompatibility(installation.installedMods) : null;
                String previewBlocked = offers.preview() == null ? null : offers.preview().checkCompatibility(installation.installedMods);
                synchronized (this) {
                    // A snapshot must not present its own baseline (or an older stable) as a target.
                    stable = newer || installation.currentVersion.equals(installation.updateBase) ? offers.stable() : null;
                    preview = offers.preview();
                    previewConflict = previewBlocked;
                    detail = blocked == null ? "" : blocked;
                    if (!offers.published()) state = State.NO_MANIFEST;
                    else if (!newer) state = State.UP_TO_DATE;
                    else state = blocked == null ? State.UPDATE_AVAILABLE : State.INCOMPATIBLE_UPDATE;
                }
            } catch (Exception failure) {
                checkFailed(failure);
            }
        }

        private synchronized void checkFailed(Throwable failure) {
            detail = L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", message(failure));
            state = State.CHECK_FAILED;
        }

        void download(UpdateManifest manifest) {
            synchronized (this) {
                if (!view().canDownload(manifest)) return;
                active = manifest;
                received = 0L;
                total = Math.max(0L, manifest.size);
                detail = "";
                state = State.DOWNLOADING;
            }
            try {
                startWorker("GTNH-Update-Downloader", () -> stage(manifest));
            } catch (RuntimeException | Error failure) {
                downloadFailed(failure);
                throw failure;
            }
        }

        private void stage(UpdateManifest manifest) {
            try {
                PendingRecord update = installation.download(manifest, (bytes, length) -> progress(bytes, length));
                synchronized (this) {
                    ensureShutdownHook();
                    ready(update);
                }
            } catch (Exception failure) {
                downloadFailed(failure);
            }
        }

        private synchronized void progress(long bytes, long length) {
            if (length > 0L && total <= 0L) total = length;
            received = bytes;
        }

        private synchronized void downloadFailed(Throwable failure) {
            detail = L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed", message(failure));
            state = State.DOWNLOAD_FAILED;
        }

        private static String message(Throwable failure) {
            return failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName();
        }

        /** One reservation shared by the client click and shutdown hook. FutureTask runs at most once. */
        private FutureTask<Boolean> reserveApply(boolean restart) {
            if (!view().canApply()) return null;
            PendingRecord update = staged;
            applyTask = new FutureTask<>(() -> installation.launch(update, restart));
            return applyTask;
        }

        synchronized void apply(View expected, boolean restart) {
            if (!view().equals(expected)) return;
            FutureTask<Boolean> task = reserveApply(restart);
            if (task == null) return;
            try {
                startWorker("GTNH-Update-Apply", task);
            } catch (RuntimeException failure) {
                applyFailed(task, failure);
            }
        }

        private boolean awaitLaunch(FutureTask<Boolean> task) {
            try {
                if (task.get()) return true;
                applyFailed(task, null);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException failed) {
                applyFailed(task, failed.getCause());
            }
            return false;
        }

        private synchronized void applyFailed(FutureTask<Boolean> task, Throwable failure) {
            if (task != applyTask) return;
            applyTask = null;
            detail = failure == null ? L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable")
                : L10n.tr("gtnhclienttweaks.update.mgr.launchFailed", failure.getMessage());
            state = State.RECOVERY_FAILED;
        }

        boolean finishApply() {
            FutureTask<Boolean> task;
            synchronized (this) { task = applyTask; }
            if (task == null || !task.isDone() || !awaitLaunch(task)) return false;
            synchronized (this) {
                if (task != applyTask || state != State.READY_TO_APPLY) return false;
                applyTask = null;
                state = State.EXITING;
                return true;
            }
        }

        void shutdown() {
            FutureTask<Boolean> task = null;
            synchronized (this) {
                if (!installation.canReplace() || state == State.EXITING) return;
                if (state == State.READY_TO_APPLY) {
                    task = applyTask != null ? applyTask : reserveApply(false);
                    if (task == null) return;
                }
            }
            if (task != null) {
                task.run();
                awaitLaunch(task);
                return;
            }
            Path target = installation.correctedName;
            if (target == null || !UpdateApplier.canSyncName(installation.activeRunningJar, target)) return;
            long pid = ApplierLauncher.currentPid();
            if (pid <= 0L) return;
            try {
                ApplierLauncher.launch(pid, installation.activeRunningJar, installation.runningSha,
                    installation.currentVersion, null, "", target, false);
            } catch (IOException | SecurityException ignored) {
                // Nothing changed; a later normal exit can retry.
            }
        }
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
