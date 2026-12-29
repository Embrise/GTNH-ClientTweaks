package gtnhclienttweaks.common;

import java.io.IOException;
import java.nio.file.*;
import java.util.Objects;

/** Prove the actual volume before native no-replace or atomic tree moves. */
public final class WindowsVolume {
    private WindowsVolume() {}

    public static boolean same(Path probeDirectory, Path other) throws IOException {
        FileStore first = Files.getFileStore(probeDirectory), second = Files.getFileStore(other);
        if (first.equals(second)) return true;
        // OpenJDK Windows paths spanning the long-path threshold may report the
        // same actual drive as D: and \\?\D:. Never equate names alone.
        if (java.io.File.separatorChar != '\\'
                || !nativePath(probeDirectory) || !nativePath(other)
                || !ordinaryDirectory(probeDirectory)) return false;
        Path targetDirectory = Files.isDirectory(other, LinkOption.NOFOLLOW_LINKS) ? other : other.getParent();
        if (targetDirectory == null || !ordinaryDirectory(targetDirectory)
                || !other.toRealPath().equals(other)
                || (!Files.isDirectory(other, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(other, LinkOption.NOFOLLOW_LINKS))) return false;
        String drive = probeDirectory.getRoot().toString();
        if (!drive.matches("[A-Za-z]:\\\\") || !probeDirectory.getRoot().equals(other.getRoot())
                || !"NTFS".equalsIgnoreCase(first.type()) || !"NTFS".equalsIgnoreCase(second.type())
                || !first.name().equals(second.name()) || !alternateDriveRoots(drive, first.toString(), second.toString()))
            return false;
        try {
            Object serial = first.getAttribute("volume:vsn");
            if (!(serial instanceof Number) || !Objects.equals(serial, second.getAttribute("volume:vsn"))) return false;
        } catch (UnsupportedOperationException unavailable) { return false; }

        // A native hard link is the decisive same-volume evidence: CREATE_LINK
        // cannot overwrite or link across separate volumes. Never link user data.
        Path anchor = Files.createTempFile(probeDirectory, ".clienttweaks-volume-", ".tmp");
        Path link = targetDirectory.resolve(anchor.getFileName().toString() + ".link");
        boolean madeLink = false;
        try {
            if (!ordinaryDirectory(probeDirectory) || !ordinaryDirectory(targetDirectory) || !emptyOrdinary(anchor))
                throw new IOException("Volume probe path changed");
            Files.createLink(link, anchor);
            madeLink = true;
            if (!ownedLink(probeDirectory, targetDirectory, anchor, link))
                throw new IOException("Volume link identity changed");
            Files.delete(link);
            madeLink = false;
            if (!ordinaryDirectory(probeDirectory) || !emptyOrdinary(anchor))
                throw new IOException("Volume probe path changed");
            Files.delete(anchor);
            return true;
        } catch (IOException | RuntimeException unavailable) {
            // If the link is still demonstrably ours, remove only that entry.
            // Any uncertain empty probe stays for manual inspection / owner cleanup.
            if (madeLink) {
                try {
                    if (ownedLink(probeDirectory, targetDirectory, anchor, link)) Files.delete(link);
                } catch (IOException | RuntimeException preserve) { }
            }
            System.err.println("[GTNH-ClientTweaks] Same-volume proof unavailable; an empty .clienttweaks-volume-* probe may remain.");
            return false;
        }
    }

    private static boolean nativePath(Path path) {
        return path.isAbsolute() && path.normalize().equals(path) && path.getRoot() != null
            && path.getFileSystem() == FileSystems.getDefault()
            && "sun.nio.fs.WindowsFileSystemProvider".equals(path.getFileSystem().provider().getClass().getName());
    }

    private static boolean ordinaryDirectory(Path path) throws IOException {
        return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && path.toRealPath().equals(path);
    }

    private static boolean emptyOrdinary(Path path) throws IOException {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.toRealPath().equals(path)
            && Files.size(path) == 0;
    }

    private static boolean ownedLink(Path probeDirectory, Path targetDirectory, Path anchor, Path link) throws IOException {
        return ordinaryDirectory(probeDirectory) && ordinaryDirectory(targetDirectory)
            && emptyOrdinary(anchor) && emptyOrdinary(link) && Files.isSameFile(anchor, link);
    }

    static boolean alternateDriveRoots(String drive, String first, String second) {
        String dos = "(" + drive.substring(0, 2) + ")";
        String extended = "(\\\\?\\" + drive.substring(0, 2) + ")";
        return (first.endsWith(dos) && second.equals(first.substring(0, first.length()-dos.length()) + extended))
            || (second.endsWith(dos) && first.equals(second.substring(0, second.length()-dos.length()) + extended));
    }
}
