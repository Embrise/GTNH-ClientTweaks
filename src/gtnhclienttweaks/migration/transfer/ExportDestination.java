package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/** Native export names and the overwrite decision shared by manual and dialog input. */
public final class ExportDestination {
    private ExportDestination() {}

    public static final int MAX_EXPORT_NAME_LENGTH = 180;
    private static final Pattern WIN_RESERVED_NAME = Pattern.compile(
        "(?i)^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?$");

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
        if (".".equals(stem) || "..".equals(stem) || stem.endsWith(".") || stem.endsWith(" ")) {
            return L10n.tr("gtnhclienttweaks.migration.err.invalidExportName");
        }
        for (int i = 0; i < stem.length(); i++) {
            char c = stem.charAt(i);
            if (c < 32 || "\\/:*?\"<>|".indexOf(c) >= 0) {
                return L10n.tr("gtnhclienttweaks.migration.err.invalidExportName");
            }
        }
        if (WIN_RESERVED_NAME.matcher(stem).matches()) {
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
        return hasZipSuffix(chosen) ? chosen : chosen.resolveSibling(chosen.getFileName() + ".zip");
    }

    public static Path fromName(Path parent, String name) {
        String fileName = normalizeExportFileName(name);
        return parent == null ? java.nio.file.Paths.get(fileName).toAbsolutePath().normalize() : parent.resolve(fileName);
    }

    public static Path approvedReplacement(Path chosen, Path normalized) {
        return chosen.equals(normalized) && Files.isRegularFile(chosen) ? chosen : null;
    }

    public static String validateName(String name, Path parent) {
        String error = exportFileNameError(name);
        if (error != null || parent == null) return error;
        return checkExisting(fromName(parent, name), null);
    }

    // A dialog returns the exact path. Rebuilding it from a display stem would strip a second .zip.
    public static String validatePicked(Path candidate, Path approved) {
        String error = exportFileNameError(candidate.getFileName().toString());
        return error != null ? error : checkExisting(candidate, approved);
    }

    private static String checkExisting(Path candidate, Path approved) {
        return !candidate.equals(approved) && Files.exists(candidate)
            ? L10n.tr("gtnhclienttweaks.migration.exportExists") : null;
    }

    public static long size(Path target) {
        try {
            return Files.size(target);
        } catch (IOException ignored) {
            return 0L;
        }
    }
}
