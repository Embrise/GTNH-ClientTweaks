package gtnhclienttweaks.testing;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Test-only real link creation: never substitute a junction for a file symlink. */
public final class LinkFixtures {
    private LinkFixtures() {}

    public static boolean create(Path alias, Path target) throws Exception {
        return create(alias, target, Files.isDirectory(target));
    }

    public static boolean create(Path alias, Path target, boolean directory) throws Exception {
        try {
            Files.createSymbolicLink(alias, target);
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            if (directory && Files.isDirectory(target) && System.getProperty("os.name", "").startsWith("Windows")) {
                // Directory junctions need no developer symlink privilege.
                Process process = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                    alias.toString(), target.toString()).redirectErrorStream(true).start();
                try (InputStream in = process.getInputStream()) {
                    byte[] buffer = new byte[1024];
                    while (in.read(buffer) != -1) {}
                }
                if (process.waitFor() == 0) return true;
            }
            System.out.println("Link fixture unavailable (" + alias.getFileName() + ", "
                + unavailable.getClass().getSimpleName() + ")");
            return false;
        }
    }
}
