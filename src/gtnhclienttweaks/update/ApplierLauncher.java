package gtnhclienttweaks.update;

import gtnhclienttweaks.L10n;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Locates Prism and launches the standalone replacement process without client UI dependencies. */
final class ApplierLauncher {
    private ApplierLauncher() {}

    // Trust only the actual parent executable. Never search PATH or run a launcher from instance metadata.
    static String prismParent(Path activeModsDir) {
        try {
            Class<?> handle = Class.forName("java.lang.ProcessHandle");
            Object current = handle.getMethod("current").invoke(null);
            Object parent = ((java.util.Optional<?>) handle.getMethod("parent").invoke(current)).orElse(null);
            if (parent == null) return null;
            Object info = handle.getMethod("info").invoke(parent);
            Object command = Class.forName("java.lang.ProcessHandle$Info").getMethod("command").invoke(info);
            String executable = (String) ((java.util.Optional<?>) command).orElse(null);
            return UpdateApplier.prismCommand(activeModsDir, executable) == null ? null : executable;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    static void launch(long pid, Path oldJar, Path pendingJarPath, String pendingSha256,
                       Path activeModsDir, boolean restart) throws IOException {
        Path tempDir = extractApplierToTemp();
        String javaBin = resolveJavaExecutable();
        String pendName = pendingJarPath.getFileName().toString();
        String finalName = pendName.endsWith(".pending")
            ? pendName.substring(0, pendName.length() - ".pending".length())
            : pendName;
        Path newJar = activeModsDir.resolve(finalName);
        Path sidecar = activeModsDir.resolve(UpdateManager.SIDECAR_NAME);

        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin);
        cmd.add("-cp");
        cmd.add(tempDir.toString());
        cmd.add("gtnhclienttweaks.update.UpdateApplier");
        cmd.add(Long.toString(pid));
        cmd.add(oldJar.toString());
        cmd.add(pendingJarPath.toString());
        cmd.add(newJar.toString());
        cmd.add(pendingSha256);
        cmd.add(sidecar.toString());
        cmd.add(tempDir.toString());
        String launcher = restart ? prismParent(activeModsDir) : null;
        if (launcher != null) cmd.add(launcher);
        new ProcessBuilder(cmd).start();
    }

    static Path extractApplierToTemp() throws IOException {
        Path tempDir = Files.createTempDirectory("gtnh-ct-updater");
        Path pkgDir = tempDir.resolve("gtnhclienttweaks/update");
        Files.createDirectories(pkgDir);
        try (InputStream in = ApplierLauncher.class.getResourceAsStream("/gtnhclienttweaks/update/UpdateApplier.class")) {
            if (in == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.missingApplier"));
            Files.copy(in, pkgDir.resolve("UpdateApplier.class"), StandardCopyOption.REPLACE_EXISTING);
        }
        return tempDir;
    }

    static boolean hasProcessHandle() {
        try {
            Class.forName("java.lang.ProcessHandle", false, null);
            return true;
        } catch (ClassNotFoundException | LinkageError | SecurityException ignored) {
            return false;
        }
    }

    private static String resolveJavaExecutable() {
        String javaHome = System.getProperty("java.home");
        if (javaHome != null && !javaHome.isEmpty()) {
            Path bin = Paths.get(javaHome, "bin");
            for (String candidate : new String[]{"javaw.exe", "java.exe", "java"}) {
                Path p = bin.resolve(candidate);
                if (Files.isRegularFile(p)) return p.toString();
            }
        }
        return "java";
    }

    static long currentPid() {
        try {
            String runtimeName = ManagementFactory.getRuntimeMXBean().getName();
            int at = runtimeName.indexOf('@');
            if (at > 0) return Long.parseLong(runtimeName.substring(0, at));
        } catch (RuntimeException ignored) {
        }
        return -1L;
    }
}
