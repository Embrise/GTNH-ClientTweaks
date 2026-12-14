package gtnhclienttweaks.ui;

import java.awt.Desktop;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared cross-platform helpers for opening local directories, release URLs,
 * and native OS file selection dialogs.
 */
final class DesktopActions {
    private DesktopActions() {}

    static boolean openDirectory(Path dir) {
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

    static boolean openUrl(String url) {
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) {
            return false;
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            } else {
                new ProcessBuilder(os.contains("mac") ? "open" : "xdg-open", url).start();
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    static Path chooseSaveZip(String suggestedFileName, Path initialDir) {
        String fileName = ensureZipSuffix(
            suggestedFileName == null || suggestedFileName.trim().isEmpty() ? "GTNH-Migration.zip" : suggestedFileName.trim());
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return chooseZipViaMacScript(true, fileName, initialDir);
        }
        if (!os.contains("win")) {
            Path linux = chooseZipViaLinuxTool(true, fileName, initialDir);
            if (linux != null || linuxDialogAvailable()) return linux;
        }
        Path selected = awtFileDialog("选择迁移包保存位置", FileDialog.SAVE, fileName, initialDir);
        if (selected == null) return null;
        return Paths.get(ensureZipSuffix(selected.toString())).toAbsolutePath().normalize();
    }

    static Path chooseOpenZip(Path initialDir) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return chooseZipViaMacScript(false, null, initialDir);
        }
        if (!os.contains("win")) {
            Path linux = chooseZipViaLinuxTool(false, null, initialDir);
            if (linux != null || linuxDialogAvailable()) return linux;
        }
        return awtFileDialog("选择迁移包 (.zip)", FileDialog.LOAD, "*.zip", initialDir);
    }

    private static Path awtFileDialog(String title, int mode, String fileFilterOrName, Path initialDir) {
        if (GraphicsEnvironment.isHeadless()) {
            throw new UnsupportedOperationException("无法打开系统文件窗口");
        }
        Frame owner = null;
        FileDialog dialog = null;
        try {
            owner = new Frame();
            owner.setType(Window.Type.UTILITY);
            owner.setUndecorated(true);
            owner.setAlwaysOnTop(true);
            owner.setBounds(0, 0, 0, 0);
            owner.setLocationRelativeTo(null);
            owner.setVisible(true);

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
            dialog.setVisible(true);

            String dir = dialog.getDirectory();
            String file = dialog.getFile();
            if (dir == null || file == null || file.trim().isEmpty()) return null;
            return Paths.get(dir, file).toAbsolutePath().normalize();
        } catch (UnsupportedOperationException e) {
            throw e;
        } catch (Throwable t) {
            throw new UnsupportedOperationException("无法打开系统文件窗口", t);
        } finally {
            if (dialog != null) dialog.dispose();
            if (owner != null) owner.dispose();
        }
    }

    private static Path chooseZipViaMacScript(boolean save, String suggestedFileName, Path initialDir) {
        StringBuilder script = new StringBuilder();
        if (save) {
            script.append("POSIX path of (choose file name with prompt \"选择迁移包保存位置\" default name \"")
                .append(escapeAppleScript(suggestedFileName)).append("\"");
            if (initialDir != null && Files.isDirectory(initialDir)) {
                script.append(" default location POSIX file \"").append(escapeAppleScript(initialDir.toString())).append("\"");
            }
            script.append(")");
        } else {
            script.append("POSIX path of (choose file with prompt \"选择迁移包 (.zip)\" of type {\"zip\", \"public.zip-archive\"}");
            if (initialDir != null && Files.isDirectory(initialDir)) {
                script.append(" default location POSIX file \"").append(escapeAppleScript(initialDir.toString())).append("\"");
            }
            script.append(")");
        }
        try {
            ProcessResult res = runProcess("osascript", "-e", script.toString());
            if (res.exitCode == 0 && !res.stdout.isEmpty()) {
                String path = save ? ensureZipSuffix(res.stdout) : res.stdout;
                return Paths.get(path).toAbsolutePath().normalize();
            }
            if (res.stderr.contains("-128") || res.stderr.toLowerCase(Locale.ROOT).contains("canceled")) {
                return null;
            }
        } catch (IOException ignored) {
        }
        throw new UnsupportedOperationException("无法打开系统文件窗口");
    }

    private static Path chooseZipViaLinuxTool(boolean save, String suggestedFileName, Path initialDir) {
        String init = initialDir != null && Files.isDirectory(initialDir)
            ? (save ? initialDir.resolve(suggestedFileName).toString() : initialDir.toString() + "/")
            : (save ? suggestedFileName : "");
        List<String[]> commands = new ArrayList<>();
        if (save) {
            if (!init.isEmpty()) {
                commands.add(new String[]{"zenity", "--file-selection", "--save", "--confirm-overwrite",
                    "--title=选择迁移包保存位置", "--filename=" + init, "--file-filter=ZIP 迁移包 (*.zip) | *.zip"});
                commands.add(new String[]{"kdialog", "--getsavefilename", init, "*.zip"});
            } else {
                commands.add(new String[]{"zenity", "--file-selection", "--save", "--confirm-overwrite",
                    "--title=选择迁移包保存位置", "--filename=" + suggestedFileName, "--file-filter=ZIP 迁移包 (*.zip) | *.zip"});
                commands.add(new String[]{"kdialog", "--getsavefilename", suggestedFileName, "*.zip"});
            }
        } else {
            commands.add(new String[]{"zenity", "--file-selection",
                "--title=选择迁移包 (.zip)", "--filename=" + init, "--file-filter=ZIP 迁移包 (*.zip) | *.zip"});
            commands.add(new String[]{"kdialog", "--getopenfilename", init.isEmpty() ? "." : init, "*.zip"});
        }
        for (String[] cmd : commands) {
            try {
                ProcessResult res = runProcess(cmd);
                if (res.exitCode == 0 && !res.stdout.isEmpty()) {
                    String path = save ? ensureZipSuffix(res.stdout) : res.stdout;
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
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        try (InputStream is = proc.getInputStream(); InputStream es = proc.getErrorStream()) {
            int n;
            while ((n = is.read(buf)) >= 0) out.write(buf, 0, n);
            while ((n = es.read(buf)) >= 0) err.write(buf, 0, n);
        }
        try {
            int code = proc.waitFor();
            return new ProcessResult(code,
                new String(out.toByteArray(), StandardCharsets.UTF_8).trim(),
                new String(err.toByteArray(), StandardCharsets.UTF_8).trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("等待系统文件窗口被中断", e);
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
