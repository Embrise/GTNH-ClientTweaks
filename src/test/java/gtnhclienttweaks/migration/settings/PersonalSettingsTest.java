package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PersonalSettingsTest {
    private static final String SETTINGS = ConfigStore.RELATIVE_PATH;
    @TempDir Path game;

    private Path write(String folder, String content) throws IOException {
        Path file = game.resolve(folder).resolve(SETTINGS);
        Files.createDirectories(file.getParent());
        return Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private List<MigrationItem> scan(String source, boolean exporting, ScanCoverage coverage) throws IOException {
        List<MigrationItem> items = new ArrayList<>();
        try (DataSource data = DataSource.openResolved(game.resolve(source))) {
            PersonalSettings.scan(data, game.resolve("target"), items, coverage, new SettingsSnapshot(), "2.9.3", exporting);
        }
        coverage.summarize(items, exporting);
        items.removeIf(item -> !coverage.selectable(item));
        return items;
    }

    @Test void partialExportCanBeReadAndMergedWithoutChangingUnselectedOptions() throws IOException {
        write("source", "configVersion=3\nscale=2.5\nverticalStorageButtons=false\ncheckUpdates=false\nextra=private\n");
        var export = scan("source", true, new ScanCoverage());
        assertEquals(1, export.size());
        var selection = new MigrationSelection(export);
        assertTrue(selection.toggleSetting(export.get(0), SETTINGS, "scale"));
        assertTrue(selection.toggleSetting(export.get(0), SETTINGS, "verticalStorageButtons"));
        String payload = new String(PersonalSettings.filter(SETTINGS, export), StandardCharsets.UTF_8);
        assertTrue(payload.contains("configVersion=3"));
        assertFalse(payload.contains("checkUpdates"));
        assertFalse(payload.contains("private"));
        write("payload", payload);
        Path target = write("target", "# local\nconfigVersion=3\nscale=vanilla\ncheckUpdates=true\nextra=local\n");
        var preview = scan("payload", false, new ScanCoverage());
        assertEquals(1, preview.size());
        assertEquals(2, preview.get(0).settings().settingCount());
        new MigrationSelection(preview).apply(MigrationSelection.Preset.ALL);
        List<String> warnings = new ArrayList<>();
        byte[] merged = PersonalSettings.merge(SETTINGS, Files.readAllBytes(target), warnings, preview);
        assertTrue(warnings.isEmpty());
        String text = new String(merged, StandardCharsets.UTF_8);
        assertTrue(text.contains("# local"));
        assertTrue(text.contains("extra=local"));
        var result = ConfigStore.load(Files.write(target, merged));
        assertTrue(result.enabled(ConfigStore.Toggle.UPDATES));
        assertFalse(result.enabled(ConfigStore.Toggle.VERTICAL_SORT));
        assertEquals(2, result.halfBase);
        assertTrue(ConfigStore.load(Files.write(target, PersonalSettings.merge(SETTINGS, null, warnings, preview))).editable());
    }

    @Test void unknownSchemasAreNotMigrationSourcesOrWritableTargets() throws IOException {
        String previous = "config/GTNH-ClientTweaks.properties";
        assertFalse(PersonalSettings.supports(previous));
        assertFalse(CustomConfigs.supports(previous));
        write("source", "configVersion=3\nscale=2.5\n");
        for (String prefix : new String[]{"", "configVersion=2\n", "configVersion=4\n"}) {
            Path target = write("target", prefix + "scale=vanilla\n");
            byte[] original = Files.readAllBytes(target);
            assertTrue(scan("target", true, new ScanCoverage()).isEmpty());
            assertTrue(scan("source", false, new ScanCoverage()).isEmpty());
            assertArrayEquals(original, Files.readAllBytes(target));
        }
    }
}
