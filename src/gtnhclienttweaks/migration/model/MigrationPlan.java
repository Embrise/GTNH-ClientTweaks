package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Review and execution share the same selected records. Only the selection page edits them. */
public final class MigrationPlan {
    private final List<MigrationItem> selected;
    public final int worlds, changes, skipped;
    public final boolean shareMods;

    public MigrationPlan(List<MigrationItem> items, boolean shareMods) {
        List<MigrationItem> chosen = new ArrayList<>();
        int saves = 0, changed = 0, ignored = 0;
        for (MigrationItem item : items) {
            if (!item.selected()) continue;
            chosen.add(item.snapshot());
            if (item.category == Category.WORLD) saves++;
            for (MigrationItem.FilePreview preview : item.filePreviews.values()) {
                changed += item.category == Category.CUSTOM_CFG ? item.selectedRuleCount() : preview.changes.size();
                ignored += preview.skipped;
            }
        }
        selected = Collections.unmodifiableList(chosen);
        this.shareMods = shareMods;
        worlds = saves;
        changes = changed;
        skipped = ignored;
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

    public enum Preset { RECOMMENDED, SETTINGS, CLEAR, ALL, WORLDS }

    public static void apply(List<MigrationItem> items, Preset preset) {
        boolean keepWorlds = preset == Preset.WORLDS
            && items.stream().anyMatch(it -> it.category == Category.WORLD && it.selected());
        for (MigrationItem it : items) {
            switch (preset) {
                case RECOMMENDED: it.choose(it.recommended()); break;
                case SETTINGS: it.choose(it.category.preference()); break;
                case WORLDS: it.choose(it.category == Category.WORLD && (!keepWorlds || it.selected())); break;
                case CLEAR: it.choose(false); break;
                case ALL: it.choose(true); break;
            }
        }
    }
}
