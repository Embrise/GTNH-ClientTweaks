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
            if (pid > 0L) {
                waitForParentExit(pid, 60_000L);
            }
            Path oldJar = Paths.get(args[1]);
            Path pendingJar = Paths.get(args[2]);
            Path newJar = Paths.get(args[3]);
            String expectedSha256 = args[4];
            Path sidecar = args[5].isEmpty() ? null : Paths.get(args[5]);
            applyNow(oldJar, pendingJar, newJar, expectedSha256, sidecar, 60_000L);
        } finally {
            cleanupTempDir(tempDir);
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

        Path oldBackup = oldJar != null
            ? oldJar.resolveSibling(oldJar.getFileName().toString() + ".old")
            : null;
        boolean movedOld = false;

        if (oldJar != null && Files.exists(oldJar)
            && !oldJar.toAbsolutePath().normalize().equals(pendingJar.toAbsolutePath().normalize())) {
            long deadline = System.currentTimeMillis() + Math.max(0L, lockWaitMs);
            while (true) {
                try {
                    Files.move(oldJar, oldBackup, StandardCopyOption.REPLACE_EXISTING);
                    movedOld = true;
                    break;
                } catch (IOException e) {
                    if (System.currentTimeMillis() >= deadline) {
                        return false;
                    }
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }
        }

        try {
            if (newJar.getParent() != null) {
                Files.createDirectories(newJar.getParent());
            }
            Files.move(pendingJar, newJar, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            if (movedOld && oldBackup != null && Files.exists(oldBackup)) {
                try {
                    Files.move(oldBackup, oldJar, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                }
            }
            return false;
        }

        if (oldBackup != null) {
            try { Files.deleteIfExists(oldBackup); } catch (IOException ignored) {}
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

    private static void waitForParentExit(long pid, long timeoutMs) {
        try {
            Class<?> phClass = Class.forName("java.lang.ProcessHandle");
            Method ofMethod = phClass.getMethod("of", long.class);
            Object opt = ofMethod.invoke(null, pid);
            Class<?> optClass = Class.forName("java.util.Optional");
            boolean present = ((Boolean) optClass.getMethod("isPresent").invoke(opt)).booleanValue();
            if (!present) return;
            Object handle = optClass.getMethod("get").invoke(opt);
            Method isAlive = phClass.getMethod("isAlive");
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                boolean alive = ((Boolean) isAlive.invoke(handle)).booleanValue();
                if (!alive) return;
                Thread.sleep(250L);
            }
        } catch (Throwable ignored) {
        }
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
