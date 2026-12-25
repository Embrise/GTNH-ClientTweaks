package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Review and execution share the same selected records. Only the selection page edits them. */
public final class MigrationPlan {
    private final List<MigrationItem> origin, selected;
    public final int worlds, changes, skipped, skippedUnwritten;
    public final boolean shareMods, sourceClosed, modRiskAccepted;
    public final List<DefaultChoice> legacyDefaults;
    public final int legacySelected, legacyTotal;

    public static final class DefaultChoice {
        public final Category category;
        public final String path, key, sourceDefault, targetDefault;
        public final MigrationItem.SettingChange change;
        public final boolean selected;

        DefaultChoice(Category category, String path, String key, MigrationItem.SettingChange change,
                MigrationItem.DefaultChange defaults, boolean selected) {
            this.category = category;
            this.path = path;
            this.key = key;
            this.change = change;
            this.sourceDefault = defaults.sourceDefault;
            this.targetDefault = defaults.targetDefault;
            this.selected = selected;
        }
    }

    public MigrationPlan(List<MigrationItem> items, boolean shareMods) {
        List<MigrationItem> chosen = new ArrayList<>();
        int saves = 0, changed = 0, ignored = 0, unwritten = 0;
        for (MigrationItem item : items) {
            if (!item.selected()) continue;
            chosen.add(item.snapshot());
            if (item.category == Category.WORLD) saves++;
            changed += item.selectedSettingCount();
            for (java.util.Map.Entry<String, MigrationItem.FilePreview> file : item.filePreviews.entrySet()) {
                if (!item.reportsSkipped(file.getKey())) continue;
                int skipped = file.getValue().skipped();
                ignored += skipped;
                if (item.selectedCount(file.getKey()) == 0) unwritten += skipped;
            }
        }
        origin = items;
        legacyDefaults = defaultChoices(items);
        legacyTotal = legacyDefaults.size();
        legacySelected = (int) legacyDefaults.stream().filter(choice -> choice.selected).count();
        selected = Collections.unmodifiableList(chosen);
        this.shareMods = shareMods;
        sourceClosed = false;
        modRiskAccepted = false;
        worlds = saves;
        changes = changed;
        skipped = ignored;
        skippedUnwritten = unwritten;
    }

    public static List<DefaultChoice> defaultChoices(List<MigrationItem> items) {
        List<DefaultChoice> defaults = new ArrayList<>();
        for (MigrationItem item : items)
            item.filePreviews.forEach((path, preview) -> preview.legacyDefaults.forEach((key, d) -> {
                if (!d.bothOfficialDefaults)
                    defaults.add(new DefaultChoice(item.category, path, key, preview.changes.get(key), d,
                        item.includesSetting(path, key)));
            }));
        return Collections.unmodifiableList(defaults);
    }

    private MigrationPlan(MigrationPlan base, boolean sourceClosed, boolean modRiskAccepted) {
        origin = base.origin;
        legacyDefaults = base.legacyDefaults;
        legacySelected = base.legacySelected;
        legacyTotal = base.legacyTotal;
        selected = base.selected;
        worlds = base.worlds;
        changes = base.changes;
        skipped = base.skipped;
        skippedUnwritten = base.skippedUnwritten;
        shareMods = base.shareMods;
        this.sourceClosed = sourceClosed;
        this.modRiskAccepted = modRiskAccepted;
    }

    /** Changing a review confirmation never rescans, recalculates or changes the frozen selection. */
    public MigrationPlan withConfirmations(boolean sourceClosed, boolean modRiskAccepted) {
        return this.sourceClosed == sourceClosed && this.modRiskAccepted == modRiskAccepted
            ? this : new MigrationPlan(this, sourceClosed, modRiskAccepted);
    }

    public boolean belongsTo(List<MigrationItem> items) { return origin == items; }

    public enum PendingConfirmation { SOURCE_CLOSED, MOD_RISK }

    public PendingConfirmation pendingConfirmation(boolean requiresClosedSource, boolean requiresModRisk) {
        if (worlds == 0) return null;
        if (requiresClosedSource && !sourceClosed) return PendingConfirmation.SOURCE_CLOSED;
        if (requiresModRisk && !modRiskAccepted) return PendingConfirmation.MOD_RISK;
        return null;
    }

    /** Review and execution each receive their own view of the confirmed choices. */
    public List<MigrationItem> selection() {
        List<MigrationItem> result = new ArrayList<>(selected.size());
        for (MigrationItem item : selected) result.add(item.snapshot());
        return result;
    }

    public static Set<Category> categories(List<MigrationItem> items) {
        Set<Category> chosen = EnumSet.noneOf(Category.class);
        for (MigrationItem it : items) if (it.selected()) chosen.add(it.category);
        return chosen;
    }

    public enum Preset { RECOMMENDED, CLEAR, ALL, WORLDS }

    public static void apply(List<MigrationItem> items, Preset preset) {
        MigrationSelection.applyPreset(items, preset);
    }
}
