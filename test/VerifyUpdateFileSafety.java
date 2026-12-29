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
        testStateRecordOwnership();
        testNamePublicationBoundary();
        testLongNameFallback();
        testWindowsRenameRetry();
        testFinalSwapAndRecovery();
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

    private static void testStateRecordOwnership() throws Exception {
        Path root = Files.createTempDirectory("update-state-guard");
        java.lang.reflect.Method apply = UpdateApplier.class.getDeclaredMethod("applyNow",
            Path.class, Path.class, Path.class, String.class, Path.class, Long.TYPE, Runnable.class);
        apply.setAccessible(true);
        try {
            byte[] oldBytes = "active".getBytes(StandardCharsets.UTF_8);
            byte[] newBytes = "pending".getBytes(StandardCharsets.UTF_8);
            String version = "2.9-0.4.1";
            String name = "GTNH-ClientTweaks-" + version + ".jar";
            String sha = sha256(newBytes);
            byte[] sideBytes = ("version=" + version + "\nfileName=" + name + "\nsha256=" + sha + "\n")
                .getBytes(StandardCharsets.UTF_8);
            byte[] attemptBytes = (sha256(oldBytes) + "\n" + name + ".pending\n" + sha).getBytes(StandardCharsets.UTF_8);
            for (String scenario : new String[]{"normal", "different", "same", "malformed"}) {
                Path dir = Files.createDirectory(root.resolve(scenario));
                Path old = Files.write(dir.resolve("active.jar"), oldBytes);
                Path pending = Files.write(dir.resolve(name + ".pending"), newBytes);
                Path side = Files.write(dir.resolve("pending.properties"),
                    scenario.equals("malformed") ? new byte[]{1} : sideBytes);
                Path attempt = Files.write(dir.resolve("pending.properties.attempt"),
                    scenario.equals("malformed") ? new byte[]{2} : attemptBytes);
                Path otherSide = dir.resolve("other-side"), otherAttempt = dir.resolve("other-attempt");
                byte[] contenderSide = scenario.equals("same") ? sideBytes : new byte[]{4,5};
                byte[] contenderAttempt = scenario.equals("same") ? attemptBytes : new byte[]{6,7};
                Runnable compete = () -> {
                    if (!scenario.equals("different") && !scenario.equals("same")) return;
                    try {
                        Files.move(side, dir.resolve("original-side"));
                        Files.move(attempt, dir.resolve("original-attempt"));
                        Files.write(side, contenderSide);
                        Files.write(attempt, contenderAttempt);
                        Files.createLink(otherSide, side);
                        Files.createLink(otherAttempt, attempt);
                    } catch (IOException e) { throw new IllegalStateException(e); }
                };
                check((Boolean) apply.invoke(null, old, pending, dir.resolve(name), sha, side, 0L, compete),
                    "Valid install must succeed independently of state cleanup");
                check(java.util.Arrays.equals(newBytes, Files.readAllBytes(old)), "Verified update must be installed");
                if (scenario.equals("normal")) {
                    check(!Files.exists(side) && !Files.exists(attempt), "Owned valid records removed");
                } else if (scenario.equals("malformed")) {
                    check(java.util.Arrays.equals(new byte[]{1}, Files.readAllBytes(side))
                        && java.util.Arrays.equals(new byte[]{2}, Files.readAllBytes(attempt)), "Unknown records retained");
                } else {
                    check(Files.isSameFile(side, otherSide) && Files.isSameFile(attempt, otherAttempt)
                        && java.util.Arrays.equals(contenderSide, Files.readAllBytes(side))
                        && java.util.Arrays.equals(contenderAttempt, Files.readAllBytes(attempt)),
                        "A later record, even with identical bytes, must retain its identity");
                }
            }
            // Exercise the actual retirement boundary, not just early state capture.
            java.lang.reflect.Method capture = UpdateApplier.class.getDeclaredMethod("captureRecord", Path.class);
            java.lang.reflect.Method retire = UpdateApplier.class.getDeclaredMethod("retireMatching",
                Path.class, Path.class, java.util.function.Predicate.class);
            java.lang.reflect.Method release = UpdateApplier.class.getDeclaredMethod("releaseRecord", Path.class);
            capture.setAccessible(true);
            retire.setAccessible(true);
            release.setAccessible(true);
            for (String scenario : new String[]{"different-before-move", "same-before-move", "new-after-move"}) {
                Path dir = Files.createDirectory(root.resolve(scenario));
                Path record = Files.write(dir.resolve("record"), sideBytes);
                Path anchor = (Path) capture.invoke(null, record);
                check(anchor != null, "Need real file anchor");
                Path foreignProof = dir.resolve("foreign");
                byte[] foreign = scenario.startsWith("same") ? sideBytes : new byte[]{9,8};
                java.util.concurrent.atomic.AtomicInteger checks = new java.util.concurrent.atomic.AtomicInteger();
                java.util.function.Predicate<Path> boundary = path -> {
                    try {
                        int index = checks.incrementAndGet();
                        if (index == (scenario.equals("new-after-move") ? 2 : 1)) {
                            if (!scenario.equals("new-after-move")) Files.move(record, dir.resolve("prior"));
                            Files.write(record, foreign, java.nio.file.StandardOpenOption.CREATE_NEW);
                            Files.createLink(foreignProof, record);
                        }
                        return java.util.Arrays.equals(sideBytes, Files.readAllBytes(path));
                    } catch (IOException failure) { throw new IllegalStateException(failure); }
                };
                try {
                    boolean result = (Boolean) retire.invoke(null, record, anchor, boundary);
                    check(result == scenario.equals("new-after-move") && Files.isSameFile(record, foreignProof)
                            && java.util.Arrays.equals(foreign, Files.readAllBytes(record)),
                        "Actual retirement boundary must preserve the competing public file: " + scenario);
                } finally { release.invoke(null, anchor); }
            }
        } finally { deleteTree(root); }
        System.out.println("Verified state record cleanup and same/different-content competing identities");
    }

    private static java.lang.reflect.Method transactionalApply() throws Exception {
        java.lang.reflect.Method apply = UpdateApplier.class.getDeclaredMethod("applyNow",
            Path.class, Path.class, Path.class, String.class, Path.class, Long.TYPE, Runnable.class, Runnable.class);
        apply.setAccessible(true);
        return apply;
    }

    private static Path recoveryFolder(Path directory) throws IOException {
        try (java.nio.file.DirectoryStream<Path> entries = Files.newDirectoryStream(directory, "gtnh-update-recovery-*")) {
            java.util.Iterator<Path> iterator = entries.iterator();
            if (!iterator.hasNext()) throw new IOException("Missing recovery workspace");
            Path result = iterator.next();
            check(!iterator.hasNext(), "Only one transaction's recovery material expected");
            return result;
        }
    }

    /** A real child process is halted between acquiring the old name and publishing the new one. */
    public static void main(String[] args) throws Exception {
        if (args.length != 4 || !"interrupt".equals(args[0])) throw new IllegalArgumentException("Synthetic interruption fixture only");
        Path active = java.nio.file.Paths.get(args[1]), pending = java.nio.file.Paths.get(args[2]);
        transactionalApply().invoke(null, active, pending, active, args[3], null, 0L,
            (Runnable) () -> {}, (Runnable) () -> Runtime.getRuntime().halt(73));
        throw new AssertionError("The actual commit gap was not reached");
    }

    private static void testFinalSwapAndRecovery() throws Exception {
        Path root = Files.createTempDirectory("update-swap");
        byte[] oldBytes = buildDummyModJar("gtnhclienttweaks", "2.9-0.4.0");
        byte[] newBytes = buildDummyModJar("gtnhclienttweaks", "2.9-0.4.1");
        byte[] foreign = new byte[]{7,8,9};
        String oldSha = sha256(oldBytes), newSha = sha256(newBytes);
        java.lang.reflect.Method apply = transactionalApply();
        try {
            for (String scenario : new String[]{"normal", "active-same", "active-different", "pending-same",
                    "pending-different", "late-pending", "occupied-active", "occupied-advertised",
                    "ordinary-exception", "bad-incoming", "bad-rollback"}) {
                Path dir = Files.createDirectory(root.resolve(scenario));
                Path active = Files.write(dir.resolve("GTNH-ClientTweaks-2.9-0.4.0.jar"), oldBytes);
                Path advertised = dir.resolve("GTNH-ClientTweaks-2.9-0.4.1.jar");
                Path pending = Files.write(dir.resolve(advertised.getFileName() + ".pending"), newBytes);
                Path priorActive = Files.createLink(dir.resolve("pre-active"), active);
                Path priorPending = Files.createLink(dir.resolve("pre-pending"), pending);
                Path otherProof = dir.resolve("foreign-proof");
                Runnable afterBackup = () -> {
                    if (!scenario.startsWith("active-") && !scenario.startsWith("pending-")) return;
                    try {
                        boolean old = scenario.startsWith("active-");
                        Path source = old ? active : pending;
                        Files.move(source, dir.resolve("prior-original"));
                        Files.write(source, scenario.endsWith("same") ? old ? oldBytes : newBytes : foreign);
                        Files.createLink(otherProof, source);
                    } catch (IOException error) { throw new IllegalStateException(error); }
                };
                Runnable beforePublish = () -> {
                    try {
                        check(Files.notExists(active), "Pre-publication hook must run in the actual name gap");
                        if (scenario.equals("late-pending")) {
                            Files.move(pending, dir.resolve("prior-original"));
                            Files.write(pending, newBytes);
                            Files.createLink(otherProof, pending);
                        } else if (scenario.equals("occupied-active") || scenario.equals("occupied-advertised")) {
                            Path conflict = scenario.equals("occupied-active") ? active : advertised;
                            Files.write(conflict, newBytes, java.nio.file.StandardOpenOption.CREATE_NEW);
                            Files.createLink(otherProof, conflict);
                        } else if (scenario.equals("ordinary-exception")) {
                            throw new IllegalStateException("ordinary synthetic failure");
                        } else if (scenario.equals("bad-incoming")) {
                            Files.write(recoveryFolder(dir).resolve("incoming.held"), foreign);
                        } else if (scenario.equals("bad-rollback")) {
                            Files.write(rollbackPath(active, oldBytes), foreign);
                        }
                    } catch (Exception error) { throw new IllegalStateException(error); }
                };
                boolean ok = (Boolean) apply.invoke(null, active, pending, advertised, newSha, null, 0L, afterBackup, beforePublish);
                if (scenario.equals("normal")) {
                    check(ok && Files.notExists(pending), "Normal verified update should succeed");
                    assertInstalledName(active, advertised, newBytes);
                    Path installed = expectedInstalledName(active, advertised);
                    check(!Files.isSameFile(installed, priorPending)
                        && !Files.isSameFile(rollbackPath(active, oldBytes), priorActive),
                        "Incoming and persistent rollback must be independently copied, not public source hard links");
                    continue;
                }
                check(!ok, "Competition or failure must refuse completion: " + scenario);
                if (scenario.equals("occupied-active")) {
                    check(Files.isSameFile(active, otherProof), "Refused publication preserves competitor");
                    Path recovery = recoveryFolder(dir);
                    check(Files.isSameFile(recovery.resolve("original.held"), priorActive)
                        && java.util.Arrays.equals(oldBytes, Files.readAllBytes(rollbackPath(active, oldBytes))),
                        "Blocked rollback retains both original inode and independent backup");
                    Files.move(active, dir.resolve("manually-preserved-other"));
                    Files.copy(rollbackPath(active, oldBytes), active);
                    check(oldSha.equals(sha256(Files.readAllBytes(active))) && Files.notExists(advertised)
                        && Files.isSameFile(dir.resolve("manually-preserved-other"), otherProof),
                        "Manual no-overwrite restore must be actually usable");
                } else if (scenario.startsWith("active-")) {
                    check(Files.isSameFile(active, otherProof)
                        && java.util.Arrays.equals(scenario.endsWith("same") ? oldBytes : foreign, Files.readAllBytes(active)),
                        "Do not overwrite a replaced active JAR");
                } else {
                    check(Files.isSameFile(active, priorActive) && java.util.Arrays.equals(oldBytes, Files.readAllBytes(active)),
                        "Ordinary failure restored original active inode: " + scenario);
                    if (scenario.equals("occupied-advertised"))
                        check(Files.isSameFile(advertised, otherProof), "Do not overwrite competing advertised name");
                    if (scenario.equals("bad-incoming"))
                        check(java.util.Arrays.equals(foreign, Files.readAllBytes(recoveryFolder(dir).resolve("incoming.held"))),
                            "Keep altered staging bytes; do not install");
                }
                if (scenario.startsWith("pending-") || scenario.equals("late-pending")) {
                    check(Files.isSameFile(pending, otherProof), "Preserve different pending inode");
                } else check(Files.isSameFile(pending, priorPending), "Failure retains valid pending file");
            }
            // A source can change after its last pathname check, so exercise
            // production acquisition and restoration with the actual later inode.
            java.lang.reflect.Method acquire = UpdateApplier.class.getDeclaredMethod("moveToPrivate", Path.class, Path.class);
            java.lang.reflect.Method recover = UpdateApplier.class.getDeclaredMethod("recoverFailedInstall",
                Path.class, Path.class, Path.class, Path.class, String.class, String.class, Path.class);
            acquire.setAccessible(true);
            recover.setAccessible(true);
            for (boolean same : new boolean[]{true, false}) {
                Path race = Files.createDirectory(root.resolve("actual-move-" + same));
                Path active = Files.write(race.resolve("GTNH-ClientTweaks-2.9-0.4.0.jar"), oldBytes);
                Path privateDir = Files.createDirectory(race.resolve("owned"));
                Path proof = Files.createLink(privateDir.resolve("original.proof"), active);
                Path held = privateDir.resolve("original.held");
                check(Files.isSameFile(active, proof), "Initial authorized identity matches");
                Files.move(active, race.resolve("original-preserved"));
                Files.write(active, same ? oldBytes : foreign);
                Path foreignProof = Files.createLink(race.resolve("foreign-proof"), active);
                acquire.invoke(null, active, held);
                check(Files.isSameFile(held, foreignProof) && !Files.isSameFile(held, proof),
                    "Actual private acquisition obtained the later independent file");
                check(!(Boolean) recover.invoke(null, active, held, proof, null, oldSha, newSha, privateDir)
                    && Files.isSameFile(active, foreignProof)
                    && java.util.Arrays.equals(same ? oldBytes : foreign, Files.readAllBytes(active)),
                    "Restore the actual foreign file without claiming ownership or update success");
            }
            Path dir = Files.createDirectory(root.resolve("abrupt"));
            Path active = Files.write(dir.resolve("GTNH-ClientTweaks-2.9-0.4.0.jar"), oldBytes);
            Path pending = Files.write(dir.resolve("GTNH-ClientTweaks-2.9-0.4.1.jar.pending"), newBytes);
            Path prior = Files.createLink(dir.resolve("prior"), active);
            String javaBin = java.nio.file.Paths.get(System.getProperty("java.home"), "bin",
                java.io.File.separatorChar == '\\' ? "java.exe" : "java").toString();
            Process halted = new ProcessBuilder(javaBin, "-Duser.home=" + root, "-Djava.io.tmpdir=" + root,
                "-cp", System.getProperty("java.class.path"), "VerifyUpdateFileSafety", "interrupt",
                active.toString(), pending.toString(), newSha).inheritIO().start();
            check(halted.waitFor(20, TimeUnit.SECONDS) && halted.exitValue() == 73,
                "A real child process must halt in the actual replacement gap");
            check(Files.notExists(active) && Files.isRegularFile(pending), "Interruption retains pending and may leave no active name");
            Path recovery = recoveryFolder(dir);
            String instructions = new String(Files.readAllBytes(recovery.resolve("RECOVERY.txt")), StandardCharsets.UTF_8);
            Path rollback = rollbackPath(active, oldBytes);
            check(Files.isSameFile(recovery.resolve("original.held"), prior)
                    && !Files.isSameFile(rollback, prior)
                    && oldSha.equals(sha256(Files.readAllBytes(rollback)))
                    && instructions.contains(active.getFileName().toString())
                    && instructions.contains(rollback.getFileName().toString())
                    && instructions.contains(oldSha), "Interrupted install retains explicit independent recovery material");
            Files.copy(rollback, active); // Follow recovery instructions without the mod running.
            check(oldSha.equals(sha256(Files.readAllBytes(active))) && Files.isRegularFile(rollback),
                "Manual file recovery restores verified JAR and retains backup");
        } finally { deleteTree(root); }
        System.out.println("Verified final update competition, ordinary rollback, actual interruption and manual recovery");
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
        if (!nativeRenameFixture(old.getParent())) return old;
        if (Files.isRegularFile(old, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && !Files.getFileStore(old.getParent()).equals(Files.getFileStore(old))) return old;
        return target;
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

    private static void testLongNameFallback() throws Exception {
        Path root = Files.createTempDirectory("ct-long-rename");
        try {
            if (!nativeRenameFixture(root)) return;
            int padding = 235-root.toString().length()-1;
            if (padding <= 0 || padding >= 255) return;
            char[] name = new char[padding];
            java.util.Arrays.fill(name, 'n');
            Path mods = Files.createDirectory(root.resolve(new String(name)));
            byte[] installed = buildDummyModJar("gtnhclienttweaks", "2.9-0.4.1");
            Path active = Files.write(mods.resolve("GTNH-ClientTweaks-2.9-0.4.0.jar"), installed);
            Path target = mods.resolve("GTNH-ClientTweaks-2.9-0.4.1.jar");
            Path unknown = Files.write(mods.resolve("foreign.txt"), new byte[]{9});
            boolean sameStore = Files.getFileStore(mods).equals(Files.getFileStore(active));
            java.lang.reflect.Method move = UpdateApplier.class.getDeclaredMethod("moveNameIfSupported", Path.class, Path.class, String.class);
            java.lang.reflect.Method restart = UpdateApplier.class.getDeclaredMethod("readyToRestart", Path.class, Path.class, String.class);
            move.setAccessible(true);
            restart.setAccessible(true);
            check((Boolean)move.invoke(null, active, target, sha256(installed)) == sameStore,
                "Optional long-path name correction must match strict native store proof");
            Path loaded = sameStore ? target : active;
            check(java.util.Arrays.equals(Files.readAllBytes(loaded),installed)
                    && Files.notExists(sameStore ? active : target)
                    && java.util.Arrays.equals(Files.readAllBytes(unknown),new byte[]{9})
                    && (Boolean)restart.invoke(null,active,target,sha256(installed)),
                "Long-path optional name fallback must preserve sole valid load path and unknown files");
            try (java.nio.file.DirectoryStream<Path> entries = Files.newDirectoryStream(mods, ".clienttweaks-volume-*")) {
                check(!entries.iterator().hasNext(), "Optional public name correction must not create volume probes");
            }
            System.out.println("Optional long-path name correction: raw store equals="+sameStore+"; verified sole safe load name");
        } finally { deleteTree(root); }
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
