import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.update.UpdateApplier;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.minecraft.client.resources.I18n;

public class VerifyUpdater {
    private static final String RETIRED_DOWNLOAD_NAME = ".gtnh-clienttweaks-update.tmp";
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && "exit".equals(args[0])) {
            Path jar = Paths.get(args[1]);
            UpdateManager.initializeOnStartup(jar.getParent(), jar, args[2], null);
            return; // Exercise the actual shutdown hook and its standalone helper.
        }
        if (args.length != 1)
            throw new IllegalArgumentException("Usage: VerifyUpdater <version-cases.tsv> or exit <jar> <version>");
        VerifyVersionCases.run(Paths.get(args[0]));
        testVersionAndCompat();
        testHistory();
        testOptionalPreview();
        testPreview();
        testInternalReadOnly();
        testCheck404AndEndToEndDownload();
        testRejectedTamperedDownloads();
        testCrashRecoveryAndCleanup();
        testStrictRecovery();
        testPendingOwnership();
        testApplyNowAndRollback();
        VerifyUpdateFileSafety.run();
        testSubprocessApplier("2.9-0.2.0-beta2", "2.9-0.2.0");
        testSubprocessApplier("2.9-0.4.2-preview1", "2.9-0.4.2-preview2");
        testSubprocessApplier("2.9-0.4.2-preview2", "2.9-0.4.2-preview3");
        testExitRepair();
        testRollbackRetention();
        testPrismRestart();
        testConcurrentAsyncGuards();
        testJarPathFromUrl();
        System.out.println("VerifyUpdater: all tests passed");
    }

    private static void testHistory() throws Exception {
        String json = "{\"version\":\"2.9-0.3.1-rc1\",\"downloadUrl\":\"url\",\"fileName\":\"file\","
            + "\"sha256\":\"hash\",\"summary\":\"target\",\"history\":{"
            + "\"2.9-0.3.1-beta2\":\"b2\",\"2.9-0.3.1-beta1\":\"b1\",\"2.9-0.3.0\":\"stable\","
            + "\"2.9-0.3.0-beta2\":\"old\",\"2.10-0.3.0\":\"foreign\",\"2.9-0.3.1-beta2+stage2\":\"dev\","
            + "\"2.9-0.3.1-rc2\":\"future\",\"2.9-0.3.1-beta3\":{},\"2.9-0.999999999999.1\":\"bad\"}}";
        UpdateManifest rc = UpdateManifest.parse(json);
        check(String.join(",", rc.notesSince("2.9-0.2.1").values()).equals("target,b2,b1,stable"), "Cross-cycle preview");
        check(String.join(",", rc.notesSince("2.9-0.3.1-preview1+stage1").values()).equals("target,b2,b1"), "Dev to RC");
        check(String.join(",", rc.notesSince("2.9-0.3.1-beta1").values()).equals("target,b2"), "Skip installed beta");
        UpdateManifest stable = UpdateManifest.parse(json.replace("0.3.1-rc1", "0.3.1"));
        check(String.join(",", stable.notesSince("2.9-0.2.1").values()).equals("target,stable"), "Stable releases only");
        check(stable.notesSince("2.9-0.3.1-beta2").size() == 1, "Full final notes after preview");
        check(UpdateManifest.parse(json.replace("\"history\"", "\"ignored\"")).notesSince("2.9-0.2.1").size() == 1,
            "Legacy summary");
    }

    private static void testOptionalPreview() throws Exception {
        String[] order = {"0.2.0", "0.2.0+dev10.abcdef0", "0.2.1-beta1", "0.2.1-beta2", "0.2.1-beta2+stage1",
            "0.2.1-beta10", "0.2.1-rc1", "0.2.1-rc2", "0.2.1-rc10", "0.2.1", "0.3.0-beta3"};
        for (int i = 1; i < order.length; i++) {
            check(ModVersion.compareVersion("2.9-" + order[i-1], "2.9-" + order[i]) < 0, order[i]);
        }
        check(!ModVersion.isPrerelease("2.9-0.2.1-beta1+dev1.abcdef0"), "Internal build");
        check(UpdateManager.manifestUrlForVersion("2.9-0.2.1-rc1").endsWith("/2.9/v1.json"), "RC track");
        check("v0.2.1-beta1".equals(ModVersion.displayVersion("2.9-0.2.1-beta1")), "Hide pack prefix");
        check("v0.2.1-rc2".equals(ModVersion.displayVersion("0.2.1-rc2")), "Keep unprefixed RC");
        String[] versions = {"0.2.1", "0.2.1-beta1", "0.2.1-rc2", "0.2.1-beta2+dev2.abcdef0"};
        String[] stages = {"stable", "beta", "rc", "dev"};
        for (int i = 0; i < versions.length; i++)
            check(ModVersion.stageName("2.9-" + versions[i]).equals(
                gtnhclienttweaks.common.L10n.tr("gtnhclienttweaks.update.stage." + stages[i])), "Stage " + versions[i]);
        Path dir = Files.createTempDirectory("preview-test");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String target = "2.9-0.3.0-beta3";
            byte[] bytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", target);
            String preview = "{\"version\":\"" + target + "\",\"fileName\":\"GTNH-ClientTweaks-" + target
                + ".jar\",\"downloadUrl\":\"" + url + "/file\",\"size\":" + bytes.length
                + ",\"sha256\":\"" + VerifyUpdateFileSafety.sha256(bytes) + "\",\"gtnhRange\":\"2.9.0-2.9.3\",\"summary\":\"- Fix\"}";
            String stable = preview.replace(target, "2.9-0.2.0");
            String start = stable.substring(0, stable.length()-1) + ",\"prerelease\":";
            String[] entries = {"{}", preview.replace(target, "2.10-0.3.0-rc1"),
                preview.replace(target, "2.9-0.2.0-rc1"), preview.replace(target, "2.9-0.3.0+dev1.abcdef0"),
                preview.replace("{", "{\"requiredMods\":{\"missing\":{}},"),
                preview.replace(target, "2.9-0.3.0-rc1"), preview};
            for (int i = 0; i < entries.length; i++)
                server.createContext("/v" + i, sendBytesHandler(200, (start + entries[i] + "}").getBytes(StandardCharsets.UTF_8)));
            String failedPreview = preview.replace("/file", "/absent")
                .replace("{", "{\"releaseUrl\":\"" + url + "/preview-release\",");
            server.createContext("/failed-preview", sendBytesHandler(200,
                (start + failedPreview + "}").getBytes(StandardCharsets.UTF_8)));
            server.createContext("/file", sendBytesHandler(200, bytes));
            server.start();
            Path old = dir.resolve("old.jar");
            Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.1-beta2"));
            Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0"));
            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.0", null);
            for (int i = 0; i < 4; i++) {
                UpdateManager.checkSync(url + "/v" + i, "2.9-0.1.0", null, true);
                UpdateManager.View view = UpdateManager.view();
                check(!view.canOfferPreview() && view.state == UpdateManager.State.UPDATE_AVAILABLE,
                    "Invalid preview must not disrupt stable update " + i);
            }
            UpdateManager.checkSync(url + "/v4", "2.9-0.2.0", null, true);
            UpdateManager.View view = UpdateManager.view();
            check(view.conflict != null && UpdateManager.badge() == UpdateManager.Badge.NONE, "Independent compatibility");
            UpdateManager.downloadAsync(view.preview);
            check(UpdateManager.view().state == UpdateManager.State.UP_TO_DATE, "Block incompatible preview");

            Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.1-beta2"));

            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.1-beta2", null);
            UpdateManager.checkSync(url + "/v4", "2.9-0.2.1-beta2", null, true);
            view = UpdateManager.view();
            check(view.hasTrackedIncompatiblePrerelease() && !view.hasTrackedPrereleaseUpdate()
                && UpdateManager.badge() == UpdateManager.Badge.NONE, "Incompatible preview must not set badge");

            Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-rc1"));

            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.0-rc1", null);
            UpdateManager.checkSync(url + "/v5", "2.9-0.2.0-rc1", null, false);
            view = UpdateManager.view();
            check(view.preview == null && view.state == UpdateManager.State.UPDATE_AVAILABLE
                && UpdateManager.badge() == UpdateManager.Badge.AVAILABLE
                && "2.9-0.2.0".equals(view.getEffectiveTargetVersion()), "RC must return to stable first");
            gtnhclienttweaks.ui.VerifyPreview.checkStableUpdate(false);

            Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0"));

            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.0", null);
            UpdateManager.checkSync(url + "/failed-preview", "2.9-0.2.0", null, false);
            AtomicReference<UpdateManager.State> duringFormat = new AtomicReference<>();
            I18n.beforeFormat = key -> {
                if (key.equals("gtnhclienttweaks.update.mgr.downloadFailed")) duringFormat.set(UpdateManager.view().state);
            };
            try {
                UpdateManager.downloadAsync(UpdateManager.view().preview);
                waitForState(UpdateManager.State.ERROR, 5000);
                check(duringFormat.get() == UpdateManager.State.DOWNLOADING, "ERROR published before detail was ready");
                view = UpdateManager.view();
                check(L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed",
                    L10n.tr("gtnhclienttweaks.update.mgr.downloadHttpError", 404)).equals(view.detail),
                    "First ERROR observation must include download failure detail");
            } finally {
                I18n.beforeFormat = null;
            }
            check(view.downloadError && (url + "/preview-release").equals(view.getEffectiveReleaseUrl())
                && target.equals(view.getEffectiveTargetVersion()), "Retain failed preview release and version");
            gtnhclienttweaks.ui.VerifyPreview.checkFailedDownload(target);
            gtnhclienttweaks.ui.UpdateScreen retried = gtnhclienttweaks.ui.VerifyPreview.recheckFailure(url + "/v5");
            waitForState(UpdateManager.State.UP_TO_DATE, 5000);
            view = UpdateManager.view();
            check(view.active == null && "2.9-0.3.0-rc1".equals(view.preview.version),
                "Real recheck must replace failed beta with the newly verified RC");
            gtnhclienttweaks.ui.VerifyPreview.checkRecheckedTarget(retried, "2.9-0.3.0-rc1", true);
            UpdateManager.checkSync(url + "/v0", "2.9-0.2.0", null, false);
            check(UpdateManager.view().preview == null, "Removed preview must be absent");
            gtnhclienttweaks.ui.VerifyPreview.checkRecheckedTarget(retried, null, false);
            UpdateManager.checkSync(url + "/v6", "2.9-0.2.0", null, false);
            view = UpdateManager.view();
            check(view.getEffectiveReleaseUrl().equals(view.stable.releaseUrl),
                "Rechecking must clear the failed target");
            gtnhclienttweaks.ui.VerifyPreview.checkStableMain("2.9-0.2.0", target, true);
            waitForState(UpdateManager.State.READY_TO_APPLY, 5000);
            check(target.equals(UpdateManager.view().pending), "Stable confirmation preview downloaded");
            Files.deleteIfExists(dir.resolve(UpdateManager.SIDECAR_NAME));
            Files.deleteIfExists(dir.resolve("GTNH-ClientTweaks-" + target + ".jar.pending"));

            for (String current : new String[]{"2.9-0.2.0", "2.9-0.2.1-rc1", "2.9-0.2.1-beta2"}) {
                Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current));
                UpdateManager.initializeOnStartup(dir, old, current, null);
                UpdateManager.checkSync(url + "/v6", current, null, false);
                UpdateManager.downloadAsync(UpdateManager.view().stable);
                view = UpdateManager.view();
                check(view.canOfferPreview() && view.state == UpdateManager.State.UP_TO_DATE,
                    "No automatic preview promotion for " + current);
                boolean stableUser = ModVersion.isStable(current);
                check(UpdateManager.badge() == (stableUser ? UpdateManager.Badge.NONE : UpdateManager.Badge.AVAILABLE),
                    "Badge update for " + current);
                if (stableUser) {
                    gtnhclienttweaks.ui.VerifyPreview.checkStableMain("2.9-0.2.0", target, false);
                } else {
                    gtnhclienttweaks.ui.VerifyPreview.checkTrackedPreview(current, "2.9-0.2.0", target, false);
                }
            }
            gtnhclienttweaks.ui.VerifyPreview.checkTrackedPreview("2.9-0.2.1-beta2", "2.9-0.2.0", target, true);
            waitForState(UpdateManager.State.READY_TO_APPLY, 5000);
            view = UpdateManager.view();
            check(target.equals(view.pending), "Confirmed preview downloaded");
            check(view.stable != null && "2.9-0.2.0".equals(view.stable.version),
                "Latest stable manifest must remain preserved");
            Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.1-beta2"));
            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.1-beta2", null);
            check(target.equals(UpdateManager.view().pending), "Recover pending preview");
            Files.write(old, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", target));
            UpdateManager.initializeOnStartup(dir, old, target, null);
            UpdateManager.checkSync(url + "/v6", target, null, true);
            check(!UpdateManager.view().canOfferPreview() && UpdateManager.badge() == UpdateManager.Badge.NONE, "Hide installed preview");
            gtnhclienttweaks.ui.VerifyPreview.checkTrackedUpToDate(target, "2.9-0.2.0");
        } finally {
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(dir);
        }
    }

    private static void testPreview() throws Exception {
        Path root = Files.createTempDirectory("pre-test");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String stable = "2.9-0.4.1", target = "2.9-0.4.2-preview2";
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            byte[] bytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", target);
            String preview = "{\"version\":\"" + target + "\",\"fileName\":\"GTNH-ClientTweaks-" + target
                + ".jar\",\"downloadUrl\":\"" + url + "/file\",\"size\":" + bytes.length
                + ",\"sha256\":\"" + VerifyUpdateFileSafety.sha256(bytes) + "\",\"summary\":\"pre2\","
                + "\"history\":{\"2.9-00.04.002-preview1\":\"pre1\",\"2.9-0.4.1\":\"stable\","
                + "\"2.9-0.4.2-beta1\":\"future stage\",\"2.10-0.4.1\":\"other track\"}}";
            String stableJson = preview.replace(target, stable).replace("\"summary\":\"pre2\"", "\"summary\":\"stable\"");
            String full = stableJson.substring(0, stableJson.length()-1) + ",\"prerelease\":" + preview + "}";
            server.createContext("/v1", sendBytesHandler(200, full.getBytes(StandardCharsets.UTF_8)));
            server.createContext("/file", sendBytesHandler(200, bytes));
            server.start();
            for (String current : new String[]{"2.9-0.4.0", "2.9-0.4.0-preview1", "2.9-0.4.1-beta3",
                    stable, "2.9-0.4.2-preview1"}) {
                Path dir = Files.createDirectory(root.resolve(current));
                byte[] oldBytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current);
                Path old = Files.write(dir.resolve("GTNH-ClientTweaks-" + current + ".jar"), oldBytes);
                UpdateManager.initializeOnStartup(dir, old, current, null);
                UpdateManager.checkSync(url + "/v1", current, null, false);
                UpdateManager.View view = UpdateManager.view();
                if (ModVersion.compareVersion(current, stable) < 0) {
                    boolean allowPreview = ModVersion.isStable(current);
                    check(view.state == UpdateManager.State.UPDATE_AVAILABLE && stable.equals(view.getEffectiveTargetVersion())
                        && view.canOfferPreview() == allowPreview
                        && (view.preview != null) == allowPreview, "Stable release ends testing for " + current);
                    gtnhclienttweaks.ui.VerifyPreview.checkStableUpdate(allowPreview);
                    continue;
                }
                check(stable.equals(view.stable.version)
                    && target.equals(view.preview.version), "Preview optional on stable v1 " + current);
                UpdateManager.downloadAsync(view.stable);
                boolean stableUser = ModVersion.isStable(current);
                view = UpdateManager.view();
                check(view.state == UpdateManager.State.UP_TO_DATE && view.canOfferPreview()
                    && UpdateManager.badge() == (stableUser ? UpdateManager.Badge.NONE : UpdateManager.Badge.AVAILABLE),
                    "Preview must not be automatically downloaded or promoted for " + current);
                String expected = stableUser ? "pre2,pre1" : "pre2";
                check(expected.equals(String.join(",", view.preview.notesSince(current).values())),
                    "Preview history must filter installed, future and foreign entries");
                if (stableUser)
                    gtnhclienttweaks.ui.VerifyPreview.checkStableMain(stable, target, true);
                else
                    gtnhclienttweaks.ui.VerifyPreview.checkTrackedPreview(current, stable, target, true);
                waitForState(UpdateManager.State.READY_TO_APPLY, 5000);
                check(target.equals(UpdateManager.view().pending) &&
                    java.util.Arrays.equals(bytes, Files.readAllBytes(dir.resolve("GTNH-ClientTweaks-" + target + ".jar.pending"))) &&
                    java.util.Arrays.equals(oldBytes, Files.readAllBytes(old)), "Confirmed Preview download only, original intact");
            }
            for (String current : new String[]{"2.9-0.4.2-preview2", "2.9-0.4.2-beta1"}) {
                Path dir = Files.createDirectory(root.resolve(current));
                Path old = Files.write(dir.resolve("GTNH-ClientTweaks-" + current + ".jar"),
                    VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current));
                UpdateManager.initializeOnStartup(dir, old, current, null);
                UpdateManager.checkSync(url + "/v1", current, null, true);
                check(UpdateManager.view().preview == null && UpdateManager.badge() == UpdateManager.Badge.NONE,
                    "Do not recommend installed or earlier stages");
            }
            System.out.println("Preview update selection/confirmation passed");
        } finally {
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(root);
        }
    }

    private static void testInternalReadOnly() throws Exception {
        Path dir = Files.createTempDirectory("internal-update-read-only");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String current = "2.9-0.4.1+stage1+dev.ui.1.abcdef0", target = "2.9-0.4.2";
            Path running = dir.resolve("GTNH-ClientTweaks-" + current + ".jar");
            byte[] original = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current);
            Files.write(running, original);
            byte[] newer = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", target);
            String name = "GTNH-ClientTweaks-" + target + ".jar";
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String sha = VerifyUpdateFileSafety.sha256(newer);
            Map<Path, byte[]> before = new LinkedHashMap<>();
            before.put(running, original);
            before.put(dir.resolve(RETIRED_DOWNLOAD_NAME), new byte[]{1, 2});
            before.put(dir.resolve(UpdateManager.SIDECAR_NAME), new byte[]{3, 4});
            before.put(dir.resolve(UpdateManager.SIDECAR_NAME + ".attempt"), new byte[]{5, 6});
            before.put(dir.resolve(name + ".pending"), newer);
            for (Map.Entry<Path, byte[]> saved : before.entrySet()) Files.write(saved.getKey(), saved.getValue());
            String manifest = "{\"version\":\"" + target + "\",\"fileName\":\"" + name
                + "\",\"downloadUrl\":\"" + url + "/file\",\"size\":" + newer.length
                + ",\"sha256\":\"" + sha + "\",\"summary\":\"fixture\"}";
            AtomicInteger checks = new AtomicInteger(), downloads = new AtomicInteger();
            server.createContext("/v1", ex -> {
                check("GTNH-ClientTweaks/2.9-0.4.1".equals(ex.getRequestHeaders().getFirst("User-Agent")),
                    "Keep task names and hashes out of HTTP headers");
                checks.incrementAndGet();
                sendBytesHandler(200, manifest.getBytes(StandardCharsets.UTF_8)).handle(ex);
            });
            server.createContext("/file", ex -> {
                downloads.incrementAndGet();
                sendBytesHandler(200, newer).handle(ex);
            });
            server.start();
            UpdateManager.initializeOnStartup(dir, running, current, null);
            UpdateManager.View view = UpdateManager.view();
            check(view.state == UpdateManager.State.IDLE && !view.canReplace
                && !ModVersion.isPrerelease(view.current), "Internal startup read-only");
            UpdateManager.onFirstScreen();
            UpdateManager.checkSync(url + "/v1", current, null, false);
            UpdateManager.checkAsync(url + "/v1", false);
            check(checks.get() == 0 && UpdateManager.view().state == UpdateManager.State.IDLE,
                "Internal build suppresses automatic update checks");
            UpdateManager.checkSync(url + "/v1", current, null, true);
            view = UpdateManager.view();
            check(checks.get() == 1 && view.stable != null
                && UpdateManager.badge() == UpdateManager.Badge.NONE && !view.canReplace,
                "Manual check shows public release read-only");
            UpdateManager.downloadAsync(view.stable);
            try {
                UpdateManager.downloadSync(UpdateManager.view().stable, dir, running);
                throw new AssertionError("Internal build cannot stage a replacement");
            } catch (IOException expected) {}
            check(!UpdateManager.launchApplierOnce() && !UpdateManager.applyAndShutdownMinecraft(false),
                "Internal build cannot invoke swap or shutdown");
            java.lang.reflect.Method shutdown = UpdateManager.class.getDeclaredMethod("onShutdown");
            shutdown.setAccessible(true);
            shutdown.invoke(null);
            check(downloads.get() == 0, "No internal download");
            for (Map.Entry<Path, byte[]> saved : before.entrySet())
                check(java.util.Arrays.equals(saved.getValue(), Files.readAllBytes(saved.getKey())), "Preserve prior update files");
            try (java.util.stream.Stream<Path> entries = Files.list(dir)) {
                check(entries.count() == before.size(), "No new update files");
            }
            System.out.println("Internal build read-only and previous update records passed");
        } finally {
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(dir);
        }
    }

    private static void testVersionAndCompat() throws Exception {
        check("2.9".equals(ModVersion.extractTrack("2.9-0.2.0")), "extractTrack 2.9 release");
        check("2.9".equals(ModVersion.extractTrack("2.9-0.2.0+dev24.abcdef0")), "extractTrack 2.9 dev");
        check("2.9.4".equals(ModVersion.extractTrack("2.9.4-0.3.0")), "extractTrack 2.9.4 escape track");
        check("2.10".equals(ModVersion.extractTrack("2.10-0.2.0")), "extractTrack 2.10");
        check("".equals(ModVersion.extractTrack("0.2.0")), "extractTrack legacy");

        check("https://embrise.github.io/GTNH-ClientTweaks/update/2.9/v1.json".equals(
            UpdateManager.manifestUrlForVersion("2.9-0.2.0+dev25.abcdef0")), "manifestUrl 2.9");
        check("https://embrise.github.io/GTNH-ClientTweaks/update/2.9.4/v1.json".equals(
            UpdateManager.manifestUrlForVersion("2.9.4-0.3.0")), "manifestUrl 2.9.4");
        check("https://embrise.github.io/GTNH-ClientTweaks/update/2.10/v1.json".equals(
            UpdateManager.manifestUrlForVersion("2.10-0.2.0")), "manifestUrl 2.10");
        for (String invalid : new String[]{null, "", "0.1.0", "2.9-invalid"}) {
            check(UpdateManager.manifestUrlForVersion(invalid) == null, "Unexpected endpoint for " + invalid);
        }

        check(ModVersion.compareVersion("0.1.0", "2.9-0.2.0+dev1.abcdef0") < 0, "0.1.0 < 2.9-0.2.0+dev1.abcdef0");
        check(ModVersion.compareVersion("2.9-0.2.0+dev1.1234567", "2.9-0.2.0+dev.ui.24.abcdef0") == 0,
            "Parallel builds do not have a global ordering");
        check(ModVersion.compareVersion("2.9-0.2.0+stage1", "2.9-0.2.0") > 0, "Snapshot after release");
        check(ModVersion.compareVersion("2.9-0.2.0", "2.9-0.2.1") < 0, "2.9-0.2.0 < 2.9-0.2.1");
        check(ModVersion.compareVersion("2.9-0.2.0", "2.9-0.2.0") == 0, "2.9-0.2.0 == 2.9-0.2.0");

        String minOnlyJson = "{"
            + "\"version\":\"2.9-0.2.0\","
            + "\"downloadUrl\":\"https://example.com/a.jar\","
            + "\"fileName\":\"GTNH-ClientTweaks-2.9-0.2.0.jar\","
            + "\"sha256\":\"" + repeatChar('a', 64) + "\","
            + "\"requiredMods\":{"
            + "  \"TConstruct\":{\"min\":\"1.14.123\"},"
            + "  \"angelica\":{\"min\":\"2.2.43\"}"
            + "}}";
        UpdateManifest openManifest = UpdateManifest.parse(minOnlyJson);
        check(UpdateManifest.parse(minOnlyJson.replace("1.14.123", "").replace("2.2.43", ""))
            .checkCompatibility(java.util.Collections.singletonMap("TConstruct", "1.14.123-GTNH")) != null,
            "Empty version bounds still require declared mod presence");

        Map<String, String> ok290 = new LinkedHashMap<>();
        ok290.put("TConstruct", "1.14.123-GTNH");
        ok290.put("angelica", "2.2.43");
        check(openManifest.checkCompatibility(ok290) == null, "2.9.0 should be compatible");

        Map<String, String> ok293 = new LinkedHashMap<>();
        ok293.put("tconstruct", "1.14.126-GTNH");
        ok293.put("Angelica", "2.2.53");
        check(openManifest.checkCompatibility(ok293) == null, "2.9.3 should be compatible (case-insensitive modid)");

        Map<String, String> untested294 = new LinkedHashMap<>();
        untested294.put("TConstruct", "1.14.127-GTNH");
        untested294.put("angelica", "2.2.55");
        check(openManifest.checkCompatibility(untested294) == null, "Untested 2.9.4 should not be hard-blocked when max is omitted");

        Map<String, String> old284 = new LinkedHashMap<>();
        old284.put("TConstruct", "1.13.57-GTNH");
        old284.put("angelica", "2.2.43");
        check(openManifest.checkCompatibility(old284) != null, "2.8.4 must be flagged incompatible");

        String cappedJson = "{"
            + "\"version\":\"2.9-0.2.1\","
            + "\"downloadUrl\":\"https://example.com/a.jar\","
            + "\"fileName\":\"GTNH-ClientTweaks-2.9-0.2.1.jar\","
            + "\"sha256\":\"" + repeatChar('a', 64) + "\","
            + "\"requiredMods\":{"
            + "  \"TConstruct\":{\"min\":\"1.14.123\",\"max\":\"1.14.126\"}"
            + "}}";
        UpdateManifest cappedManifest = UpdateManifest.parse(cappedJson);
        check(cappedManifest.checkCompatibility(untested294) != null, "Explicit max must block when a track is capped");
    }

    private static void testCheck404AndEndToEndDownload() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-e2e");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            final int port = server.getAddress().getPort();
            final byte[] newJarBytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0");
            final String newSha = VerifyUpdateFileSafety.sha256(newJarBytes);

            final String manifestJson = "{"
                + "\"version\":\"2.9-0.2.0\","
                + "\"releaseUrl\":\"http://127.0.0.1:" + port + "/release\","
                + "\"downloadUrl\":\"http://127.0.0.1:" + port + "/redirect\","
                + "\"fileName\":\"GTNH-ClientTweaks-2.9-0.2.0.jar\","
                + "\"sha256\":\"" + newSha + "\","
                + "\"size\":" + newJarBytes.length + ","
                + "\"gtnhRange\":\"2.9.0–2.9.3\","
                + "\"summary\":\"新增数据迁移\""
                + "}";

            AtomicInteger requests = new AtomicInteger();
            server.createContext("/missing.json", exchange -> {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            server.createContext("/update/2.9/v1.json", sendBytesHandler(200, manifestJson.getBytes(StandardCharsets.UTF_8)));
            server.createContext("/redirect", exchange -> {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/jar/GTNH-ClientTweaks-2.9-0.2.0.jar");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            Path modsDir = tmp.resolve("mods");
            Path competingTemp = modsDir.resolve(RETIRED_DOWNLOAD_NAME);
            byte[] independent = {4, 5, 6};
            server.createContext("/jar/GTNH-ClientTweaks-2.9-0.2.0.jar", exchange -> {
                Files.write(competingTemp, independent, java.nio.file.StandardOpenOption.CREATE_NEW);
                sendBytesHandler(200, newJarBytes).handle(exchange);
            });
            server.start();

            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-beta3.jar");
            Files.write(oldJar, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-beta3"));

            Path record = Files.write(modsDir.resolve(UpdateManager.SIDECAR_NAME), new byte[]{1});
            UpdateManager.initializeOnStartup(modsDir, oldJar, "0.1.0", null);
            UpdateManager.checkAsync(false);
            check(UpdateManager.view().state == UpdateManager.State.ERROR && Files.exists(record),
                "Missing track must leave recovery data intact and skip automatic checks");
            UpdateManager.checkSync("http://127.0.0.1:" + port + "/missing.json", "2.9-invalid", null, true);
            check(UpdateManager.view().state == UpdateManager.State.ERROR && requests.get() == 0,
                "Invalid local version must not contact an explicit endpoint");
            Files.delete(record);
            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-beta3", null);
            UpdateManager.checkSync("http://127.0.0.1:" + port + "/missing.json", "2.9-0.2.0-beta3", null, false);
            UpdateManager.View noManifest = UpdateManager.view();
            check(noManifest.state == UpdateManager.State.NO_MANIFEST && requests.get() == 1,
                "Valid local version must reach the endpoint and report 404");
            check("".equals(noManifest.detail), "Auto 404 check must stay silent");

            UpdateManager.checkSync("http://127.0.0.1:" + port + "/update/2.9/v1.json", "2.9-0.2.0-beta3", null, true);
            check(UpdateManager.view().state == UpdateManager.State.UPDATE_AVAILABLE, "Expected UPDATE_AVAILABLE");

            Path blocked = Files.createDirectory(modsDir.resolve(UpdateManager.SIDECAR_NAME));
            Path marker = Files.write(blocked.resolve("keep"), new byte[]{1});
            try {
                UpdateManager.downloadSync(UpdateManager.view().stable, modsDir, oldJar);
                throw new AssertionError("An inaccessible recovery record must stop staging");
            } catch (IOException expected) {
                try (java.util.stream.Stream<Path> entries = Files.list(modsDir)) {
                    check(entries.count() == 2 && Files.exists(marker) && Files.exists(oldJar),
                        "Failed staging must not leave a temporary or orphaned pending file");
                }
            }
            Files.delete(marker);
            Files.delete(blocked);
            UpdateManager.downloadSync(UpdateManager.view().stable, modsDir, oldJar);
            UpdateManager.View progress = UpdateManager.view();
            check(progress.state == UpdateManager.State.READY_TO_APPLY && UpdateManager.badge() == UpdateManager.Badge.READY
                    && progress.detail.isEmpty(), "Expected READY_TO_APPLY and its badge after download");
            check(progress.downloaded == progress.total && progress.downloaded > 0,
                "Redirected download progress must match payload");
            UpdateManager.checkSync("http://127.0.0.1:" + port + "/missing.json", "2.9-0.2.0-beta3", null, true);
            check(UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY,
                "Rechecking must preserve a staged update");
            try {
                UpdateManager.downloadSync(UpdateManager.view().stable, modsDir, oldJar);
                throw new AssertionError("A second download must not replace staged work");
            } catch (IllegalStateException expected) {
                check(UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY, "Lost staged update");
            }
            check(Files.isRegularFile(modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0.jar.pending")), "Pending jar missing");
            check(Files.isRegularFile(modsDir.resolve(UpdateManager.SIDECAR_NAME)), "Sidecar missing");
            check(java.util.Arrays.equals(independent, Files.readAllBytes(competingTemp)),
                "Independently created old download path must survive the update");
            try (java.util.stream.Stream<Path> entries = Files.list(modsDir)) {
                check(entries.noneMatch(p -> p.getFileName().toString().startsWith("gtnh-update-download-")),
                    "Successful download must clean its own staging directory");
            }
        } finally {
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(tmp);
        }
    }

    private static void testRejectedTamperedDownloads() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-tamper");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            final int port = server.getAddress().getPort();
            final byte[] evilJar = VerifyUpdateFileSafety.buildDummyModJar("evilmod", "2.9-0.2.0");
            final String evilSha = VerifyUpdateFileSafety.sha256(evilJar);

            server.createContext("/evil.jar", sendBytesHandler(200, evilJar));
            server.start();

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-beta3.jar");
            Files.write(oldJar, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-beta3"));

            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-beta3", null);
            Path independentTemp = Files.write(modsDir.resolve(RETIRED_DOWNLOAD_NAME), new byte[]{8, 9});
            String badShaJson = "{\"version\":\"2.9-0.2.0\",\"downloadUrl\":\"http://127.0.0.1:" + port + "/evil.jar\",\"fileName\":\"GTNH-ClientTweaks-2.9-0.2.0.jar\",\"sha256\":\"" + repeatChar('f', 64) + "\"}";
            boolean rejectedSha = false;
            try {
                UpdateManager.downloadSync(UpdateManifest.parse(badShaJson), modsDir, oldJar);
            } catch (IOException expected) {
                rejectedSha = true;
                UpdateManager.View failed = UpdateManager.view();
                check(failed.state == UpdateManager.State.ERROR && failed.downloadError
                    && L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed", expected.getMessage())
                        .equals(failed.detail), "Synchronous download error detail");
            }
            check(rejectedSha, "Wrong SHA-256 must fail");
            check(java.util.Arrays.equals(new byte[]{8, 9}, Files.readAllBytes(independentTemp)),
                "Failed download must not remove the old shared-name file");
            try (java.util.stream.Stream<Path> entries = Files.list(modsDir)) {
                check(entries.noneMatch(p -> p.getFileName().toString().startsWith("gtnh-update-download-")),
                    "SHA failure must clean its own staging directory");
            }
            gtnhclienttweaks.ui.VerifyPreview.checkFailedDownload("2.9-0.2.0");
            server.createContext("/stable-recheck", sendBytesHandler(200,
                badShaJson.replace("2.9-0.2.0", "2.9-0.2.1").getBytes(StandardCharsets.UTF_8)));
            gtnhclienttweaks.ui.UpdateScreen stableRetry = gtnhclienttweaks.ui.VerifyPreview.recheckFailure("http://127.0.0.1:" + port + "/stable-recheck");
            waitForState(UpdateManager.State.UPDATE_AVAILABLE, 5000L);
            UpdateManager.View rechecked = UpdateManager.view();
            check(rechecked.active == null && "2.9-0.2.1".equals(rechecked.stable.version),
                "Recheck after stable failure must verify a fresh stable version");
            gtnhclienttweaks.ui.VerifyPreview.checkRecheckedTarget(stableRetry, "2.9-0.2.1", false);

            String wrongModJson = "{\"version\":\"2.9-0.2.0\",\"downloadUrl\":\"http://127.0.0.1:" + port + "/evil.jar\",\"fileName\":\"GTNH-ClientTweaks-2.9-0.2.0.jar\",\"sha256\":\"" + evilSha + "\"}";
            boolean rejectedModid = false;
            try {
                UpdateManager.downloadSync(UpdateManifest.parse(wrongModJson), modsDir, oldJar);
            } catch (IOException expected) {
                rejectedModid = true;
            }
            check(rejectedModid, "Foreign modid JAR must fail verification");
            check(!Files.exists(modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0.jar.pending")), "Pending jar must not be created for invalid modid");
            check(java.util.Arrays.equals(new byte[]{8, 9}, Files.readAllBytes(independentTemp)),
                "Invalid mod metadata must leave independent file intact");
            try (java.util.stream.Stream<Path> entries = Files.list(modsDir)) {
                check(entries.noneMatch(p -> p.getFileName().toString().startsWith("gtnh-update-download-")),
                    "Metadata failure must clean its own staging directory");
            }
        } finally {
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(tmp);
        }
    }

    private static void testCrashRecoveryAndCleanup() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-recover");
        try {
            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-beta3.jar");
            Files.write(oldJar, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-beta3"));
            byte[] validNew = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0");
            String newSha = VerifyUpdateFileSafety.sha256(validNew);

            Path staleTmp = modsDir.resolve(RETIRED_DOWNLOAD_NAME);
            Path staleOld = modsDir.resolve("GTNH-ClientTweaks-0.1.0.jar.old");
            Path pending = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0.jar.pending");
            Path sidecar = modsDir.resolve(UpdateManager.SIDECAR_NAME);
            Files.write(staleTmp, new byte[]{1, 2, 3});
            Files.write(staleOld, new byte[]{4, 5, 6});
            Files.write(pending, validNew);
            Files.write(sidecar, ("requiredMods={}\nversion=2.9-0.2.0\nfileName=GTNH-ClientTweaks-2.9-0.2.0.jar\nsha256=" + newSha + "\n").getBytes(StandardCharsets.UTF_8));

            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-beta3", null);
            check(java.util.Arrays.equals(new byte[]{1, 2, 3}, Files.readAllBytes(staleTmp)),
                "Startup must retain unknown old download-path contents");
            check(Files.exists(staleOld), "Legacy backup must survive startup");
            check(UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY, "Valid pending update must resume to READY_TO_APPLY");

            UpdateManager.initializeOnStartup(modsDir, null, "2.9-0.2.0-beta3", null);
            check(!UpdateManager.launchApplierOnce(), "Unknown load path must not launch the helper");
            check(Files.isRegularFile(oldJar) && Files.isRegularFile(pending) && Files.isRegularFile(sidecar),
                "Launch refusal must leave the prior JAR and staged state in place");

            Path retiredAttempt = sidecar.resolveSibling(sidecar.getFileName() + ".attempt");
            byte[] unpublished = (oldJar.getFileName() + "\n" + VerifyUpdateFileSafety.sha256(Files.readAllBytes(oldJar))
                + "\n" + pending.getFileName() + "\n" + newSha).getBytes(StandardCharsets.UTF_8);
            Files.write(retiredAttempt, unpublished);
            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-beta3", null);
            check(UpdateManager.view().recoveryError && !UpdateManager.launchApplierOnce()
                    && java.util.Arrays.equals(unpublished, Files.readAllBytes(retiredAttempt)),
                "Unrecognized old four-line attempt still blocks automatic retry and remains untouched");

            // Upgraded bytes occupy the same load path. A leftover sidecar after
            // termination immediately after swap is obsolete even if the name did not change.
            Files.move(pending, oldJar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0", null);
            check(UpdateManager.view().state == UpdateManager.State.IDLE, "Already upgraded version must return to IDLE");
            check(!Files.exists(pending) && !Files.exists(sidecar), "Obsolete pending files must be cleaned");
            check(java.util.Arrays.equals(unpublished, Files.readAllBytes(retiredAttempt)),
                "Unpublished attempt syntax must not authorize automatic record retirement");
        } finally {
            VerifyUpdateFileSafety.deleteTree(tmp);
        }
    }

    private static void testStrictRecovery() throws Exception {
        Path dir = Files.createTempDirectory("strict-update");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String current = "2.9-0.2.0", version = "2.9-0.3.0", preview = "2.9-0.3.1-beta1";
            byte[] oldBytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current);
            byte[] update = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", version);
            String sha = VerifyUpdateFileSafety.sha256(update);
            String name = "GTNH-ClientTweaks-" + version + ".jar";
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String base = "{\"version\":\"" + version + "\",\"fileName\":\"" + name
                + "\",\"downloadUrl\":\"" + url + "/jar\",\"size\":" + update.length
                + ",\"sha256\":\"" + sha + "\"";
            String previewBase = base.replace(version, preview);
            String required = ",\"requiredMods\":{\"dependency\":{\"min\":\"2.0\",\"max\":\"3.0\"}}";
            server.createContext("/valid", sendBytesHandler(200, (base + required + "}").getBytes(StandardCharsets.UTF_8)));
            server.createContext("/jar", sendBytesHandler(200, update));
            String[] malformed = {"null", "[]", "true", "{\"dependency\":[]}", "{\"dependency\":{\"min\":1}}",
                "{\"dependency\":{\"max\":null}}", "{\"dependency\":{},\"Dependency\":{}}",
                "{\"dependency\":{\"min\":\"abc\"}}",
                "{\"dependency\":{\"min\":\"1.2-GTNH\"}}",
                "{\"dependency\":{\"min\":\"1..2\"}}",
                "{\"dependency\":{\"max\":\"1.2.\"}}",
                "{\"dependency\":{\"max\":\"2147483648.0\"}}",
                "{\"dependency\":{\"min\":\"-1.2\"}}",
                "{\"dependency\":{\"min\":\"9.0\",\"min\":\"0.0\"}}"};
            for (int i = 0; i < malformed.length; i++) {
                String suffix = ",\"requiredMods\":" + malformed[i] + "}";
                server.createContext("/invalid" + i, sendBytesHandler(200, (base + suffix).getBytes(StandardCharsets.UTF_8)));
                // Structurally duplicate JSON keys invalidate the entire document; other optional entry errors only hide preview.
                if (i < malformed.length - 1)
                    server.createContext("/optional" + i, sendBytesHandler(200,
                        (base + ",\"prerelease\":" + previewBase + suffix + "}").getBytes(StandardCharsets.UTF_8)));
            }
            String deep = repeatChar('[', 300) + "0" + repeatChar(']', 300);
            server.createContext("/deep", sendBytesHandler(200, (base + ",\"ignored\":" + deep + "}").getBytes(StandardCharsets.UTF_8)));
            server.start();

            Path old = Files.write(dir.resolve("GTNH-ClientTweaks-" + current + ".jar"), oldBytes);
            Path pending = dir.resolve(name + ".pending"), target = dir.resolve(name);
            Path sidecar = dir.resolve(UpdateManager.SIDECAR_NAME);
            Path attempt = sidecar.resolveSibling(sidecar.getFileName() + ".attempt");
            Map<String, String> compatible = java.util.Collections.singletonMap("dependency", "2.5-GTNH");
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            for (int i = 0; i < malformed.length; i++) {
                UpdateManager.checkSync(url + "/invalid" + i, current, compatible, true);
                UpdateManager.View rejected = UpdateManager.view();
                check(rejected.state == UpdateManager.State.ERROR && rejected.stable == null,
                    "Malformed stable declaration must not authorize update " + i);
                if (i < malformed.length - 1) {
                    UpdateManager.checkSync(url + "/optional" + i, current, compatible, true);
                    UpdateManager.View available = UpdateManager.view();
                    check(available.state == UpdateManager.State.UPDATE_AVAILABLE && available.stable != null
                        && available.preview == null, "Bad optional compatibility hides only preview " + i);
                }
            }
            UpdateManager.checkSync(url + "/deep", current, compatible, true);
            check(UpdateManager.view().state == UpdateManager.State.ERROR, "Deep manifest rejected without stack overflow");
            UpdateManager.checkSync(url + "/valid", current, compatible, true);
            UpdateManager.View available = UpdateManager.view();
            UpdateManager.downloadSync(available.stable, dir, old);
            check(available.state == UpdateManager.State.UPDATE_AVAILABLE && available.active == null
                && UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY, "Display snapshots retain one coherent result");
            byte[] verifiedRecord = Files.readAllBytes(sidecar);

            UpdateManager.initializeOnStartup(dir, old, current, java.util.Collections.emptyMap());
            UpdateManager.View recovery = UpdateManager.view();
            check(recovery.recoveryError && recovery.state == UpdateManager.State.ERROR
                && !UpdateManager.launchApplierOnce(), "Missing dependency blocks recovered update");
            check(java.util.Arrays.equals(update, Files.readAllBytes(pending))
                && java.util.Arrays.equals(oldBytes, Files.readAllBytes(old)), "Recovery refusal retains both JARs");
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY, "Valid declaration resumes");

            java.util.Properties record = new java.util.Properties();
            try (java.io.Reader reader = Files.newBufferedReader(sidecar, StandardCharsets.UTF_8)) { record.load(reader); }
            record.remove("requiredMods");
            try (java.io.Writer writer = Files.newBufferedWriter(sidecar, StandardCharsets.UTF_8)) { record.store(writer, "legacy"); }
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.view().recoveryError && !UpdateManager.launchApplierOnce() && Files.exists(pending)
                && Files.exists(sidecar), "Legacy sidecar cannot automatically authorize pending file");
            record.setProperty("version", "2.9-999999999999999999999999.0.0");
            try (java.io.Writer writer = Files.newBufferedWriter(sidecar, StandardCharsets.UTF_8)) { record.store(writer, "invalid"); }
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.view().recoveryError && Files.exists(pending), "Oversized recovery version cannot crash startup");
            Files.write(sidecar, verifiedRecord);

            Path malicious = dir.resolve("probe.pending");
            for (String info : new String[]{"[{\"modid\":\"other\",\"modid\":\"gtnhclienttweaks\",\"version\":\"" + version + "\"}]",
                    "[{\"modid\":\"gtnhclienttweaks\",\"version\":\"" + version + "\",\"other\":" + deep + "}]"} ) {
                try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(malicious), StandardCharsets.UTF_8)) {
                    zip.putNextEntry(new ZipEntry("mcmod.info"));
                    zip.write(info.getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
                check(!gtnhclienttweaks.update.UpdateFiles.verifyJar(malicious, version, null), "Ambiguous or deep JAR metadata rejected");
            }

            // Java 8 deliberately has no trusted parent ProcessHandle. A
            // valid staged update is still readable, but automatic replacement
            // and shutdown must remain unavailable and preserve all originals.
            try { Class.forName("java.lang.ProcessHandle"); }
            catch (ClassNotFoundException unsupported) {
                UpdateManager.initializeOnStartup(dir, old, current, compatible);
                check(UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY,
                    "Java 8 can recover the validated pending package");
                check(!UpdateManager.launchApplierOnce() && !UpdateManager.applyAndShutdownMinecraft(false),
                    "Java 8 must not launch an unverifiable automatic replacement");
                check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(old))
                    && java.util.Arrays.equals(update, Files.readAllBytes(pending))
                    && java.util.Arrays.equals(verifiedRecord, Files.readAllBytes(sidecar)),
                    "Java 8 fallback keeps installed and pending packages for manual recovery");
                System.out.println("Java 8 manual-only update fallback preserves original and staged bytes");
                return;
            }
            byte[] blocker = {1, 3, 5};
            Files.write(target, blocker);
            Path helper = UpdateManager.extractApplierToTemp();
            UpdateApplier.main(new String[]{"2147483647", old.toString(), pending.toString(), target.toString(), sha,
                sidecar.toString(), helper.toString(), VerifyUpdateFileSafety.sha256(oldBytes), old.getFileName().toString()});
            check(Files.isRegularFile(attempt) && java.util.Arrays.equals(blocker, Files.readAllBytes(target))
                && java.util.Arrays.equals(oldBytes, Files.readAllBytes(old)) && java.util.Arrays.equals(update, Files.readAllBytes(pending)),
                "Failed helper retains originals and records exact attempt");
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            recovery = UpdateManager.view();
            check(recovery.recoveryError && recovery.state == UpdateManager.State.ERROR
                && !UpdateManager.launchApplierOnce(), "Same failed attempt cannot be auto-launched again");
            Files.delete(target);

            // Name synchronization changes the path, not the installed content identity.
            Path renamed = dir.resolve("GTNH-ClientTweaks-" + current + "-beta1.jar");
            java.lang.reflect.Method sync = UpdateApplier.class.getDeclaredMethod("syncName", Path.class, Path.class, String.class);
            sync.setAccessible(true);
            sync.invoke(null, old, renamed, VerifyUpdateFileSafety.sha256(oldBytes));
            VerifyUpdateFileSafety.assertInstalledName(old, renamed, oldBytes);
            // This test concerns the failed attempt after a name change, including a player's
            // deliberate manual rename on providers where automatic safe renaming is unavailable.
            if (Files.exists(old)) Files.move(old, renamed);
            UpdateManager.initializeOnStartup(dir, renamed, current, compatible);
            check(UpdateManager.view().recoveryError && !UpdateManager.launchApplierOnce(), "Same bytes under another standard name retain failed attempt");
            sync.invoke(null, renamed, old, VerifyUpdateFileSafety.sha256(oldBytes));
            VerifyUpdateFileSafety.assertInstalledName(renamed, old, oldBytes);
            if (Files.exists(renamed)) Files.move(renamed, old);

            // Timeout before file replacement must leave a durable record even if only the helper started.
            Files.delete(attempt);
            java.lang.reflect.Method run = UpdateApplier.class.getDeclaredMethod("run", String[].class, Long.TYPE);
            run.setAccessible(true);
            String self = java.lang.management.ManagementFactory.getRuntimeMXBean().getName().split("@", 2)[0];
            helper = UpdateManager.extractApplierToTemp();
            run.invoke(null, new Object[]{new String[]{self, old.toString(), pending.toString(), target.toString(), sha,
                sidecar.toString(), helper.toString(), VerifyUpdateFileSafety.sha256(oldBytes), old.getFileName().toString()}, 0L});
            check(Files.isRegularFile(attempt) && !Files.exists(target) && !Files.exists(helper)
                && java.util.Arrays.equals(oldBytes, Files.readAllBytes(old))
                && java.util.Arrays.equals(update, Files.readAllBytes(pending)), "Parent wait timeout records attempt without replacing files");
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.view().recoveryError && !UpdateManager.launchApplierOnce(), "Timeout cannot automatically retry");
            Files.write(attempt, new byte[4097]);
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.view().recoveryError && !UpdateManager.launchApplierOnce(), "Oversized attempt cannot authorize recovery");
            Files.write(attempt, "unknown".getBytes(StandardCharsets.UTF_8));
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.view().recoveryError && !UpdateManager.launchApplierOnce(), "Malformed attempt cannot authorize recovery");

            UpdateManager.checkSync(url + "/valid", current, compatible, true);
            UpdateManager.downloadSync(UpdateManager.view().stable, dir, old);
            check(!Files.exists(attempt) && UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY,
                "Explicit verified redownload starts a fresh attempt");
        } finally {
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(dir);
        }
    }

    private static void testPendingOwnership() throws Exception {
        Path dir = Files.createTempDirectory("update-ownership");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String current = "2.9-0.2.0", a = "2.9-0.3.0", b = "2.9-0.4.0";
            byte[] original = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current);
            byte[] first = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", a), second = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", b);
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String prefix = "GTNH-ClientTweaks-";
            Path running = Files.write(dir.resolve(prefix + current + ".jar"), original);
            Path pa = dir.resolve(prefix + a + ".jar.pending"), pb = dir.resolve(prefix + b + ".jar.pending");
            Path sidecar = dir.resolve(UpdateManager.SIDECAR_NAME);
            Path marker = sidecar.resolveSibling(sidecar.getFileName() + ".attempt");
            UpdateManifest ma = new UpdateManifest(a, url, url + "/a", prefix + a + ".jar", VerifyUpdateFileSafety.sha256(first), first.length, "", "", null);
            UpdateManifest mb = new UpdateManifest(b, url, url + "/b", prefix + b + ".jar", VerifyUpdateFileSafety.sha256(second), second.length, "", "", null);
            server.createContext("/a", sendBytesHandler(200, first));
            server.createContext("/b", sendBytesHandler(200, second));
            server.start();
            Files.write(running, new byte[]{7});
            UpdateManager.initializeOnStartup(dir, running, current, null);
            check(!UpdateManager.view().canReplace, "Unverified loaded file cannot authorize replacement");
            try {
                UpdateManager.downloadSync(ma, dir, running);
                throw new AssertionError("Invalid loaded file must refuse download");
            } catch (IOException expected) {}
            check(!Files.exists(pa) && !Files.exists(sidecar), "Invalid running file created no pending payload");
            Files.write(running, original);
            UpdateManager.initializeOnStartup(dir, running, current, null);
            check(UpdateManager.view().canReplace, "Verified ordinary JAR can auto replace");
            UpdateManager.downloadSync(ma, dir, running);
            byte[] recordA = Files.readAllBytes(sidecar);
            Files.write(marker, "unknown".getBytes(StandardCharsets.UTF_8));
            Files.delete(pa);
            UpdateManager.initializeOnStartup(dir, running, current, null);
            check(UpdateManager.view().state == UpdateManager.State.IDLE && !Files.exists(sidecar),
                "Known missing payload clears only its recovery record, regardless of stale attempt");
            UpdateManager.downloadSync(ma, dir, running);
            recordA = Files.readAllBytes(sidecar);
            Files.write(pa, new byte[]{5,6});
            UpdateManager.initializeOnStartup(dir, running, current, null);
            check(UpdateManager.view().recoveryError && Files.exists(sidecar) && Files.size(pa) == 2,
                "Unknown payload with bad digest must not be removed");
            Files.write(pa, first);
            Files.write(marker, "unknown".getBytes(StandardCharsets.UTF_8));
            UpdateManager.initializeOnStartup(dir, running, current, null);
            byte[] competitor = {9,8,7};
            Files.write(pb, competitor);
            try {
                UpdateManager.downloadSync(mb, dir, running);
                throw new AssertionError("Competing B payload must not be overwritten");
            } catch (IOException expected) {}
            check(java.util.Arrays.equals(competitor, Files.readAllBytes(pb))
                && java.util.Arrays.equals(first, Files.readAllBytes(pa))
                && java.util.Arrays.equals(recordA, Files.readAllBytes(sidecar)), "Failed B preserves A and competing file");
            Files.delete(pb);

            // A different actual state record can appear during the HTTP download,
            // even if its bytes match the recorded A update exactly.
            Path originalRecord = dir.resolve("original-record"), foreignRecord = dir.resolve("foreign-record");
            final byte[] knownA = recordA;
            server.createContext("/record-race", exchange -> {
                Files.move(sidecar, originalRecord);
                Files.write(sidecar, knownA);
                Files.createLink(foreignRecord, sidecar);
                sendBytesHandler(200, second).handle(exchange);
            });
            UpdateManifest racedB = new UpdateManifest(b, url, url + "/record-race", prefix + b + ".jar",
                VerifyUpdateFileSafety.sha256(second), second.length, "", "", null);
            try {
                UpdateManager.downloadSync(racedB, dir, running);
                throw new AssertionError("A newly appeared record must not be overwritten");
            } catch (IOException expected) {}
            check(!Files.exists(pb) && Files.isSameFile(sidecar, foreignRecord)
                    && java.util.Arrays.equals(knownA, Files.readAllBytes(sidecar))
                    && java.util.Arrays.equals(first, Files.readAllBytes(pa)),
                "Download state competition preserves the foreign record and prior payload");
            Files.delete(sidecar); // Explicit synthetic fixture resolution.
            Files.move(originalRecord, sidecar);
            UpdateManager.downloadSync(mb, dir, running);
            check(!Files.exists(pa) && java.util.Arrays.equals(second, Files.readAllBytes(pb))
                && UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY, "Verified B retires only owned A");
        } finally {
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(dir);
        }
    }

    private static void testApplyNowAndRollback() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-apply");
        try {
            Path dir1 = tmp.resolve("ok");
            Files.createDirectories(dir1);
            Path old1 = dir1.resolve("old.jar");
            Path pend1 = dir1.resolve("new.jar.pending");
            Path new1 = dir1.resolve("new.jar");
            Path sc1 = dir1.resolve("sidecar.properties");
            byte[] oldBytes = "old-jar-data".getBytes(StandardCharsets.UTF_8);
            byte[] newBytes = "new-jar-data".getBytes(StandardCharsets.UTF_8);
            Files.write(old1, oldBytes);
            Files.write(pend1, newBytes);
            Files.write(sc1, new byte[]{1});

            check(UpdateApplier.applyNow(old1, pend1, new1, VerifyUpdateFileSafety.sha256(newBytes), sc1, 1000L), "applyNow should succeed");
            check(!Files.exists(new1) && !Files.exists(pend1) && Files.isRegularFile(sc1)
                    && java.util.Arrays.equals(new byte[]{1}, Files.readAllBytes(sc1)),
                "Only the existing load path should remain; unrecognized state is not ours to remove");
            check(java.util.Arrays.equals(newBytes, Files.readAllBytes(old1)), "New jar contents mismatch");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(VerifyUpdateFileSafety.rollbackPath(old1, oldBytes))),
                "Old jar backup must survive success");

            Path dir2 = tmp.resolve("badsha");
            Files.createDirectories(dir2);
            Path old2 = dir2.resolve("old.jar");
            Path pend2 = dir2.resolve("new.jar.pending");
            Files.write(old2, oldBytes);
            Files.write(pend2, newBytes);
            check(!UpdateApplier.applyNow(old2, pend2, dir2.resolve("new.jar"), repeatChar('0', 64), null, 1000L),
                "applyNow must abort on SHA mismatch");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(old2)), "oldJar must remain intact on SHA mismatch");

            Path dir3 = tmp.resolve("rollback");
            Files.createDirectories(dir3);
            Path old3 = dir3.resolve("old.jar");
            Path pend3 = dir3.resolve("new.jar.pending");
            Path new3 = dir3.resolve("new.jar");
            Files.write(old3, oldBytes);
            Files.write(pend3, newBytes);
            java.lang.reflect.Method method = UpdateApplier.class.getDeclaredMethod("applyNow",
                Path.class, Path.class, Path.class, String.class, Path.class, Long.TYPE, Runnable.class);
            method.setAccessible(true);
            Runnable interrupt = () -> { throw new IllegalStateException("aborted between backup and swap"); };
            check(!(Boolean) method.invoke(null, old3, pend3, new3, VerifyUpdateFileSafety.sha256(newBytes), null, 0L, interrupt),
                "Ordinary interrupted update should report failure and preserve recovery state");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(old3)), "Aborted update leaves old JAR loadable");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(VerifyUpdateFileSafety.rollbackPath(old3, oldBytes))), "Abort keeps backup");
            check(Files.isRegularFile(pend3) && !Files.exists(new3), "Abort leaves pending retry, no duplicate JAR");
            Runnable moveFailure = () -> {
                try { Files.move(pend3, pend3.resolveSibling("quarantined.pending")); }
                catch (IOException e) { throw new AssertionError(e); }
            };
            check(!(Boolean) method.invoke(null, old3, pend3, new3, VerifyUpdateFileSafety.sha256(newBytes), null, 0L, moveFailure),
                "Atomic replacement with missing source must fail");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(old3)), "Failed replacement leaves old JAR loadable");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(VerifyUpdateFileSafety.rollbackPath(old3, oldBytes))), "Failure keeps backup");
        } finally {
            VerifyUpdateFileSafety.deleteTree(tmp);
        }
    }

    private static void testSubprocessApplier(String current, String target) throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-subproc");
        try {
            Path tempDir = UpdateManager.extractApplierToTemp();

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-" + current + ".jar");
            Path pendingJar = modsDir.resolve("GTNH-ClientTweaks-" + target + ".jar.pending");
            Path newJar = modsDir.resolve("GTNH-ClientTweaks-" + target + ".jar");
            Path sidecar = modsDir.resolve(UpdateManager.SIDECAR_NAME);
            byte[] newBytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", target);
            byte[] oldBytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current);
            Files.write(oldJar, oldBytes);
            Files.write(pendingJar, newBytes);
            Files.write(sidecar, ("requiredMods={}\nversion=" + target + "\nfileName=" + newJar.getFileName()
                + "\nsha256=" + VerifyUpdateFileSafety.sha256(newBytes) + "\n").getBytes(StandardCharsets.UTF_8));

            String javaBin = Paths.get(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java").toString();
            String oldSha = VerifyUpdateFileSafety.sha256(Files.readAllBytes(oldJar));
            // A standalone helper given no trusted PID must never swap.
            Process refused = new ProcessBuilder(
                javaBin, "-cp", tempDir.toString(), "gtnhclienttweaks.update.UpdateApplier",
                "-1", oldJar.toString(), pendingJar.toString(), newJar.toString(),
                VerifyUpdateFileSafety.sha256(newBytes), sidecar.toString(), tempDir.toString(), oldSha, oldJar.getFileName().toString()
            ).start();
            check(refused.waitFor() == 0 && Files.isRegularFile(pendingJar) && Files.isRegularFile(sidecar),
                "Unknown parent leaves update staged");
            check(!Files.exists(tempDir), "Refused helper still cleans its extraction directory");
            try { Class.forName("java.lang.ProcessHandle"); }
            catch (ClassNotFoundException unsupported) { return; }
            java.lang.reflect.Method wait = UpdateApplier.class.getDeclaredMethod("waitForParentExit", Long.TYPE, Long.TYPE);
            wait.setAccessible(true);
            String jvm = java.lang.management.ManagementFactory.getRuntimeMXBean().getName();
            long self = Long.parseLong(jvm.split("@", 2)[0]);
            check(!(Boolean) wait.invoke(null, self, 1L), "Live parent timeout must fail closed");
            long absentPid = 2147483647L;
            check((Boolean) wait.invoke(null, absentPid, 500L), "Absent parent must allow update");
            tempDir = UpdateManager.extractApplierToTemp();
            Process p = new ProcessBuilder(
                javaBin, "-cp", tempDir.toString(), "gtnhclienttweaks.update.UpdateApplier",
                Long.toString(absentPid), oldJar.toString(), pendingJar.toString(), newJar.toString(),
                VerifyUpdateFileSafety.sha256(newBytes), sidecar.toString(), tempDir.toString(), oldSha, oldJar.getFileName().toString()
            ).start();
            int exit = p.waitFor();
            check(exit == 0, "UpdateApplier subprocess exited with " + exit);
            VerifyUpdateFileSafety.assertInstalledName(oldJar, newJar, newBytes);
            check(!Files.exists(pendingJar), "Pending jar should be gone");
            check(!Files.exists(sidecar), "Sidecar should be gone");
            check(!Files.exists(tempDir), "Extracted tempDir must clean itself up");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(VerifyUpdateFileSafety.rollbackPath(oldJar, oldBytes))),
                "Actual standalone helper must preserve the old JAR rollback");
            System.out.println("Standalone update and rollback passed: " + current + " -> " + target);
        } finally {
            VerifyUpdateFileSafety.deleteTree(tmp);
        }
    }

    private static void testExitRepair() throws Exception {
        try { Class.forName("java.lang.ProcessHandle"); }
        catch (ClassNotFoundException unsupported) { return; }
        Path mods = Files.createTempDirectory("updater exit ");
        try {
            String current = "2.9-0.4.0-beta3";
            Path old = mods.resolve("GTNH-ClientTweaks-2.9-0.3.3.jar");
            Path target = mods.resolve("GTNH-ClientTweaks-" + current + ".jar");
            byte[] installed = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", current);
            Files.write(old, installed);
            java.lang.reflect.Method plan = UpdateApplier.class.getDeclaredMethod("applyAndPlanRestart", String[].class);
            plan.setAccessible(true);
            String[] args = {"1", old.toString(), "", target.toString(), "", "", mods.toString(),
                VerifyUpdateFileSafety.sha256(installed), target.getFileName().toString()};
            Files.write(target, new byte[]{5});
            plan.invoke(null, (Object) args);
            check(Files.exists(old) && Files.size(target) == 1, "Existing target must win");
            Path pendingConflict = Files.write(mods.resolve(target.getFileName() + ".pending"), installed);
            check(!UpdateApplier.applyNow(old, pendingConflict, target, VerifyUpdateFileSafety.sha256(installed), null, 0L)
                && Files.size(target) == 1 && Files.exists(pendingConflict) && Files.exists(old),
                "Conflict must leave both existing files and staged download untouched");
            Files.delete(pendingConflict);
            Files.delete(target);
            Files.write(old, new byte[]{6});
            plan.invoke(null, (Object) args);
            check(!Files.exists(target) && Files.size(old) == 1, "Do not rename a replacement JAR");
            Files.write(old, installed);
            for (String name : new String[]{"My Mod.jar", "GTNH-ClientTweaks-2.10-0.3.3.jar"}) {
                Path custom = Files.move(old, mods.resolve(name));
                args[1] = custom.toString();
                plan.invoke(null, (Object) args);
                check(Files.exists(custom) && !Files.exists(target), "Keep custom and other-track names");
                Files.move(custom, old);
            }
            simulateExit(old, current, VerifyUpdateFileSafety.expectedInstalledName(old, target));
            VerifyUpdateFileSafety.assertInstalledName(old, target, installed);
            check(!Files.exists(VerifyUpdateFileSafety.rollbackPath(old, installed)), "Name repair creates no redundant backup");

            if (Files.exists(target)) Files.move(target, old);
            String next = "2.9-0.4.0";
            Path latest = mods.resolve("GTNH-ClientTweaks-" + next + ".jar");
            byte[] update = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", next);
            Path pending = Files.write(mods.resolve(latest.getFileName() + ".pending"), update);
            Path record = Files.write(mods.resolve(UpdateManager.SIDECAR_NAME), ("requiredMods={}\nversion=" + next + "\nfileName="
                + latest.getFileName() + "\nsha256=" + VerifyUpdateFileSafety.sha256(update) + "\n").getBytes(StandardCharsets.UTF_8));
            simulateExit(old, current, VerifyUpdateFileSafety.expectedInstalledName(old, latest));
            check(Files.exists(VerifyUpdateFileSafety.rollbackPath(target, installed)), "Rollback uses actual version even for a stale name");
            VerifyUpdateFileSafety.assertInstalledName(old, latest, update);
            check(!Files.exists(target) && !Files.exists(pending) && !Files.exists(record), "Installation takes priority over name repair");
        } finally { VerifyUpdateFileSafety.deleteTree(mods); }
    }

    private static void simulateExit(Path active, String version, Path expected) throws Exception {
        String javaBin = Paths.get(System.getProperty("java.home"), "bin",
            java.io.File.separatorChar == '\\' ? "java.exe" : "java").toString();
        Process parent = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
            "VerifyUpdater", "exit", active.toString(), version).inheritIO().start();
        check(parent.waitFor(15, TimeUnit.SECONDS) && parent.exitValue() == 0, "Simulated game shutdown");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        Path directory = active.getParent();
        while ((!Files.exists(expected) || Files.exists(active.resolveSibling(UpdateManager.SIDECAR_NAME))
                || hasStateWorkspace(directory)) && System.nanoTime() < deadline) Thread.sleep(50);
        check(Files.exists(expected), "Missing JAR after shutdown: " + expected.getFileName());
        check(!Files.exists(active.resolveSibling(UpdateManager.SIDECAR_NAME)) && !hasStateWorkspace(directory),
            "Successful helper must finish cleaning its own state before fixture teardown");
    }

    private static boolean hasStateWorkspace(Path directory) throws Exception {
        try (java.nio.file.DirectoryStream<Path> paths = Files.newDirectoryStream(directory, "gtnh-update-state-*")) {
            return paths.iterator().hasNext();
        }
    }

    private static void testRollbackRetention() throws Exception {
        Path mods = Files.createTempDirectory("updater-history");
        try {
            Path active = mods.resolve("GTNH-ClientTweaks-2.9-0.3.1.jar");
            byte[] bytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.3.1");
            Files.write(active, bytes);
            Path[] backups = new Path[5];
            for (int i = 0; i < backups.length; i++) {
                String version = "2.9-0.3." + (i + 2);
                Path target = mods.resolve("GTNH-ClientTweaks-" + version + ".jar");
                byte[] next = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", version);
                Path pending = Files.write(mods.resolve(target.getFileName() + ".pending"), next);
                check(UpdateApplier.applyNow(active, pending, target, VerifyUpdateFileSafety.sha256(next), null, 0L), "Consecutive update");
                VerifyUpdateFileSafety.assertInstalledName(active, target, next);
                backups[i] = VerifyUpdateFileSafety.rollbackPath(active, bytes);
                Files.setLastModifiedTime(backups[i], java.nio.file.attribute.FileTime.fromMillis(100000L + i * 2000L));
                active = VerifyUpdateFileSafety.expectedInstalledName(active, target);
                bytes = next;
            }
            // Older updaters retained the original filename across multiple versions.
            Path olderName = mods.resolve(backups[4].getFileName().toString().replace("0.3.5.jar", "0.3.1.jar"));
            if (!backups[4].equals(olderName)) backups[4] = Files.move(backups[4], olderName);
            byte[] foreign = VerifyUpdateFileSafety.buildDummyModJar("other", "2.9-0.3.0");
            byte[] otherTrack = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.10-0.3.0");
            Path[] protectedFiles = {
                Files.write(VerifyUpdateFileSafety.rollbackPath(active, foreign), foreign),
                Files.write(VerifyUpdateFileSafety.rollbackPath(active, otherTrack), otherTrack),
                Files.write(VerifyUpdateFileSafety.rollbackPath(active, bytes), new byte[]{7}),
                Files.write(VerifyUpdateFileSafety.rollbackPath(mods.resolve("manual.jar"), bytes), bytes),
                Files.write(mods.resolve("manual.rollback"), bytes)
            };
            UpdateManager.initializeOnStartup(mods, active, "2.9-0.3.6", null);
            check(Files.exists(backups[0]), "No pruning before startup succeeds");
            java.lang.reflect.Method prune = gtnhclienttweaks.update.UpdateFiles.class
                .getDeclaredMethod("pruneRollbacks", Path.class, String.class);
            prune.setAccessible(true);
            prune.invoke(null, mods, "2.9-0.3.6");
            for (int i = 0; i < backups.length; i++)
                check(Files.exists(backups[i]) == (i >= 2), "Keep only the newest verified backups: " + i);
            for (Path file : protectedFiles) check(Files.exists(file), "Preserve unrelated and unverifiable files");
            check(java.util.Arrays.equals(bytes, Files.readAllBytes(active)), "Never prune the active JAR");
        } finally { VerifyUpdateFileSafety.deleteTree(mods); }
    }

    private static void testPrismRestart() throws Exception {
        Path root = Files.createTempDirectory("prism test ");
        try {
            testPrismRestartAt(root.resolve("ordinary"));
            if (java.io.File.separatorChar == '\\' && "NTFS".equalsIgnoreCase(Files.getFileStore(root).type())) {
                Path deep = root.resolve("deep");
                while (deep.toString().length()<202) deep=deep.resolve("xxxxxxxx");
                testPrismRestartAt(deep);
                System.out.println("Deep-path Prism install and restart plan passed");
            }
        } finally {
            VerifyUpdateFileSafety.deleteTree(root);
        }
    }

    private static void testPrismRestartAt(Path root) throws Exception {
        Path instance = root.resolve("instances/GTNH test");
        Path mods = Files.createDirectories(instance.resolve(".minecraft/mods"));
        Files.createFile(instance.resolve("instance.cfg"));
        Path config = Files.createFile(root.resolve("prismlauncher.cfg"));
        Path binary = Files.createFile(root.resolve("prismlauncher.exe"));
        binary.toFile().setExecutable(true);
        Path active = Files.write(mods.resolve("old.jar"), new byte[]{1});
        Path pending = Files.write(mods.resolve("new.jar.pending"), new byte[]{2});
        String[] args = {"1", active.toString(), pending.toString(), mods.resolve("new.jar").toString(),
            "bad", "", root.toString(), VerifyUpdateFileSafety.sha256(Files.readAllBytes(active)), "GTNH-ClientTweaks-2.9-0.3.3.jar",
            binary.toString()};
        java.lang.reflect.Method plan = UpdateApplier.class.getDeclaredMethod("applyAndPlanRestart", String[].class);
        plan.setAccessible(true);
        check(plan.invoke(null, (Object) args) == null && Files.exists(pending), "Never restart a failed update");
        args[4] = VerifyUpdateFileSafety.sha256(Files.readAllBytes(pending));
        ProcessBuilder restart = (ProcessBuilder) plan.invoke(null, (Object) args);
        check(restart != null && restart.command().equals(java.util.Arrays.asList(binary.toString(),
            "--dir", root.toString(), "--launch", "GTNH test")), "Restart only the current Prism instance");
        Files.write(pending, new byte[]{2});
        check(plan.invoke(null, (Object) args) == null && Files.exists(pending),
            "Do not replace a JAR changed while waiting for the game to exit");
        args[7] = VerifyUpdateFileSafety.sha256(Files.readAllBytes(active));
        check(plan.invoke(null, (Object) java.util.Arrays.copyOf(args, 9)) == null && !Files.exists(pending),
            "Normal exit installs without restart");
        java.lang.reflect.Method command = UpdateApplier.class.getDeclaredMethod("prismCommand", Path.class, String.class);
        command.setAccessible(true);
        check(command.invoke(null, mods, active.toString()) == null, "Reject unknown launcher");
        Files.write(config, "InstanceDir=another".getBytes(StandardCharsets.UTF_8));
        check(command.invoke(null, mods, binary.toString()) == null, "Reject unrelated instance directory");
        Files.delete(config);
        check(command.invoke(null, mods, binary.toString()) == null, "Require Prism configuration");
    }

    private static void testConcurrentAsyncGuards() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-concurrent");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final CountDownLatch checkEntered = new CountDownLatch(1);
        final CountDownLatch releaseCheck = new CountDownLatch(1);
        final CountDownLatch dlEntered = new CountDownLatch(1);
        final CountDownLatch releaseDl = new CountDownLatch(1);
        try {
            final int port = server.getAddress().getPort();
            final byte[] newJarBytes = VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0");
            final String newSha = VerifyUpdateFileSafety.sha256(newJarBytes);
            final AtomicInteger checkHits = new AtomicInteger();
            final AtomicInteger dlHits = new AtomicInteger();

            final String manifestJson = "{"
                + "\"version\":\"2.9-0.2.0\","
                + "\"releaseUrl\":\"http://127.0.0.1:" + port + "/release\","
                + "\"downloadUrl\":\"http://127.0.0.1:" + port + "/slow.jar\","
                + "\"fileName\":\"GTNH-ClientTweaks-2.9-0.2.0.jar\","
                + "\"sha256\":\"" + newSha + "\","
                + "\"size\":" + newJarBytes.length
                + "}";

            server.createContext("/slow.json", exchange -> {
                checkHits.incrementAndGet();
                checkEntered.countDown();
                try {
                    releaseCheck.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                byte[] body = manifestJson.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            server.createContext("/slow.jar", exchange -> {
                dlHits.incrementAndGet();
                dlEntered.countDown();
                try {
                    releaseDl.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.sendResponseHeaders(200, newJarBytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(newJarBytes);
                }
            });
            server.start();

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-beta3.jar");
            Files.write(oldJar, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-beta3"));

            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-beta3", null);
            String url = "http://127.0.0.1:" + port + "/slow.json";
            UpdateManager.checkAsync(url, true);
            UpdateManager.checkAsync(url, true);
            check(UpdateManager.view().state == UpdateManager.State.CHECKING, "State must transition to CHECKING immediately");
            check(checkEntered.await(5, TimeUnit.SECONDS), "Checker thread did not hit server");
            releaseCheck.countDown();
            waitForState(UpdateManager.State.UPDATE_AVAILABLE, 5000L);
            check(checkHits.get() == 1, "Concurrent checkAsync calls must trigger only 1 request, got " + checkHits.get());

            gtnhclienttweaks.ui.VerifyPreview.startStableDownload();
            UpdateManager.downloadAsync(UpdateManager.view().stable);
            check(UpdateManager.view().state == UpdateManager.State.DOWNLOADING, "State must transition to DOWNLOADING immediately");
            check(dlEntered.await(5, TimeUnit.SECONDS), "Downloader thread did not hit server");
            gtnhclienttweaks.ui.UpdateScreen screen = new gtnhclienttweaks.ui.UpdateScreen(null);
            screen.field_146294_l = 320;
            screen.field_146295_m = 240;
            screen.func_73866_w_();
            releaseDl.countDown();
            waitForState(UpdateManager.State.READY_TO_APPLY, 5000L);
            gtnhclienttweaks.ui.VerifyPreview.checkQuit(screen, oldJar);
            check(dlHits.get() == 1, "Concurrent downloadAsync calls must trigger only 1 request, got " + dlHits.get());
            check(Files.isRegularFile(modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0.jar.pending")), "Pending jar missing after async download");
        } finally {
            releaseCheck.countDown();
            releaseDl.countDown();
            server.stop(0);
            VerifyUpdateFileSafety.deleteTree(tmp);
        }
    }

    private static void testJarPathFromUrl() throws Exception {
        // A raw # in java.io.tmpdir starts a URL fragment before the jar !/ separator.
        Path tmp = Files.createTempDirectory("gtnh jar+path");
        try {
            Path jar = tmp.resolve("GTNH-ClientTweaks-0.2.0.jar").toAbsolutePath().normalize();
            Files.write(jar, VerifyUpdateFileSafety.buildDummyModJar("gtnhclienttweaks", "0.2.0"));

            URL encodedFileUrl = jar.toUri().toURL();
            check(jar.equals(UpdateManager.jarPathFromUrl(encodedFileUrl)), "Encoded file URL must resolve");

            String slashPath = jar.toUri().getRawPath().replace("%20", " ");
            if (!slashPath.startsWith("/")) slashPath = "/" + slashPath;
            URL unencodedFileUrl = new URL("file", "", slashPath);
            check(jar.equals(UpdateManager.jarPathFromUrl(unencodedFileUrl)), "Unencoded file URL with space and + must resolve");

            URL encodedJarUrl = new URL("jar:" + encodedFileUrl.toExternalForm() + "!/gtnhclienttweaks/Plugin.class");
            check(jar.equals(UpdateManager.jarPathFromUrl(encodedJarUrl)), "Encoded jar:file URL must resolve");

            URL unencodedJarUrl = new URL("jar:" + unencodedFileUrl.toExternalForm() + "!/gtnhclienttweaks/Plugin.class");
            check(jar.equals(UpdateManager.jarPathFromUrl(unencodedJarUrl)), "Unencoded jar:file URL must resolve");

            Path txt = tmp.resolve("notes.txt");
            Files.write(txt, new byte[]{1});
            check(UpdateManager.jarPathFromUrl(txt.toUri().toURL()) == null, "Non-jar file URL must return null");
            check(UpdateManager.jarPathFromUrl(tmp.resolve("missing.jar").toUri().toURL()) == null, "Missing jar URL must return null");
        } finally {
            VerifyUpdateFileSafety.deleteTree(tmp);
        }
    }

    private static void waitForState(UpdateManager.State target, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (UpdateManager.view().state == target) return;
            Thread.sleep(10L);
        }
        UpdateManager.View latest = UpdateManager.view();
        throw new AssertionError("Timed out waiting for state " + target + ", current=" + latest.state + " detail=" + latest.detail);
    }

    private static HttpHandler sendBytesHandler(final int code, final byte[] bytes) {
        return new HttpHandler() {
            public void handle(HttpExchange exchange) throws IOException {
                exchange.sendResponseHeaders(code, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            }
        };
    }

    private static String repeatChar(char c, int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) sb.append(c);
        return sb.toString();
    }


}
