package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

import static gtnhclienttweaks.migration.settings.PersonalSettings.OPTIONS;
import static gtnhclienttweaks.migration.settings.PersonalSettings.invalidConfig;

/** Reads the native resource pack order and filters it against the target installation. */
public final class ResourcePackOrder {
    private ResourcePackOrder() {}

    static final String RESOURCE_PACKS = "resourcePacks";

    /** Pack order shares options.txt with preferences and must obey the same target check. */
    public static boolean previewPackOrder(Path game, SettingsSnapshot snapshot, ScanCoverage coverage) {
        try {
            if (!invalidConfig(OPTIONS, snapshot.target(game, OPTIONS))) return true;
            coverage.fileError(Category.PACKS, OPTIONS, Status.PARSE);
        } catch (IOException failure) {
            coverage.fileError(Category.PACKS, OPTIONS, Status.READ);
        }
        return false;
    }

    public static boolean isValidPackName(String name) {
        return name != null && !name.isEmpty() && !name.equals(".") && !name.equals("..")
            && name.indexOf('/') < 0 && name.indexOf('\\') < 0
            && name.indexOf('\0') < 0 && name.indexOf('\r') < 0 && name.indexOf('\n') < 0;
    }

    static List<String> parseResourcePacks(String raw) {
        if (raw == null) return null;
        try {
            List<Object> arr = MiniJson.asArray(MiniJson.parse(raw));
            if (arr == null) return null;
            Set<String> unique = new LinkedHashSet<>();
            for (Object entry : arr) {
                if (entry instanceof String) {
                    String name = (String) entry;
                    if (isValidPackName(name)) unique.add(name);
                }
            }
            return new ArrayList<>(unique);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Filter a parsed native order by packs actually available after the selected import. */
    public static final class PackOrderResult {
        public final List<String> kept;
        public final int missing;
        public final List<String> missingNames;

        private PackOrderResult(List<String> kept, List<String> missingNames) {
            this.kept = Collections.unmodifiableList(kept);
            this.missingNames = Collections.unmodifiableList(missingNames);
            this.missing = missingNames.size();
        }

        public int requested() { return kept.size() + missing; }
        public boolean canApply() { return !kept.isEmpty(); }
        public boolean matchesTarget(List<String> current) { return canApply() && kept.equals(current); }
    }

    public static PackOrderResult resolvePackOrder(List<String> sourceOrder, Set<String> available) {
        List<String> kept = new ArrayList<>(), missing = new ArrayList<>();
        for (String name : sourceOrder) {
            if (available != null && available.contains(name)) kept.add(name);
            else missing.add(name);
        }
        return new PackOrderResult(kept, missing);
    }

    public static Set<String> availablePacks(Set<String> existing, List<MigrationItem> items) {
        Set<String> available = new HashSet<>(existing);
        for (MigrationItem item : items)
            if (item.selected() && item.category == Category.PACKS) available.add(MigrationItem.packName(item.sourceKey));
        return available;
    }

    public static PackOrderResult packOrderResult(MigrationItem order, List<MigrationItem> items) {
        return resolvePackOrder(order.packSequence().active(), availablePacks(order.packSequence().targetExisting(), items));
    }

    public static String previewPackOrder(MigrationItem order, List<MigrationItem> items) {
        PackOrderResult result = packOrderResult(order, items);
        if (!result.canApply()) return L10n.tr("gtnhclienttweaks.migration.packOrder.previewNone", result.missing);
        if (result.missing != 0)
            return L10n.tr("gtnhclienttweaks.migration.packOrder.previewPartial", result.kept.size(), result.requested(), result.missing);
        return L10n.tr(result.matchesTarget(order.packSequence().targetActive()) ? "gtnhclienttweaks.migration.packOrder.previewSame"
            : "gtnhclienttweaks.migration.packOrder.previewAll", result.kept.size());
    }

    static String formatResourcePacks(List<String> packs) {
        return MiniJson.toJson(packs, false);
    }

    static List<String> readResourcePacks(byte[] data) {
        if (data == null || data.length == 0 || invalidConfig(OPTIONS, data)) return Collections.emptyList();
        String text = new String(data, StandardCharsets.UTF_8);
        for (String raw : text.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) continue;
            int sep = line.indexOf(':');
            if (sep < 1) continue;
            if (RESOURCE_PACKS.equals(line.substring(0, sep).trim())) {
                List<String> parsed = parseResourcePacks(line.substring(sep + 1).trim());
                return parsed != null ? parsed : Collections.emptyList();
            }
        }
        return Collections.emptyList();
    }

    public static List<String> readResourcePacks(DataSource src, SettingsSnapshot snapshot) {
        if (src == null || !src.exists(OPTIONS)) return Collections.emptyList();
        try {
            return readResourcePacks(snapshot.source(src, OPTIONS));
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    public static List<String> readResourcePacks(Path gameDir, SettingsSnapshot snapshot) {
        if (gameDir == null) return Collections.emptyList();
        try {
            return readResourcePacks(snapshot.target(gameDir, OPTIONS));
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

}
