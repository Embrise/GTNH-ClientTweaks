package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.SettingsReview.FilePreview;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static gtnhclienttweaks.migration.settings.PersonalSettings.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class PersonalSettingsTest {
    @Test void sharedOptionsKeepUncheckedKeysUnavailablePacksAndNativeLineEndings() {
        var video = settings(Category.GAME, OPTIONS, Map.of("fullscreen", "true", "fov", "0.5"));
        var keys = settings(Category.KEYS, OPTIONS, Map.of("key_key.forward", "42:ALT"));
        var order = MigrationItem.packSequence(OPTIONS, "", List.of("missing.zip"),
            List.of("local.zip"), Set.of("local.zip"));
        order.sealObservation();
        var choices = new MigrationSelection(Mode.INSTANCE, List.of(video, keys, order));
        choices.apply(MigrationSelection.Preset.ALL);
        assertTrue(choices.toggleSetting(video, OPTIONS, "fov"));
        var reviewed = choices.freeze(null).selection();
        choices.apply(MigrationSelection.Preset.CLEAR);
        String local = "fullscreen:false\r\nfov:0.1\r\nkey_key.forward:17\r\nunknown:keep\r\nresourcePacks:[\"local.zip\"]";
        var warnings = new ArrayList<String>();
        byte[] result = merge(OPTIONS, local.getBytes(UTF_8), warnings, reviewed);
        assertEquals(local.replace("false", "true").replace("17", "42:ALT"), new String(result, UTF_8));
        assertEquals(1, warnings.size());
        assertArrayEquals(result, merge(OPTIONS, result, new ArrayList<>(), reviewed));
    }

    @Test void nestedNeiChangesOnlyTheReviewedSectionAndNeverCreatesMissingConfig() {
        String local = "# comment\ninventory\n{\n  hidden=false\n}\nother\n{\n  hidden=false\n}\n";
        var item = settings(Category.NEI_PREFS, NEI, Map.of("inventory.hidden", "true"));
        var warnings = new ArrayList<String>();
        assertEquals(local.replaceFirst("hidden=false", "hidden=true"),
            new String(merge(NEI, local.getBytes(UTF_8), warnings, List.of(item)), UTF_8));
        assertTrue(warnings.isEmpty());
        assertNull(merge(NEI, null, warnings, List.of(item)));
        assertEquals(1, warnings.size());
    }

    @Test void mapPreservesLocalTypesCommentsAndUnknownValues() {
        String file = MAP_FILES.get(0);
        String local = "// JourneyMap\r\n{\n  \"showGrid\": false,\n  \"zoomLevel\": \"auto\",\n  \"local\": 9\n}\n";
        var item = settings(Category.MAP_PREFS, file, Map.of("showGrid", "true", "zoomLevel", "3"));
        var warnings = new ArrayList<String>();
        assertFalse(invalidConfig(file, local.getBytes(UTF_8)));
        assertEquals(local.replace("false", "true"), new String(
            merge(file, local.getBytes(UTF_8), warnings, List.of(item)), UTF_8));
        assertEquals(1, warnings.size());
        assertTrue(invalidConfig(file, "{\"showGrid\":true,\"showGrid\":false}".getBytes(UTF_8)));
    }

    private static MigrationItem settings(Category category, String path, Map<String, String> requested) {
        var item = MigrationItem.simple(category, path, "");
        var preview = new FilePreview();
        requested.forEach((key, value) -> preview.changes.put(key, change(null, value)));
        item.files().add(path);
        item.settings().comparisons().put(path, preview);
        item.assessRisk(null);
        item.sealObservation();
        return item;
    }
}
