package gtnhclienttweaks.migration.discovery;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Finds ready, fixed Windows drive-letter roots without walking any filesystem. */
final class LocalScanVolumes {
    private static final String SCRIPT = "$ErrorActionPreference = 'Stop'; "
        + "foreach ($drive in [IO.DriveInfo]::GetDrives()) { "
        + "if ($drive.DriveType -eq [IO.DriveType]::Fixed -and $drive.IsReady) { "
        + "[Console]::WriteLine($drive.Name) } }";

    private LocalScanVolumes() {}

    static List<Path> fixedRoots() throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            throw new IOException("Full local-drive discovery is only supported on Windows");
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new IOException("Local drive discovery cancelled");
        }
        String systemRoot = System.getenv("SystemRoot");
        if (systemRoot == null || systemRoot.isEmpty()) {
            throw new IOException("Windows system directory is unavailable");
        }
        Path executable = Paths.get(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        if (!executable.isAbsolute() || !Files.isRegularFile(executable)) {
            throw new IOException("Windows PowerShell is unavailable");
        }
        String encoded = Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_16LE));
        Process process = new ProcessBuilder(executable.toString(), "-NoLogo", "-NoProfile",
            "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encoded)
            .redirectErrorStream(true).start();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                throw new IOException("Local drive discovery timed out");
            }
            if (process.exitValue() != 0) {
                throw new IOException("Windows could not enumerate ready local drives");
            }
            Set<Path> roots = new LinkedHashSet<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                process.getInputStream(), StandardCharsets.US_ASCII))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new IOException("Local drive discovery cancelled");
                    }
                    if (!line.matches("[A-Za-z]:\\\\") || roots.size() >= 26) {
                        throw new IOException("Unexpected Windows drive discovery output");
                    }
                    roots.add(Paths.get(line.toUpperCase(Locale.ROOT)));
                }
            }
            return new ArrayList<>(roots);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Local drive discovery cancelled", e);
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
