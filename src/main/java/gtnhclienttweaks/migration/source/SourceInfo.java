package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.VersionRules;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Source metadata shared by local instances and migration archives. */
public final class SourceInfo {
    private SourceInfo() {}

    public static String normalizeUuid(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.length() == 32 && trimmed.matches("[0-9a-f]{32}")) {
            return trimmed.substring(0, 8) + "-" + trimmed.substring(8, 12) + "-"
                + trimmed.substring(12, 16) + "-" + trimmed.substring(16, 20) + "-"
                + trimmed.substring(20);
        }
        return trimmed;
    }

    public static final String MANIFEST_ENTRY = "gtnh-migration-manifest.json";
    public static final int MAX_NOTE_LENGTH = 160;
    private static final Pattern PACK_TITLE_VER = Pattern.compile(
        "(?i)(?:GT\\s*:?\\s*New\\s+Horizons|GTNH)\\s+v?(\\d+\\.\\d+(?:\\.\\d+)?(?:-[A-Za-z0-9.]+)?)");
    private static final Pattern PACK_FOLDER_VER = Pattern.compile(
        "(?i)(?:GT[_ -]*New[_ -]*Horizons|GTNH)[_ -]*v?(\\d+\\.\\d+(?:\\.\\d+)?(?:-[A-Za-z0-9.]+)?)");
    // These are pack versions, not the core mod's savedVersion or a launcher nickname.
    private static final String CONFIG_VERSION = "\\h*=\\h*v?(\\d+\\.\\d+\\.\\d+(?:-[A-Za-z0-9.]+)?)\\h*$";
    private static final Pattern DREAMCRAFT_VERSION = Pattern.compile(
        "(?m)^\\uFEFF?\\h*S:ModPackVersion" + CONFIG_VERSION);
    private static final Pattern DREAMCORE_VERSION = Pattern.compile(
        "(?m)^\\uFEFF?\\h*displayedModpackVersion" + CONFIG_VERSION);

    public static String normalizeNote(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        return cleaned.length() > MAX_NOTE_LENGTH ? cleaned.substring(0, MAX_NOTE_LENGTH).trim() : cleaned;
    }

    public static String readInstanceName(Path instanceDir, String fallback) {
        if (instanceDir == null) return fallback;
        String config = LauncherMetadata.metadata(instanceDir, 128 * 1024, "instance.cfg");
        for (String line : config.split("\r?\n")) {
            String raw = line.startsWith("\uFEFF") ? line.substring(1) : line;
            if (raw.startsWith("name=")) {
                String value = raw.substring(5).trim();
                if (!value.isEmpty()) return value;
            }
        }
        return fallback;
    }

    public static String readGameInstanceName(Path gameDir) {
        Path instanceDir = LauncherMetadata.isWrappedGame(gameDir) && gameDir.getParent() != null
            ? gameDir.getParent() : gameDir;
        Path name = gameDir.getFileName();
        String fallback = name == null ? "" : name.toString();
        // Retain the generic label for a shared game folder; do not substitute a Windows account name.
        if (!LauncherMetadata.isWrappedGame(gameDir)) return readInstanceName(gameDir, fallback);
        return readInstanceName(instanceDir, fallback);
    }

    public static String detectModpackVersion(Path gameDir, String windowTitle) {
        if (gameDir != null) {
            Path norm = gameDir.toAbsolutePath().normalize();
            String pack = extractPackVersion(LauncherMetadata.metadata(norm, 512 * 1024,
                "config", "GTNewHorizons", "dreamcraft.cfg"), DREAMCRAFT_VERSION);
            if (!pack.isEmpty()) return "GTNH " + pack;
            String displayed = extractPackVersion(LauncherMetadata.metadata(norm, 128 * 1024,
                "config", "DreamCoreMod.properties"), DREAMCORE_VERSION);
            if (!displayed.isEmpty()) return "GTNH " + displayed;
            String[] configCandidates = {
                "config/CustomMainMenu/mainmenu.json",
                "config/CustomMainMenu/menu.json",
                "config/itlt.cfg",
                "config/itlt/itlt.cfg",
                "config/betterloadingscreen/betterloadingscreen.cfg"
            };
            for (String rel : configCandidates) {
                String content = LauncherMetadata.metadata(norm, 512 * 1024, rel.split("/"));
                String ver = extractPackVersion(content, PACK_TITLE_VER);
                if (!ver.isEmpty()) return "GTNH " + ver;
            }
        }
        String fromTitle = extractPackVersion(windowTitle, PACK_TITLE_VER);
        if (!fromTitle.isEmpty()) return "GTNH " + fromTitle;
        if (gameDir != null) {
            Path game = gameDir.toAbsolutePath().normalize();
            Path instanceDir = LauncherMetadata.isWrappedGame(game) && game.getParent() != null ? game.getParent() : game;
            if (instanceDir.getFileName() != null) {
                String fromFolder = extractPackVersion(instanceDir.getFileName().toString(), PACK_FOLDER_VER);
                if (!fromFolder.isEmpty()) return "GTNH " + fromFolder;
                String inst = readInstanceName(instanceDir, "");
                String fromInst = extractPackVersion(inst, PACK_FOLDER_VER);
                if (!fromInst.isEmpty()) return "GTNH " + fromInst;
            }
        }
        return "";
    }

    private static String extractPackVersion(String text, Pattern pattern) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    public static String formatPackOrigin(String modpackVersion, String sourceInstance) {
        String ver = modpackVersion == null ? "" : modpackVersion.trim();
        String inst = sourceInstance == null ? "" : sourceInstance.trim();
        boolean genericInst = ".minecraft".equalsIgnoreCase(inst) || "minecraft".equalsIgnoreCase(inst);
        if (!ver.isEmpty() && (inst.isEmpty() || genericInst)) {
            return ver;
        }
        if (!ver.isEmpty() && !inst.isEmpty()) {
            String normVer = ver.replaceAll("\\s+", " ");
            String normInst = inst.replaceAll("\\s+", " ");
            return normVer.equalsIgnoreCase(normInst) ? ver : inst + " (" + ver + ")";
        }
        return !inst.isEmpty() ? inst : "";
    }

    public static boolean isNewerModVersion(String packModVersion, String currentModVersion) {
        VersionRules.Parsed pack = VersionRules.parseHistorical(packModVersion == null ? null : packModVersion.trim());
        VersionRules.Parsed current = VersionRules.parseHistorical(currentModVersion == null ? null : currentModVersion.trim());
        // Archive warnings compare the producing mod, including legacy archives without a track.
        return pack != null && current != null && pack.compareProductVersion(current) > 0;
    }
}
