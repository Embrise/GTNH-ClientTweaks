package gtnhclienttweaks.migration;

import gtnhclienttweaks.common.ModVersion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
    public static String normalizeNote(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        return cleaned.length() > MAX_NOTE_LENGTH ? cleaned.substring(0, MAX_NOTE_LENGTH).trim() : cleaned;
    }

    public static String readInstanceName(Path instanceDir, String fallback) {
        if (instanceDir == null) return fallback;
        Path cfg = instanceDir.resolve("instance.cfg");
        if (Files.isRegularFile(cfg)) {
            try {
                for (String line : Files.readAllLines(cfg, StandardCharsets.UTF_8)) {
                    if (line.startsWith("name=")) {
                        String v = line.substring(5).trim();
                        if (!v.isEmpty()) return v;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return fallback;
    }

    public static String detectModpackVersion(Path gameDir, String windowTitle) {
        if (gameDir != null) {
            Path norm = gameDir.toAbsolutePath().normalize();
            String[] configCandidates = {
                "config/CustomMainMenu/mainmenu.json",
                "config/CustomMainMenu/menu.json",
                "config/itlt.cfg",
                "config/itlt/itlt.cfg",
                "config/betterloadingscreen/betterloadingscreen.cfg"
            };
            for (String rel : configCandidates) {
                Path candidate = norm.resolve(rel);
                if (!Files.isRegularFile(candidate)) continue;
                try {
                    if (Files.size(candidate) > 512L * 1024L) continue;
                    String content = new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
                    String ver = extractPackVersion(content, PACK_TITLE_VER);
                    if (!ver.isEmpty()) return "GTNH " + ver;
                } catch (IOException ignored) {
                }
            }
        }
        String fromTitle = extractPackVersion(windowTitle, PACK_TITLE_VER);
        if (!fromTitle.isEmpty()) return "GTNH " + fromTitle;
        if (gameDir != null) {
            Path parent = gameDir.toAbsolutePath().normalize().getParent();
            if (parent != null) {
                String folderName = parent.getFileName() != null ? parent.getFileName().toString() : "";
                String fromFolder = extractPackVersion(folderName, PACK_FOLDER_VER);
                if (!fromFolder.isEmpty()) return "GTNH " + fromFolder;
                String inst = readInstanceName(parent, "");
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
        String pack = packModVersion == null ? "" : packModVersion.trim();
        String current = currentModVersion == null ? "" : currentModVersion.trim();
        if (pack.isEmpty() || current.isEmpty()) return false;
        try {
            return ModVersion.compareVersion(pack, current) > 0;
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
