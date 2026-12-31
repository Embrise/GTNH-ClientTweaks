package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.transfer.BackupCatalog;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.transfer.MigrationPreview.Mode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DeferredModCheckTest {
    @TempDir Path root;
    private Path source, target;
    private static final String VERSION = "GTNH 2.9.3";

    @BeforeEach void instances() throws IOException {
        source = Files.createDirectory(root.resolve("GTNH 2.9.0"));
        target = Files.createDirectory(root.resolve(VERSION));
        for (Path dir : new Path[]{source, target}) {
            Path jar = Files.createDirectory(dir.resolve("mods")).resolve("sample.jar");
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
                out.putNextEntry(new ZipEntry("mcmod.info"));
                out.write("[{\"modid\":\"sample\",\"version\":\"1.0\"}]".getBytes(StandardCharsets.UTF_8));
            }
        }
        Inventory.clearCache();
    }

    private MigrationPreview preview() throws IOException {
        return MigrationPreview.read(Mode.INSTANCE, source, target, "", VERSION, null);
    }

    private void world() throws IOException {
        NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
        data.putString("LevelName", "Home");
        level.put("Data", data);
        Files.write(Files.createDirectories(source.resolve("saves/Home")).resolve("level.dat"),
            NbtIo.writeUncompressed(level));
    }

    private static MigrationPlan select(MigrationPreview preview, MigrationItem.Category category) {
        MigrationSelection choices = new MigrationSelection(preview.items);
        for (MigrationItem item : preview.items)
            if (item.selected() != (item.category == category)) choices.toggle(item);
        MigrationPlan plan = new MigrationPlan(preview.items, false);
        assertEquals(1, plan.selection().size());
        assertEquals(category, plan.selection().get(0).category);
        return plan;
    }

    @Test void keyImportChecksTargetBytesAndVersionWithoutScanningAnyJars() throws IOException {
        Files.write(source.resolve("options.txt"), "key_key.forward:42\n".getBytes(StandardCharsets.UTF_8));
        Path options = Files.write(target.resolve("options.txt"), "key_key.forward:17\n".getBytes(StandardCharsets.UTF_8));
        MigrationPreview initial = preview();
        assertNull(initial.mods);
        MigrationPlan plan = select(initial, MigrationItem.Category.KEYS);
        assertFalse(initial.needsModCheck());
        byte[] before = Files.readAllBytes(options);
        Files.write(options, "key_key.forward:18\n".getBytes(StandardCharsets.UTF_8));
        assertThrows(MigrationPreview.PreflightFailure.class, () -> initial.importInto(target, "", VERSION, plan, null));
        Files.write(options, before);
        Path config = Files.createDirectories(target.resolve("config/CustomMainMenu")).resolve("mainmenu.json");
        Files.write(config, "GTNH 2.9.1".getBytes(StandardCharsets.UTF_8));
        assertThrows(MigrationPreview.PreflightFailure.class, () -> initial.importInto(target, "", VERSION, plan, null));
        Files.delete(config);
        assertTrue(BackupCatalog.list(target).isEmpty());
        assertEquals(1, initial.importInto(target, "", VERSION, plan, null).settingsFiles);
        assertEquals(0, Inventory.cacheHits() + Inventory.cacheMisses());
    }

    @Test void explicitComparisonDoesNotPublishACancelledScanOrRescanOnReturn() throws IOException {
        MigrationPreview initial = preview();
        assertThrows(MigrationProgress.CancelledException.class, () -> initial.compareMods(message -> {
            throw new MigrationProgress.CancelledException();
        }));
        assertNull(initial.mods);
        MigrationPreview checked = initial.compareMods(null);
        assertTrue(checked.isComparisonOf(initial));
        assertEquals(1, checked.mods.differences.size());
        assertEquals(ModCheck.State.SAME, checked.mods.differences.get(0).state);
        assertSame(checked, checked.compareMods(null));
        assertEquals(2, Inventory.cacheMisses());
        assertEquals(0, Inventory.cacheHits());
    }

    @Test void riskUsesTheImmutableReviewedListAndTheSourceEnabledState() throws IOException {
        Path jar = target.resolve("mods/sample.jar");
        Files.move(jar, jar.resolveSibling("sample.jar.disabled"));
        ModCheck disabled = preview().compareMods(null).mods;
        assertEquals(1, disabled.missing);
        assertTrue(disabled.requiresWorldConfirmation());
        assertThrows(UnsupportedOperationException.class, disabled.differences::clear);
        Files.delete(jar.resolveSibling("sample.jar.disabled"));
        ModCheck missing = preview().compareMods(null).mods;
        assertEquals(ModCheck.State.MISSING, missing.differences.get(0).state);
        assertTrue(missing.requiresWorldConfirmation());
        Files.move(source.resolve("mods/sample.jar"), source.resolve("mods/sample.jar.disabled"));
        ModCheck sourceDisabled = preview().compareMods(null).mods;
        assertEquals(0, sourceDisabled.missing);
        assertEquals(0, sourceDisabled.unconfirmed);
        assertFalse(sourceDisabled.requiresWorldConfirmation());
    }

    @Test void worldCannotBypassComparisonOrReuseItAfterSameSizeReplacement() throws IOException {
        world();
        MigrationPreview initial = preview();
        MigrationPlan early = select(initial, MigrationItem.Category.WORLD).withConfirmations(true, true);
        assertTrue(initial.needsModCheck());
        assertThrows(MigrationPreview.PreflightFailure.class, () -> initial.importInto(target, "", VERSION, early, null));
        MigrationPreview checked = initial.compareMods(null);
        assertThrows(MigrationPreview.PreflightFailure.class, () -> checked.importInto(target, "", VERSION, early, null));
        MigrationPlan plan = new MigrationPlan(checked.items, false).withConfirmations(true, true);
        assertTrue(plan.belongsTo(checked.items));
        assertTrue(plan.hasWorlds());
        assertFalse(checked.needsModCheck());
        assertFalse(checked.requiresModRisk(plan));
        assertEquals(MigrationPlan.PendingConfirmation.SOURCE_CLOSED,
            checked.pendingConfirmation(plan.withConfirmations(false, false)));
        Path jar = target.resolve("mods/sample.jar");
        var time = Files.getLastModifiedTime(jar);
        byte[] bytes = Files.readAllBytes(jar);
        bytes[bytes.length - 1] ^= 1;
        Files.write(jar, bytes);
        Files.setLastModifiedTime(jar, time);
        assertThrows(MigrationPreview.PreflightFailure.class, () -> checked.importInto(target, "", VERSION, plan, null));
        MigrationPreview repeated = initial.compareMods(null);
        assertFalse(repeated.mods.sameInventory(checked.mods));
        assertThrows(MigrationPreview.PreflightFailure.class, () -> repeated.importInto(target, "", VERSION, plan, null));
        assertFalse(Files.exists(target.resolve("saves")));
        assertTrue(BackupCatalog.list(target).isEmpty());
    }

    @Test void zipWithoutInventoryRequiresConsentAndWorldStillImportsAfterConfirmation() throws IOException {
        world();
        Path tile = source.resolve("journeymap/data/sp/Home/DIM0/tile.png");
        Files.createDirectories(tile.getParent());
        Files.write(tile, new byte[]{1, 2, 3});
        MigrationPreview export = MigrationPreview.read(Mode.EXPORT, source, source, "", VERSION, null);
        MigrationPlan exporting = select(export, MigrationItem.Category.WORLD);
        assertFalse(export.needsModCheck());
        Path archive = root.resolve("world.zip");
        export.exportTo(source, archive, false, "Fixture", "GTNH 2.9.0", "", exporting, null);
        MigrationPreview initial = MigrationPreview.read(Mode.ZIP, archive, target, "", VERSION, null);
        select(initial, MigrationItem.Category.WORLD);
        assertTrue(initial.needsModCheck());
        MigrationPreview checked = initial.compareMods(null);
        MigrationPlan plan = new MigrationPlan(checked.items, false);
        assertTrue(checked.mods.unavailable);
        assertEquals(MigrationPlan.PendingConfirmation.MOD_RISK, checked.pendingConfirmation(plan));
        assertThrows(MigrationPreview.PreflightFailure.class, () -> checked.importInto(target, "", VERSION, plan, null));
        Path importedTile = target.resolve(source.relativize(tile));
        assertFalse(Files.exists(importedTile));
        checked.importInto(target, "", VERSION, plan.withConfirmations(false, true), null);
        assertTrue(Files.isRegularFile(target.resolve("saves/Home/level.dat")));
        assertArrayEquals(Files.readAllBytes(tile), Files.readAllBytes(importedTile));
        assertEquals(0, Inventory.cacheHits() + Inventory.cacheMisses());
    }

    @Test void zipComparisonRejectsAReplacedManifest() throws IOException {
        world();
        MigrationPreview export = MigrationPreview.read(Mode.EXPORT, source, source, "", VERSION, null);
        MigrationPlan plan = select(export, MigrationItem.Category.WORLD);
        Path archive = root.resolve("world.zip");
        export.exportTo(source, archive, false, "Original", "GTNH 2.9.0", "", plan, null);
        MigrationPreview initial = MigrationPreview.read(Mode.ZIP, archive, target, "", VERSION, null);
        export.exportTo(source, archive, true, "Updated", "GTNH 2.9.0", "", new MigrationPlan(export.items, true), null);
        assertThrows(IOException.class, () -> initial.compareMods(null));
        assertNull(initial.mods);
        MigrationPreview next = MigrationPreview.read(Mode.ZIP, archive, target, "", VERSION, null).compareMods(null);
        assertFalse(next.mods.unavailable);
        assertEquals(ModCheck.State.SAME, next.mods.differences.get(0).state);
    }
}
