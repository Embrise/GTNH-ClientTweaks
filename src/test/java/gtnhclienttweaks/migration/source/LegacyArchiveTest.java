package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.LegacyPreferences;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationSelection.Preset;
import gtnhclienttweaks.migration.transfer.BackupRestore;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class LegacyArchiveTest {
    private static final String SETTINGS = "checkUpdates=false\nfractionalGuiScale=true\nscale=3.5\nunknown=private\n";
    private static final String HASH = Sha256.toHex(Sha256.sha256Digest().digest(SETTINGS.getBytes(UTF_8)));
    private static final String HEAD = "{\"formatVersion\":1,\"exportedAt\":\"2026-12-01 11:22:33\","
        + "\"sourceInstance\":\"Old\",\"items\":[{\"category\":\"TWEAKS\",\"key\":\"config/GTNH-ClientTweaks.properties\",\"summary\":\"preferences\"}]";
    private static final String V1 = HEAD + ",\"modVersion\":\"2.9-0.4.1\",\"modpackVersion\":\"GTNH 2.9.3\","
        + "\"note\":\"pack\",\"sha256\":{\"config/GTNH-ClientTweaks.properties\":\"" + HASH + "\"}}";

    private static Path archive(Path dir, String manifest, String path, boolean mixed) throws IOException {
        Path file = Files.createDirectories(dir).resolve("settings.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("gtnh-migration-manifest.json"));
            zip.write(manifest.getBytes(UTF_8));
            zip.putNextEntry(new ZipEntry(path));
            zip.write(SETTINGS.getBytes(UTF_8));
            if (mixed) {
                zip.putNextEntry(new ZipEntry(TransferManifest.ENTRY));
                zip.write("{}".getBytes(UTF_8));
            }
        }
        return file;
    }

    @Test void discoversAndImportsBothGenerationsThroughTheCurrentReview(@TempDir Path root) throws IOException {
        Path game = Files.createDirectories(root.resolve("instance/.minecraft"));
        Path early = archive(game.resolve("gtnh-migration-exports"), HEAD + "}", LegacyPreferences.FILE, false);
        Path late = archive(game.resolve("clienttweaks/packages"), V1, LegacyPreferences.FILE, false);
        assertEquals(2, ArchiveDiscovery.find(game, null).size());
        assertEquals("pack", ArchiveDiscovery.peek(late).note);
        for (Path path : List.of(early, late)) {
            byte[] original = Files.readAllBytes(path);
            MigrationPreview preview = MigrationPreview.read(Mode.ZIP, path, game, "", "2.9.3", null);
            preview.choices.apply(Preset.ALL);
            assertEquals(1, preview.items.size());
            assertTrue(preview.choices.toggleSetting(preview.items.get(0), ConfigStore.FILE, "scale.half"));
            var result = preview.importInto(game, "", "2.9.3", preview.freeze(), null);
            var file = game.resolve(ConfigStore.FILE);
            var settings = ConfigStore.load(file);
            assertTrue(settings.enabled(ConfigStore.Toggle.SCALE_PATCH));
            assertFalse(settings.enabled(ConfigStore.Toggle.UPDATES));
            assertEquals(0, settings.halfBase);
            assertFalse(Files.exists(game.resolve(LegacyPreferences.FILE)));
            BackupRestore.restore(game, result.backupDir(), null);
            assertFalse(Files.exists(file));
            assertArrayEquals(original, Files.readAllBytes(path));
        }
    }

    @Test void damagedHashesNeverFallBackToEarlyMode(@TempDir Path root) throws IOException {
        for (String bad : List.of(V1.replace("sha256", "other"), V1.replace(HASH, "bad"),
                V1.replace("config/GTNH-ClientTweaks", "options"), HEAD + ",\"modVersion\":\"2.9-0.4.1\"}",
                HEAD + ",\"sha256\":null}", HEAD.replace("Version\":1", "Version\":2") + "}")) {
            Path zip = archive(root, bad, LegacyPreferences.FILE, false);
            assertThrows(IOException.class, () -> DataSource.openResolved(zip));
        }
        Path bad = archive(root, V1.replace(HASH, HASH.substring(1) + HASH.charAt(0)), LegacyPreferences.FILE, false);
        Path game = Files.createDirectory(root.resolve("target"));
        MigrationPreview preview = MigrationPreview.read(Mode.ZIP, bad, game, "", "2.9.3", null);
        preview.choices.apply(Preset.ALL);
        assertThrows(IOException.class, () -> preview.importInto(game, "", "2.9.3", preview.freeze(), null));
        assertFalse(Files.exists(game.resolve(ConfigStore.FILE)));
    }

    @Test void rejectsAmbiguousOrUnsafeEntries(@TempDir Path root) throws IOException {
        for (String path : List.of("../options.txt", "/options.txt", "config\\file", ConfigStore.FILE)) {
            Path zip = archive(root, HEAD + "}", path, false);
            assertThrows(IOException.class, () -> DataSource.openResolved(zip));
        }
        Path zip = archive(root, V1, LegacyPreferences.FILE, true);
        assertThrows(IOException.class, () -> DataSource.openResolved(zip));
    }
}
