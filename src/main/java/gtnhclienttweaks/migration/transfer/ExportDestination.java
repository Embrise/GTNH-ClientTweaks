package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.LocalPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Native export names and the overwrite decision shared by manual and dialog input. */
public final class ExportDestination {
    private ExportDestination() {}

    public static final int MAX_EXPORT_NAME_LENGTH = 180;
    public static String stripZipSuffix(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            return trimmed.substring(0, trimmed.length() - 4).trim();
        }
        return trimmed;
    }

    public static String exportFileNameError(String rawName) {
        String stem = stripZipSuffix(rawName);
        if (stem.isEmpty()) return L10n.tr("gtnhclienttweaks.migration.err.emptyExportName");
        if (!DataSource.portablePathSegment(stem)) {
            return L10n.tr("gtnhclienttweaks.migration.err.invalidExportName");
        }
        if ((stem + ".zip").length() > MAX_EXPORT_NAME_LENGTH) {
            return L10n.tr("gtnhclienttweaks.migration.err.exportNameTooLong", MAX_EXPORT_NAME_LENGTH);
        }
        return null;
    }

    public static String normalizeExportFileName(String rawName) {
        return stripZipSuffix(rawName) + ".zip";
    }

    public static String defaultExportFileName(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        String instName = SourceInfo.readInstanceName(norm.getParent(), "GTNH");
        String safeName = instName.replaceAll("[^a-zA-Z0-9._-]+", "_");
        if (safeName.isEmpty()) safeName = "GTNH";
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        return "GTNH-Migration-" + safeName + "-" + stamp + ".zip";
    }

    public static Path defaultExportPath(Path sourceGameDir) {
        Path norm = sourceGameDir.toAbsolutePath().normalize();
        return ClientTweaksPaths.packages(norm).resolve(defaultExportFileName(norm));
    }

    public static boolean hasZipSuffix(Path path) {
        return path.toString().toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    public static Path fromDialog(Path chosen) {
        if (chosen.getFileName() == null) return chosen;
        return hasZipSuffix(chosen) ? chosen : chosen.resolveSibling(chosen.getFileName() + ".zip");
    }

    public static Path fromName(Path parent, String name) {
        String fileName = normalizeExportFileName(name);
        return parent == null ? java.nio.file.Paths.get(fileName).toAbsolutePath().normalize() : parent.resolve(fileName);
    }

    /** A save dialog approves only the file it showed, never a later occupant of that path. */
    public record Replacement(Path path, Path realPath, Object key, FileTime created, FileTime modified, long bytes) {}

    public static Replacement approvedReplacement(Path chosen, Path normalized) {
        if (!chosen.equals(normalized)) return null;
        Path target = chosen.toAbsolutePath().normalize();
        try {
            if (target.getParent() == null) return null;
            LocalPaths.checkedPath(target.getParent(), target);
            var attrs = Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.isOther()) return null;
            return new Replacement(target, target.toRealPath(), attrs.fileKey(), attrs.creationTime(),
                attrs.lastModifiedTime(), attrs.size());
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
    }

    /** Pure name syntax for the editor: never probe a slow or disconnected destination while typing. */
    public static String validatePickedSyntax(Path candidate) {
        if (candidate.getFileName() == null) return L10n.tr("gtnhclienttweaks.migration.err.invalidExportName");
        return exportFileNameError(candidate.getFileName().toString());
    }

    // A dialog returns the exact path. Rebuilding it from a display stem would strip a second .zip.
    public static String validatePicked(Path candidate, Replacement approved) {
        String error = validatePickedSyntax(candidate);
        return error != null ? error : checkExisting(candidate, approved);
    }

    private static String checkExisting(Path candidate, Replacement approved) {
        boolean allowed = approved == null ? Files.notExists(candidate, LinkOption.NOFOLLOW_LINKS)
            : approved.equals(approvedReplacement(candidate, candidate));
        return allowed ? null : L10n.tr("gtnhclienttweaks.migration.exportExists");
    }

    /** Validate the exact entry, without rejecting an explicitly chosen linked parent directory. */
    static void checkWrite(Path source, Path target, Replacement approved) throws IOException {
        Path parent = target.getParent();
        if (parent == null || target.getFileName() == null
                || exportFileNameError(target.getFileName().toString()) != null)
            throw DataSource.invalid();
        if (target.startsWith(source)) LocalPaths.checkedPath(source, target);
        LocalPaths.checkedPath(parent, target);
        Path realSource = source.toRealPath();
        Path ancestor = parent;
        while (Files.notExists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            ancestor = ancestor.getParent();
            if (ancestor == null) throw DataSource.invalid();
        }
        Path realParent = ancestor.toRealPath().resolve(ancestor.relativize(parent));
        for (String folder : new String[]{"saves", "resourcepacks", "shaderpacks"}) {
            if (target.startsWith(source.resolve(folder)) || realParent.startsWith(realSource.resolve(folder)))
                throw DataSource.invalid();
        }
        if (realParent.startsWith(ClientTweaksPaths.backups(realSource)) ||
                realParent.startsWith(ClientTweaksPaths.temp(realSource))) throw DataSource.invalid();
        if (checkExisting(target, approved) != null)
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.exportExists"));
    }
}
