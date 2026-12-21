package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.L10n;
import java.util.ArrayList;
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

        /** Bookmarks belong to the preferences preset but use their own native merger. */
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
    }

    public final Category category;
    public final String sourceRelDir;
    public final String sourceKey;
    public final String playerUuid;
    public final String displayName;
    public final String detailSummary;
    public final boolean empty;
    public boolean selected;
    public final List<String> files = new ArrayList<>();
    public long bytes;
    public long optionsBytes;
    public long lastModified;
    public String importSummary;
    public final Map<String,FilePreview> filePreviews = new LinkedHashMap<>();

    public static final class FilePreview {
        public int same, skipped;
        public final Map<String,String> changes = new LinkedHashMap<>();
        public final Map<String,String> notes = new LinkedHashMap<>();
    }
    // Null means the whole file was selected. A partial selection is a positive key allowlist.
    private Set<String> selectedRules;

    public Map<String,String> ruleChanges() {
        FilePreview preview = filePreviews.get(sourceRelDir);
        return preview == null ? java.util.Collections.emptyMap() : preview.changes;
    }

    public boolean includesRule(String key) {
        return selected && (selectedRules == null || selectedRules.contains(key));
    }

    public void toggleRule(String key) {
        if (category != Category.CUSTOM_CFG || !ruleChanges().containsKey(key) || risk != null) return;
        if (selectedRules == null) {
            selectedRules = new HashSet<>();
            if (selected) selectedRules.addAll(ruleChanges().keySet());
        }
        if (!selectedRules.remove(key)) selectedRules.add(key);
        selected = !selectedRules.isEmpty();
    }

    public int selectedRuleCount() {
        return !selected ? 0 : selectedRules == null ? ruleChanges().size() : selectedRules.size();
    }

    MigrationItem snapshot() {
        MigrationItem copy = new MigrationItem(category, sourceRelDir, sourceKey, playerUuid, detailSummary, empty);
        copy.selected = selected;
        copy.files.addAll(files);
        copy.bytes = bytes;
        copy.optionsBytes = optionsBytes;
        copy.lastModified = lastModified;
        copy.importSummary = importSummary;
        filePreviews.forEach((path, preview) -> {
            FilePreview p = new FilePreview();
            p.same = preview.same;
            p.skipped = preview.skipped;
            p.changes.putAll(preview.changes);
            p.notes.putAll(preview.notes);
            copy.filePreviews.put(path, p);
        });
        if (selectedRules != null) copy.selectedRules = new HashSet<>(selectedRules);
        copy.world = world == null ? null : world.snapshot();
        copy.worldId = worldId;
        copy.serverLabel = serverLabel;
        copy.serverIndex = serverIndex;
        copy.packOrder = packOrder;
        copy.activePacks.addAll(activePacks);
        copy.targetExistingPacks.addAll(targetExistingPacks);
        copy.targetActivePacks.addAll(targetActivePacks);
        copy.risk = risk;
        copy.accepted = accepted;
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
        bytes = 0;
        for (String path : files) bytes += world.stamps.get(path).get(0);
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

    private String risk;
    private boolean accepted;

    public boolean recommended() {
        return !empty && category != Category.WORLD && !category.extra() && category != Category.PACK_ORDER
            && category != Category.TC_NODES && category != Category.CUSTOM_CFG && risk() == null;
    }

    public String risk() { return risk; }

    public void assess(String warning) {
        risk = warning;
        choose(recommended());
    }

    public void choose(boolean value) {
        selectedRules = null;
        accepted = false;
        selected = value && !empty && risk == null;
    }

    public void acceptRisk() {
        accepted = risk != null;
        selected = !empty;
    }

    public boolean approved(String warning) {
        return warning == null || (accepted && warning.equals(risk));
    }

    public static MigrationItem simple(Category cat, String key, String detail) {
        return new MigrationItem(cat, key, key, null, detail, false);
    }

    public static MigrationItem customCfg(String relPath, String displayKey, String detail) {
        return new MigrationItem(Category.CUSTOM_CFG, relPath, displayKey, null, detail, false);
    }

    public MigrationItem(Category category, String dir, String key, String player, String summary, boolean empty) {
        this.category = category;
        sourceRelDir = dir;
        sourceKey = key;
        playerUuid = player;
        displayName = key;
        detailSummary = summary;
        this.empty = empty;
    }
}
