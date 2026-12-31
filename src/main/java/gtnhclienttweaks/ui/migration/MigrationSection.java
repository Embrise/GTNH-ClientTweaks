package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import java.util.List;
import static gtnhclienttweaks.migration.model.MigrationItem.Category.*;

/** Display order shared by the editable tree and the read-only review. */
enum MigrationSection {
    PERSONAL("personal", List.of(GAME, KEYS)),
    MOD_PREFS("modPrefs", List.of(TWEAKS, MAP_PREFS, NEI_PREFS, NEI_GLOBAL)),
    RULES("customCfg", List.of(CUSTOM_CFG)),
    WORLDS("singleplayer", List.of(WORLD)),
    MULTIPLAYER("multiplayer", Category.ONLINE),
    EXTRAS("extras", List.of(PACKS, PACK_ORDER, SHADERS, SHOTS, PLANS));

    final String key;
    final List<Category> categories;

    MigrationSection(String key, List<Category> categories) {
        this.key = key;
        this.categories = categories;
    }

    /** The editable tree nests the order control inside the resource pack branch. */
    Category[] treeCategories() {
        return categories.stream().filter(cat -> cat != PACK_ORDER).toArray(Category[]::new);
    }
}
