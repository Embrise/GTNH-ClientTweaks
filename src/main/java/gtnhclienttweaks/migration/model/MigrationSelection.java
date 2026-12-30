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
    private long revision;

    public MigrationSelection(List<MigrationItem> items) {
        source = Objects.requireNonNull(items);
        members.addAll(items);
        packOrder = items.stream().filter(item -> item.category == Category.PACK_ORDER).findFirst().orElse(null);
    }

    /** Do not accept commands belonging to rows of a previous source. */
    public boolean owns(List<MigrationItem> items) { return source == items; }
    public List<MigrationItem> items() { return Collections.unmodifiableList(source); }

    /** Changes only for selection commands, not disclosure, inspection, or pending consent. */
    public long revision() { return revision; }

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
        revision++;
        return ToggleResult.CHANGED;
    }

    private static boolean ordinary(MigrationItem item) { return item.ordinaryAvailable(); }

    /** Units displayed in the overview, separate from the ordinary checkbox's item-level policy. */
    public enum CountUnit { ITEMS, SETTINGS, RULES }

    /** One group's ordinary checkbox, all-item totals, and its homogeneous field count when applicable. */
    public static final class GroupSummary {
        public final int total, ordinary, ordinarySelected, confirmedRisk, pendingRisk;
        public final GroupChoice choice;
        public final CountUnit countUnit;
        public final int displaySelected, displayTotal, legacyTotal, legacySelected, bothDefaultTotal, bothDefaultSelected;
        public final int bothDefaultOnlyTotal, bothDefaultOnlySelected;
        private final int selectedItems, legacyOnly;

        private GroupSummary(int total, int ordinary, int ordinarySelected, int confirmedRisk,
                int pendingRisk, boolean ordinaryPartial, CountUnit countUnit, int fieldsSelected, int fieldsTotal,
                int legacyTotal, int legacySelected, int selectedItems, int legacyOnly, int bothDefaultTotal, int bothDefaultSelected,
                int bothDefaultOnlyTotal, int bothDefaultOnlySelected) {
            this.total = total;
            this.ordinary = ordinary;
            this.ordinarySelected = ordinarySelected;
            this.confirmedRisk = confirmedRisk;
            this.pendingRisk = pendingRisk;
            choice = ordinary == 0 ? GroupChoice.UNAVAILABLE : ordinarySelected == 0 ? GroupChoice.NONE
                : ordinarySelected == ordinary && !ordinaryPartial ? GroupChoice.ALL : GroupChoice.SOME;
            this.countUnit = countUnit;
            this.legacyTotal = legacyTotal;
            this.legacySelected = legacySelected;
            this.bothDefaultTotal = bothDefaultTotal;
            this.bothDefaultSelected = bothDefaultSelected;
            this.bothDefaultOnlyTotal = bothDefaultOnlyTotal;
            this.bothDefaultOnlySelected = bothDefaultOnlySelected;
            this.selectedItems = selectedItems;
            this.legacyOnly = legacyOnly;
            displaySelected = countUnit == CountUnit.ITEMS ? selected() : fieldsSelected;
            displayTotal = countUnit == CountUnit.ITEMS ? offeredItemTotal() : fieldsTotal;
        }

        public int selected() { return selectedItems; }
        public int riskCount() { return confirmedRisk + pendingRisk; }
        public int unavailable() { return total - ordinary - riskCount() - legacyOnly; }
        private int offeredItemTotal() { return total - bothDefaultOnlyTotal + bothDefaultOnlySelected; }
        public boolean partial() { return selected() > 0 && (selected() < offeredItemTotal() || choice == GroupChoice.SOME); }
    }

    public static GroupSummary summarizeGroup(List<MigrationItem> group) {
        int ordinary = 0, selected = 0, confirmedRisk = 0, pendingRisk = 0;
        int fieldsSelected = 0, fieldsTotal = 0, legacyTotal = 0, legacySelected = 0, selectedItems = 0, legacyOnly = 0;
        int bothDefaultTotal = 0, bothDefaultSelected = 0, bothDefaultOnlyTotal = 0, bothDefaultOnlySelected = 0;
        CountUnit unit = null;
        boolean partial = false;
        for (MigrationItem item : group) {
            if (item.data() instanceof MigrationData.Settings) {
                legacyTotal += item.settings().summaryLegacyCount();
                legacySelected += item.settings().selectedSummaryLegacyCount();
                bothDefaultTotal += item.settings().bothDefaultSettingCount();
                bothDefaultSelected += item.settings().selectedBothDefaultSettingCount();
                if (item.settings().settingCount() > 0 && item.settings().settingCount() == item.settings().bothDefaultSettingCount()) {
                    bothDefaultOnlyTotal++;
                    if (item.settings().selectedBothDefaultSettingCount() > 0) bothDefaultOnlySelected++;
                }
            }
            if (item.selected()) selectedItems++;
            // Only a homogeneous group of available, genuinely previewed changes has a field denominator.
            if (unit != CountUnit.ITEMS) {
                CountUnit itemUnit = item.empty || item.hasRisk() ? CountUnit.ITEMS
                    : item.category.personal() ? CountUnit.SETTINGS
                    : item.category == Category.CUSTOM_CFG ? CountUnit.RULES : CountUnit.ITEMS;
                int available = itemUnit == CountUnit.ITEMS ? 0 : item.settings().settingCount();
                if (available == 0 || unit != null && itemUnit != unit) unit = CountUnit.ITEMS;
                else {
                    unit = itemUnit;
                    fieldsTotal += item.settings().offeredSettingCount();
                    fieldsSelected += item.settings().selectedSettingCount();
                }
            }
            // Unavailable rows may count in a total, but cannot be toggled or require manual approval.
            if (item.empty) continue;
            if (item.hasRisk()) {
                if (item.selected()) confirmedRisk++;
                else pendingRisk++;
            } else if (ordinary(item)) {
                ordinary++;
                if (item.ordinarySelected()) selected++;
                partial |= item.ordinaryPartial();
            } else if (item.data() instanceof MigrationData.Settings settings && settings.review().legacyDefaultCount() > 0) legacyOnly++;

        }
        return new GroupSummary(group.size(), ordinary, selected, confirmedRisk, pendingRisk, partial,
            unit == null ? CountUnit.ITEMS : unit, fieldsSelected, fieldsTotal, legacyTotal, legacySelected, selectedItems, legacyOnly,
            bothDefaultTotal, bothDefaultSelected, bothDefaultOnlyTotal, bothDefaultOnlySelected);
    }

    public static GroupChoice groupChoice(List<MigrationItem> group) {
        return summarizeGroup(group).choice;
    }

    public boolean toggleGroup(List<MigrationItem> group) {
        if (!members.containsAll(group)) return false;
        GroupChoice choice = groupChoice(group);
        if (choice == GroupChoice.UNAVAILABLE) return false;
        cancelPendingRisk();
        if (packOrder != null && group.contains(packOrder)) packOrderManualOff = false;
        for (MigrationItem item : group) if (ordinary(item)) item.chooseOrdinary(choice != GroupChoice.ALL);
        revision++;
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
        revision++;
        return true;
    }

    public boolean toggleCompanion(MigrationItem item, Companion part) {
        if (!members.contains(item) || !item.selected() || !item.available(part)) return false;
        cancelPendingRisk();
        item.include(part, !item.includes(part));
        revision++;
        return true;
    }

    public void apply(Preset preset) {
        cancelPendingRisk();
        packOrderManualOff = false;
        applyPreset(source, preset);
        revision++;
    }

    static void applyPreset(List<MigrationItem> items, Preset preset) {
        boolean keepWorlds = preset == Preset.WORLDS
            && items.stream().anyMatch(item -> item.category == Category.WORLD && item.selected());
        for (MigrationItem item : items) {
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
        revision++;
        return true;
    }

    public void cancelPendingRisk() {
        pending = null;
        pendingKind = null;
    }
}
