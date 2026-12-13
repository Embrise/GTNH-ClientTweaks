import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class VerifyUpdater {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        testVersionAndCompat();
        testCheck404AndEndToEndDownload();
        testRejectedTamperedDownloads();
        testCrashRecoveryAndCleanup();
        testApplyNowAndRollback();
        testSubprocessApplier();
        System.out.println("VerifyUpdater: all tests passed");
    }

    private static void testVersionAndCompat() throws Exception {
        Class<?> um = Class.forName("gtnhclienttweaks.UpdateManager");
        Method cmp = um.getMethod("compareVersion", String.class, String.class);
        check(((Integer) cmp.invoke(null, "0.1.0", "0.2.0-dev1")).intValue() < 0, "0.1.0 < 0.2.0-dev1");
        check(((Integer) cmp.invoke(null, "0.2.0-dev1", "0.2.0-dev2")).intValue() < 0, "dev1 < dev2");
        check(((Integer) cmp.invoke(null, "0.2.0-dev2", "0.2.0")).intValue() < 0, "dev2 < release");
        check(((Integer) cmp.invoke(null, "0.2.0", "0.2.1")).intValue() < 0, "0.2.0 < 0.2.1");
        check(((Integer) cmp.invoke(null, "0.2.0", "0.2.0")).intValue() == 0, "0.2.0 == 0.2.0");

        Method parse = um.getDeclaredMethod("parseManifest", String.class);
        parse.setAccessible(true);
        Method compat = um.getMethod("checkCompatibility", Class.forName("gtnhclienttweaks.UpdateManager$UpdateManifest"), Map.class);

        String json = "{"
            + "\"version\":\"0.2.0\","
            + "\"downloadUrl\":\"https://example.com/a.jar\","
            + "\"fileName\":\"GTNH-ClientTweaks-0.2.0.jar\","
            + "\"sha256\":\"" + repeatChar('a', 64) + "\","
            + "\"requiredMods\":{"
            + "  \"TConstruct\":{\"min\":\"1.14.123\",\"max\":\"1.14.124\"},"
            + "  \"angelica\":{\"min\":\"2.2.43\",\"max\":\"2.2.46\"}"
            + "}}";
        Object manifest = parse.invoke(null, json);

        Map<String, String> ok290 = new LinkedHashMap<>();
        ok290.put("TConstruct", "1.14.123-GTNH");
        ok290.put("angelica", "2.2.43");
        check(compat.invoke(null, manifest, ok290) == null, "2.9.0 should be compatible");

        Map<String, String> ok292 = new LinkedHashMap<>();
        ok292.put("tconstruct", "1.14.124-GTNH");
        ok292.put("Angelica", "2.2.46");
        check(compat.invoke(null, manifest, ok292) == null, "2.9.2 should be compatible (case-insensitive modid)");

        Map<String, String> old284 = new LinkedHashMap<>();
        old284.put("TConstruct", "1.13.57-GTNH");
        old284.put("angelica", "2.2.43");
        check(compat.invoke(null, manifest, old284) != null, "2.8.4 must be flagged incompatible");
    }

    private static void testCheck404AndEndToEndDownload() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-e2e");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            final int port = server.getAddress().getPort();
            final byte[] newJarBytes = buildDummyModJar("gtnhclienttweaks", "0.2.0");
            final String newSha = sha256(newJarBytes);

            final String manifestJson = "{"
                + "\"version\":\"0.2.0\","
                + "\"releaseUrl\":\"http://127.0.0.1:" + port + "/release\","
                + "\"downloadUrl\":\"http://127.0.0.1:" + port + "/redirect\","
                + "\"fileName\":\"GTNH-ClientTweaks-0.2.0.jar\","
                + "\"sha256\":\"" + newSha + "\","
                + "\"size\":" + newJarBytes.length + ","
                + "\"gtnhRange\":\"2.9.0–2.9.2\","
                + "\"summary\":\"新增数据迁移\""
                + "}";

            server.createContext("/missing.json", exchange -> {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            server.createContext("/update.json", sendBytesHandler(200, manifestJson.getBytes(StandardCharsets.UTF_8)));
            server.createContext("/redirect", exchange -> {
                exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/jar/GTNH-ClientTweaks-0.2.0.jar");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.createContext("/jar/GTNH-ClientTweaks-0.2.0.jar", sendBytesHandler(200, newJarBytes));
            server.start();

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-0.2.0-dev2.jar");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "0.2.0-dev2"));

            Class<?> um = Class.forName("gtnhclienttweaks.UpdateManager");
            Method init = um.getDeclaredMethod("initializeOnStartup", Path.class, Path.class, String.class, Map.class);
            init.setAccessible(true);
            Method checkSync = um.getDeclaredMethod("checkSync", String.class, String.class, Map.class, boolean.class);
            checkSync.setAccessible(true);
            Method downloadSync = um.getDeclaredMethod("downloadSync", Class.forName("gtnhclienttweaks.UpdateManager$UpdateManifest"), Path.class, Path.class);
            downloadSync.setAccessible(true);
            Method getState = um.getMethod("getState");
            Method getDetail = um.getMethod("getStatusDetail");
            Method getManifest = um.getMethod("getLatestManifest");

            init.invoke(null, modsDir, oldJar, "0.2.0-dev2", null);
            checkSync.invoke(null, "http://127.0.0.1:" + port + "/missing.json", "0.2.0-dev2", null, Boolean.FALSE);
            check("NO_MANIFEST".equals(getState.invoke(null).toString()), "Expected NO_MANIFEST on 404");
            check("".equals(getDetail.invoke(null)), "Auto 404 check must stay silent");

            checkSync.invoke(null, "http://127.0.0.1:" + port + "/update.json", "0.2.0-dev2", null, Boolean.TRUE);
            check("UPDATE_AVAILABLE".equals(getState.invoke(null).toString()), "Expected UPDATE_AVAILABLE");

            Object manifest = getManifest.invoke(null);
            downloadSync.invoke(null, manifest, modsDir, oldJar);
            check("READY_TO_APPLY".equals(getState.invoke(null).toString()), "Expected READY_TO_APPLY after download");
            check(Files.isRegularFile(modsDir.resolve("GTNH-ClientTweaks-0.2.0.jar.pending")), "Pending jar missing");
            check(Files.isRegularFile(modsDir.resolve(".gtnh-clienttweaks-pending.properties")), "Sidecar missing");
            check(!Files.exists(modsDir.resolve(".gtnh-clienttweaks-update.tmp")), "Temp download file must be gone");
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
            final byte[] evilJar = buildDummyModJar("evilmod", "0.2.0");
            final String evilSha = sha256(evilJar);

            server.createContext("/evil.jar", sendBytesHandler(200, evilJar));
            server.start();

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-0.2.0-dev2.jar");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "0.2.0-dev2"));

            Class<?> um = Class.forName("gtnhclienttweaks.UpdateManager");
            Method parse = um.getDeclaredMethod("parseManifest", String.class);
            parse.setAccessible(true);
            Method downloadSync = um.getDeclaredMethod("downloadSync", Class.forName("gtnhclienttweaks.UpdateManager$UpdateManifest"), Path.class, Path.class);
            downloadSync.setAccessible(true);

            // 1. Wrong SHA-256
            String badShaJson = "{\"version\":\"0.2.0\",\"downloadUrl\":\"http://127.0.0.1:" + port + "/evil.jar\",\"fileName\":\"GTNH-ClientTweaks-0.2.0.jar\",\"sha256\":\"" + repeatChar('f', 64) + "\"}";
            boolean rejectedSha = false;
            try {
                downloadSync.invoke(null, parse.invoke(null, badShaJson), modsDir, oldJar);
            } catch (Exception expected) {
                rejectedSha = true;
            }
            check(rejectedSha, "Wrong SHA-256 must fail");
            check(!Files.exists(modsDir.resolve(".gtnh-clienttweaks-update.tmp")), "Tmp file must be deleted on SHA failure");

            // 2. Wrong modid even with matching SHA-256
            String wrongModJson = "{\"version\":\"0.2.0\",\"downloadUrl\":\"http://127.0.0.1:" + port + "/evil.jar\",\"fileName\":\"GTNH-ClientTweaks-0.2.0.jar\",\"sha256\":\"" + evilSha + "\"}";
            boolean rejectedModid = false;
            try {
                downloadSync.invoke(null, parse.invoke(null, wrongModJson), modsDir, oldJar);
            } catch (Exception expected) {
                rejectedModid = true;
            }
            check(rejectedModid, "Foreign modid JAR must fail verification");
            check(!Files.exists(modsDir.resolve("GTNH-ClientTweaks-0.2.0.jar.pending")), "Pending jar must not be created for invalid modid");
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
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-0.2.0-dev2.jar");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "0.2.0-dev2"));
            byte[] validNew = buildDummyModJar("gtnhclienttweaks", "0.2.0");
            String newSha = sha256(validNew);

            Path staleTmp = modsDir.resolve(".gtnh-clienttweaks-update.tmp");
            Path staleOld = modsDir.resolve("GTNH-ClientTweaks-0.1.0.jar.old");
            Path pending = modsDir.resolve("GTNH-ClientTweaks-0.2.0.jar.pending");
            Path sidecar = modsDir.resolve(".gtnh-clienttweaks-pending.properties");
            Files.write(staleTmp, new byte[]{1, 2, 3});
            Files.write(staleOld, new byte[]{4, 5, 6});
            Files.write(pending, validNew);
            Files.write(sidecar, ("version=0.2.0\nfileName=GTNH-ClientTweaks-0.2.0.jar\nsha256=" + newSha + "\n").getBytes(StandardCharsets.UTF_8));

            Class<?> um = Class.forName("gtnhclienttweaks.UpdateManager");
            Method init = um.getDeclaredMethod("initializeOnStartup", Path.class, Path.class, String.class, Map.class);
            init.setAccessible(true);
            Method getState = um.getMethod("getState");

            // Case 1: still running old version -> recovers READY_TO_APPLY and cleans .tmp/.old
            init.invoke(null, modsDir, oldJar, "0.2.0-dev2", null);
            check(!Files.exists(staleTmp), "Stale .tmp must be cleaned on startup");
            check(!Files.exists(staleOld), "Stale .old must be cleaned on startup");
            check("READY_TO_APPLY".equals(getState.invoke(null).toString()), "Valid pending update must resume to READY_TO_APPLY");

            // Case 2: already running 0.2.0 -> cleans obsolete pending and sidecar
            init.invoke(null, modsDir, modsDir.resolve("GTNH-ClientTweaks-0.2.0.jar"), "0.2.0", null);
            check("IDLE".equals(getState.invoke(null).toString()), "Already upgraded version must return to IDLE");
            check(!Files.exists(pending) && !Files.exists(sidecar), "Obsolete pending files must be cleaned");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testApplyNowAndRollback() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-apply");
        try {
            Class<?> applier = Class.forName("gtnhclienttweaks.UpdateApplier");
            Method applyNow = applier.getDeclaredMethod("applyNow", Path.class, Path.class, Path.class, String.class, Path.class, long.class);
            applyNow.setAccessible(true);

            // 1. Happy path swap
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

            boolean ok1 = ((Boolean) applyNow.invoke(null, old1, pend1, new1, sha256(newBytes), sc1, 1000L)).booleanValue();
            check(ok1, "applyNow should succeed");
            check(!Files.exists(old1) && !Files.exists(pend1) && !Files.exists(sc1) && !Files.exists(dir1.resolve("old.jar.old")),
                "Old, pending, backup, and sidecar must all be cleaned after success");
            check(java.util.Arrays.equals(newBytes, Files.readAllBytes(new1)), "New jar contents mismatch");

            // 2. Bad SHA aborts without touching oldJar
            Path dir2 = tmp.resolve("badsha");
            Files.createDirectories(dir2);
            Path old2 = dir2.resolve("old.jar");
            Path pend2 = dir2.resolve("new.jar.pending");
            Files.write(old2, oldBytes);
            Files.write(pend2, newBytes);
            boolean ok2 = ((Boolean) applyNow.invoke(null, old2, pend2, dir2.resolve("new.jar"), repeatChar('0', 64), null, 1000L)).booleanValue();
            check(!ok2, "applyNow must abort on SHA mismatch");
            check(java.util.Arrays.equals(oldBytes, Files.readAllBytes(old2)), "oldJar must remain intact on SHA mismatch");

            // 3. Move failure rolls back old.jar.old -> old.jar
            Path dir3 = tmp.resolve("rollback");
            Files.createDirectories(dir3);
            Path old3 = dir3.resolve("old.jar");
            Path pend3 = dir3.resolve("new.jar.pending");
            Path blockedNewDir = dir3.resolve("new.jar");
            Files.createDirectories(blockedNewDir);
            Files.write(blockedNewDir.resolve("blocker.txt"), new byte[]{9});
            Files.write(old3, oldBytes);
            Files.write(pend3, newBytes);
            boolean ok3 = ((Boolean) applyNow.invoke(null, old3, pend3, blockedNewDir, sha256(newBytes), null, 1000L)).booleanValue();
            check(!ok3, "applyNow must fail when destination is non-empty directory");
            check(Files.isRegularFile(old3) && java.util.Arrays.equals(oldBytes, Files.readAllBytes(old3)),
                "oldJar must be rolled back on move failure");
            check(Files.isRegularFile(pend3), "pendingJar must still exist after rollback");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testSubprocessApplier() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-upd-subproc");
        try {
            Class<?> um = Class.forName("gtnhclienttweaks.UpdateManager");
            Method extract = um.getDeclaredMethod("extractApplierToTemp");
            extract.setAccessible(true);
            Path tempDir = (Path) extract.invoke(null);

            Path modsDir = tmp.resolve("mods");
            Files.createDirectories(modsDir);
            Path oldJar = modsDir.resolve("GTNH-ClientTweaks-0.2.0-dev1.jar");
            Path pendingJar = modsDir.resolve("GTNH-ClientTweaks-0.2.0.jar.pending");
            Path newJar = modsDir.resolve("GTNH-ClientTweaks-0.2.0.jar");
            Path sidecar = modsDir.resolve(".gtnh-clienttweaks-pending.properties");
            byte[] newBytes = buildDummyModJar("gtnhclienttweaks", "0.2.0");
            Files.write(oldJar, buildDummyModJar("gtnhclienttweaks", "0.2.0-dev1"));
            Files.write(pendingJar, newBytes);
            Files.write(sidecar, new byte[]{1, 2});

            String javaBin = Paths.get(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java").toString();
            Process p = new ProcessBuilder(
                javaBin, "-cp", tempDir.toString(), "gtnhclienttweaks.UpdateApplier",
                "-1", oldJar.toString(), pendingJar.toString(), newJar.toString(),
                sha256(newBytes), sidecar.toString(), tempDir.toString()
            ).start();
            int exit = p.waitFor();
            check(exit == 0, "UpdateApplier subprocess exited with " + exit);
            check(!Files.exists(oldJar), "Old jar should be gone");
            check(!Files.exists(pendingJar), "Pending jar should be gone");
            check(!Files.exists(sidecar), "Sidecar should be gone");
            check(Files.isRegularFile(newJar) && java.util.Arrays.equals(newBytes, Files.readAllBytes(newJar)),
                "Subprocess must place newJar intact");
            check(!Files.exists(tempDir), "Extracted tempDir must clean itself up");
        } finally {
            deleteTree(tmp);
        }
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
