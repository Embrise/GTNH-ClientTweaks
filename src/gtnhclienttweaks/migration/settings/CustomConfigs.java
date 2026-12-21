package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.DataSource;
import gtnhclienttweaks.migration.MigrationItem;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.pack.PackCatalog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opt-in migration of a curated allowlist of common singleplayer gameplay rules modified away
 * from the source pack defaults. Never scans arbitrary pack configs or mod-rewritten metadata.
 */
public final class CustomConfigs {
    private static final String POLLUTION = "config/GregTech/Pollution.cfg";
    private static final String GREGTECH = "config/GregTech/GregTech.cfg";
    private static final String AE2 = "config/AppliedEnergistics2/AppliedEnergistics2.cfg";
    private static final String THAUMCRAFT = "config/Thaumcraft.cfg";
    private static final String WARP_THEORY = "config/WarpTheory.cfg";
    private static final String SPICE_OF_LIFE = "config/SpiceOfLife.cfg";
    private static final String RANDOM_THINGS = "config/RandomThings.cfg";
    private static final String INFERNAL_MOBS = "config/InfernalMobs.cfg";

    private static final List<String> FILES = Collections.unmodifiableList(Arrays.asList(
        POLLUTION, GREGTECH, AE2, THAUMCRAFT, WARP_THEORY, SPICE_OF_LIFE, RANDOM_THINGS, INFERNAL_MOBS
    ));

    private static final Pattern KEY_LINE = Pattern.compile("^([BIDS]:(?:\"[^\"\\r\\n=]+\"|[^\\s=]+))=(.*)$");
    private static final Pattern FULL_KEY = Pattern.compile("^(.+)\\.([BIDS]:(?:\"[^\"\\r\\n=]+\"|[^\\s=]+))$");
    private static final Pattern SIMPLE_SECTION = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final Pattern INT_VALUE = Pattern.compile("^-?\\d+$");

    private CustomConfigs() {}

    public static boolean supports(String path) {
        return path != null && FILES.contains(path);
    }

    private static boolean intRange(String v, int min, int max) {
        if (!INT_VALUE.matcher(v).matches()) return false;
        try {
            long n = Long.parseLong(v);
            return n >= min && n <= max;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean doubleRange(String v, double min, double max) {
        try {
            double n = Double.parseDouble(v);
            return Double.isFinite(n) && n >= min && n <= max;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static boolean allowed(String path, String key, String v) {
        if (path == null || key == null || v == null) return false;
        boolean bool = "true".equals(v) || "false".equals(v);
        switch (path) {
            case POLLUTION:
                return bool && (key.equals("pollution.B:\"Activate Pollution\"")
                    || key.equals("pollution.B:furnacesPollute")
                    || key.equals("pollution.B:railcraftPollutes")
                    || key.equals("pollution.B:rocketsPollute")
                    || key.equals("pollution.B:pollutionBlockRecolor"));
            case GREGTECH:
                return bool && (key.matches("gregtech\\.machines\\.B:(machineExplosions|machineFireExplosions"
                    + "|machineRainExplosions|machineThunderExplosions|machineNonWrenchExplosions"
                    + "|machineFlammable|machineWireFire)")
                    || key.matches("gregtech\\.general\\.B:(enableCleanroom|timber|harderMobSpawner|lowGravProcessing)"));
            case AE2:
                return bool && key.equals("features.networkfeatures.B:Channels");
            case THAUMCRAFT:
                if (key.equals("general.B:wuss_mode") || key.equals("general.B:biome_taint_from_flux")) return bool;
                return key.equals("general.I:biome_taint_spread") && intRange(v, 0, 10000);
            case WARP_THEORY:
                return bool && (key.equals("general.B:wussMode") || key.equals("general.B:addWarpEffects"));
            case SPICE_OF_LIFE:
                return bool && key.equals(" main .B:food.modifier.enabled");
            case RANDOM_THINGS:
                if (key.equals("settings.B:BloodMoonNoSleep")) return bool;
                return key.equals("settings.D:BloodMoonChance") && doubleRange(v, 0.0, 1.0);
            case INFERNAL_MOBS:
                return key.matches("general\\.I:(elite|ultra|inferno)Rarity") && intRange(v, 1, 100000);
            default:
                return false;
        }
    }

    public static boolean valuesEqual(String key, String a, String b) {
        if (a == null || b == null) return a == b;
        if (a.equals(b)) return true;
        Matcher m = key == null ? null : FULL_KEY.matcher(key);
        char kind = (m != null && m.matches()) ? m.group(2).charAt(0) : 0;
        if (kind == 'I') {
            try {
                return Long.parseLong(a) == Long.parseLong(b);
            } catch (NumberFormatException ignored) {}
        } else if (kind == 'D') {
            try {
                return Double.parseDouble(a) == Double.parseDouble(b);
            } catch (NumberFormatException ignored) {}
        }
        return false;
    }

    private static boolean validScalar(char kind, String value) {
        switch (kind) {
            case 'B':
                return "true".equals(value) || "false".equals(value);
            case 'I':
                if (!INT_VALUE.matcher(value).matches()) return false;
                try {
                    Long.parseLong(value);
                    return true;
                } catch (NumberFormatException e) {
                    return false;
                }
            case 'D':
                try {
                    return Double.isFinite(Double.parseDouble(value));
                } catch (NumberFormatException e) {
                    return false;
                }
            case 'S':
                if (value.length() > 4096) return false;
                for (int i = 0; i < value.length(); i++) {
                    if (value.charAt(i) < 32) return false;
                }
                return true;
            default:
                return false;
        }
    }

    private static final class ParseResult {
        final String text;
        final boolean changed;

        ParseResult(String text, boolean changed) {
            this.text = text;
            this.changed = changed;
        }
    }

    private static ParseResult parse(byte[] data, Map<String, String> found, Map<String, String> replacements) {
        if (data == null || data.length == 0) return null;
        String rawText = new String(data, StandardCharsets.UTF_8);
        boolean bom = rawText.startsWith("\ufeff");
        String body = bom ? rawText.substring(1) : rawText;
        String[] lines = body.split("\n", -1);
        Deque<String> sections = new ArrayDeque<>();
        boolean inList = false;
        boolean changed = false;

        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String end = raw.endsWith("\r") ? "\r" : "";
            String line = raw.substring(0, raw.length() - end.length());
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            if (inList) {
                if (trimmed.equals(">")) inList = false;
                continue;
            }
            if (trimmed.endsWith("<") && trimmed.indexOf('=') < 0) {
                inList = true;
                continue;
            }
            if (trimmed.endsWith("{") && trimmed.indexOf('=') < 0) {
                String sec = trimmed.substring(0, trimmed.length() - 1).trim();
                if (sec.length() >= 2 && sec.charAt(0) == '"' && sec.charAt(sec.length() - 1) == '"') {
                    sec = sec.substring(1, sec.length() - 1);
                }
                if (sec.isEmpty() || sec.indexOf('.') >= 0 || sec.indexOf('"') >= 0) return null;
                sections.addLast(sec);
                continue;
            }
            if (trimmed.equals("}")) {
                if (sections.isEmpty()) return null;
                sections.removeLast();
                continue;
            }
            if (sections.isEmpty()) continue;
            Matcher m = KEY_LINE.matcher(trimmed);
            if (!m.matches()) continue;
            String rawKey = m.group(1);
            String rawVal = m.group(2).trim();
            if (!validScalar(rawKey.charAt(0), rawVal)) continue;
            String fullKey = String.join(".", sections) + "." + rawKey;
            if (found != null) found.put(fullKey, rawVal);
            if (replacements != null && replacements.containsKey(fullKey)) {
                String next = replacements.get(fullKey);
                if (next != null && validScalar(rawKey.charAt(0), next) && !valuesEqual(fullKey, rawVal, next)) {
                    int eq = line.indexOf('=');
                    if (eq >= 0) {
                        int valStart = eq + 1;
                        while (valStart < line.length() && Character.isWhitespace(line.charAt(valStart))) valStart++;
                        int valEnd = line.length();
                        while (valEnd > valStart && Character.isWhitespace(line.charAt(valEnd - 1))) valEnd--;
                        lines[i] = line.substring(0, valStart) + next + line.substring(valEnd) + end;
                        changed = true;
                    }
                }
            }
        }
        if (!sections.isEmpty() || inList) return null;
        if (!changed) return new ParseResult(rawText, false);
        return new ParseResult((bom ? "\ufeff" : "") + String.join("\n", lines), true);
    }

    private static Map<String, String> readScalars(byte[] data) {
        if (data == null || data.length == 0) return Collections.emptyMap();
        Map<String, String> found = new LinkedHashMap<>();
        return parse(data, found, null) != null ? found : Collections.<String, String>emptyMap();
    }

    private static Map<String, String> sourceModified(String path, byte[] data, String version) {
        if (data == null || !PackCatalog.hasVersion(version) || !supports(path)) {
            return Collections.emptyMap();
        }
        Map<String, String> found = readScalars(data);
        if (found.isEmpty()) return Collections.emptyMap();
        Map<String, String> modified = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : found.entrySet()) {
            String key = e.getKey();
            String val = e.getValue();
            if (!allowed(path, key, val)) continue;
            String official = PackCatalog.defaultValue(path, version, key);
            if (official != null && !valuesEqual(key, val, official)) {
                modified.put(key, val);
            }
        }
        return modified;
    }

    private static String shortLabel(String path) {
        return path.startsWith("config/") ? path.substring("config/".length()) : path;
    }

    private static String displayValue(String value) {
        if (value == null) return "—";
        if ("true".equals(value)) return L10n.tr("gtnhclienttweaks.migration.diff.on");
        if ("false".equals(value)) return L10n.tr("gtnhclienttweaks.migration.diff.off");
        return value;
    }

    public static void scan(DataSource src, List<MigrationItem> items) {
        String ver = src.modpackVersion();
        if (!PackCatalog.hasVersion(ver)) return;
        for (String path : FILES) {
            MigrationProgress.checkCancelled();
            if (!src.exists(path)) continue;
            byte[] data;
            try {
                data = src.readFile(path);
            } catch (IOException ignored) {
                continue;
            }
            Map<String, String> modified = sourceModified(path, data, ver);
            if (modified.isEmpty()) continue;
            String shortKey = shortLabel(path);
            MigrationItem item = MigrationItem.customCfg(path, shortKey,
                L10n.tr("gtnhclienttweaks.migration.customCfg.summary", modified.size()));
            item.files.add(path);
            items.add(item);
        }
    }

    public static String preview(DataSource src, MigrationItem item, Path game, String targetVersion, boolean exporting) {
        item.filePreviews.clear();
        if (item.files.isEmpty()) return item.detailSummary;
        String path = item.files.get(0);
        try {
            Map<String, String> modified = sourceModified(path, src.readFile(path), src.modpackVersion());
            MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
            if (exporting) {
                for (Map.Entry<String, String> e : modified.entrySet()) {
                    String key = e.getKey();
                    String def = PackCatalog.defaultValue(path, src.modpackVersion(), key);
                    preview.changes.put(key, displayValue(def) + " → " + displayValue(e.getValue()));
                }
                item.filePreviews.put(path, preview);
                return item.detailSummary;
            }
            Path file = game.resolve(path);
            boolean absent = !Files.exists(file) || Files.size(file) == 0;
            byte[] target = absent ? null : Files.readAllBytes(file);
            Map<String, String> current = absent ? Collections.<String, String>emptyMap() : readScalars(target);
            byte[] merged = apply(path, target, new LinkedHashMap<>(modified), new ArrayList<String>());
            Map<String, String> planned = merged == null ? Collections.<String, String>emptyMap() : readScalars(merged);
            boolean hasTargetVer = PackCatalog.hasVersion(targetVersion);
            for (Map.Entry<String, String> e : modified.entrySet()) {
                String key = e.getKey();
                String val = e.getValue();
                String before = current.get(key);
                String after = planned.get(key);
                if (before != null && valuesEqual(key, before, val)) {
                    preview.same++;
                } else if (after != null && valuesEqual(key, after, val)) {
                    preview.changes.put(key, displayValue(before) + " → " + displayValue(val));
                    if (hasTargetVer && PackCatalog.defaultChanged(path, src.modpackVersion(), targetVersion, key)) {
                        String srcDef = PackCatalog.defaultValue(path, src.modpackVersion(), key);
                        String dstDef = PackCatalog.defaultValue(path, targetVersion, key);
                        preview.notes.put(key, L10n.tr("gtnhclienttweaks.migration.customCfg.defaultChanged",
                            displayValue(srcDef), displayValue(dstDef)));
                    }
                } else {
                    preview.skipped++;
                }
            }
            item.filePreviews.put(path, preview);
            return preview.skipped == 0
                ? L10n.tr("gtnhclienttweaks.migration.personal.preview", preview.changes.size(), preview.same)
                : L10n.tr("gtnhclienttweaks.migration.personal.previewSkip", preview.changes.size(), preview.same, preview.skipped);
        } catch (IOException e) {
            return L10n.tr("gtnhclienttweaks.migration.personal.previewError", path);
        }
    }

    public static byte[] filter(String path, byte[] source, String version) {
        Map<String, String> modified = sourceModified(path, source, version);
        Map<String, List<String>> sections = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : modified.entrySet()) {
            String key = e.getKey();
            Matcher m = FULL_KEY.matcher(key);
            if (!m.matches()) continue;
            String section = m.group(1);
            String rawKey = m.group(2);
            sections.computeIfAbsent(section, k -> new ArrayList<String>()).add(rawKey + "=" + e.getValue());
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, List<String>> e : sections.entrySet()) {
            String[] parts = e.getKey().split("\\.");
            for (String part : parts) {
                boolean needsQuote = !SIMPLE_SECTION.matcher(part).matches();
                out.append(needsQuote ? "\"" + part + "\"" : part).append(" {\n");
            }
            for (String line : e.getValue()) out.append(line).append('\n');
            for (int i = 0; i < parts.length; i++) out.append("}\n");
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] merge(String path, byte[] source, byte[] target, List<String> warnings, String version) {
        Map<String, String> values = sourceModified(path, source, version);
        return apply(path, target, values, warnings);
    }

    private static byte[] apply(String path, byte[] target, Map<String, String> values, List<String> warnings) {
        if (values.isEmpty()) return target;
        String label = shortLabel(path);
        if (target == null || target.length == 0) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnNoFile", label, values.size()));
            return target;
        }
        Map<String, String> existing = new LinkedHashMap<>();
        ParseResult res = parse(target, existing, values);
        if (res == null) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnSkippedKeys", label, values.size()));
            return target;
        }
        values.keySet().removeAll(existing.keySet());
        if (!values.isEmpty()) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnSkippedKeys", label, values.size()));
        }
        return res.changed ? res.text.getBytes(StandardCharsets.UTF_8) : target;
    }
}
