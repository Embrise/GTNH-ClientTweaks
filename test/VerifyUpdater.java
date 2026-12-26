import gtnhclienttweaks.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.update.UpdateApplier;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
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
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && "exit".equals(args[0])) {
            Path jar = Paths.get(args[1]);
            UpdateManager.initializeOnStartup(jar.getParent(), jar, args[2], null);
            return; // Exercise the actual shutdown hook and its standalone helper.
        }
        if (args.length == 1) VerifyVersionCases.run(Paths.get(args[0]));
        testVersionAndCompat();
        testHistory();
        testOptionalPreview();
        testPrePreview();
        testCheck404AndEndToEndDownload();
        testRejectedTamperedDownloads();
        testCrashRecoveryAndCleanup();
        testStrictRecovery();
        testPendingOwnership();
        testApplyNowAndRollback();
        testRollbackPublicationGuard();
        testSubprocessApplier("2.9-0.2.0-dev2", "2.9-0.2.0");
        testSubprocessApplier("2.9-0.4.2-pre2-dev1", "2.9-0.4.2-pre2");
        testExitRepair();
        testNamePublicationBoundary();
        testWindowsRenameRetry();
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
            + "\"2.9-0.3.0-beta2\":\"old\",\"2.10-0.3.0\":\"foreign\",\"2.9-0.3.1-dev2\":\"dev\","
            + "\"2.9-0.3.1-rc2\":\"future\",\"2.9-0.3.1-beta3\":{},\"2.9-0.999999999999.1\":\"bad\"}}";
        UpdateManifest rc = UpdateManifest.parse(json);
        check(String.join(",", rc.notesSince("2.9-0.2.1").values()).equals("target,b2,b1,stable"), "Cross-cycle preview");
        check(String.join(",", rc.notesSince("2.9-0.3.1-dev1").values()).equals("target,b2,b1"), "Dev to RC");
        check(String.join(",", rc.notesSince("2.9-0.3.1-beta1").values()).equals("target,b2"), "Skip installed beta");
        UpdateManifest stable = UpdateManifest.parse(json.replace("0.3.1-rc1", "0.3.1"));
        check(String.join(",", stable.notesSince("2.9-0.2.1").values()).equals("target,stable"), "Stable releases only");
        check(stable.notesSince("2.9-0.3.1-beta2").size() == 1, "Full final notes after preview");
        check(UpdateManifest.parse(json.replace("\"history\"", "\"ignored\"")).notesSince("2.9-0.2.1").size() == 1,
            "Legacy summary");
    }

    private static void testOptionalPreview() throws Exception {
        String[] order = {"0.2.0", "0.2.1-dev10", "0.2.1-beta1", "0.2.1-beta2-dev1", "0.2.1-beta2",
            "0.2.1-beta10", "0.2.1-rc1", "0.2.1-rc2", "0.2.1-rc10", "0.2.1", "0.3.0-beta3"};
        for (int i = 1; i < order.length; i++) {
            check(ModVersion.compareVersion("2.9-" + order[i-1], "2.9-" + order[i]) < 0, order[i]);
        }
        check(!ModVersion.isPrerelease("2.9-0.2.1-beta1-dev1"), "Internal build");
        check(UpdateManager.manifestUrlForVersion("2.9-0.2.1-rc1").endsWith("/2.9/v1.json"), "RC track");
        check("0.2.1-beta1".equals(ModVersion.displayVersion("2.9-0.2.1-beta1")), "Hide pack prefix");
        check("0.2.1-rc2".equals(ModVersion.displayVersion("0.2.1-rc2")), "Keep unprefixed RC");
        String[] versions = {"0.2.1", "0.2.1-beta1", "0.2.1-rc2", "0.2.1-beta2-dev2"};
        String[] stages = {"stable", "beta", "rc", "dev"};
        for (int i = 0; i < versions.length; i++)
            check(ModVersion.stageName("2.9-" + versions[i]).equals(
                gtnhclienttweaks.L10n.tr("gtnhclienttweaks.update.stage." + stages[i])), "Stage " + versions[i]);
        Path dir = Files.createTempDirectory("preview-test");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String target = "2.9-0.3.0-beta3";
            byte[] bytes = buildDummyModJar("gtnhclienttweaks", target);
            String preview = "{\"version\":\"" + target + "\",\"fileName\":\"GTNH-ClientTweaks-" + target
                + ".jar\",\"downloadUrl\":\"" + url + "/file\",\"size\":" + bytes.length
                + ",\"sha256\":\"" + sha256(bytes) + "\",\"gtnhRange\":\"2.9.0-2.9.3\",\"summary\":\"- Fix\"}";
            String stable = preview.replace(target, "2.9-0.2.0");
            String start = stable.substring(0, stable.length()-1) + ",\"prerelease\":";
            String[] entries = {"{}", preview.replace(target, "2.10-0.3.0-rc1"),
                preview.replace(target, "2.9-0.2.0-rc1"), preview.replace(target, "2.9-0.3.0-dev1"),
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
            Files.write(old, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.1-beta2"));
            Files.write(old, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0"));
            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.0", null);
            for (int i = 0; i < 4; i++) {
                UpdateManager.checkSync(url + "/v" + i, "2.9-0.1.0", null, true);
                check(!UpdateManager.canOfferPreview() && UpdateManager.getState() == UpdateManager.State.UPDATE_AVAILABLE,
                    "Invalid preview must not disrupt stable update " + i);
            }
            UpdateManager.checkSync(url + "/v4", "2.9-0.2.0", null, true);
            check(UpdateManager.getPreviewConflict() != null && !UpdateManager.hasBadgeUpdate(), "Independent compatibility");
            UpdateManager.downloadAsync(UpdateManager.getPreview());
            check(UpdateManager.getState() == UpdateManager.State.UP_TO_DATE, "Block incompatible preview");

            Files.write(old, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.1-beta2"));

            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.1-beta2", null);
            UpdateManager.checkSync(url + "/v4", "2.9-0.2.1-beta2", null, true);
            check(UpdateManager.hasTrackedIncompatiblePrerelease() && !UpdateManager.hasTrackedPrereleaseUpdate()
                && !UpdateManager.hasBadgeUpdate(), "Incompatible preview must not set badge");

            Files.write(old, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-rc1"));

            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.0-rc1", null);
            UpdateManager.checkSync(url + "/v5", "2.9-0.2.0-rc1", null, false);
            check(UpdateManager.canOfferPreview() && UpdateManager.getState() == UpdateManager.State.UPDATE_AVAILABLE
                && UpdateManager.hasBadgeUpdate()
                && "2.9-0.2.0".equals(UpdateManager.getEffectiveTargetVersion()), "Stable takes priority over RC");
            gtnhclienttweaks.ui.VerifyPreview.checkStableAndPreviewAvailable();

            Files.write(old, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0"));

            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.0", null);
            UpdateManager.checkSync(url + "/failed-preview", "2.9-0.2.0", null, false);
            AtomicReference<UpdateManager.State> duringFormat = new AtomicReference<>();
            I18n.beforeFormat = key -> {
                if (key.equals("gtnhclienttweaks.update.mgr.downloadFailed")) duringFormat.set(UpdateManager.getState());
            };
            try {
                UpdateManager.downloadAsync(UpdateManager.getPreview());
                waitForState(UpdateManager.State.ERROR, 5000);
                check(duringFormat.get() == UpdateManager.State.DOWNLOADING, "ERROR published before detail was ready");
                check(L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed",
                    L10n.tr("gtnhclienttweaks.update.mgr.downloadHttpError", 404)).equals(UpdateManager.getStatusDetail()),
                    "First ERROR observation must include download failure detail");
            } finally {
                I18n.beforeFormat = null;
            }
            check(UpdateManager.isDownloadError() && (url + "/preview-release").equals(UpdateManager.getEffectiveReleaseUrl())
                && target.equals(UpdateManager.getEffectiveTargetVersion()), "Retain failed preview release and version");
            gtnhclienttweaks.ui.VerifyPreview.checkFailedDownload(target);
            gtnhclienttweaks.ui.UpdateScreen retried = gtnhclienttweaks.ui.VerifyPreview.recheckFailure(url + "/v5");
            waitForState(UpdateManager.State.UP_TO_DATE, 5000);
            check(UpdateManager.getActiveManifest() == null && "2.9-0.3.0-rc1".equals(UpdateManager.getPreview().version),
                "Real recheck must replace failed beta with the newly verified RC");
            gtnhclienttweaks.ui.VerifyPreview.checkRecheckedTarget(retried, "2.9-0.3.0-rc1", true);
            UpdateManager.checkSync(url + "/v0", "2.9-0.2.0", null, false);
            check(UpdateManager.getPreview() == null, "Removed preview must be absent");
            gtnhclienttweaks.ui.VerifyPreview.checkRecheckedTarget(retried, null, false);
            UpdateManager.checkSync(url + "/v6", "2.9-0.2.0", null, false);
            check(UpdateManager.getEffectiveReleaseUrl().equals(UpdateManager.getLatestManifest().releaseUrl),
                "Rechecking must clear the failed target");
            gtnhclienttweaks.ui.VerifyPreview.checkStableMain("2.9-0.2.0", target, true);
            waitForState(UpdateManager.State.READY_TO_APPLY, 5000);
            check(target.equals(UpdateManager.getPendingVersion()), "Stable confirmation preview downloaded");
            Files.deleteIfExists(dir.resolve(UpdateManager.SIDECAR_NAME));
            Files.deleteIfExists(dir.resolve("GTNH-ClientTweaks-" + target + ".jar.pending"));

            for (String current : new String[]{"2.9-0.2.0", "2.9-0.2.1-rc1", "2.9-0.2.1-beta2"}) {
                Files.write(old, buildDummyModJar("gtnhclienttweaks", current));
                UpdateManager.initializeOnStartup(dir, old, current, null);
                UpdateManager.checkSync(url + "/v6", current, null, false);
                UpdateManager.downloadAsync();
                check(UpdateManager.canOfferPreview() && UpdateManager.getState() == UpdateManager.State.UP_TO_DATE,
                    "No automatic preview promotion for " + current);
                boolean stableUser = ModVersion.isStable(current);
                check(UpdateManager.hasBadgeUpdate() == !stableUser, "Badge update for " + current);
                if (stableUser) {
                    gtnhclienttweaks.ui.VerifyPreview.checkStableMain("2.9-0.2.0", target, false);
                } else {
                    gtnhclienttweaks.ui.VerifyPreview.checkTrackedPreview(current, "2.9-0.2.0", target, false);
                }
            }
            gtnhclienttweaks.ui.VerifyPreview.checkTrackedPreview("2.9-0.2.1-beta2", "2.9-0.2.0", target, true);
            waitForState(UpdateManager.State.READY_TO_APPLY, 5000);
            check(target.equals(UpdateManager.getPendingVersion()), "Confirmed preview downloaded");
            check(UpdateManager.getLatestManifest() != null
                && "2.9-0.2.0".equals(UpdateManager.getLatestManifest().version),
                "Latest stable manifest must remain preserved");
            Files.write(old, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.1-beta2"));
            UpdateManager.initializeOnStartup(dir, old, "2.9-0.2.1-beta2", null);
            check(target.equals(UpdateManager.getPendingVersion()), "Recover pending preview");
            Files.write(old, buildDummyModJar("gtnhclienttweaks", target));
            UpdateManager.initializeOnStartup(dir, old, target, null);
            UpdateManager.checkSync(url + "/v6", target, null, true);
            check(!UpdateManager.canOfferPreview() && !UpdateManager.hasBadgeUpdate(), "Hide installed preview");
            gtnhclienttweaks.ui.VerifyPreview.checkTrackedUpToDate(target, "2.9-0.2.0");
        } finally {
            server.stop(0);
            deleteTree(dir);
        }
    }

    private static void testPrePreview() throws Exception {
        Path root = Files.createTempDirectory("pre-test");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String stable = "2.9-0.4.1", target = "2.9-0.4.2-pre2";
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            byte[] bytes = buildDummyModJar("gtnhclienttweaks", target);
            String preview = "{\"version\":\"" + target + "\",\"fileName\":\"GTNH-ClientTweaks-" + target
                + ".jar\",\"downloadUrl\":\"" + url + "/file\",\"size\":" + bytes.length
                + ",\"sha256\":\"" + sha256(bytes) + "\",\"summary\":\"pre2\","
                + "\"history\":{\"2.9-00.04.002-pre1\":\"pre1\",\"2.9-0.4.1\":\"stable\","
                + "\"2.9-0.4.2-beta1\":\"future stage\",\"2.10-0.4.1\":\"other track\"}}";
            String stableJson = preview.replace(target, stable).replace("\"summary\":\"pre2\"", "\"summary\":\"stable\"");
            String full = stableJson.substring(0, stableJson.length()-1) + ",\"prerelease\":" + preview + "}";
            server.createContext("/v1", sendBytesHandler(200, full.getBytes(StandardCharsets.UTF_8)));
            server.createContext("/file", sendBytesHandler(200, bytes));
            server.start();
            for (String current : new String[]{stable, "2.9-0.4.2-pre1", "2.9-0.4.2-pre2-dev1"}) {
                Path dir = Files.createDirectory(root.resolve(current));
                byte[] oldBytes = buildDummyModJar("gtnhclienttweaks", current);
                Path old = Files.write(dir.resolve("GTNH-ClientTweaks-" + current + ".jar"), oldBytes);
                UpdateManager.initializeOnStartup(dir, old, current, null);
                UpdateManager.checkSync(url + "/v1", current, null, false);
                check(stable.equals(UpdateManager.getLatestManifest().version)
                    && target.equals(UpdateManager.getPreview().version), "Pre optional on stable v1 " + current);
                UpdateManager.downloadAsync();
                boolean stableUser = ModVersion.isStable(current);
                check(UpdateManager.getState() == UpdateManager.State.UP_TO_DATE
                    && UpdateManager.canOfferPreview() && UpdateManager.hasBadgeUpdate() == !stableUser,
                    "Pre must not be automatically downloaded or promoted for " + current);
                String expected = stableUser ? "pre2,pre1" : "pre2";
                check(expected.equals(String.join(",", UpdateManager.getPreview().notesSince(current).values())),
                    "Pre history must filter installed, future and foreign entries");
                if (stableUser)
                    gtnhclienttweaks.ui.VerifyPreview.checkStableMain(stable, target, true);
                else
                    gtnhclienttweaks.ui.VerifyPreview.checkTrackedPreview(current, stable, target, true);
                waitForState(UpdateManager.State.READY_TO_APPLY, 5000);
                check(target.equals(UpdateManager.getPendingVersion()) &&
                    java.util.Arrays.equals(bytes, Files.readAllBytes(dir.resolve("GTNH-ClientTweaks-" + target + ".jar.pending"))) &&
                    java.util.Arrays.equals(oldBytes, Files.readAllBytes(old)), "Confirmed Pre download only, original intact");
            }
            System.out.println("Pre update selection/confirmation passed");
        } finally {
            server.stop(0);
            deleteTree(root);
        }
    }

    private static void testVersionAndCompat() throws Exception {
        check("2.9".equals(ModVersion.extractTrack("2.9-0.2.0")), "extractTrack 2.9 release");
        check("2.9".equals(ModVersion.extractTrack("2.9-0.2.0-dev24")), "extractTrack 2.9 dev");
        check("2.9.4".equals(ModVersion.extractTrack("2.9.4-0.3.0")), "extractTrack 2.9.4 escape track");
        check("2.10".equals(ModVersion.extractTrack("2.10-0.2.0")), "extractTrack 2.10");
        check("".equals(ModVersion.extractTrack("0.2.0")), "extractTrack legacy");

        check("https://embrise.github.io/GTNH-ClientTweaks/update/2.9/v1.json".equals(
            UpdateManager.manifestUrlForVersion("2.9-0.2.0-dev25")), "manifestUrl 2.9");
        check("https://embrise.github.io/GTNH-ClientTweaks/update/2.9.4/v1.json".equals(
            UpdateManager.manifestUrlForVersion("2.9.4-0.3.0")), "manifestUrl 2.9.4");
        check("https://embrise.github.io/GTNH-ClientTweaks/update/2.10/v1.json".equals(
            UpdateManager.manifestUrlForVersion("2.10-0.2.0")), "manifestUrl 2.10");
        for (String invalid : new String[]{null, "", "0.1.0", "2.9-invalid"}) {
            check(UpdateManager.manifestUrlForVersion(invalid) == null, "Unexpected endpoint for " + invalid);
        }

        check(ModVersion.compareVersion("0.1.0", "2.9-0.2.0-dev1") < 0, "0.1.0 < 2.9-0.2.0-dev1");
        check(ModVersion.compareVersion("0.2.0-dev23", "2.9-0.2.0") < 0, "0.2.0-dev23 < 2.9-0.2.0");
        check(ModVersion.compareVersion("2.9-0.2.0-dev1", "2.9-0.2.0-dev24") < 0, "dev1 < dev24");
        check(ModVersion.compareVersion("2.9-0.2.0-dev24", "2.9-0.2.0") < 0, "dev24 < release");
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
            final byte[] newJarBytes = buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0");
            final String newSha = sha256(newJarBytes);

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
            server.createContext("/jar/GTNH-ClientTweaks-2.9-0.2.0.jar", sendBytesHandler(200, newJarBytes));
            server.start();

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-dev3.jar");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-dev3"));

            Path record = Files.write(modsDir.resolve(UpdateManager.SIDECAR_NAME), new byte[]{1});
            UpdateManager.initializeOnStartup(modsDir, oldJar, "0.1.0", null);
            UpdateManager.checkAsync(false);
            check(UpdateManager.getState() == UpdateManager.State.ERROR && Files.exists(record),
                "Missing track must leave recovery data intact and skip automatic checks");
            UpdateManager.checkSync("http://127.0.0.1:" + port + "/missing.json", "2.9-invalid", null, true);
            check(UpdateManager.getState() == UpdateManager.State.ERROR && requests.get() == 0,
                "Invalid local version must not contact an explicit endpoint");
            Files.delete(record);
            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-dev3", null);
            UpdateManager.checkSync("http://127.0.0.1:" + port + "/missing.json", "2.9-0.2.0-dev3", null, false);
            check(UpdateManager.getState() == UpdateManager.State.NO_MANIFEST && requests.get() == 1,
                "Valid local version must reach the endpoint and report 404");
            check("".equals(UpdateManager.getStatusDetail()), "Auto 404 check must stay silent");

            UpdateManager.checkSync("http://127.0.0.1:" + port + "/update/2.9/v1.json", "2.9-0.2.0-dev3", null, true);
            check(UpdateManager.getState() == UpdateManager.State.UPDATE_AVAILABLE, "Expected UPDATE_AVAILABLE");

            Path blocked = Files.createDirectory(modsDir.resolve(UpdateManager.SIDECAR_NAME));
            Path marker = Files.write(blocked.resolve("keep"), new byte[]{1});
            try {
                UpdateManager.downloadSync(UpdateManager.getLatestManifest(), modsDir, oldJar);
                throw new AssertionError("An inaccessible recovery record must stop staging");
            } catch (IOException expected) {
                try (java.util.stream.Stream<Path> entries = Files.list(modsDir)) {
                    check(entries.count() == 2 && Files.exists(marker) && Files.exists(oldJar),
                        "Failed staging must not leave a temporary or orphaned pending file");
                }
            }
            Files.delete(marker);
            Files.delete(blocked);
            UpdateManager.downloadSync(UpdateManager.getLatestManifest(), modsDir, oldJar);
            check(UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY, "Expected READY_TO_APPLY after download");
            check(UpdateManager.getDownloadedBytes() == UpdateManager.getTotalBytes()
                && UpdateManager.getDownloadedBytes() > 0, "Redirected download progress must match payload");
            UpdateManager.checkSync("http://127.0.0.1:" + port + "/missing.json", "2.9-0.2.0-dev3", null, true);
            check(UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY,
                "Rechecking must preserve a staged update");
            try {
                UpdateManager.downloadSync(UpdateManager.getLatestManifest(), modsDir, oldJar);
                throw new AssertionError("A second download must not replace staged work");
            } catch (IllegalStateException expected) {
                check(UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY, "Lost staged update");
            }
            check(Files.isRegularFile(modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0.jar.pending")), "Pending jar missing");
            check(Files.isRegularFile(modsDir.resolve(UpdateManager.SIDECAR_NAME)), "Sidecar missing");
            check(!Files.exists(modsDir.resolve(UpdateManager.TMP_NAME)), "Temp download file must be gone");
        } finally {
            server.stop(0);
            deleteTree(tmp);
        }
    }

    private static void testRejectedTamperedDownloads() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-tamper");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            final int port = server.getAddress().getPort();
            final byte[] evilJar = buildDummyModJar("evilmod", "2.9-0.2.0");
            final String evilSha = sha256(evilJar);

            server.createContext("/evil.jar", sendBytesHandler(200, evilJar));
            server.start();

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-dev3.jar");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-dev3"));

            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-dev3", null);
            String badShaJson = "{\"version\":\"2.9-0.2.0\",\"downloadUrl\":\"http://127.0.0.1:" + port + "/evil.jar\",\"fileName\":\"GTNH-ClientTweaks-2.9-0.2.0.jar\",\"sha256\":\"" + repeatChar('f', 64) + "\"}";
            boolean rejectedSha = false;
            try {
                UpdateManager.downloadSync(UpdateManifest.parse(badShaJson), modsDir, oldJar);
            } catch (IOException expected) {
                rejectedSha = true;
                check(UpdateManager.getState() == UpdateManager.State.ERROR && UpdateManager.isDownloadError()
                    && L10n.tr("gtnhclienttweaks.update.mgr.downloadFailed", expected.getMessage())
                        .equals(UpdateManager.getStatusDetail()), "Synchronous download error detail");
            }
            check(rejectedSha, "Wrong SHA-256 must fail");
            check(!Files.exists(modsDir.resolve(UpdateManager.TMP_NAME)), "Tmp file must be deleted on SHA failure");
            gtnhclienttweaks.ui.VerifyPreview.checkFailedDownload("2.9-0.2.0");
            server.createContext("/stable-recheck", sendBytesHandler(200,
                badShaJson.replace("2.9-0.2.0", "2.9-0.2.1").getBytes(StandardCharsets.UTF_8)));
            gtnhclienttweaks.ui.UpdateScreen stableRetry = gtnhclienttweaks.ui.VerifyPreview.recheckFailure("http://127.0.0.1:" + port + "/stable-recheck");
            waitForState(UpdateManager.State.UPDATE_AVAILABLE, 5000L);
            check(UpdateManager.getActiveManifest() == null && "2.9-0.2.1".equals(UpdateManager.getLatestManifest().version),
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
        } finally {
            server.stop(0);
            deleteTree(tmp);
        }
    }

    private static void testCrashRecoveryAndCleanup() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-recover");
        try {
            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-dev3.jar");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-dev3"));
            byte[] validNew = buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0");
            String newSha = sha256(validNew);

            Path staleTmp = modsDir.resolve(UpdateManager.TMP_NAME);
            Path staleOld = modsDir.resolve("GTNH-ClientTweaks-0.1.0.jar.old");
            Path pending = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0.jar.pending");
            Path sidecar = modsDir.resolve(UpdateManager.SIDECAR_NAME);
            Files.write(staleTmp, new byte[]{1, 2, 3});
            Files.write(staleOld, new byte[]{4, 5, 6});
            Files.write(pending, validNew);
            Files.write(sidecar, ("requiredMods={}\nversion=2.9-0.2.0\nfileName=GTNH-ClientTweaks-2.9-0.2.0.jar\nsha256=" + newSha + "\n").getBytes(StandardCharsets.UTF_8));

            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-dev3", null);
            check(!Files.exists(staleTmp), "Stale .tmp must be cleaned on startup");
            check(Files.exists(staleOld), "Legacy backup must survive startup");
            check(UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY, "Valid pending update must resume to READY_TO_APPLY");

            UpdateManager.initializeOnStartup(modsDir, null, "2.9-0.2.0-dev3", null);
            check(!UpdateManager.launchApplierOnce(), "Unknown load path must not launch the helper");
            check(Files.isRegularFile(oldJar) && Files.isRegularFile(pending) && Files.isRegularFile(sidecar),
                "Launch refusal must leave the prior JAR and staged state in place");

            // Upgraded bytes occupy the same load path. A leftover sidecar after
            // termination immediately after swap is obsolete even if the name did not change.
            Files.move(pending, oldJar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0", null);
            check(UpdateManager.getState() == UpdateManager.State.IDLE, "Already upgraded version must return to IDLE");
            check(!Files.exists(pending) && !Files.exists(sidecar), "Obsolete pending files must be cleaned");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testStrictRecovery() throws Exception {
        Path dir = Files.createTempDirectory("strict-update");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String current = "2.9-0.2.0", version = "2.9-0.3.0", preview = "2.9-0.3.1-beta1";
            byte[] oldBytes = buildDummyModJar("gtnhclienttweaks", current);
            byte[] update = buildDummyModJar("gtnhclienttweaks", version);
            String sha = sha256(update);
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
                check(UpdateManager.view().state == UpdateManager.State.ERROR && UpdateManager.view().stable == null,
                    "Malformed stable declaration must not authorize update " + i);
                if (i < malformed.length - 1) {
                    UpdateManager.checkSync(url + "/optional" + i, current, compatible, true);
                    UpdateManager.View available = UpdateManager.view();
                    check(available.state == UpdateManager.State.UPDATE_AVAILABLE && available.stable != null
                        && available.preview == null, "Bad optional compatibility hides only preview " + i);
                }
            }
            UpdateManager.checkSync(url + "/deep", current, compatible, true);
            check(UpdateManager.getState() == UpdateManager.State.ERROR, "Deep manifest rejected without stack overflow");
            UpdateManager.checkSync(url + "/valid", current, compatible, true);
            UpdateManager.View available = UpdateManager.view();
            UpdateManager.downloadSync(available.stable, dir, old);
            check(available.state == UpdateManager.State.UPDATE_AVAILABLE && available.active == null
                && UpdateManager.view().state == UpdateManager.State.READY_TO_APPLY, "Display snapshots retain one coherent result");
            byte[] verifiedRecord = Files.readAllBytes(sidecar);

            UpdateManager.initializeOnStartup(dir, old, current, java.util.Collections.emptyMap());
            check(UpdateManager.view().recoveryError && UpdateManager.getState() == UpdateManager.State.ERROR
                && !UpdateManager.launchApplierOnce(), "Missing dependency blocks recovered update");
            check(java.util.Arrays.equals(update, Files.readAllBytes(pending))
                && java.util.Arrays.equals(oldBytes, Files.readAllBytes(old)), "Recovery refusal retains both JARs");
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY, "Valid declaration resumes");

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

            // A real standalone helper conflict must preserve the existing active and advertised files.
            try { Class.forName("java.lang.ProcessHandle"); }
            catch (ClassNotFoundException unsupported) { return; }
            byte[] blocker = {1, 3, 5};
            Files.write(target, blocker);
            Path helper = UpdateManager.extractApplierToTemp();
            UpdateApplier.main(new String[]{"2147483647", old.toString(), pending.toString(), target.toString(), sha,
                sidecar.toString(), helper.toString(), sha256(oldBytes), old.getFileName().toString()});
            check(Files.isRegularFile(attempt) && java.util.Arrays.equals(blocker, Files.readAllBytes(target))
                && java.util.Arrays.equals(oldBytes, Files.readAllBytes(old)) && java.util.Arrays.equals(update, Files.readAllBytes(pending)),
                "Failed helper retains originals and records exact attempt");
            UpdateManager.initializeOnStartup(dir, old, current, compatible);
            check(UpdateManager.view().recoveryError && UpdateManager.getState() == UpdateManager.State.ERROR
                && !UpdateManager.launchApplierOnce(), "Same failed attempt cannot be auto-launched again");
            Files.delete(target);

            // Name synchronization changes the path, not the installed content identity.
            Path renamed = dir.resolve("GTNH-ClientTweaks-" + current + "-dev1.jar");
            java.lang.reflect.Method sync = UpdateApplier.class.getDeclaredMethod("syncName", Path.class, Path.class, String.class);
            sync.setAccessible(true);
            sync.invoke(null, old, renamed, sha256(oldBytes));
            check(!Files.exists(old) && java.util.Arrays.equals(oldBytes, Files.readAllBytes(renamed)), "Name sync changes only path");
            UpdateManager.initializeOnStartup(dir, renamed, current, compatible);
            check(UpdateManager.view().recoveryError && !UpdateManager.launchApplierOnce(), "Same bytes under another standard name retain failed attempt");
            sync.invoke(null, renamed, old, sha256(oldBytes));

            // Timeout before file replacement must leave a durable record even if only the helper started.
            Files.delete(attempt);
            java.lang.reflect.Method run = UpdateApplier.class.getDeclaredMethod("run", String[].class, Long.TYPE);
            run.setAccessible(true);
            String self = java.lang.management.ManagementFactory.getRuntimeMXBean().getName().split("@", 2)[0];
            helper = UpdateManager.extractApplierToTemp();
            run.invoke(null, new Object[]{new String[]{self, old.toString(), pending.toString(), target.toString(), sha,
                sidecar.toString(), helper.toString(), sha256(oldBytes), old.getFileName().toString()}, 0L});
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
            UpdateManager.downloadSync(UpdateManager.getLatestManifest(), dir, old);
            check(!Files.exists(attempt) && UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY,
                "Explicit verified redownload starts a fresh attempt");
        } finally {
            server.stop(0);
            deleteTree(dir);
        }
    }

    private static void testPendingOwnership() throws Exception {
        Path dir = Files.createTempDirectory("update-ownership");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            String current = "2.9-0.2.0", a = "2.9-0.3.0", b = "2.9-0.4.0";
            byte[] original = buildDummyModJar("gtnhclienttweaks", current);
            byte[] first = buildDummyModJar("gtnhclienttweaks", a), second = buildDummyModJar("gtnhclienttweaks", b);
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            String prefix = "GTNH-ClientTweaks-";
            Path running = Files.write(dir.resolve(prefix + current + ".jar"), original);
            Path pa = dir.resolve(prefix + a + ".jar.pending"), pb = dir.resolve(prefix + b + ".jar.pending");
            Path sidecar = dir.resolve(UpdateManager.SIDECAR_NAME);
            Path marker = sidecar.resolveSibling(sidecar.getFileName() + ".attempt");
            UpdateManifest ma = new UpdateManifest(a, url, url + "/a", prefix + a + ".jar", sha256(first), first.length, "", "", null);
            UpdateManifest mb = new UpdateManifest(b, url, url + "/b", prefix + b + ".jar", sha256(second), second.length, "", "", null);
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
            check(UpdateManager.getState() == UpdateManager.State.IDLE && !Files.exists(sidecar),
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
            UpdateManager.downloadSync(mb, dir, running);
            check(!Files.exists(pa) && java.util.Arrays.equals(second, Files.readAllBytes(pb))
                && UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY, "Verified B retires only owned A");
        } finally {
            server.stop(0);
            deleteTree(dir);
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

            check(UpdateApplier.applyNow(old1, pend1, new1, sha256(newBytes), sc1, 1000L), "applyNow should succeed");
            check(!Files.exists(new1) && !Files.exists(pend1) && !Files.exists(sc1),
                "Only the existing load path should remain on successful update");
            check(java.util.Arrays.equals(newBytes, Files.readAllBytes(old1)), "New jar contents mismatch");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(rollbackPath(old1, oldBytes))),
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
            try {
                method.invoke(null, old3, pend3, new3, sha256(newBytes), null, 0L, interrupt);
                throw new AssertionError("Expected interrupted update");
            } catch (java.lang.reflect.InvocationTargetException e) {
                check(e.getCause() instanceof IllegalStateException, "Unexpected cause: " + e.getCause());
            }
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(old3)), "Aborted update leaves old JAR loadable");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(rollbackPath(old3, oldBytes))), "Abort keeps backup");
            check(Files.isRegularFile(pend3) && !Files.exists(new3), "Abort leaves pending retry, no duplicate JAR");
            Runnable moveFailure = () -> {
                try { Files.move(pend3, pend3.resolveSibling("quarantined.pending")); }
                catch (IOException e) { throw new AssertionError(e); }
            };
            check(!(Boolean) method.invoke(null, old3, pend3, new3, sha256(newBytes), null, 0L, moveFailure),
                "Atomic replacement with missing source must fail");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(old3)), "Failed replacement leaves old JAR loadable");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(rollbackPath(old3, oldBytes))), "Failure keeps backup");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testRollbackPublicationGuard() throws Exception {
        Path root = Files.createTempDirectory("update-rollback-guard");
        try {
            java.lang.reflect.Method apply = UpdateApplier.class.getDeclaredMethod("applyNow",
                Path.class, Path.class, Path.class, String.class, Path.class, Long.TYPE, Runnable.class);
            apply.setAccessible(true);
            byte[] original = "original active".getBytes(StandardCharsets.UTF_8);
            byte[] update = "verified staged".getBytes(StandardCharsets.UTF_8);
            byte[] foreign = "foreign rollback path".getBytes(StandardCharsets.UTF_8);
            for (String mode : java.util.Arrays.asList("missing", "corrupt", "directory")) {
                Path dir = Files.createDirectory(root.resolve(mode));
                Path old = Files.write(dir.resolve("active.jar"), original);
                Path pending = Files.write(dir.resolve("next.jar.pending"), update), advertised = dir.resolve("next.jar");
                Path sidecar = Files.write(dir.resolve("pending.properties"), new byte[]{1});
                Path backup = rollbackPath(old, original);
                Runnable mutate = () -> {
                    try {
                        if (mode.equals("missing")) Files.delete(backup);
                        else if (mode.equals("directory")) { Files.delete(backup); Files.createDirectory(backup); }
                        else Files.write(backup, foreign);
                    } catch (IOException e) { throw new IllegalStateException(e); }
                };
                check(!(Boolean) apply.invoke(null, old, pending, advertised, sha256(update), sidecar, 0L, mutate),
                    "Lost or altered rollback must prevent replacing the active JAR: " + mode);
                check(java.util.Arrays.equals(original, Files.readAllBytes(old))
                        && java.util.Arrays.equals(update, Files.readAllBytes(pending))
                        && Files.isRegularFile(sidecar) && !Files.exists(advertised),
                    "Failed update touched the original, valid pending download or its retry state");
                if (mode.equals("corrupt")) check(java.util.Arrays.equals(foreign, Files.readAllBytes(backup)),
                    "Foreign rollback was overwritten");
                if (mode.equals("directory")) check(Files.isDirectory(backup), "Foreign directory was removed");
                if (!mode.equals("missing")) {
                    check(!UpdateApplier.applyNow(old, pending, advertised, sha256(update), sidecar, 0L),
                        "Retry must not adopt an invalid rollback");
                    Files.move(backup, dir.resolve("preserved-foreign"));
                }
                check(UpdateApplier.applyNow(old, pending, advertised, sha256(update), sidecar, 0L)
                        && java.util.Arrays.equals(original, Files.readAllBytes(backup))
                        && java.util.Arrays.equals(update, Files.readAllBytes(old)) && !Files.exists(pending),
                    "Retry after independently resolving the rollback conflict failed");
            }

            // Simulate a competing creation at the exact publication boundary, not a scheduler-sensitive race.
            java.lang.reflect.Method publish = UpdateApplier.class.getDeclaredMethod("publishRollback", Path.class, Path.class);
            publish.setAccessible(true);
            Path dir = Files.createDirectory(root.resolve("competing"));
            Path active = Files.write(dir.resolve("active.jar"), original);
            Path pending = Files.write(dir.resolve("next.jar.pending"), update);
            Path backup = Files.write(rollbackPath(active, original), foreign);
            Path staged = Files.write(dir.resolve("private.tmp"), original);
            publish.invoke(null, staged, backup);
            check(java.util.Arrays.equals(foreign, Files.readAllBytes(backup))
                    && java.util.Arrays.equals(original, Files.readAllBytes(staged))
                    && !UpdateApplier.applyNow(active, pending, dir.resolve("next.jar"), sha256(update), null, 0L),
                "Competing backup must not be replaced or authorize an install");
            Files.move(backup, dir.resolve("preserved-foreign"));
            publish.invoke(null, staged, backup);
            check(Files.isSameFile(staged, backup), "Fresh rollback must be an indivisible no-replace publication");
            Files.delete(staged);
            check(UpdateApplier.applyNow(active, pending, dir.resolve("next.jar"), sha256(update), null, 0L)
                    && java.util.Arrays.equals(original, Files.readAllBytes(backup)),
                "An independently verified rollback can be reused");
        } finally { deleteTree(root); }
    }

    private static Path rollbackPath(Path active, byte[] contents) throws Exception {
        return active.resolveSibling(active.getFileName() + "." + sha256(contents) + ".rollback");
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
            byte[] newBytes = buildDummyModJar("gtnhclienttweaks", target);
            byte[] oldBytes = buildDummyModJar("gtnhclienttweaks", current);
            Files.write(oldJar, oldBytes);
            Files.write(pendingJar, newBytes);
            Files.write(sidecar, new byte[]{1, 2});

            String javaBin = Paths.get(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java").toString();
            String oldSha = sha256(Files.readAllBytes(oldJar));
            // A standalone helper given no trusted PID must never swap.
            Process refused = new ProcessBuilder(
                javaBin, "-cp", tempDir.toString(), "gtnhclienttweaks.update.UpdateApplier",
                "-1", oldJar.toString(), pendingJar.toString(), newJar.toString(),
                sha256(newBytes), sidecar.toString(), tempDir.toString(), oldSha, oldJar.getFileName().toString()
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
                sha256(newBytes), sidecar.toString(), tempDir.toString(), oldSha, oldJar.getFileName().toString()
            ).start();
            int exit = p.waitFor();
            check(exit == 0, "UpdateApplier subprocess exited with " + exit);
            assertInstalledName(oldJar, newJar, newBytes);
            check(!Files.exists(pendingJar), "Pending jar should be gone");
            check(!Files.exists(sidecar), "Sidecar should be gone");
            check(!Files.exists(tempDir), "Extracted tempDir must clean itself up");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(rollbackPath(oldJar, oldBytes))),
                "Actual standalone helper must preserve the old JAR rollback");
            System.out.println("Standalone update and rollback passed: " + current + " -> " + target);
        } finally {
            deleteTree(tmp);
        }
    }

    private static boolean nativeRenameFixture(Path directory) throws IOException {
        return java.io.File.separatorChar == '\\'
            && directory.getFileSystem() == java.nio.file.FileSystems.getDefault()
            && "sun.nio.fs.WindowsFileSystemProvider".equals(directory.getFileSystem().provider().getClass().getName())
            && directory.toRealPath().equals(directory)
            && directory.getRoot().toString().matches("[A-Za-z]:\\\\")
            && "NTFS".equalsIgnoreCase(Files.getFileStore(directory).type());
    }

    private static Path expectedInstalledName(Path old, Path target) throws IOException {
        return nativeRenameFixture(old.getParent()) ? target : old;
    }

    private static void assertInstalledName(Path old, Path target, byte[] bytes) throws IOException {
        Path expected = expectedInstalledName(old, target);
        Path absent = expected.equals(old) ? target : old;
        check(Files.isRegularFile(expected) && java.util.Arrays.equals(Files.readAllBytes(expected), bytes)
                && Files.notExists(absent, java.nio.file.LinkOption.NOFOLLOW_LINKS),
            "Expected one valid active JAR; safe same-volume rename or preserved original load name");
    }

    private static void testNamePublicationBoundary() throws Exception {
        Path root = Files.createTempDirectory("ct-rename-guard");
        java.lang.reflect.Method move = UpdateApplier.class.getDeclaredMethod("moveNameIfSupported", Path.class, Path.class, String.class);
        move.setAccessible(true);
        java.lang.reflect.Method rename = UpdateApplier.class.getDeclaredMethod("syncName", Path.class, Path.class, String.class);
        rename.setAccessible(true);
        java.lang.reflect.Method restart = UpdateApplier.class.getDeclaredMethod("readyToRestart", Path.class, Path.class, String.class);
        restart.setAccessible(true);
        byte[] installed = buildDummyModJar("gtnhclienttweaks", "2.9-0.4.1");
        String sha = sha256(installed);
        try {
            if (nativeRenameFixture(root)) {
                for (boolean same : new boolean[]{false, true}) {
                    Path dir = Files.createDirectory(root.resolve("competition-" + same));
                    Path active = Files.write(dir.resolve("GTNH-ClientTweaks-2.9-0.4.0.jar"), installed);
                    Path target = dir.resolve("GTNH-ClientTweaks-2.9-0.4.1.jar");
                    Path ours = Files.createLink(dir.resolve("active.proof"), active);
                    check(Files.notExists(target), "Fixture must observe absent target");
                    byte[] foreign = same ? installed : buildDummyModJar("other", "2.9-0.4.1");
                    Files.write(target, foreign);
                    Path theirs = Files.createLink(dir.resolve("foreign.proof"), target);
                    // The real production move receives a later competing path after our
                    // earlier absent observation, independently of syncName's precheck.
                    try {
                        move.invoke(null, active, target, sha);
                        throw new AssertionError("Native no-replace boundary accepted a competing target");
                    } catch (java.lang.reflect.InvocationTargetException conflict) {
                        check(conflict.getCause() instanceof java.nio.file.FileAlreadyExistsException,
                            "Need actual native rejection, not an unrelated fixture failure: " + conflict.getCause());
                    }
                    rename.invoke(null, active, target, sha);
                    check(Files.isSameFile(active, ours) && Files.isSameFile(target, theirs)
                            && !Files.isSameFile(active, target) && java.util.Arrays.equals(foreign, Files.readAllBytes(target)),
                        "Competing load path or active file lost ownership");
                    check(!(Boolean) restart.invoke(null, active, target, sha), "Competing load name must block automatic restart");
                    Files.move(target, dir.resolve("retained-foreign"));
                    check((Boolean) restart.invoke(null, active, target, sha), "Sole verified previous name can be loaded");
                    rename.invoke(null, active, target, sha);
                    check(Files.notExists(active) && Files.isSameFile(target, ours)
                            && (Boolean) restart.invoke(null, active, target, sha),
                        "Retry after the external conflict is manually resolved must preserve one owned inode");
                }
            } else {
                System.out.println("Native NTFS rename fixture unavailable; checking safe unsupported fallback.");
            }
            // A real non-default filesystem must not be treated as a Windows NTFS rename provider.
            Path archive = root.resolve("unsupported.zip");
            try (java.nio.file.FileSystem zip = java.nio.file.FileSystems.newFileSystem(
                    java.net.URI.create("jar:" + archive.toUri()), java.util.Collections.singletonMap("create", "true"))) {
                Path active = Files.write(zip.getPath("/GTNH-ClientTweaks-2.9-0.4.0.jar"), installed),
                    target = zip.getPath("/GTNH-ClientTweaks-2.9-0.4.1.jar");
                rename.invoke(null, active, target, sha);
                check(Files.isRegularFile(active) && Files.notExists(target)
                        && java.util.Arrays.equals(installed, Files.readAllBytes(active)),
                    "Unknown provider must keep the verified old load name");
            }
        } finally { deleteTree(root); }
        System.out.println("Verified name publication, competing identity, restart guard and provider fallback");
    }

    private static void testWindowsRenameRetry() throws Exception {
        if (java.io.File.separatorChar != '\\') return;
        java.nio.file.OpenOption noDelete = (java.nio.file.OpenOption)
            Class.forName("com.sun.nio.file.ExtendedOpenOption").getField("NOSHARE_DELETE").get(null);
        java.lang.reflect.Method rename = UpdateApplier.class.getDeclaredMethod("syncName", Path.class, Path.class, String.class);
        rename.setAccessible(true);
        Path mods = Files.createTempDirectory("locked-jar");
        try {
            if (!nativeRenameFixture(mods)) return;
            Path active = mods.resolve("GTNH-ClientTweaks-2.9-0.3.3.jar");
            Path target = mods.resolve("GTNH-ClientTweaks-2.9-0.4.0.jar");
            byte[] installed = {1, 2, 3};
            for (String scenario : new String[]{"release", "conflict", "changed"}) {
                Files.write(active, installed);
                java.util.concurrent.FutureTask<Object> result = new java.util.concurrent.FutureTask<>(
                    () -> rename.invoke(null, active, target, sha256(installed)));
                Thread worker = new Thread(result);
                try (java.nio.channels.FileChannel lock = java.nio.channels.FileChannel.open(active,
                        java.nio.file.StandardOpenOption.READ, noDelete)) {
                    worker.start();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                    while (!result.isDone() && worker.getState() != Thread.State.TIMED_WAITING
                            && System.nanoTime() < deadline) Thread.sleep(5);
                    check(worker.getState() == Thread.State.TIMED_WAITING && Files.exists(active),
                        "Sharing violation should delay the rename");
                    if ("conflict".equals(scenario)) Files.write(target, new byte[]{9});
                    if ("changed".equals(scenario)) Files.write(active, new byte[]{8});
                }
                result.get(5, TimeUnit.SECONDS);
                if ("release".equals(scenario)) {
                    check(!Files.exists(active) && java.util.Arrays.equals(installed, Files.readAllBytes(target)),
                        "Rename after Windows releases the JAR");
                } else if ("conflict".equals(scenario)) {
                    check(Files.exists(active) && Files.size(target) == 1, "Recheck target on retry");
                } else {
                    check(Files.size(active) == 1 && !Files.exists(target), "Recheck active digest on retry");
                }
                Files.deleteIfExists(target);
            }
        } finally { deleteTree(mods); }
    }

    private static void testExitRepair() throws Exception {
        try { Class.forName("java.lang.ProcessHandle"); }
        catch (ClassNotFoundException unsupported) { return; }
        Path mods = Files.createTempDirectory("updater exit ");
        try {
            String current = "2.9-0.4.0-beta3";
            Path old = mods.resolve("GTNH-ClientTweaks-2.9-0.3.3.jar");
            Path target = mods.resolve("GTNH-ClientTweaks-" + current + ".jar");
            byte[] installed = buildDummyModJar("gtnhclienttweaks", current);
            Files.write(old, installed);
            java.lang.reflect.Method plan = UpdateApplier.class.getDeclaredMethod("applyAndPlanRestart", String[].class);
            plan.setAccessible(true);
            String[] args = {"1", old.toString(), "", target.toString(), "", "", mods.toString(),
                sha256(installed), target.getFileName().toString()};
            Files.write(target, new byte[]{5});
            plan.invoke(null, (Object) args);
            check(Files.exists(old) && Files.size(target) == 1, "Existing target must win");
            Path pendingConflict = Files.write(mods.resolve(target.getFileName() + ".pending"), installed);
            check(!UpdateApplier.applyNow(old, pendingConflict, target, sha256(installed), null, 0L)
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
            simulateExit(old, current, expectedInstalledName(old, target));
            assertInstalledName(old, target, installed);
            check(!Files.exists(rollbackPath(old, installed)), "Name repair creates no redundant backup");

            if (Files.exists(target)) Files.move(target, old);
            String next = "2.9-0.4.0";
            Path latest = mods.resolve("GTNH-ClientTweaks-" + next + ".jar");
            byte[] update = buildDummyModJar("gtnhclienttweaks", next);
            Path pending = Files.write(mods.resolve(latest.getFileName() + ".pending"), update);
            Path record = Files.write(mods.resolve(UpdateManager.SIDECAR_NAME), ("requiredMods={}\nversion=" + next + "\nfileName="
                + latest.getFileName() + "\nsha256=" + sha256(update) + "\n").getBytes(StandardCharsets.UTF_8));
            simulateExit(old, current, expectedInstalledName(old, latest));
            check(Files.exists(rollbackPath(target, installed)), "Rollback uses actual version even for a stale name");
            assertInstalledName(old, latest, update);
            check(!Files.exists(target) && !Files.exists(pending) && !Files.exists(record), "Installation takes priority over name repair");
        } finally { deleteTree(mods); }
    }

    private static void simulateExit(Path active, String version, Path expected) throws Exception {
        String javaBin = Paths.get(System.getProperty("java.home"), "bin",
            java.io.File.separatorChar == '\\' ? "java.exe" : "java").toString();
        Process parent = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
            "VerifyUpdater", "exit", active.toString(), version).inheritIO().start();
        check(parent.waitFor(15, TimeUnit.SECONDS) && parent.exitValue() == 0, "Simulated game shutdown");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while ((!Files.exists(expected) || Files.exists(active.resolveSibling(UpdateManager.SIDECAR_NAME)))
                && System.nanoTime() < deadline) Thread.sleep(50);
        check(Files.exists(expected), "Missing JAR after shutdown: " + expected.getFileName());
    }

    private static void testRollbackRetention() throws Exception {
        Path mods = Files.createTempDirectory("updater-history");
        try {
            Path active = mods.resolve("GTNH-ClientTweaks-2.9-0.3.1.jar");
            byte[] bytes = buildDummyModJar("gtnhclienttweaks", "2.9-0.3.1");
            Files.write(active, bytes);
            Path[] backups = new Path[5];
            for (int i = 0; i < backups.length; i++) {
                String version = "2.9-0.3." + (i + 2);
                Path target = mods.resolve("GTNH-ClientTweaks-" + version + ".jar");
                byte[] next = buildDummyModJar("gtnhclienttweaks", version);
                Path pending = Files.write(mods.resolve(target.getFileName() + ".pending"), next);
                check(UpdateApplier.applyNow(active, pending, target, sha256(next), null, 0L), "Consecutive update");
                assertInstalledName(active, target, next);
                backups[i] = rollbackPath(active, bytes);
                Files.setLastModifiedTime(backups[i], java.nio.file.attribute.FileTime.fromMillis(100000L + i * 2000L));
                active = expectedInstalledName(active, target);
                bytes = next;
            }
            // Older updaters retained the original filename across multiple versions.
            Path olderName = mods.resolve(backups[4].getFileName().toString().replace("0.3.5.jar", "0.3.1.jar"));
            if (!backups[4].equals(olderName)) backups[4] = Files.move(backups[4], olderName);
            byte[] foreign = buildDummyModJar("other", "2.9-0.3.0");
            byte[] otherTrack = buildDummyModJar("gtnhclienttweaks", "2.10-0.3.0");
            Path[] protectedFiles = {
                Files.write(rollbackPath(active, foreign), foreign),
                Files.write(rollbackPath(active, otherTrack), otherTrack),
                Files.write(rollbackPath(active, bytes), new byte[]{7}),
                Files.write(rollbackPath(mods.resolve("manual.jar"), bytes), bytes),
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
        } finally { deleteTree(mods); }
    }

    private static void testPrismRestart() throws Exception {
        Path root = Files.createTempDirectory("prism test ");
        try {
            Path instance = root.resolve("instances/GTNH test");
            Path mods = Files.createDirectories(instance.resolve(".minecraft/mods"));
            Files.createFile(instance.resolve("instance.cfg"));
            Path config = Files.createFile(root.resolve("prismlauncher.cfg"));
            Path binary = Files.createFile(root.resolve("prismlauncher.exe"));
            binary.toFile().setExecutable(true);
            Path active = Files.write(mods.resolve("old.jar"), new byte[]{1});
            Path pending = Files.write(mods.resolve("new.jar.pending"), new byte[]{2});
            String[] args = {"1", active.toString(), pending.toString(), mods.resolve("new.jar").toString(),
                "bad", "", root.toString(), sha256(Files.readAllBytes(active)), "GTNH-ClientTweaks-2.9-0.3.3.jar",
                binary.toString()};
            java.lang.reflect.Method plan = UpdateApplier.class.getDeclaredMethod("applyAndPlanRestart", String[].class);
            plan.setAccessible(true);
            check(plan.invoke(null, (Object) args) == null && Files.exists(pending), "Never restart a failed update");
            args[4] = sha256(Files.readAllBytes(pending));
            ProcessBuilder restart = (ProcessBuilder) plan.invoke(null, (Object) args);
            check(restart != null && restart.command().equals(java.util.Arrays.asList(binary.toString(),
                "--dir", root.toString(), "--launch", "GTNH test")), "Restart only the current Prism instance");
            Files.write(pending, new byte[]{2});
            check(plan.invoke(null, (Object) args) == null && Files.exists(pending),
                "Do not replace a JAR changed while waiting for the game to exit");
            args[7] = sha256(Files.readAllBytes(active));
            check(plan.invoke(null, (Object) java.util.Arrays.copyOf(args, 9)) == null && !Files.exists(pending),
                "Normal exit installs without restart");
            java.lang.reflect.Method command = UpdateApplier.class.getDeclaredMethod("prismCommand", Path.class, String.class);
            command.setAccessible(true);
            check(command.invoke(null, mods, active.toString()) == null, "Reject unknown launcher");
            Files.write(config, "InstanceDir=another".getBytes(StandardCharsets.UTF_8));
            check(command.invoke(null, mods, binary.toString()) == null, "Reject unrelated instance directory");
            Files.delete(config);
            check(command.invoke(null, mods, binary.toString()) == null, "Require Prism configuration");
        } finally {
            deleteTree(root);
        }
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
            final byte[] newJarBytes = buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0");
            final String newSha = sha256(newJarBytes);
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
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-2.9-0.2.0-dev3.jar");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "2.9-0.2.0-dev3"));

            UpdateManager.initializeOnStartup(modsDir, oldJar, "2.9-0.2.0-dev3", null);
            String url = "http://127.0.0.1:" + port + "/slow.json";
            UpdateManager.checkAsync(url, true);
            UpdateManager.checkAsync(url, true);
            check(UpdateManager.getState() == UpdateManager.State.CHECKING, "State must transition to CHECKING immediately");
            check(checkEntered.await(5, TimeUnit.SECONDS), "Checker thread did not hit server");
            releaseCheck.countDown();
            waitForState(UpdateManager.State.UPDATE_AVAILABLE, 5000L);
            check(checkHits.get() == 1, "Concurrent checkAsync calls must trigger only 1 request, got " + checkHits.get());

            gtnhclienttweaks.ui.VerifyPreview.startStableDownload();
            UpdateManager.downloadAsync();
            check(UpdateManager.getState() == UpdateManager.State.DOWNLOADING, "State must transition to DOWNLOADING immediately");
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
            deleteTree(tmp);
        }
    }

    private static void testJarPathFromUrl() throws Exception {
        // A raw # in java.io.tmpdir starts a URL fragment before the jar !/ separator.
        Path tmp = Files.createTempDirectory("gtnh jar+path");
        try {
            Path jar = tmp.resolve("GTNH-ClientTweaks-0.2.0.jar").toAbsolutePath().normalize();
            Files.write(jar, buildDummyModJar("gtnhclienttweaks", "0.2.0"));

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
            deleteTree(tmp);
        }
    }

    private static void waitForState(UpdateManager.State target, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (UpdateManager.getState() == target) return;
            Thread.sleep(10L);
        }
        throw new AssertionError("Timed out waiting for state " + target + ", current=" + UpdateManager.getState() + " detail=" + UpdateManager.getStatusDetail());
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

    private static byte[] buildDummyModJar(String modid, String version) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("mcmod.info"));
            String info = "[{\"modid\":\"" + modid + "\",\"version\":\"" + version + "\"}]";
            zos.write(info.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }

    private static String repeatChar(char c, int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) sb.append(c);
        return sb.toString();
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        Files.walk(root).sorted((a, b) -> b.compareTo(a)).forEach(p -> {
            try { Files.deleteIfExists(p); } catch (IOException ignored) {}
        });
    }
}
