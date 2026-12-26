import gtnhclienttweaks.update.UpdateApplier;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** The actual standalone file-operation tests, shared by portable and full verification. */
public final class VerifyUpdateFileSafety {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void run() throws Exception {
        testRollbackPublicationGuard();
        testNamePublicationBoundary();
        testWindowsRenameRetry();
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

    static Path rollbackPath(Path active, byte[] contents) throws Exception {
        return active.resolveSibling(active.getFileName() + "." + sha256(contents) + ".rollback");
    }


    private static boolean nativeRenameFixture(Path directory) throws IOException {
        return java.io.File.separatorChar == '\\'
            && directory.getFileSystem() == java.nio.file.FileSystems.getDefault()
            && "sun.nio.fs.WindowsFileSystemProvider".equals(directory.getFileSystem().provider().getClass().getName())
            && directory.toRealPath().equals(directory)
            && directory.getRoot().toString().matches("[A-Za-z]:\\\\")
            && "NTFS".equalsIgnoreCase(Files.getFileStore(directory).type());
    }

    static Path expectedInstalledName(Path old, Path target) throws IOException {
        return nativeRenameFixture(old.getParent()) ? target : old;
    }

    static void assertInstalledName(Path old, Path target, byte[] bytes) throws IOException {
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


    static byte[] buildDummyModJar(String modid, String version) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("mcmod.info"));
            String info = "[{\"modid\":\"" + modid + "\",\"version\":\"" + version + "\"}]";
            zos.write(info.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    static String sha256(byte[] data) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }


    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        Files.walk(root).sorted((a, b) -> b.compareTo(a)).forEach(p -> {
            try { Files.deleteIfExists(p); } catch (IOException ignored) {}
        });
    }
}
