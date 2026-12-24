package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.pack.PackCatalog;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    private CustomConfigs() {}

    public static boolean supports(String path) {
        return path != null && FILES.contains(path);
    }

    private static boolean intRange(String v, int min, int max) {
        if (!ForgeConfig.isInt(v)) return false;
        long n = Long.parseLong(v);
        return n >= min && n <= max;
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

    private static Map<String, String> readScalars(byte[] data) {
        if (data == null || data.length == 0) return Collections.emptyMap();
        Map<String, String> found = new LinkedHashMap<>();
        return ForgeConfig.parse(data, null, found, null) != null ? found : null;
    }

    private static Map<String, String> sourceModified(String path, byte[] data, String version) {
        if (data == null || !PackCatalog.hasVersion(version) || !supports(path)) {
            return Collections.emptyMap();
        }
        Map<String, String> found = new LinkedHashMap<>();
        if (ForgeConfig.parse(data, (k, v) -> allowed(path, k, v), found, null) == null || found.isEmpty()) {
            return Collections.emptyMap();
        }
        return changes(path, version, found);
    }

    private static Map<String, String> changes(String path, String version, Map<String, String> found) {
        Map<String, String> modified = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : found.entrySet()) {
            String key = e.getKey();
            String val = e.getValue();
            String official = PackCatalog.defaultValue(path, version, key);
            if (official != null && !PackCatalog.sameValue(key, val, official)) {
                modified.put(key, val);
            }
        }
        return modified;
    }

    private static String shortLabel(String path) {
        return path.startsWith("config/") ? path.substring("config/".length()) : path;
    }

    public static void scan(DataSource src, List<MigrationItem> items, ScanCoverage coverage, SettingsSnapshot snapshot) {
        String ver = src.modpackVersion();
        MigrationItem.Category cat = MigrationItem.Category.CUSTOM_CFG;
        if (!PackCatalog.hasVersion(ver)) {
            coverage.record(cat, Status.BASELINE);
            return;
        }
        for (String path : FILES) {
            MigrationProgress.checkCancelled();
            if (!src.exists(path)) continue;
            byte[] data;
            try {
                data = snapshot.source(src, path);
            } catch (IOException e) {
                coverage.fileError(cat, path, Status.READ);
                continue;
            }
            Map<String, String> found = new LinkedHashMap<>();
            if (ForgeConfig.parse(data, (k, v) -> allowed(path, k, v), found, null) == null) {
                coverage.fileError(cat, path, Status.PARSE);
                continue;
            }
            if (found.isEmpty()) {
                if (coverage.status(cat) == Status.NONE) coverage.record(cat, Status.NO_KEYS);
                continue;
            }
            coverage.record(cat, Status.DEFAULTS);
            Map<String, String> modified = changes(path, ver, found);
            if (modified.isEmpty()) continue;
            String shortKey = shortLabel(path);
            MigrationItem item = MigrationItem.customCfg(path, shortKey,
                L10n.tr("gtnhclienttweaks.migration.customCfg.summary", modified.size()));
            item.files.add(path);
            items.add(item);
        }
    }

    public static String preview(DataSource src, MigrationItem item, Path game, String targetVersion,
            boolean exporting, SettingsSnapshot snapshot, ScanCoverage coverage) {
        item.filePreviews.clear();
        if (item.files.isEmpty()) return item.detailSummary;
        String path = item.files.get(0);
        try {
            byte[] source = snapshot.source(src, path);
            if (ForgeConfig.parse(source, null, null, null) == null) {
                coverage.fileError(item.category, path, Status.PARSE);
                return L10n.tr("gtnhclienttweaks.migration.personal.previewError", path);
            }
            Map<String, String> modified = sourceModified(path, source, src.modpackVersion());
            MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
            if (exporting) {
                for (Map.Entry<String, String> e : modified.entrySet()) {
                    String key = e.getKey();
                    String def = PackCatalog.defaultValue(path, src.modpackVersion(), key);
                    preview.changes.put(key, PersonalSettings.change(def, e.getValue()));
                }
                item.filePreviews.put(path, preview);
                return item.detailSummary;
            }
            byte[] target = snapshot.target(game, path);
            boolean absent = target == null || target.length == 0;
            Map<String, String> current = absent ? Collections.<String, String>emptyMap() : readScalars(target);
            if (current == null) {
                coverage.fileError(item.category, path, Status.PARSE);
                return L10n.tr("gtnhclienttweaks.migration.personal.previewError", path);
            }
            byte[] merged = apply(path, target, new LinkedHashMap<>(modified), new ArrayList<String>());
            Map<String, String> planned = merged == null ? Collections.<String, String>emptyMap() : readScalars(merged);
            if (planned == null) {
                coverage.fileError(item.category, path, Status.PARSE);
                return L10n.tr("gtnhclienttweaks.migration.personal.previewError", path);
            }
            boolean hasTargetVer = PackCatalog.hasVersion(targetVersion);
            for (Map.Entry<String, String> e : modified.entrySet()) {
                String key = e.getKey();
                String val = e.getValue();
                String before = current.get(key);
                String after = planned.get(key);
                if (before != null && PackCatalog.sameValue(key, before, val)) {
                    preview.same++;
                } else if (after != null && PackCatalog.sameValue(key, after, val)) {
                    preview.changes.put(key, PersonalSettings.change(before, val));
                    if (hasTargetVer && PackCatalog.defaultChanged(path, src.modpackVersion(), targetVersion, key)) {
                        String srcDef = PackCatalog.defaultValue(path, src.modpackVersion(), key);
                        String dstDef = PackCatalog.defaultValue(path, targetVersion, key);
                        preview.notes.put(key, L10n.tr("gtnhclienttweaks.migration.customCfg.defaultChanged",
                            PersonalSettings.displayValue(srcDef), PersonalSettings.displayValue(dstDef)));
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
            coverage.fileError(item.category, path, Status.READ);
            return L10n.tr("gtnhclienttweaks.migration.personal.previewError", path);
        }
    }

    private static Map<String,String> selected(MigrationItem item, byte[] source, String version) {
        Map<String,String> values = new LinkedHashMap<>(sourceModified(item.sourceRelDir, source, version));
        values.keySet().removeIf(key -> !item.includesRule(key));
        return values;
    }

    public static byte[] filter(MigrationItem item, byte[] source, String version) {
        return ForgeConfig.exportEntries(selected(item, source, version)).getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] merge(MigrationItem item, byte[] source, byte[] target, List<String> warnings, String version) {
        if (ForgeConfig.parse(source, null, null, null) == null) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnInvalidFile", shortLabel(item.sourceRelDir)));
            return target;
        }
        return apply(item.sourceRelDir, target, selected(item, source, version), warnings);
    }

    private static byte[] apply(String path, byte[] target, Map<String, String> values, List<String> warnings) {
        if (values.isEmpty()) return target;
        String label = shortLabel(path);
        if (target == null || target.length == 0) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnNoFile", label, values.size()));
            return target;
        }
        Map<String, String> existing = new LinkedHashMap<>();
        ForgeConfig.Result res = ForgeConfig.parse(target, null, existing, values);
        if (res == null) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnInvalidFile", label));
            return target;
        }
        values.keySet().removeAll(existing.keySet());
        if (!values.isEmpty()) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnSkippedKeys", label, values.size()));
        }
        return res.changed ? res.text.getBytes(StandardCharsets.UTF_8) : target;
    }
}
