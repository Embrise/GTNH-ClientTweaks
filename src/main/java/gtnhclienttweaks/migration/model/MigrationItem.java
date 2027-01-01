package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.common.L10n;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Value types and summary reports used by migration scanning, UI selection, and import/export.
 */
public final class MigrationItem {
    /** Names are persisted in both transfer manifest formats. Keep old names readable. */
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

    public final Category category;
    public final String sourceRelDir, sourceKey, detailSummary;
    public final boolean empty;
    private final Observation observation;
    private final ItemSelection selection;
    private final boolean frozen;
    private MigrationData data;

    /**
     * The scanner owns facts until it publishes the preview. Thereafter every plan and
     * review shares the same immutable observation; only the live item's choices can vary.
     */
    private static final class Observation {
        boolean sealed;
        List<String> files = new ArrayList<>();
        long bytes, optionsBytes, lastModified;
        Risk risk;

        void requireDraft() {
            if (sealed) throw new IllegalStateException("Migration observation is sealed");
        }

        void seal() {
            files = List.copyOf(files);
            sealed = true;
        }
    }

    /** Finalize the observation, including the exact data of its feature. */
    public void sealObservation() {
        if (observation.sealed) return;
        if (data instanceof MigrationData.Settings settings) settings.review().seal();
        observation.seal();
    }

    public MigrationData data() { return data; }
    public List<String> files() { return data instanceof MigrationData.World w ? w.files() : observation.files; }
    public SettingsReview settings() { return ((MigrationData.Settings) data).review(); }
    public long bytes() { return data instanceof MigrationData.World w ? w.save().payloadBytes() : observation.bytes; }
    public long optionsBytes() { return observation.optionsBytes; }
    public long lastModified() { return data instanceof MigrationData.World w ? w.save().played : observation.lastModified; }
    public String importSummary() { return data instanceof MigrationData.Settings settings ? settings.summary() : null; }

    public void recordFileMetric(long size, long modified, boolean optionsFile) {
        observation.requireDraft();
        observation.bytes += size;
        if (optionsFile) observation.optionsBytes = size;
        observation.lastModified = Math.max(observation.lastModified, modified);
    }

    public void setImportSummary(String summary) {
        observation.requireDraft();
        var settings = (MigrationData.Settings) data;
        data = new MigrationData.Settings(settings.review(), summary);
    }

    public void setPackOrder(int rank) {
        observation.requireDraft();
        if (!(data instanceof MigrationData.ResourcePack)) throw new IllegalStateException("Not a resource pack");
        data = new MigrationData.ResourcePack(rank);
    }

    public MigrationData.Server server() { return (MigrationData.Server) data; }
    public MigrationData.PackSequence packSequence() { return (MigrationData.PackSequence) data; }
    public MigrationData.ResourcePack resourcePack() { return (MigrationData.ResourcePack) data; }
    public MigrationData.Prospecting prospecting() { return (MigrationData.Prospecting) data; }
    public MigrationData.Journey journey() { return (MigrationData.Journey) data; }

    public boolean selected() { return selection.selected(); }

    public boolean partial() { return selection.partial(); }

    /** Exact reviewed paths for settings; full native scope for all other features. */
    public boolean includesFile(String path) {
        return selected() && files().contains(path)
            && (!(data instanceof MigrationData.Settings settings)
                || settings.review().selectedCount(path) > 0);
    }

    public List<String> selectedFiles() {
        if (!selected()) return List.of();
        if (!(data instanceof MigrationData.Settings settings)) return List.copyOf(files());
        return files().stream().filter(path -> settings.review().selectedCount(path) > 0).toList();
    }

    void toggleSetting(String path, String key) {
        requireMutableChoice();
        if (data instanceof MigrationData.Settings settings && !hasRisk() && !empty)
            settings.review().toggle(path, key);
    }

    public boolean ordinaryAvailable() {
        return !empty && !hasRisk()
            && (!(data instanceof MigrationData.Settings settings) || settings.review().ordinaryAvailable());
    }

    public boolean ordinarySelected() {
        return ordinaryAvailable() && (data instanceof MigrationData.Settings settings
            ? settings.review().ordinarySelected() : selected());
    }

    public boolean ordinaryPartial() {
        return data instanceof MigrationData.Settings settings ? settings.review().ordinaryPartial() : partial();
    }

    /** Bulk selection never changes the manually chosen old defaults. */
    void chooseOrdinary(boolean value) {
        requireMutableChoice();
        if (!ordinaryAvailable()) return;
        if (data instanceof MigrationData.Settings settings && settings.review().changedDefaultCount() > 0)
            settings.review().chooseOrdinary(value);
        else choose(value);
    }

    private void requireMutableChoice() {
        if (frozen) throw new IllegalStateException("Reviewed migration item is immutable");
    }

    MigrationItem snapshot() {
        if (!observation.sealed) throw new IllegalStateException("Migration observation must be sealed before review");
        MigrationData frozenData = data instanceof MigrationData.World w ? w.freeze()
            : data instanceof MigrationData.Settings s ? new MigrationData.Settings(s.review().snapshot(), s.summary()) : data;
        ItemSelection chosen = frozenData instanceof MigrationData.Settings s ? s.review().selection : selection.snapshot();
        return new MigrationItem(category, sourceRelDir, sourceKey, detailSummary, empty,
            observation, chosen, true, frozenData);
    }

    public enum Companion { MAP, PROSPECTING, NODES }

    public static String packName(String sourceKey) {
        return sourceKey != null && sourceKey.startsWith("resourcepacks/")
            ? sourceKey.substring("resourcepacks/".length()) : sourceKey;
    }

    public WorldSnapshot world() { return data instanceof MigrationData.World w ? w.save() : null; }

    public static MigrationItem world(WorldSnapshot save) {
        return create(Category.WORLD, save.root, save.folder, save.label, false, new MigrationData.World(save));
    }

    public boolean available(Companion part) {
        return data instanceof MigrationData.World w && w.save().parts.containsValue(part);
    }

    public boolean includes(Companion part) {
        return available(part) && world().selected.contains(part);
    }

    void include(Companion part, boolean enabled) {
        requireMutableChoice();
        if (!available(part)) return;
        WorldSnapshot save = world();
        if (enabled) save.selected.add(part);
        else save.selected.remove(part);
        data = new MigrationData.World(save);
    }

    public static MigrationItem server(int index, String address, String label) {
        var row = create(Category.SERVERS_DAT, "servers.dat", address,
            L10n.tr("gtnhclienttweaks.migration.item.server", address), false,
            new MigrationData.Server(index, label.isEmpty() ? address : label));
        row.files().add("servers.dat");
        return row;
    }

    public static MigrationItem packSequence(String path, String detail, List<String> active,
                                             List<String> targetActive, Set<String> targetExisting) {
        var row = create(Category.PACK_ORDER, path, path, detail, false,
            new MigrationData.PackSequence(active, targetActive, targetExisting));
        row.files().add(path);
        return row;
    }

    public static MigrationItem prospecting(String dir, String key, String player, String detail, boolean empty) {
        return create(Category.VP_CLIENT, dir, key, detail, empty, new MigrationData.Prospecting(player));
    }

    public static MigrationItem journey(String dir, String key, String worldId, String detail, boolean empty) {
        return create(Category.JM_MP, dir, key, detail, empty, new MigrationData.Journey(worldId));
    }

    public static MigrationItem nodes(String dir, String key, String detail, boolean empty) {
        return create(Category.TC_NODES, dir, key, detail, empty, new MigrationData.Files());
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

    public boolean recommended() {
        return ordinaryAvailable() && (category.preference() || category.online() && category != Category.TC_NODES);
    }

    public Risk riskKind() { return observation.risk; }
    public boolean hasRisk() { return observation.risk != null; }
    public String risk() { return observation.risk == null ? null : observation.risk.message(); }

    public void assessRisk(Risk warning) {
        observation.requireDraft();
        observation.risk = warning;
        choose(recommended());
    }

    void choose(boolean value) {
        requireMutableChoice();
        boolean allowed = value && !empty && !hasRisk()
            && (!(data instanceof MigrationData.Settings settings) || settings.review().settingCount() > 0);
        if (!allowed) {
            selection.choose(false);
            return;
        }
        boolean hasDefaultChanges = data instanceof MigrationData.Settings settings && settings.review().changedDefaultCount() > 0;
        selection.choose(!hasDefaultChanges);
        if (hasDefaultChanges) settings().chooseOrdinary(true);
    }

    void acceptRisk() {
        requireMutableChoice();
        if (!empty && hasRisk()) selection.accept(observation.risk);
    }

    public boolean approvedRisk(Risk warning) { return selection.approved(warning); }

    public static MigrationItem simple(Category cat, String key, String detail) {
        MigrationData feature;
        if (cat.personal()) feature = new MigrationData.Settings(new SettingsReview(), null);
        else if (cat == Category.PACKS) feature = new MigrationData.ResourcePack(-1);
        else if (cat.extra() || cat == Category.NEI_GLOBAL) feature = new MigrationData.Files();
        else throw new IllegalArgumentException("Category needs its native observation: " + cat);
        return create(cat, key, key, detail, false, feature);
    }

    public static MigrationItem customCfg(String relPath, String displayKey, String detail) {
        return create(Category.CUSTOM_CFG, relPath, displayKey, detail, false,
            new MigrationData.Settings(new SettingsReview(), null));
    }

    private static MigrationItem create(Category category, String dir, String key, String summary,
                                        boolean empty, MigrationData data) {
        return new MigrationItem(category, dir, key, summary, empty,
            new Observation(), data instanceof MigrationData.Settings s ? s.review().selection : new ItemSelection(), false, data);
    }

    private MigrationItem(Category category, String dir, String key, String summary, boolean empty,
                          Observation observation, ItemSelection selection, boolean frozen, MigrationData data) {
        this.category = category;
        sourceRelDir = dir;
        sourceKey = key;
        detailSummary = summary;
        this.empty = empty;
        this.observation = observation;
        this.selection = selection;
        this.frozen = frozen;
        this.data = data;
    }
}
