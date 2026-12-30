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

/** The client owns one update session. Background work never mutates a replacement session. */
public final class UpdateManager {
    public static final int SCHEMA_VERSION = 1;
    public static final String MANIFEST_BASE_URL = "https://embrise.github.io/GTNH-ClientTweaks/update/";

    public enum State {
        IDLE, CHECKING, UP_TO_DATE, NO_MANIFEST, UPDATE_AVAILABLE, INCOMPATIBLE_UPDATE,
        DOWNLOADING, READY_TO_APPLY, EXITING, CHECK_FAILED, DOWNLOAD_FAILED, RECOVERY_FAILED;

        public boolean isError() {
            return this == CHECK_FAILED || this == DOWNLOAD_FAILED || this == RECOVERY_FAILED;
        }
    }

    private static volatile Session current =
        new Session(new UpdateInstallation(null, null, BuildVersion.VALUE, Collections.emptyMap()));
    private static boolean shutdownHookRegistered;

    private UpdateManager() {}

    /** The UI reads one immutable observation; only the session authorizes operations. */
    public record View(State state, UpdateManifest stable, UpdateManifest preview, UpdateManifest active,
                       String conflict, String current, String detail, String pending, String release,
                       boolean canReplace, boolean automaticReplacementSupported, boolean applying,
                       long downloaded, long total) {
        private View(Session session) {
            this(session.state, session.stable, session.preview, session.active,
                session.previewConflict, session.installation.currentVersion, session.detail,
                session.staged == null ? "" : session.staged.version,
                session.staged == null ? UpdateManifest.FALLBACK_RELEASE_URL : session.staged.release,
                session.installation.canReplace(), ApplierLauncher.HAS_PROCESS_HANDLE, session.applyTask != null,
                session.received, session.total);
        }

        public boolean canOfferPreview() {
            return !VersionRules.isDevelopment(current) && offersPreview(state, preview);
        }

        private boolean tracksPreview() {
            return VersionRules.isPrerelease(current) && state == State.UP_TO_DATE && preview != null;
        }

        public boolean hasTrackedPrereleaseUpdate() { return tracksPreview() && conflict == null; }
        public boolean hasTrackedIncompatiblePrerelease() { return tracksPreview() && conflict != null; }

        private UpdateManifest effectiveManifest() {
            if ((state == State.DOWNLOADING || state == State.DOWNLOAD_FAILED) && active != null) return active;
            return tracksPreview() ? preview : stable;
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

    public static View view() { return current.view(); }

    public enum Badge { NONE, AVAILABLE, READY }

    public static Badge badge() {
        View view = view();
        if (VersionRules.isDevelopment(view.current)) return Badge.NONE;
        if (view.state == State.READY_TO_APPLY) return Badge.READY;
        return view.state == State.UPDATE_AVAILABLE || view.hasTrackedPrereleaseUpdate()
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
        View view = view();
        if (autoCheck && !VersionRules.isDevelopment(view.current)
                && view.state != State.READY_TO_APPLY && !view.state.isError()) checkAsync(false);
    }

    public static void initializeOnStartup(Path modsDir, Path runningJar, String version,
                                            Map<String, String> installedMods) {
        Session next = new Session(new UpdateInstallation(modsDir, runningJar, version, installedMods));
        next.recover();
        current = next;
        if (next.staged != null || next.installation.correctedName != null) ensureShutdownHook();
    }

    public static void onFirstScreen() { current.cleanup(); }

    public static String manifestUrlForVersion(String version) {
        String track = VersionRules.extractTrack(version);
        return track.isEmpty() ? null : MANIFEST_BASE_URL + track + "/v" + SCHEMA_VERSION + ".json";
    }

    public static void checkAsync(boolean manual) { checkAsync(null, manual); }
    static Thread checkAsync(String manifestUrl, boolean manual) { return current.check(manifestUrl, manual); }
    public static void downloadAsync(UpdateManifest manifest) { current.download(manifest); }

    public static boolean canRestart() {
        UpdateInstallation installation = current.installation;
        return !VersionRules.isDevelopment(installation.currentVersion)
            && ApplierLauncher.prismParent(installation.activeModsDir) != null;
    }

    public static void applyAsync(boolean restart) { current.apply(restart); }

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

    private static boolean offersPreview(State state, UpdateManifest preview) {
        return preview != null && (state == State.UP_TO_DATE || state == State.UPDATE_AVAILABLE
            || state == State.INCOMPATIBLE_UPDATE);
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
        StagedUpdate staged;
        FutureTask<Boolean> applyTask;
        boolean cleanupStarted;

        Session(UpdateInstallation installation) { this.installation = installation; }

        synchronized View view() { return new View(this); }

        // Called before publishing this session, so startup recovery cannot race its workers.
        void recover() {
            try {
                StagedUpdate recovered = installation.recover();
                if (recovered != null) ready(recovered);
            } catch (IOException unavailable) {
                detail = unavailable.getMessage();
                state = State.RECOVERY_FAILED;
            }
        }

        private void ready(StagedUpdate update) {
            staged = update;
            detail = "";
            state = State.READY_TO_APPLY;
        }

        void cleanup() {
            synchronized (this) {
                if (cleanupStarted || VersionRules.isDevelopment(installation.currentVersion)
                        || installation.runningSha == null) return;
                cleanupStarted = true;
            }
            startWorker("GTNH-Update-Cleanup",
                () -> UpdateFiles.pruneRollbacks(installation.activeModsDir, installation.currentVersion));
        }

        Thread check(String endpoint, boolean manual) {
            synchronized (this) {
                if (!manual && VersionRules.isDevelopment(installation.currentVersion)) return null;
                if (state == State.CHECKING || state == State.DOWNLOADING || state == State.READY_TO_APPLY
                        || state == State.EXITING) return null;
                stable = preview = active = null;
                previewConflict = null;
                detail = "";
                received = total = 0L;
                if (VersionRules.extractTrack(installation.currentVersion).isEmpty()) {
                    state = State.CHECK_FAILED;
                    return null;
                }
                state = State.CHECKING;
            }
            String url = endpoint == null ? manifestUrlForVersion(installation.currentVersion) : endpoint;
            try {
                return startWorker("GTNH-Update-Checker", () -> fetch(url));
            } catch (RuntimeException | Error failure) {
                finishCheck(State.CHECK_FAILED, null, null, null,
                    L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", failure.toString()));
                throw failure;
            }
        }

        private void fetch(String endpoint) {
            try {
                UpdateHttp.HttpResult response = UpdateHttp.manifest(endpoint, installation.currentVersion);
                if (response.code == 404) {
                    finishCheck(State.NO_MANIFEST, null, null, null, "");
                    return;
                }
                if (response.code < 200 || response.code >= 300) {
                    finishCheck(State.CHECK_FAILED, null, null, null,
                        L10n.tr("gtnhclienttweaks.update.mgr.httpError", response.code));
                    return;
                }
                Map<String, Object> root = UpdateManifest.parseRoot(new String(response.body, StandardCharsets.UTF_8));
                UpdateManifest release = UpdateManifest.stable(root);
                Parsed published = VersionRules.parse(release.version), running = VersionRules.parse(installation.currentVersion);
                if (!VersionRules.sameTrack(published, running) || !published.isStable())
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.manifest.parseError"));
                boolean newer = published.compareProductVersion(running) > 0;
                UpdateManifest candidate = running.isDevelopment() || (newer && running.isPrerelease())
                    ? null : UpdateManifest.preview(root, release.version, installation.currentVersion);
                String candidateConflict = candidate == null ? null : candidate.checkCompatibility(installation.installedMods);
                String incompat = newer ? release.checkCompatibility(installation.installedMods) : null;
                State result = !newer ? State.UP_TO_DATE
                    : incompat == null ? State.UPDATE_AVAILABLE : State.INCOMPATIBLE_UPDATE;
                finishCheck(result, release, candidate, candidateConflict, incompat == null ? "" : incompat);
            } catch (Exception failure) {
                finishCheck(State.CHECK_FAILED, null, null, null,
                    L10n.tr("gtnhclienttweaks.update.mgr.checkFailed", message(failure)));
            }
        }

        private synchronized void finishCheck(State result, UpdateManifest release, UpdateManifest candidate,
                                              String conflict, String status) {
            stable = release;
            preview = candidate;
            previewConflict = conflict;
            detail = status;
            state = result;
        }

        void download(UpdateManifest manifest) {
            synchronized (this) {
                if (VersionRules.isDevelopment(installation.currentVersion) || manifest == null || !installation.canReplace()) return;
                if (manifest == preview) {
                    if (previewConflict != null || !offersPreview(state, preview)) return;
                } else if (manifest != stable || state != State.UPDATE_AVAILABLE) return;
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
                StagedUpdate update = installation.download(manifest, (bytes, length) -> progress(bytes, length));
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
            if (state != State.READY_TO_APPLY || staged == null || VersionRules.isDevelopment(installation.currentVersion)) return null;
            StagedUpdate update = staged;
            applyTask = new FutureTask<>(() -> installation.launch(update, restart));
            return applyTask;
        }

        synchronized void apply(boolean restart) {
            if (applyTask != null) return;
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
                if (VersionRules.isDevelopment(installation.currentVersion) || state == State.EXITING) return;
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
            long pid = ApplierLauncher.currentPid();
            if (target == null || pid <= 0L || !ApplierLauncher.HAS_PROCESS_HANDLE) return;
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
