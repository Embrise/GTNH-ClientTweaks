package gtnhclienttweaks.update;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.FileStore;
import java.nio.file.FileSystems;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Zero-dependency standalone helper extracted to a temp directory so it can wait for the
 * Minecraft JVM to exit and safely swap the mod JAR without holding any lock inside mods/.
 */
public final class UpdateApplier {
    private UpdateApplier() {}

    public static void main(String[] args) {
        run(args, 60_000L);
    }

    // The wait budget is independently testable without waiting a minute.
    private static void run(String[] args, long parentWaitMs) {
        if (args == null || args.length < 9) return;
        Path tempDir = Paths.get(args[6]);
        try {
            long pid = parseLongSafe(args[0]);
            if (!args[2].isEmpty()) {
                try {
                    if (args[5].isEmpty()) return;
                    recordAttempt(Paths.get(args[5]), Paths.get(args[1]), args[7], Paths.get(args[2]), args[4]);
                } catch (IOException | RuntimeException invalid) {
                    return;
                }
            }
            if (pid <= 0L || !waitForParentExit(pid, parentWaitMs)) return;
            ProcessBuilder launcher = applyAndPlanRestart(args);
            if (launcher != null) {
                try {
                    launcher.inheritIO().start();
                } catch (IOException | SecurityException ignored) {
                    // Installation succeeded. Leave the new JAR in place for manual launch.
                }
            }
        } finally {
            cleanupTempDir(tempDir);
        }
    }

    // Bounded identity record, independent of the client and untouched JAR/rollback bytes.
    static Path failurePath(Path sidecar) {
        return sidecar.toAbsolutePath().normalize().resolveSibling(sidecar.getFileName() + ".attempt");
    }

    private static String attemptIdentity(Path active, String runningSha, Path pending, String sha) {
        if (active == null || pending == null || runningSha == null || sha == null
            || !runningSha.matches("[0-9a-fA-F]{64}") || !sha.matches("[0-9a-fA-F]{64}")) return null;
        if (!active.toAbsolutePath().normalize().getParent().equals(pending.toAbsolutePath().normalize().getParent()))
            return null;
        String pendingName = pending.getFileName().toString();
        if (!pendingName.matches("GTNH-ClientTweaks-[A-Za-z0-9._-]+[.]jar[.]pending") || pendingName.contains(".."))
            return null;
        return runningSha.toLowerCase(Locale.ROOT) + "\n" + pendingName + "\n" + sha.toLowerCase(Locale.ROOT);
    }

    static void recordAttempt(Path sidecar, Path active, String runningSha, Path pending, String sha)
            throws IOException {
        String identity = attemptIdentity(active, runningSha, pending, sha);
        if (identity == null || identity.length() > 1024 || sidecar == null
            || !sidecar.toAbsolutePath().normalize().getParent().equals(active.toAbsolutePath().normalize().getParent()))
            throw new IOException("Invalid update attempt identity");
        Path record = failurePath(sidecar);
        Path staged = Files.createTempFile(record.getParent(), "gtnh-attempt-", ".tmp");
        try {
            Files.write(staged, identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Files.move(staged, record, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    static boolean previousFailure(Path sidecar, Path active, String runningSha, Path pending, String sha) {
        String identity = attemptIdentity(active, runningSha, pending, sha);
        Path record = failurePath(sidecar);
        try {
            if (Files.notExists(record, LinkOption.NOFOLLOW_LINKS)) return false;
            if (identity == null || !Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)
                || Files.size(record) > 4096) return true;
            String saved = readAttempt(record);
            if (saved == null) return true;
            return identity.equals(saved);
        } catch (IOException | SecurityException ignored) {
            // An unreadable existing attempt cannot authorize another automatic install.
            return true;
        }
    }

    static void clearMatchingAttempt(Path sidecar, Path pending, String sha) {
        Path record = failurePath(sidecar);
        try {
            String saved = readAttempt(record);
            if (saved != null && saved.endsWith("\n" + pending.getFileName() + "\n" + sha.toLowerCase(Locale.ROOT)))
                Files.deleteIfExists(record);
        } catch (IOException | RuntimeException ignored) {}
    }

    private static String readAttempt(Path record) throws IOException {
        if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS) || Files.size(record) > 4096) return null;
        String saved;
        try (InputStream in = Files.newInputStream(record)) {
            byte[] bytes = new byte[4097];
            int count = 0, n;
            while (count < bytes.length && (n = in.read(bytes, count, bytes.length - count)) > 0) count += n;
            if (count > 4096) return null;
            saved = new String(bytes, 0, count, java.nio.charset.StandardCharsets.UTF_8);
        }
        // Recognize the earlier four-line record without depending on its obsolete active filename.
        String[] lines = saved.split("\n", -1);
        if (lines.length == 4) saved = lines[1] + "\n" + lines[2] + "\n" + lines[3];
        if (!saved.matches("[0-9a-f]{64}\nGTNH-ClientTweaks-[A-Za-z0-9._-]+[.]jar[.]pending\n[0-9a-f]{64}")
                || saved.contains("..")) return null;
        return saved;
    }

    private static ProcessBuilder applyAndPlanRestart(String[] args) {
        Path oldJar = Paths.get(args[1]);
        if (args[2].isEmpty()) {
            // A previous updater already installed the bytes at the old path.
            syncName(oldJar, Paths.get(args[3]), args[7]);
            return null;
        }
        Path pendingJar = Paths.get(args[2]);
        Path newJar = Paths.get(args[3]);
        String expectedSha256 = args[4];
        Path sidecar = args[5].isEmpty() ? null : Paths.get(args[5]);
        if (!install(oldJar, pendingJar, newJar, expectedSha256, sidecar, 60_000L, () -> {}, args[7], args[8])) return null;
        return args.length == 10 && readyToRestart(oldJar, newJar, expectedSha256)
            ? prismCommand(oldJar.getParent(), args[9]) : null;
    }

    // Extracted alone. A custom name or another compatibility track is never a rename candidate.
    static boolean standardNames(Path active, Path target) {
        String line = standardTrack(active);
        return line != null && line.equals(standardTrack(target));
    }

    // This helper is extracted as one class, so it deliberately has no mod
    // dependencies. Its filename grammar is covered by the shared version tests.
    private static String standardTrack(Path file) {
        String name = file.getFileName().toString();
        if (name.length() > "GTNH-ClientTweaks-".length() + 100 + ".jar".length()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
            "GTNH-ClientTweaks-(\\d+\\.\\d+(?:\\.\\d+)?)-(\\d+)\\.(\\d+)\\.(\\d+)"
                + "(?:-(?:pre|beta|rc)([1-9]\\d*))?(?:-dev([1-9]\\d*))?\\.jar").matcher(name);
        if (!m.matches()) return null;
        try {
            for (String part : m.group(1).split("\\."))
                Integer.parseInt(part);
            for (int i = 2; i <= 6; i++)
                if (m.group(i) != null) Integer.parseInt(m.group(i));
        } catch (NumberFormatException invalid) {
            return null;
        }
        return m.group(1);
    }

    private static void syncName(Path active, Path target, String sha) {
        if (active.equals(target) || active.getParent() == null || !active.getParent().equals(target.getParent())
                || !standardNames(active, target)) return;
        // Windows sharing violations may surface as a generic FileSystemException.
        // Only the helper waits. A later exit can retry if the installed JAR remains locked.
        int retries = java.io.File.separatorChar == '\\' ? 12 : 0;
        while (true) {
            try {
                if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return;
                moveNameIfSupported(active, target, sha);
                return;
            } catch (java.nio.file.AtomicMoveNotSupportedException | java.nio.file.FileAlreadyExistsException
                    | java.nio.file.NoSuchFileException stop) {
                return;
            } catch (java.nio.file.FileSystemException busy) {
                if (retries-- == 0) return;
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } catch (IOException | SecurityException ignored) {
                return;
            }
        }
    }

    /**
     * Optional filename correction requires a single, native no-replace rename.
     * The verified standard Windows implementation on a same-volume NTFS directory
     * uses MoveFileEx with flags=0 for a plain move; ATOMIC_MOVE instead uses
     * REPLACE_EXISTING. Do not apply the former assumption to other providers.
     */
    private static boolean moveNameIfSupported(Path active, Path target, String sha) throws IOException {
        if (java.io.File.separatorChar != '\\'
                || active.getFileSystem() != FileSystems.getDefault()
                || target.getFileSystem() != FileSystems.getDefault()
                || !"sun.nio.fs.WindowsFileSystemProvider".equals(active.getFileSystem().provider().getClass().getName())
                || !active.isAbsolute() || !active.normalize().equals(active)
                || !target.isAbsolute() || !target.normalize().equals(target)
                || active.getParent() == null || !active.getParent().equals(target.getParent())
                || !standardNames(active, target)) return false;
        Path parent = active.getParent();
        String drive = parent.getRoot().toString();
        if (!drive.matches("[A-Za-z]:\\\\")
                || !parent.toRealPath().equals(parent)
                || !Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS)
                || !active.toRealPath().equals(active)) return false;
        FileStore store = Files.getFileStore(parent);
        if (!"NTFS".equalsIgnoreCase(store.type()) || !store.equals(Files.getFileStore(active))) return false;
        // Same parent on the same real volume: no cross-volume copy/delete fallback.
        // Revalidate the active bytes after the real path/store checks. No replace
        // option: the native filesystem rejects an intervening target creator.
        if (!matchesSha256(active, sha)) return false;
        Files.move(active, target);
        return true;
    }

    private static boolean readyToRestart(Path active, Path target, String sha) {
        try {
            Path old = active.toAbsolutePath().normalize(), advertised = target.toAbsolutePath().normalize();
            if (old.equals(advertised)) return matchesSha256(old, sha);
            // A competing standard name remains untouched. A successful byte swap
            // alone cannot authorize restarting a game with two possible load paths.
            return (matchesSha256(old, sha) && Files.notExists(advertised, LinkOption.NOFOLLOW_LINKS))
                || (matchesSha256(advertised, sha) && Files.notExists(old, LinkOption.NOFOLLOW_LINKS));
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    // This class is extracted alone. Recheck the same layout after the game has released its files.
    static ProcessBuilder prismCommand(Path mods, String executable) {
        if (mods == null || executable == null) return null;
        try {
            Path binary = Paths.get(executable);
            if (!binary.isAbsolute() || !Files.isRegularFile(binary) || !Files.isExecutable(binary)) return null;
            String name = binary.getFileName().toString();
            if (!"prismlauncher.exe".equalsIgnoreCase(name) && !"prismlauncher".equalsIgnoreCase(name)) return null;
            if (!mods.isAbsolute() || !mods.endsWith("mods")) return null;
            Path game = mods.getParent();
            if (!game.endsWith(".minecraft") && !game.endsWith("minecraft")) return null;
            Path instance = game.getParent();
            if (instance == null || !Files.isRegularFile(instance.resolve("instance.cfg"))) return null;
            Path instances = instance.getParent();
            if (instances == null || !instances.endsWith("instances")) return null;
            String id = instance.getFileName().toString();
            if (id.startsWith("-") || id.trim().isEmpty() || id.contains("\"")) return null;
            Path root = instances.getParent();
            Path config = root.resolve("prismlauncher.cfg");
            if (!Files.isRegularFile(config) || Files.size(config) > 1024 * 1024) return null;
            for (String line : Files.readAllLines(config, java.nio.charset.StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                if ("InstanceDir".equals(key) && !root.resolve(value).normalize().equals(instances)) return null;
                if ("AdditionalInstanceDirs".equals(key) && !value.isEmpty() && !"[]".equals(value)) return null;
            }
            return new ProcessBuilder(binary.toString(), "--dir", root.toString(), "--launch", id)
                .directory(root.toFile());
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    public static boolean applyNow(
        Path oldJar,
        Path pendingJar,
        Path newJar,
        String expectedSha256,
        Path sidecar,
        long lockWaitMs
    ) {
        return applyNow(oldJar, pendingJar, newJar, expectedSha256, sidecar, lockWaitMs, () -> {});
    }

    static boolean applyNow(Path oldJar, Path pendingJar, Path newJar, String expectedSha256,
                            Path sidecar, long lockWaitMs, Runnable afterBackup) {
        return install(oldJar, pendingJar, newJar, expectedSha256, sidecar, lockWaitMs, afterBackup, null, null);
    }

    private static boolean install(Path oldJar, Path pendingJar, Path newJar, String expectedSha256,
                                   Path sidecar, long lockWaitMs, Runnable afterBackup,
                                   String runningSha, String backupName) {
        if (pendingJar == null || newJar == null || !Files.isRegularFile(pendingJar, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try {
            String actualSha = sha256Hex(pendingJar);
            if (expectedSha256 == null || !actualSha.equalsIgnoreCase(expectedSha256.trim())) {
                return false;
            }
        } catch (IOException e) {
            return false;
        }

        // Commit at the existing path first. Renaming is independent of installation.
        if (oldJar == null) return false;
        Path active = oldJar.toAbsolutePath().normalize();
        Path pending = pendingJar.toAbsolutePath().normalize();
        Path advertised = newJar.toAbsolutePath().normalize();
        if (!Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS) || active.equals(pending)
            || !active.getParent().equals(pending.getParent())
            || !active.getParent().equals(advertised.getParent())
            || (!active.equals(advertised) && !Files.notExists(advertised, LinkOption.NOFOLLOW_LINKS))) return false;
        try {
            String oldSha = sha256Hex(active);
            if (runningSha != null && !oldSha.equals(runningSha)) return false;
            // Even a custom or stale active name gets a rollback labelled with the actual version.
            if (backupName == null) backupName = active.getFileName().toString();
            else if (!backupName.matches("GTNH-ClientTweaks-[A-Za-z0-9._-]+[.]jar")
                    || backupName.contains("..")) return false;
            Path backup = active.resolveSibling(backupName + "." + oldSha + ".rollback");
            boolean reuse = !Files.notExists(backup, LinkOption.NOFOLLOW_LINKS);
            if (!reuse) {
                Path staged = Files.createTempFile(active.getParent(), "gtnh-rollback-", ".tmp");
                try {
                    Files.copy(active, staged, StandardCopyOption.REPLACE_EXISTING);
                    if (!oldSha.equals(sha256Hex(staged))) return false;
                    publishRollback(staged, backup);
                } finally {
                    Files.deleteIfExists(staged);
                }
            }
            if (!matchesSha256(backup, oldSha)) return false;
            // A repeat installation can reuse a verified backup. Keep it among the newest three.
            if (reuse) Files.setLastModifiedTime(backup, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
            afterBackup.run();
            long deadline = System.currentTimeMillis() + Math.max(0L, lockWaitMs);
            while (true) {
                try {
                    if (!Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS)
                            || !Files.isRegularFile(pending, LinkOption.NOFOLLOW_LINKS)
                            || !oldSha.equals(sha256Hex(active)) || !sha256Hex(pending).equalsIgnoreCase(expectedSha256.trim())
                            || (!active.equals(advertised) && !Files.notExists(advertised, LinkOption.NOFOLLOW_LINKS))) return false;
                    // The old copy may have changed during the exit handoff or a Windows sharing retry.
                    // A verified copy must still be present at the actual replacement boundary.
                    if (!matchesSha256(backup, oldSha)) return false;
                    Files.move(pending, active, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    break;
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    return false;
                } catch (IOException e) {
                    if (System.currentTimeMillis() >= deadline) return false;
                    Thread.sleep(250L);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException e) {
            return false;
        }

        syncName(active, advertised, expectedSha256.trim());
        if (sidecar != null) {
            try {
                Files.deleteIfExists(sidecar);
                Files.deleteIfExists(failurePath(sidecar));
            } catch (IOException | SecurityException ignored) {}
        }
        return true;
    }

    private static void publishRollback(Path staged, Path backup) throws IOException {
        // ATOMIC_MOVE without REPLACE_EXISTING can still replace a competing file. Create
        // a link to our independently copied old bytes instead, never overwrite an existing path.
        try {
            Files.createLink(backup, staged);
        } catch (java.nio.file.FileAlreadyExistsException competing) {
            // The caller verifies the actual existing file and digest before any swap.
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            throw new IOException("Cannot safely publish the update rollback", unavailable);
        }
    }

    private static boolean matchesSha256(Path file, String sha) throws IOException {
        return sha != null && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
            && sha256Hex(file).equalsIgnoreCase(sha.trim());
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (RuntimeException e) {
            return -1L;
        }
    }

    private static boolean waitForParentExit(long pid, long timeoutMs) {
        try {
            Class<?> phClass = Class.forName("java.lang.ProcessHandle");
            Method ofMethod = phClass.getMethod("of", long.class);
            Object opt = ofMethod.invoke(null, pid);
            Class<?> optClass = Class.forName("java.util.Optional");
            boolean present = ((Boolean) optClass.getMethod("isPresent").invoke(opt)).booleanValue();
            if (!present) return true;
            Object handle = optClass.getMethod("get").invoke(opt);
            Method isAlive = phClass.getMethod("isAlive");
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                boolean alive = ((Boolean) isAlive.invoke(handle)).booleanValue();
                if (!alive) return true;
                Thread.sleep(250L);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
        }
        return false;
    }

    private static String sha256Hex(Path file) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buf = new byte[8192];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buf)) >= 0) {
                md.update(buf, 0, n);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    static void cleanupTempDir(Path tempDir) {
        if (tempDir == null) return;
        try {
            Path updateDir = tempDir.resolve("gtnhclienttweaks/update");
            Files.deleteIfExists(updateDir.resolve("UpdateApplier.class"));
            Files.deleteIfExists(updateDir);
            Files.deleteIfExists(tempDir.resolve("gtnhclienttweaks"));
            Files.deleteIfExists(tempDir);
        } catch (IOException ignored) {
        }
    }
}
