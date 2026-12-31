package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Companion;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.pack.ModCheck;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** The selection commands for one scanned source. Rendering never decides migration policy. */
public final class MigrationSelection {
    public enum Preset {
        RECOMMENDED("recommended"), WORLDS("worlds"), ALL("all"), CLEAR("none");

        public final String label;
        Preset(String label) { this.label = "gtnhclienttweaks.migration.preset." + label; }
    }
    public enum ToggleResult { CHANGED, NEEDS_CONFIRMATION, UNCHANGED }
    public enum GroupChoice { UNAVAILABLE, NONE, SOME, ALL }

    public final Mode mode;
    public final boolean ordinaryExclusions;
    private final EnumSet<Preset> available = EnumSet.noneOf(Preset.class);
    private boolean shareMods;
    private final List<MigrationItem> source;
    private final Set<MigrationItem> members = Collections.newSetFromMap(new IdentityHashMap<MigrationItem, Boolean>());
    private final MigrationItem packOrder;
    private boolean packOrderManualOff;
    private MigrationItem pending;
    private MigrationItem.Risk pendingKind;
    private SelectionSummary summary;

    public MigrationSelection(Mode mode, List<MigrationItem> items) {
        this.mode = java.util.Objects.requireNonNull(mode);
        if (items.stream().anyMatch(MigrationItem::recommended)) available.add(Preset.RECOMMENDED);
        if (items.stream().anyMatch(i -> i.world() != null && i.ordinaryAvailable())) available.add(Preset.WORLDS);
        if (items.stream().anyMatch(MigrationItem::ordinaryAvailable)) available.add(Preset.ALL);
        ordinaryExclusions = items.stream().anyMatch(i -> !i.empty && (i.hasRisk()
            || i.data() instanceof MigrationData.Settings settings && settings.review().changedDefaultCount() > 0));
        source = List.copyOf(items);
        members.addAll(items);
        packOrder = items.stream().filter(item -> item.category == Category.PACK_ORDER).findFirst().orElse(null);
    }

    public List<MigrationItem> items() { return source; }
    public boolean shareMods() { return shareMods; }

    public void toggleModList() {
        if (mode != Mode.EXPORT) throw new IllegalStateException("Only exports can share a mod list");
        shareMods = !shareMods;
    }

    public boolean available(Preset preset) {
        return preset == Preset.CLEAR ? shareMods || summary().selectedItems > 0 : available.contains(preset);
    }

    /** The review is bound to this selection and to the specific comparison the player saw. */
    public MigrationPlan freeze(ModCheck comparison) {
        if (pending != null) throw new IllegalStateException("An item is still awaiting consent");
        return new MigrationPlan(this, comparison);
    }

    /** Disclosure, inspection and pending consent do not change the selected records. */
    public SelectionSummary summary() {
        if (summary == null) summary = new SelectionSummary(source);
        return summary;
    }

    public ToggleResult toggle(MigrationItem item) {
        if (!members.contains(item) || item.empty) return ToggleResult.UNCHANGED;
        cancelPendingRisk();
        if (!item.selected() && item.hasRisk()) {
            pending = item;
            pendingKind = item.riskKind();
            return ToggleResult.NEEDS_CONFIRMATION;
        }
        if (item.hasRisk()) item.choose(false);
        else {
            if (!item.ordinaryAvailable()) return ToggleResult.UNCHANGED;
            item.chooseOrdinary(!item.ordinarySelected() || item.ordinaryPartial());
        }
        if (item.category == Category.PACK_ORDER) packOrderManualOff = !item.selected();
        else if (item.category == Category.PACKS && item.selected() && item.resourcePack().rank() > 0
                && !packOrderManualOff && packOrder != null) packOrder.choose(true);
        summary = null;
        return ToggleResult.CHANGED;
    }

    /** Only ordinary choices affect the group checkbox. Risk and old defaults stay manual. */
    public static GroupChoice groupChoice(List<MigrationItem> group) {
        boolean selected = false, unselected = false;
        for (MigrationItem item : group) {
            if (!item.ordinaryAvailable()) continue;
            if (item.ordinaryPartial()) return GroupChoice.SOME;
            if (item.ordinarySelected()) selected = true;
            else unselected = true;
            if (selected && unselected) return GroupChoice.SOME;
        }
        return selected ? GroupChoice.ALL : unselected ? GroupChoice.NONE : GroupChoice.UNAVAILABLE;
    }

    public boolean toggleGroup(List<MigrationItem> group) {
        if (!members.containsAll(group)) return false;
        GroupChoice choice = groupChoice(group);
        if (choice == GroupChoice.UNAVAILABLE) return false;
        cancelPendingRisk();
        if (packOrder != null && group.contains(packOrder)) packOrderManualOff = false;
        for (MigrationItem item : group) item.chooseOrdinary(choice != GroupChoice.ALL);
        summary = null;
        return true;
    }

    public boolean toggleFile(MigrationItem item, String path) { return toggleSetting(item, path, null); }

    public boolean toggleSetting(MigrationItem item, String path, String key) {
        if (!members.contains(item) || item.empty || item.hasRisk()
                || !(item.data() instanceof MigrationData.Settings)) return false;
        SettingsReview.FilePreview file = item.settings().comparisons().get(path);
        if (file == null || file.changes.isEmpty() || (key == null ? item.settings().ordinaryCount(path) == 0 : !file.changes.containsKey(key))) return false;
        cancelPendingRisk();
        item.toggleSetting(path, key);
        summary = null;
        return true;
    }

    public boolean toggleCompanion(MigrationItem item, Companion part) {
        if (!members.contains(item) || !item.selected() || !item.available(part)) return false;
        cancelPendingRisk();
        item.include(part, !item.includes(part));
        summary = null;
        return true;
    }

    public void apply(Preset preset) {
        cancelPendingRisk();
        packOrderManualOff = false;
        if (preset != Preset.ALL) shareMods = false;
        boolean keepWorlds = preset == Preset.WORLDS
            && source.stream().anyMatch(item -> item.category == Category.WORLD && item.selected());
        for (MigrationItem item : source) {
            switch (preset) {
                case RECOMMENDED: item.choose(item.recommended()); break;
                case WORLDS: item.choose(item.category == Category.WORLD && (!keepWorlds || item.selected())); break;
                case CLEAR: item.choose(false); break;
                case ALL:
                    if (item.hasRisk()) item.choose(false);
                    else item.chooseOrdinary(true);
                    break;
            }
        }
        summary = null;
    }

    public MigrationItem pendingRisk() { return pending; }

    public boolean acceptPendingRisk() {
        MigrationItem item = pending;
        MigrationItem.Risk kind = pendingKind;
        cancelPendingRisk();
        if (item == null || !members.contains(item) || item.selected() || item.empty
                || !item.hasRisk() || kind != item.riskKind()) return false;
        item.acceptRisk();
        if (!item.selected()) return false;
        summary = null;
        return true;
    }

    public void cancelPendingRisk() {
        pending = null;
        pendingKind = null;
    }
}
