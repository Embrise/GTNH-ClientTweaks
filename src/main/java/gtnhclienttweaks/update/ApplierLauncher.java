package gtnhclienttweaks.update;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.VersionRules;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** Locates Prism and launches the standalone replacement process without client UI dependencies. */
final class ApplierLauncher {
    static final boolean HAS_PROCESS_HANDLE = detectProcessHandle();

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

    static void launch(long pid, Path oldJar, String runningSha, String currentVersion,
                       Path pending, String pendingSha, Path target, boolean restart) throws IOException {
        VersionRules.Parsed current = VersionRules.parse(currentVersion);
        if (current == null || !current.isTrackedRelease()) throw new IOException("Invalid running release version");
        Path mods = oldJar.getParent();
        List<String> cmd = new ArrayList<>();
        cmd.add(resolveJavaExecutable());
        cmd.add("-cp");
        Path tempDir = extractApplierToTemp();

        cmd.add(tempDir.toString());
        cmd.add("gtnhclienttweaks.update.UpdateApplier");
        cmd.add(Long.toString(pid));
        cmd.add(oldJar.toString());
        cmd.add(pending == null ? "" : pending.toString());
        cmd.add(target.toString());
        cmd.add(pendingSha);
        cmd.add(pending == null ? "" : mods.resolve(PendingRecord.SIDECAR_NAME).toString());
        cmd.add(tempDir.toString());
        cmd.add(runningSha);
        cmd.add(current.jarFileName());
        String launcher = restart ? prismParent(mods) : null;
        if (launcher != null) cmd.add(launcher);
        try {
            new ProcessBuilder(cmd).start();
        } catch (IOException | RuntimeException e) {
            UpdateApplier.cleanupTempDir(tempDir);
            throw e;
        }
    }

    static Path extractApplierToTemp() throws IOException {
        Path tempDir = Files.createTempDirectory("gtnh-ct-updater");
        try {
            for (String resource : UpdateApplier.CLASS_RESOURCES) {
                Path output = tempDir.resolve(resource);
                Files.createDirectories(output.getParent());
                try (InputStream in = ApplierLauncher.class.getResourceAsStream("/" + resource)) {
                    if (in == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.missingApplier"));
                    Files.copy(in, output);
                }
            }
            // Carry explanatory localized text for manual recovery while the game is unavailable.
            try {
                Files.write(tempDir.resolve("recovery-guide.txt"),
                    L10n.tr("gtnhclienttweaks.update.recoveryGuide").getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE_NEW);
            } catch (IOException | RuntimeException unavailable) {
                // The helper has a complete English fallback.
            }
        } catch (IOException | RuntimeException e) {
            UpdateApplier.cleanupTempDir(tempDir);
            throw e;
        }
        return tempDir;
    }

    private static boolean detectProcessHandle() {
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
