package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.migration.MigrationProgress;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/** Bounded, no-follow reads shared by source labels and launcher discovery. */
public final class LauncherMetadata {
    private LauncherMetadata() {}

    public static boolean isWrappedGame(Path game) {
        String name = name(game);
        return name.equalsIgnoreCase(".minecraft") || name.equalsIgnoreCase("minecraft");
    }

    public static String name(Path path) {
        return path == null || path.getFileName() == null ? "" : path.getFileName().toString();
    }

    /** Small launcher/pack metadata only. Refuse linked directories/files and growing oversized files. */
    public static String metadata(Path root, int maxBytes, String... parts) {
        return new MarkerReads().text(root, maxBytes, parts);
    }

    /** The absence of a marker and the inability to look for it are not the same result. */
    public static final class MarkerReads {
        private boolean incomplete;

        public boolean incomplete() { return incomplete; }
        public void markIncomplete() { incomplete = true; }

        public BasicFileAttributes get(Path path) {
            try {
                BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isSymbolicLink() && !attrs.isOther()) return attrs;
            } catch (NoSuchFileException | NotDirectoryException missing) {
                return null;
            } catch (IOException | SecurityException cannotRead) {
                // Unreadable is distinct from a marker that is absent.
            }
            incomplete = true;
            return null;
        }

        public boolean directory(Path path) {
            BasicFileAttributes attrs = get(path);
            return attrs != null && attrs.isDirectory();
        }

        public boolean regular(Path path) {
            BasicFileAttributes attrs = get(path);
            return attrs != null && attrs.isRegularFile();
        }

        public String text(Path root, int maxBytes, String... parts) {
            Path path = root;
            for (int i = 0; i < parts.length - 1; i++) {
                path = path.resolve(parts[i]);
                if (!directory(path)) return "";
            }
            path = path.resolve(parts[parts.length - 1]);
            BasicFileAttributes a = get(path);
            if (a == null || !a.isRegularFile()) return "";
            if (a.size() > maxBytes) { incomplete = true; return ""; }
            try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) != -1;) {
                    MigrationProgress.checkCancelled();
                    if (n > maxBytes - out.size()) { incomplete = true; return ""; }
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } catch (IOException | SecurityException cannotRead) {
                incomplete = true;
                return "";
            }
        }
    }
}
