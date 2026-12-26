package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.common.L10n;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Value types and summary reports used by migration scanning, UI selection, and import/export.
 */
public final class MigrationItem {
    public enum Category {
        GAME("gtnhclienttweaks.migration.cat.game", 0x82dcff),
        KEYS("gtnhclienttweaks.migration.cat.keys", 0x82dcff),
        TWEAKS("gtnhclienttweaks.migration.cat.tweaks", 0x82dcff),
        NEI_PREFS("gtnhclienttweaks.migration.cat.neiPrefs", 0x82dcff),
        MAP_PREFS("gtnhclienttweaks.migration.cat.mapPrefs", 0x82dcff),
        VP_CLIENT("gtnhclienttweaks.migration.cat.vpClient", 0x55FFFF),
        JM_MP("gtnhclienttweaks.migration.cat.jmMp", 0xFFAA00),
        TC_NODES("gtnhclienttweaks.migration.cat.tcNodes", 0xDD77FF),
        NEI_GLOBAL("gtnhclienttweaks.migration.cat.neiGlobal", 0xFF77AA),
        SERVERS_DAT("gtnhclienttweaks.migration.cat.serversDat", 0xAAAAAA),
        PLANS("gtnhclienttweaks.migration.cat.plans", 0xffdb91),
        PACK_ORDER("gtnhclienttweaks.migration.cat.packOrder", 0xffdb91),
        PACKS("gtnhclienttweaks.migration.cat.packs", 0xffdb91),
        SHADERS("gtnhclienttweaks.migration.cat.shaders", 0xffdb91),
        WORLD("gtnhclienttweaks.migration.group.singleplayer", 0x82dcff),
        SHOTS("gtnhclienttweaks.migration.cat.shots", 0xffdb91),
        CUSTOM_CFG("gtnhclienttweaks.migration.cat.customCfg", 0xffdb91);

        public boolean personal() {
            return this == GAME || this == KEYS || this == TWEAKS || this == NEI_PREFS || this == MAP_PREFS;
        }

        /** Bookmarks belong to the settings and bookmarks group but use their own native merger. */
        public boolean preference() {
            return personal() || this == NEI_GLOBAL;
        }

        public static final List<Category> ONLINE = java.util.Collections.unmodifiableList(
            java.util.Arrays.asList(SERVERS_DAT, JM_MP, VP_CLIENT, TC_NODES));

        public boolean online() {
            return ONLINE.contains(this);
        }

        public boolean extra() {
            return this == PLANS || this == PACKS || this == SHADERS || this == SHOTS;
        }

        /** Presentation buckets shared by the archive summary and the export result. */
        public enum SummaryGroup { PERSONAL, MULTIPLAYER, WORLD, EXTRAS, CUSTOM_CFG }

        public SummaryGroup summaryGroup() {
            if (this == WORLD) return SummaryGroup.WORLD;
            if (preference()) return SummaryGroup.PERSONAL;
            if (online()) return SummaryGroup.MULTIPLAYER;
            if (this == CUSTOM_CFG) return SummaryGroup.CUSTOM_CFG;
            return SummaryGroup.EXTRAS;
        }

        private final String tagKey;
        public final int color;

        Category(String tagKey, int color) {
            this.tagKey = tagKey;
            this.color = color;
        }

        public String tag() {
            return L10n.tr(tagKey);
        }
    }

    public interface ProgressListener {
        void onProgress(String message);

        default void onProgress(String message, int current, int total) {
            onProgress(message);
        }

        /** Optional transaction-only feedback, independent of per-stage counts. A negative
         * current indicates recovery; success is reported only by the enclosing worker. */
        default void onCommitProgress(String message, int current, int total) { }

        /** Optional import-only estimate; null message retains the current actual stage text. */
        default void onImportProgress(String message, int percent) { }
    }

    public final Category category;
    public final String sourceRelDir;
    public final String sourceKey;
    public final String playerUuid;
    public final String displayName;
    public final String detailSummary;
    public final boolean empty;
    private final ItemSelection selection;
    public final List<String> files = new ArrayList<>();
    public long bytes;
    public long optionsBytes;
    public long lastModified;
    public String importSummary;
    public final Map<String,FilePreview> filePreviews = new LinkedHashMap<>();

    /** Display values kept separate: null means no prior value, never a placeholder or delimiter. */
    public static final class SettingChange {
        public final String before, value;

        public SettingChange(String before, String value) {
            this.before = before;
            this.value = value;
        }
    }

    /** Reasons describe an actual failed native comparison, never an inferred mod removal. */
    public enum SkipReason { TARGET_FILE_MISSING, TARGET_KEY_MISSING, TARGET_VALUE_UNSUPPORTED, INCOMPATIBLE_TYPE, NO_COMPATIBLE_VALUE }

    public static final class DefaultChange {
        public final String sourceDefault, targetDefault;
        public final boolean bothOfficialDefaults;
        public DefaultChange(String sourceDefault, String targetDefault) {
            this(sourceDefault, targetDefault, false);
        }
        public DefaultChange(String sourceDefault, String targetDefault, boolean bothOfficialDefaults) {
            this.sourceDefault = sourceDefault;
            this.targetDefault = targetDefault;
            this.bothOfficialDefaults = bothOfficialDefaults;
        }
    }

    public static final class FilePreview {
        public int same;
        public final Map<String,SkipReason> skippedSettings = new LinkedHashMap<>();
        public int skipped() { return skippedSettings.size(); }
        public final Map<String,SettingChange> changes = new LinkedHashMap<>();
        public final Map<String,String> notes = new LinkedHashMap<>();
        public final Map<String,DefaultChange> legacyDefaults = new LinkedHashMap<>();
        public int bothDefaultCount() {
            return (int) legacyDefaults.values().stream().filter(defaults -> defaults.bothOfficialDefaults).count();
        }

        FilePreview snapshot() {
            FilePreview copy = new FilePreview();
            copy.same = same;
            copy.skippedSettings.putAll(skippedSettings);
            copy.changes.putAll(changes);
            copy.notes.putAll(notes);
            copy.legacyDefaults.putAll(legacyDefaults);
            return copy;
        }
    }

    public boolean selected() { return selection.selected(); }

    public Map<String,SettingChange> ruleChanges() {
        FilePreview preview = filePreviews.get(sourceRelDir);
        return preview == null ? java.util.Collections.emptyMap() : preview.changes;
    }

    public boolean partial() { return selection.partial(); }

    public boolean includesSetting(String path, String key) {
        if (!filePreviews.isEmpty()) {
            FilePreview preview = filePreviews.get(path);
            if (preview == null || !preview.changes.containsKey(key)) return false;
        }
        return selection.includes(path, key);
    }

    // For a reviewed setting, even a complete selection only contains actual changes.
    // Low-level callers without previews and independent data (including PACK_ORDER) retain native scope.
    private boolean limitedFiles() { return partial() || !filePreviews.isEmpty(); }

    /** Membership query for an arbitrary path (e.g. settings shared by more than one category). */
    public boolean includesFile(String path) {
        return selected() && files.contains(path) && (!limitedFiles() || selectedCount(path) > 0);
    }

    /** Enumerate this item's selected paths once, without rechecking list membership on each path. */
    public List<String> selectedFiles() {
        if (!selected()) return Collections.emptyList();
        if (!limitedFiles()) return Collections.unmodifiableList(files);
        List<String> result = new ArrayList<>();
        for (String path : files) if (selectedCount(path) > 0) result.add(path);
        return Collections.unmodifiableList(result);
    }

    public void toggleFile(String path) {
        toggleSetting(path, null);
    }

    public void toggleSetting(String path, String key) {
        if ((category.personal() || category == Category.CUSTOM_CFG) && !hasRisk() && !empty) {
            selection.toggle(path, key, filePreviews);
        }
    }

    public int selectedCount(String path) {
        FilePreview file = filePreviews.get(path);
        return file == null ? 0 : selection.count(path, file.changes.size());
    }

    public int settingCount() {
        return filePreviews.values().stream().mapToInt(p -> p.changes.size()).sum();
    }

    public boolean reportsSkipped(String path) {
        return selected() && filePreviews.containsKey(path) && (selectedCount(path) > 0 || allOrdinarySelected());
    }

    public int selectedSettingCount() {
        return filePreviews.keySet().stream().mapToInt(this::selectedCount).sum();
    }

    public int legacyCount(String path) {
        FilePreview p = filePreviews.get(path);
        return p == null ? 0 : p.legacyDefaults.size();
    }

    public int selectedLegacyCount(String path) {
        FilePreview p = filePreviews.get(path);
        return p == null ? 0 : (int) p.legacyDefaults.keySet().stream().filter(key -> includesSetting(path, key)).count();
    }

    public int ordinaryCount(String path) {
        FilePreview p = filePreviews.get(path);
        return p == null ? 0 : p.changes.size() - legacyCount(path);
    }

    public int selectedOrdinaryCount(String path) { return selectedCount(path) - selectedLegacyCount(path); }
    public int legacyDefaultCount() { return filePreviews.keySet().stream().mapToInt(this::legacyCount).sum(); }
    public int selectedLegacyDefaultCount() { return filePreviews.keySet().stream().mapToInt(this::selectedLegacyCount).sum(); }
    public int ordinarySettingCount() { return settingCount() - legacyDefaultCount(); }
    public int selectedOrdinarySettingCount() { return selectedSettingCount() - selectedLegacyDefaultCount(); }

    public int bothDefaultCount(String path) {
        FilePreview p = filePreviews.get(path);
        return p == null ? 0 : p.bothDefaultCount();
    }

    public int selectedBothDefaultCount(String path) {
        FilePreview p = filePreviews.get(path);
        return p == null ? 0 : (int) p.legacyDefaults.entrySet().stream()
            .filter(e -> e.getValue().bothOfficialDefaults && includesSetting(path, e.getKey())).count();
    }

    public int bothDefaultSettingCount() { return filePreviews.keySet().stream().mapToInt(this::bothDefaultCount).sum(); }
    public int selectedBothDefaultSettingCount() { return filePreviews.keySet().stream().mapToInt(this::selectedBothDefaultCount).sum(); }

    /** Both untouched baselines enter displayed migration totals only when explicitly selected. */
    public int offeredCount(String path) {
        FilePreview p = filePreviews.get(path);
        return p == null ? 0 : p.changes.size() - bothDefaultCount(path) + selectedBothDefaultCount(path);
    }

    public int offeredSettingCount() { return settingCount() - bothDefaultSettingCount() + selectedBothDefaultSettingCount(); }
    public int summaryLegacyCount() { return legacyDefaultCount() - bothDefaultSettingCount(); }
    public int selectedSummaryLegacyCount() { return selectedLegacyDefaultCount() - selectedBothDefaultSettingCount(); }

    public boolean ordinaryAvailable() { return !empty && !hasRisk() && (legacyDefaultCount() == 0 || ordinarySettingCount() > 0); }
    public boolean ordinarySelected() { return ordinaryAvailable() && (legacyDefaultCount() == 0 ? selected() : selectedOrdinarySettingCount() > 0); }
    /** Whether known skipped fields belong to an ordinary whole-category selection. */
    public boolean allOrdinarySelected() {
        return legacyDefaultCount() == 0 ? selected() && !partial()
            : ordinarySettingCount() > 0 && selectedOrdinarySettingCount() == ordinarySettingCount();
    }

    public boolean ordinaryPartial() {
        return legacyDefaultCount() == 0 ? partial()
            : selectedOrdinarySettingCount() > 0 && selectedOrdinarySettingCount() < ordinarySettingCount();
    }

    /** Bulk selection never changes the manually chosen old defaults. */
    public void chooseOrdinary(boolean value) {
        if (!ordinaryAvailable()) return;
        if (legacyDefaultCount() == 0) choose(value);
        else selection.chooseOrdinary(value, filePreviews, false);
    }

    public boolean includesRule(String key) { return includesSetting(sourceRelDir, key); }
    public void toggleRule(String key) { toggleSetting(sourceRelDir, key); }
    public int selectedRuleCount() { return selectedCount(sourceRelDir); }

    MigrationItem snapshot() {
        MigrationItem copy = new MigrationItem(category, sourceRelDir, sourceKey, playerUuid, detailSummary, empty,
            selection.snapshot());
        copy.files.addAll(files);
        copy.bytes = bytes;
        copy.optionsBytes = optionsBytes;
        copy.lastModified = lastModified;
        copy.importSummary = importSummary;
        filePreviews.forEach((path, preview) -> copy.filePreviews.put(path, preview.snapshot()));
        copy.world = world == null ? null : world.snapshot();
        copy.worldId = worldId;
        copy.serverLabel = serverLabel;
        copy.serverIndex = serverIndex;
        copy.packOrder = packOrder;
        copy.activePacks.addAll(activePacks);
        copy.targetExistingPacks.addAll(targetExistingPacks);
        copy.targetActivePacks.addAll(targetActivePacks);
        copy.riskKind = riskKind;
        return copy;
    }

    public String worldId;
    public String serverLabel;
    public int packOrder = -1;
    public final List<String> activePacks = new ArrayList<>();
    public final Set<String> targetExistingPacks = new HashSet<>();
    public final List<String> targetActivePacks = new ArrayList<>();
    public enum Companion { MAP, PROSPECTING, NODES }

    public static String packName(String sourceKey) {
        return sourceKey != null && sourceKey.startsWith("resourcepacks/")
            ? sourceKey.substring("resourcepacks/".length()) : sourceKey;
    }

    private WorldSnapshot world;

    public WorldSnapshot world() { return world; }

    public static MigrationItem world(WorldSnapshot save) {
        MigrationItem item = new MigrationItem(Category.WORLD, save.root, save.folder, null, save.label, false);
        item.world = save;
        item.worldId = save.id;
        item.files.addAll(save.payload());
        return item;
    }

    public boolean available(Companion part) {
        return world != null && world.parts.containsValue(part);
    }

    public boolean includes(Companion part) {
        return available(part) && world.selected.contains(part);
    }

    public void include(Companion part, boolean enabled) {
        if (!available(part)) return;
        if (enabled) world.selected.add(part);
        else world.selected.remove(part);
        files.clear();
        files.addAll(world.payload());
        bytes = world.payloadBytes();
    }

    private int serverIndex = -1;

    public int serverIndex() { return serverIndex; }

    public static MigrationItem server(int index, String address, String label) {
        MigrationItem row = new MigrationItem(Category.SERVERS_DAT, "servers.dat", address,
            null, L10n.tr("gtnhclienttweaks.migration.item.server", address), false);
        row.serverIndex = index;
        row.serverLabel = label.isEmpty() ? address : label;
        row.files.add("servers.dat");
        return row;
    }

    /** Stable business reasons. Translation belongs only to the display of a warning. */
    public enum Risk {
        TC_NODES("risk.tcNodes"), VP_PLAYER("risk.vpPlayer"), JM_UNKNOWN_WORLD("risk.jmUnknownWorld"),
        NEI_CONFLICT("risk.neiConflict"), VP_CONFLICT("risk.vpConflict"), JM_CONFLICT("risk.jmConflict"),
        READ_ERROR("policy.readError");

        private final String key;
        Risk(String key) { this.key = key; }
        private String message() { return L10n.tr("gtnhclienttweaks.migration." + key); }
    }

    private Risk riskKind;

    public boolean recommended() {
        return ordinaryAvailable()
            && (category.preference() || category.online() && category != Category.TC_NODES);
    }

    public Risk riskKind() { return riskKind; }
    public boolean hasRisk() { return riskKind != null; }
    public String risk() { return riskKind == null ? null : riskKind.message(); }

    public void assessRisk(Risk warning) {
        riskKind = warning;
        choose(recommended());
    }

    public void choose(boolean value) {
        selection.choose(value && !empty && !hasRisk());
        if (value && !empty && !hasRisk() && legacyDefaultCount() > 0)
            selection.chooseOrdinary(true, filePreviews, true);
    }

    public void acceptRisk() {
        if (!empty && hasRisk()) selection.accept(riskKind);
    }

    public boolean approvedRisk(Risk warning) {
        return selection.approved(warning);
    }

    public static MigrationItem simple(Category cat, String key, String detail) {
        return new MigrationItem(cat, key, key, null, detail, false);
    }

    public static MigrationItem customCfg(String relPath, String displayKey, String detail) {
        return new MigrationItem(Category.CUSTOM_CFG, relPath, displayKey, null, detail, false);
    }

    public MigrationItem(Category category, String dir, String key, String player, String summary, boolean empty) {
        this(category, dir, key, player, summary, empty, new ItemSelection());
    }

    private MigrationItem(Category category, String dir, String key, String player, String summary,
                          boolean empty, ItemSelection selection) {
        this.selection = selection;
        this.category = category;
        sourceRelDir = dir;
        sourceKey = key;
        playerUuid = player;
        displayName = key;
        detailSummary = summary;
        this.empty = empty;
    }
}
