package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Companion;
import gtnhclienttweaks.migration.model.MigrationPlan.Preset;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** The selection commands for one scanned source. Rendering never decides migration policy. */
public final class MigrationSelection {
    public enum ToggleResult { CHANGED, NEEDS_CONFIRMATION, UNCHANGED }
    public enum GroupChoice { UNAVAILABLE, NONE, SOME, ALL }

    private final List<MigrationItem> source;
    private final Set<MigrationItem> members = Collections.newSetFromMap(new IdentityHashMap<MigrationItem, Boolean>());
    private final MigrationItem packOrder;
    private boolean packOrderManualOff;
    private MigrationItem pending;
    private MigrationItem.Risk pendingKind;

    public MigrationSelection(List<MigrationItem> items) {
        source = Objects.requireNonNull(items);
        members.addAll(items);
        packOrder = items.stream().filter(item -> item.category == Category.PACK_ORDER).findFirst().orElse(null);
    }

    /** Do not accept commands belonging to rows of a previous source. */
    public boolean owns(List<MigrationItem> items) { return source == items; }
    public List<MigrationItem> items() { return Collections.unmodifiableList(source); }

    public ToggleResult toggle(MigrationItem item) {
        if (!members.contains(item) || item.empty) return ToggleResult.UNCHANGED;
        cancelPendingRisk();
        if (!item.selected() && item.hasRisk()) {
            pending = item;
            pendingKind = item.riskKind();
            return ToggleResult.NEEDS_CONFIRMATION;
        }
        item.choose(!item.selected() || item.partial());
        if (item.category == Category.PACK_ORDER) packOrderManualOff = !item.selected();
        else if (item.category == Category.PACKS && item.selected() && item.packOrder > 0
                && !packOrderManualOff && packOrder != null) packOrder.choose(true);
        return ToggleResult.CHANGED;
    }

    private static boolean ordinary(MigrationItem item) { return !item.empty && !item.hasRisk(); }

    public static GroupChoice groupChoice(List<MigrationItem> group) {
        int ordinary = 0, selected = 0;
        boolean partial = false;
        for (MigrationItem item : group) {
            if (!ordinary(item)) continue;
            ordinary++;
            if (item.selected()) selected++;
            partial |= item.partial();
        }
        if (ordinary == 0) return GroupChoice.UNAVAILABLE;
        if (selected == 0) return GroupChoice.NONE;
        return selected == ordinary && !partial ? GroupChoice.ALL : GroupChoice.SOME;
    }

    public boolean toggleGroup(List<MigrationItem> group) {
        if (!members.containsAll(group)) return false;
        GroupChoice choice = groupChoice(group);
        if (choice == GroupChoice.UNAVAILABLE) return false;
        cancelPendingRisk();
        if (packOrder != null && group.contains(packOrder)) packOrderManualOff = false;
        for (MigrationItem item : group) if (ordinary(item)) item.choose(choice != GroupChoice.ALL);
        return true;
    }

    public boolean toggleFile(MigrationItem item, String path) { return toggleSetting(item, path, null); }

    public boolean toggleSetting(MigrationItem item, String path, String key) {
        if (!members.contains(item) || !ordinary(item)
                || (!item.category.personal() && item.category != Category.CUSTOM_CFG)) return false;
        MigrationItem.FilePreview file = item.filePreviews.get(path);
        if (file == null || file.changes.isEmpty() || (key != null && !file.changes.containsKey(key))) return false;
        cancelPendingRisk();
        item.toggleSetting(path, key);
        return true;
    }

    public boolean toggleCompanion(MigrationItem item, Companion part) {
        if (!members.contains(item) || !item.selected() || !item.available(part)) return false;
        cancelPendingRisk();
        item.include(part, !item.includes(part));
        return true;
    }

    public void apply(Preset preset) {
        cancelPendingRisk();
        packOrderManualOff = false;
        applyPreset(source, preset);
    }

    static void applyPreset(List<MigrationItem> items, Preset preset) {
        boolean keepWorlds = preset == Preset.WORLDS
            && items.stream().anyMatch(item -> item.category == Category.WORLD && item.selected());
        for (MigrationItem item : items) {
            switch (preset) {
                case RECOMMENDED: item.choose(item.recommended()); break;
                case WORLDS: item.choose(item.category == Category.WORLD && (!keepWorlds || item.selected())); break;
                case CLEAR: item.choose(false); break;
                case ALL: item.choose(true); break;
            }
        }
    }

    public MigrationItem pendingRisk() { return pending; }

    public boolean acceptPendingRisk() {
        MigrationItem item = pending;
        MigrationItem.Risk kind = pendingKind;
        cancelPendingRisk();
        if (item == null || !members.contains(item) || item.selected() || item.empty
                || !item.hasRisk() || kind != item.riskKind()) return false;
        item.acceptRisk();
        return item.selected();
    }

    public void cancelPendingRisk() {
        pending = null;
        pendingKind = null;
    }
}
