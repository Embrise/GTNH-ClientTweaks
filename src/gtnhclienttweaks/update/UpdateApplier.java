package gtnhclienttweaks.update;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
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
        if (args == null || args.length < 7) return;
        Path tempDir = Paths.get(args[6]);
        try {
            long pid = parseLongSafe(args[0]);
            if (pid <= 0L || !waitForParentExit(pid, 60_000L)) return;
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

    private static ProcessBuilder applyAndPlanRestart(String[] args) {
        Path oldJar = Paths.get(args[1]);
        Path pendingJar = Paths.get(args[2]);
        Path newJar = Paths.get(args[3]);
        String expectedSha256 = args[4];
        Path sidecar = args[5].isEmpty() ? null : Paths.get(args[5]);
        if (!applyNow(oldJar, pendingJar, newJar, expectedSha256, sidecar, 60_000L)) return null;
        return args.length == 8 ? prismCommand(oldJar.getParent(), args[7]) : null;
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
        if (pendingJar == null || newJar == null || !Files.isRegularFile(pendingJar)) {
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

        // Keep the launcher-visible filename unchanged: there must never be a gap
        // without a JAR, nor a window with both versions discoverable by Forge.
        if (oldJar == null) return false;
        Path active = oldJar.toAbsolutePath().normalize();
        Path pending = pendingJar.toAbsolutePath().normalize();
        Path advertised = newJar.toAbsolutePath().normalize();
        if (!Files.isRegularFile(active) || active.equals(pending)
            || !active.getParent().equals(pending.getParent())
            || !active.getParent().equals(advertised.getParent())
            || (!active.equals(advertised) && Files.exists(advertised))) return false;
        try {
            String oldSha = sha256Hex(active);
            Path backup = active.resolveSibling(active.getFileName() + "." + oldSha + ".rollback");
            if (!Files.exists(backup)) {
                Path staged = Files.createTempFile(active.getParent(), "gtnh-rollback-", ".tmp");
                try {
                    Files.copy(active, staged, StandardCopyOption.REPLACE_EXISTING);
                    if (!oldSha.equals(sha256Hex(staged))) return false;
                    Files.move(staged, backup, StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(staged);
                }
            }
            if (!oldSha.equals(sha256Hex(backup))) return false;
            afterBackup.run();
            long deadline = System.currentTimeMillis() + Math.max(0L, lockWaitMs);
            while (true) {
                try {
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

        if (sidecar != null) {
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
        }
        return true;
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

    private static void cleanupTempDir(Path tempDir) {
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
