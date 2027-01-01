package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Counts and old-default decisions at one point in time, including unselected candidates. */
public final class SelectionSummary {
    public enum CountUnit { ITEMS, SETTINGS, RULES }

    public record Group(CountUnit unit, int selected, int total, int bothDefaults,
                        int confirmedRisk, int pendingRisk) {
        public boolean partial() { return selected > 0 && selected < total; }
        public boolean showCount() { return total > 0 || bothDefaults == 0; }
    }

    public record DefaultChoice(Category category, String path, String key, SettingsReview.SettingChange change,
                                SettingsReview.DefaultChange defaults, boolean selected) {}

    public final int selectedItems, settings, rules, worlds, dataItems, selectedDefaults;
    public final List<DefaultChoice> changedDefaults;
    private final Map<Category, Counts> byCategory = new EnumMap<>(Category.class);

    /** Keep both units. Adding a bookmark to a group of preferences switches the whole group to items. */
    private static final class Counts {
        int selectedItems, offeredItems, selectedFields, offeredFields, bothDefaults;
        int confirmedRisk, pendingRisk;
        boolean itemsOnly;

        void add(MigrationItem item, List<DefaultChoice> defaults) {
            if (item.selected()) selectedItems++;
            if (!item.empty && item.hasRisk()) {
                if (item.selected()) confirmedRisk++;
                else pendingRisk++;
            }
            offeredItems++;
            if (!(item.data() instanceof MigrationData.Settings data)) {
                itemsOnly = true;
                return;
            }
            SettingsReview review = data.review();
            int fields = review.settingCount();
            itemsOnly |= item.empty || item.hasRisk() || fields == 0;
            selectedFields += review.selectedSettingCount();
            int offered = review.offeredSettingCount();
            offeredFields += offered;
            // An item made entirely of untouched defaults enters a mixed group only on explicit selection.
            if (fields > 0 && offered == 0) offeredItems--;
            review.comparisons().forEach((path, file) -> file.changedDefaults.forEach((key, change) -> {
                if (change.bothOfficialDefaults) bothDefaults++;
                else defaults.add(new DefaultChoice(item.category, path, key, file.changes.get(key), change,
                    review.includesSetting(path, key)));
            }));
        }
    }

    SelectionSummary(List<MigrationItem> items) {
        List<DefaultChoice> defaults = new ArrayList<>();
        for (MigrationItem item : items)
            byCategory.computeIfAbsent(item.category, ignored -> new Counts()).add(item, defaults);
        changedDefaults = List.copyOf(defaults);
        selectedDefaults = (int) defaults.stream().filter(DefaultChoice::selected).count();
        int selected = 0, preferences = 0, custom = 0, saves = 0, data = 0;
        for (var entry : byCategory.entrySet()) {
            Category category = entry.getKey();
            Counts counts = entry.getValue();
            selected += counts.selectedItems;
            if (category.personal()) preferences += counts.selectedFields;
            else if (category == Category.CUSTOM_CFG) custom += counts.selectedFields;
            else if (category == Category.WORLD) saves += counts.selectedItems;
            else data += counts.selectedItems;
        }
        selectedItems = selected;
        settings = preferences;
        rules = custom;
        worlds = saves;
        dataItems = data;
    }

    /** Only homogeneous groups of available field comparisons have a field denominator. */
    public Group group(List<Category> categories) {
        CountUnit unit = null;
        int chosen = 0, offered = 0, fields = 0, totalFields = 0, both = 0, confirmed = 0, pending = 0;
        for (Category category : categories) {
            Counts counts = byCategory.get(category);
            if (counts == null) continue;
            CountUnit next = counts.itemsOnly ? CountUnit.ITEMS
                : category == Category.CUSTOM_CFG ? CountUnit.RULES : CountUnit.SETTINGS;
            unit = unit == null || unit == next ? next : CountUnit.ITEMS;
            chosen += counts.selectedItems;
            offered += counts.offeredItems;
            fields += counts.selectedFields;
            totalFields += counts.offeredFields;
            both += counts.bothDefaults;
            confirmed += counts.confirmedRisk;
            pending += counts.pendingRisk;
        }
        return unit == null || unit == CountUnit.ITEMS
            ? new Group(CountUnit.ITEMS, chosen, offered, both, confirmed, pending)
            : new Group(unit, fields, totalFields, both, confirmed, pending);
    }
}
