package gtnhclienttweaks.ui.shared;

import gtnhclienttweaks.common.L10n;
import java.awt.Desktop;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import javax.swing.JFileChooser;
import javax.swing.UIManager;

/**
 * Shared cross-platform helpers for opening local directories, release URLs,
 * and native OS file selection dialogs.
 */
public final class DesktopActions {
    private DesktopActions() {}

    public static boolean openDirectory(Path dir) {
        try {
            Files.createDirectories(dir);
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir.toFile());
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String cmd = os.contains("win") ? "explorer.exe" : (os.contains("mac") ? "open" : "xdg-open");
            new ProcessBuilder(cmd, dir.toString()).start();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Validate a declared URL without resolving it, guessing its host, or launching anything. */
    public static URI safeHttpUri(String url) {
        if (url == null || url.length() > 2048 || url.codePoints().anyMatch(c -> c == 0xA7 || c == '\\'
                || Character.isISOControl(c) || Character.isWhitespace(c) || Character.isSpaceChar(c)
                || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE)) return null;
        try {
            URI uri = URI.create(url).parseServerAuthority();
            String scheme = uri.getScheme(), host = uri.getHost(), authority = uri.getRawAuthority();
            int port = uri.getPort();
            if (uri.isOpaque() || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    || host == null || authority == null || uri.getRawUserInfo() != null
                    || port < -1 || port == 0 || port > 65535 || authority.indexOf('%') >= 0
                    || !authority.equalsIgnoreCase(host + (port == -1 ? "" : ":" + port))) return null;
            // Do not pass encoded controls or backslashes to platform protocol handlers.
            if (url.toLowerCase(Locale.ROOT).matches(".*%(?:[01][0-9a-f]|7f|5c).*")) return null;
            return uri;
        } catch (IllegalArgumentException | java.net.URISyntaxException invalid) {
            return null;
        }
    }

    public static boolean openUrl(String url) {
        URI uri = safeHttpUri(url);
        if (uri == null) return false;
        String address = uri.toASCIIString();
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(uri);
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", address).start();
            } else {
                new ProcessBuilder(os.contains("mac") ? "open" : "xdg-open", address).start();
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static Path chooseSaveZip(String suggestedFileName, Path initialDir) {
        String fileName = ensureZipSuffix(
            suggestedFileName == null || suggestedFileName.trim().isEmpty() ? "GTNH-Migration.zip" : suggestedFileName.trim());
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return chooseZipViaMacScript(true, fileName, initialDir);
        }
        if (os.contains("win")) {
            try {
                Path chosen = chooseZipViaWindowsPowerShell(true, L10n.tr("gtnhclienttweaks.dialog.saveTitle"), fileName, initialDir);
                return chosen == null ? null : chosen.toAbsolutePath().normalize();
            } catch (IOException ignored) {
            }
        } else {
            Path linux = chooseZipViaLinuxTool(true, fileName, initialDir);
            if (linux != null || linuxDialogAvailable()) return linux;
        }
        Path selected = awtFileDialog(L10n.tr("gtnhclienttweaks.dialog.saveTitle"), FileDialog.SAVE, fileName, initialDir);
        if (selected == null) return null;
        return selected.toAbsolutePath().normalize();
    }

    public static Path chooseOpenZip(Path initialDir) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return chooseZipViaMacScript(false, null, initialDir);
        }
        if (os.contains("win")) {
            try {
                return chooseZipViaWindowsPowerShell(false, L10n.tr("gtnhclienttweaks.dialog.openTitle"), null, initialDir);
            } catch (IOException ignored) {
            }
        } else {
            Path linux = chooseZipViaLinuxTool(false, null, initialDir);
            if (linux != null || linuxDialogAvailable()) return linux;
        }
        return awtFileDialog(L10n.tr("gtnhclienttweaks.dialog.openTitle"), FileDialog.LOAD, "*.zip", initialDir);
    }

    public static Path chooseDirectory(Path initialDir) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String title = L10n.tr("gtnhclienttweaks.dialog.dirTitle");
        if (os.contains("mac")) {
            return chooseDirectoryViaMacScript(title, initialDir);
        }
        if (os.contains("win")) {
            try {
                return chooseDirectoryViaWindowsPowerShell(title, initialDir);
            } catch (IOException ignored) {
            }
        } else {
            Path linux = chooseDirectoryViaLinuxTool(title, initialDir);
            if (linux != null || linuxDialogAvailable()) return linux;
        }
        return swingDirectoryDialog(title, initialDir);
    }

    static String buildWindowsFolderDialogScript(String title, Path initialDir) {
        String safeTitle = title == null ? "" : title;
        String folderLabel = L10n.tr("gtnhclienttweaks.dialog.selectFolderLabel");
        if (folderLabel.trim().isEmpty()) folderLabel = "Select Folder";

        StringBuilder ps = new StringBuilder();
        ps.append("$ErrorActionPreference = 'Stop'\n");
        ps.append("[Console]::OutputEncoding = [System.Text.Encoding]::UTF8\n");
        ps.append("Add-Type -AssemblyName System.Windows.Forms\n");
        ps.append("Add-Type -AssemblyName System.Drawing\n");
        ps.append("[System.Windows.Forms.Application]::EnableVisualStyles()\n");
        ps.append("$owner = New-Object System.Windows.Forms.Form\n");
        ps.append("$owner.Text = '").append(escapePowerShellSingleQuoted(safeTitle)).append("'\n");
        ps.append("$owner.ShowInTaskbar = $true\n");
        ps.append("$owner.TopMost = $true\n");
        ps.append("$owner.Opacity = 0\n");
        ps.append("$owner.FormBorderStyle = [System.Windows.Forms.FormBorderStyle]::FixedSingle\n");
        ps.append("$owner.StartPosition = [System.Windows.Forms.FormStartPosition]::CenterScreen\n");
        ps.append("$owner.Size = New-Object System.Drawing.Size(1, 1)\n");
        ps.append("$d = New-Object System.Windows.Forms.OpenFileDialog\n");
        ps.append("$d.AutoUpgradeEnabled = $true\n");
        ps.append("$d.Title = '").append(escapePowerShellSingleQuoted(safeTitle)).append("'\n");
        ps.append("$d.ValidateNames = $false\n");
        ps.append("$d.CheckFileExists = $false\n");
        ps.append("$d.CheckPathExists = $true\n");
        ps.append("$d.RestoreDirectory = $true\n");
        ps.append("$d.FileName = '").append(escapePowerShellSingleQuoted(folderLabel)).append("'\n");
        if (initialDir != null && Files.isDirectory(initialDir)) {
            ps.append("$d.InitialDirectory = '")
                .append(escapePowerShellSingleQuoted(initialDir.toAbsolutePath().normalize().toString()))
                .append("'\n");
        }
        ps.append("try {\n");
        ps.append("  $owner.Show()\n");
        ps.append("  $owner.Activate()\n");
        ps.append("  $owner.BringToFront()\n");
        ps.append("  $res = $d.ShowDialog($owner)\n");
        ps.append("  if ($res -eq [System.Windows.Forms.DialogResult]::OK -and -not [string]::IsNullOrWhiteSpace($d.FileName)) {\n");
        ps.append("    $picked = $d.FileName\n");
        ps.append("    if (-not [System.IO.Directory]::Exists($picked)) {\n");
        ps.append("      $picked = [System.IO.Path]::GetDirectoryName($picked)\n");
        ps.append("    }\n");
        ps.append("    if (-not [string]::IsNullOrWhiteSpace($picked)) {\n");
        ps.append("      [Console]::Out.Write($picked)\n");
        ps.append("      exit 0\n");
        ps.append("    }\n");
        ps.append("  }\n");
        ps.append("  exit 2\n");
        ps.append("} catch {\n");
        ps.append("  [Console]::Error.Write($_.Exception.Message)\n");
        ps.append("  exit 3\n");
        ps.append("} finally {\n");
        ps.append("  if ($d -ne $null) { $d.Dispose() }\n");
        ps.append("  if ($owner -ne $null) { $owner.Dispose() }\n");
        ps.append("}\n");
        return ps.toString();
    }

    private static Path chooseDirectoryViaWindowsPowerShell(String title, Path initialDir) throws IOException {
        return runWindowsPowerShellDialog(buildWindowsFolderDialogScript(title, initialDir));
    }

    static String buildWindowsDialogScript(boolean save, String title, String suggestedFileName, Path initialDir) {
        String zipLabel = sanitizeFilterLabel(L10n.tr("gtnhclienttweaks.dialog.zipFilterLabel"));
        String allLabel = sanitizeFilterLabel(L10n.tr("gtnhclienttweaks.dialog.allFilesLabel"));
        String filter = zipLabel + " (*.zip)|*.zip|" + allLabel + " (*.*)|*.*";
        String safeTitle = title == null ? "" : title;

        StringBuilder ps = new StringBuilder();
        ps.append("$ErrorActionPreference = 'Stop'\n");
        ps.append("[Console]::OutputEncoding = [System.Text.Encoding]::UTF8\n");
        ps.append("Add-Type -AssemblyName System.Windows.Forms\n");
        ps.append("Add-Type -AssemblyName System.Drawing\n");
        ps.append("[System.Windows.Forms.Application]::EnableVisualStyles()\n");
        ps.append("$owner = New-Object System.Windows.Forms.Form\n");
        ps.append("$owner.Text = '").append(escapePowerShellSingleQuoted(safeTitle)).append("'\n");
        ps.append("$owner.ShowInTaskbar = $true\n");
        ps.append("$owner.TopMost = $true\n");
        ps.append("$owner.Opacity = 0\n");
        ps.append("$owner.FormBorderStyle = [System.Windows.Forms.FormBorderStyle]::FixedSingle\n");
        ps.append("$owner.StartPosition = [System.Windows.Forms.FormStartPosition]::CenterScreen\n");
        ps.append("$owner.Size = New-Object System.Drawing.Size(1, 1)\n");
        ps.append("$d = New-Object ").append(save
            ? "System.Windows.Forms.SaveFileDialog" : "System.Windows.Forms.OpenFileDialog").append('\n');
        ps.append("$d.AutoUpgradeEnabled = $true\n");
        ps.append("$d.Title = '").append(escapePowerShellSingleQuoted(safeTitle)).append("'\n");
        ps.append("$d.Filter = '").append(escapePowerShellSingleQuoted(filter)).append("'\n");
        ps.append("$d.DefaultExt = 'zip'\n");
        ps.append("$d.RestoreDirectory = $true\n");
        if (save) {
            ps.append("$d.AddExtension = $true\n");
            ps.append("$d.OverwritePrompt = $true\n");
            if (suggestedFileName != null && !suggestedFileName.isEmpty()) {
                ps.append("$d.FileName = '").append(escapePowerShellSingleQuoted(suggestedFileName)).append("'\n");
            }
        } else {
            ps.append("$d.CheckFileExists = $true\n");
            ps.append("$d.Multiselect = $false\n");
        }
        if (initialDir != null && Files.isDirectory(initialDir)) {
            ps.append("$d.InitialDirectory = '")
                .append(escapePowerShellSingleQuoted(initialDir.toAbsolutePath().normalize().toString()))
                .append("'\n");
        }
        ps.append("try {\n");
        ps.append("  $owner.Show()\n");
        ps.append("  $owner.Activate()\n");
        ps.append("  $owner.BringToFront()\n");
        ps.append("  $res = $d.ShowDialog($owner)\n");
        ps.append("  if ($res -eq [System.Windows.Forms.DialogResult]::OK -and -not [string]::IsNullOrWhiteSpace($d.FileName)) {\n");
        ps.append("    [Console]::Out.Write($d.FileName)\n");
        ps.append("    exit 0\n");
        ps.append("  }\n");
        ps.append("  exit 2\n");
        ps.append("} catch {\n");
        ps.append("  [Console]::Error.Write($_.Exception.Message)\n");
        ps.append("  exit 3\n");
        ps.append("} finally {\n");
        ps.append("  if ($d -ne $null) { $d.Dispose() }\n");
        ps.append("  if ($owner -ne $null) { $owner.Dispose() }\n");
        ps.append("}\n");
        return ps.toString();
    }

    private static Path chooseZipViaWindowsPowerShell(boolean save, String title, String suggestedFileName, Path initialDir)
            throws IOException {
        return runWindowsPowerShellDialog(buildWindowsDialogScript(save, title, suggestedFileName, initialDir));
    }

    private static Path runWindowsPowerShellDialog(String script) throws IOException {
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        ProcessResult res = runProcess(
            "powershell.exe",
            "-NoProfile",
            "-NonInteractive",
            "-WindowStyle", "Hidden",
            "-STA",
            "-ExecutionPolicy", "Bypass",
            "-EncodedCommand", encoded
        );
        if (res.exitCode == 0 && !res.stdout.isEmpty()) {
            return Paths.get(res.stdout).toAbsolutePath().normalize();
        }
        if (res.exitCode == 2) {
            return null;
        }
        throw new IOException(res.stderr.isEmpty() ? "PowerShell dialog exited with " + res.exitCode : res.stderr);
    }

    private static String sanitizeFilterLabel(String label) {
        return label == null ? "" : label.replace("|", " ").trim();
    }

    private static String escapePowerShellSingleQuoted(String value) {
        return value == null ? "" : value.replace("'", "''");
    }

    private static Path awtFileDialog(String title, int mode, String fileFilterOrName, Path initialDir) {
        if (GraphicsEnvironment.isHeadless()) {
            throw new UnsupportedOperationException(L10n.tr("gtnhclienttweaks.dialog.unavailable"));
        }
        Frame owner = null;
        FileDialog dialog = null;
        try {
            owner = new Frame(title);
            owner.setUndecorated(true);
            owner.setAlwaysOnTop(true);
            owner.setBounds(0, 0, 1, 1);
            owner.setLocationRelativeTo(null);
            owner.setVisible(true);
            owner.toFront();

            dialog = new FileDialog(owner, title, mode);
            if (initialDir != null && Files.isDirectory(initialDir)) {
                dialog.setDirectory(initialDir.toAbsolutePath().normalize().toString());
            }
            if (fileFilterOrName != null && !fileFilterOrName.isEmpty()) {
                dialog.setFile(fileFilterOrName);
            }
            if (mode == FileDialog.LOAD) {
                dialog.setFilenameFilter((dir, name) -> name != null && name.toLowerCase(Locale.ROOT).endsWith(".zip"));
            }
            dialog.setAlwaysOnTop(true);
            dialog.toFront();
            dialog.setVisible(true);

            String dir = dialog.getDirectory();
            String file = dialog.getFile();
            if (dir == null || file == null || file.trim().isEmpty()) return null;
            return Paths.get(dir, file).toAbsolutePath().normalize();
        } catch (UnsupportedOperationException e) {
            throw e;
        } catch (Throwable t) {
            throw new UnsupportedOperationException(L10n.tr("gtnhclienttweaks.dialog.unavailable"), t);
        } finally {
            if (dialog != null) dialog.dispose();
            if (owner != null) owner.dispose();
        }
    }

    private static Path swingDirectoryDialog(String title, Path initialDir) {
        if (GraphicsEnvironment.isHeadless()) {
            throw new UnsupportedOperationException(L10n.tr("gtnhclienttweaks.dialog.unavailable"));
        }
        Frame owner = null;
        try {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
            }
            owner = new Frame(title);
            owner.setUndecorated(true);
            owner.setAlwaysOnTop(true);
            owner.setBounds(0, 0, 1, 1);
            owner.setLocationRelativeTo(null);
            owner.setVisible(true);
            owner.toFront();

            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle(title);
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            chooser.setAcceptAllFileFilterUsed(false);
            if (initialDir != null && Files.isDirectory(initialDir)) {
                chooser.setCurrentDirectory(initialDir.toAbsolutePath().normalize().toFile());
            }
            int res = chooser.showOpenDialog(owner);
            if (res == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
                return chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
            }
            return null;
        } catch (UnsupportedOperationException e) {
            throw e;
        } catch (Throwable t) {
            throw new UnsupportedOperationException(L10n.tr("gtnhclienttweaks.dialog.unavailable"), t);
        } finally {
            if (owner != null) owner.dispose();
        }
    }

    private static Path chooseDirectoryViaMacScript(String title, Path initialDir) {
        StringBuilder script = new StringBuilder("POSIX path of (choose folder with prompt \"")
            .append(escapeAppleScript(title)).append("\"");
        if (initialDir != null && Files.isDirectory(initialDir)) {
            script.append(" default location POSIX file \"").append(escapeAppleScript(initialDir.toString())).append("\"");
        }
        script.append(")");
        try {
            ProcessResult res = runProcess("osascript", "-e", script.toString());
            if (res.exitCode == 0 && !res.stdout.isEmpty()) {
                return Paths.get(res.stdout).toAbsolutePath().normalize();
            }
            if (res.stderr.contains("-128") || res.stderr.toLowerCase(Locale.ROOT).contains("canceled")) {
                return null;
            }
        } catch (IOException ignored) {
        }
        throw new UnsupportedOperationException(L10n.tr("gtnhclienttweaks.dialog.unavailable"));
    }

    private static Path chooseDirectoryViaLinuxTool(String title, Path initialDir) {
        String init = initialDir != null && Files.isDirectory(initialDir) ? initialDir.toString() : "";
        List<String[]> commands = new ArrayList<>();
        commands.add(new String[]{"zenity", "--file-selection", "--directory", "--title=" + title, "--filename=" + init});
        commands.add(new String[]{"kdialog", "--getexistingdirectory", init.isEmpty() ? "." : init});
        for (String[] cmd : commands) {
            try {
                ProcessResult res = runProcess(cmd);
                if (res.exitCode == 0 && !res.stdout.isEmpty()) {
                    return Paths.get(res.stdout).toAbsolutePath().normalize();
                }
                if (res.exitCode == 1) return null;
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private static Path chooseZipViaMacScript(boolean save, String suggestedFileName, Path initialDir) {
        StringBuilder script = new StringBuilder();
        if (save) {
            script.append("POSIX path of (choose file name with prompt \"")
                .append(escapeAppleScript(L10n.tr("gtnhclienttweaks.dialog.saveTitle")))
                .append("\" default name \"")
                .append(escapeAppleScript(suggestedFileName)).append("\"");
            if (initialDir != null && Files.isDirectory(initialDir)) {
                script.append(" default location POSIX file \"").append(escapeAppleScript(initialDir.toString())).append("\"");
            }
            script.append(")");
        } else {
            script.append("POSIX path of (choose file with prompt \"")
                .append(escapeAppleScript(L10n.tr("gtnhclienttweaks.dialog.openTitle")))
                .append("\" of type {\"zip\", \"public.zip-archive\"}");
            if (initialDir != null && Files.isDirectory(initialDir)) {
                script.append(" default location POSIX file \"").append(escapeAppleScript(initialDir.toString())).append("\"");
            }
            script.append(")");
        }
        try {
            ProcessResult res = runProcess("osascript", "-e", script.toString());
            if (res.exitCode == 0 && !res.stdout.isEmpty()) {
                String path = res.stdout;
                return Paths.get(path).toAbsolutePath().normalize();
            }
            if (res.stderr.contains("-128") || res.stderr.toLowerCase(Locale.ROOT).contains("canceled")) {
                return null;
            }
        } catch (IOException ignored) {
        }
        throw new UnsupportedOperationException(L10n.tr("gtnhclienttweaks.dialog.unavailable"));
    }

    private static Path chooseZipViaLinuxTool(boolean save, String suggestedFileName, Path initialDir) {
        String init = initialDir != null && Files.isDirectory(initialDir)
            ? (save ? initialDir.resolve(suggestedFileName).toString() : initialDir.toString() + "/")
            : (save ? suggestedFileName : "");
        String saveTitle = L10n.tr("gtnhclienttweaks.dialog.saveTitle");
        String openTitle = L10n.tr("gtnhclienttweaks.dialog.openTitle");
        String filter = L10n.tr("gtnhclienttweaks.dialog.zipFilter");
        List<String[]> commands = new ArrayList<>();
        if (save) {
            String target = init.isEmpty() ? suggestedFileName : init;
            commands.add(new String[]{"zenity", "--file-selection", "--save", "--confirm-overwrite",
                "--title=" + saveTitle, "--filename=" + target, "--file-filter=" + filter});
            commands.add(new String[]{"kdialog", "--getsavefilename", target, "*.zip"});
        } else {
            commands.add(new String[]{"zenity", "--file-selection",
                "--title=" + openTitle, "--filename=" + init, "--file-filter=" + filter});
            commands.add(new String[]{"kdialog", "--getopenfilename", init.isEmpty() ? "." : init, "*.zip"});
        }
        for (String[] cmd : commands) {
            try {
                ProcessResult res = runProcess(cmd);
                if (res.exitCode == 0 && !res.stdout.isEmpty()) {
                    String path = res.stdout;
                    return Paths.get(path).toAbsolutePath().normalize();
                }
                if (res.exitCode == 1) return null;
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private static boolean linuxDialogAvailable() {
        for (String tool : new String[]{"zenity", "kdialog"}) {
            try {
                ProcessResult res = runProcess("which", tool);
                if (res.exitCode == 0 && !res.stdout.isEmpty()) return true;
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    private static String ensureZipSuffix(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".zip") ? path : path + ".zip";
    }

    private static String escapeAppleScript(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static ProcessResult runProcess(String... cmd) throws IOException {
        Process proc = new ProcessBuilder(cmd).start();
        try {
            proc.getOutputStream().close();
        } catch (IOException ignored) {
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread errThread = new Thread(() -> {
            byte[] errBuf = new byte[1024];
            try (InputStream es = proc.getErrorStream()) {
                int n;
                while ((n = es.read(errBuf)) >= 0) err.write(errBuf, 0, n);
            } catch (IOException ignored) {
            }
        }, "GTNH-Process-Stderr");
        errThread.setDaemon(true);
        errThread.start();
        byte[] buf = new byte[1024];
        try (InputStream is = proc.getInputStream()) {
            int n;
            while ((n = is.read(buf)) >= 0) out.write(buf, 0, n);
        }
        try {
            int code = proc.waitFor();
            errThread.join(1000L);
            return new ProcessResult(code,
                new String(out.toByteArray(), StandardCharsets.UTF_8).trim(),
                new String(err.toByteArray(), StandardCharsets.UTF_8).trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(L10n.tr("gtnhclienttweaks.dialog.interrupted"), e);
        }
    }

    private static final class ProcessResult {
        final int exitCode;
        final String stdout;
        final String stderr;

        ProcessResult(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }
    }
}
