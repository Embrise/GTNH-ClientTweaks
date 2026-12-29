package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MigrationPreviewTest {
    private static final String VERSION = "2.9.3";
    private static final String SOURCE_OPTIONS = "resourcePacks:[\"shared.zip\",\"new.zip\",\"missing.zip\"]\n";
    private static final String TARGET_OPTIONS = "resourcePacks:[\"shared.zip\"]\n";

    @Test void importUsesReviewedPackOrderAndCopiesSelectedPack(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", VERSION, null);
        MigrationPlan plan = selectPacks(preview);
        MigrationReport result = preview.importInto(target, "", VERSION, plan, null);

        String options = text(target.resolve("options.txt"));
        assertTrue(options.contains("resourcePacks:[\"shared.zip\",\"new.zip\"]"), options);
        assertFalse(options.contains("missing.zip"));
        assertArrayEquals(Files.readAllBytes(source.resolve("resourcepacks/new.zip")),
            Files.readAllBytes(target.resolve("resourcepacks/new.zip")));
        assertEquals(1, result.extraFiles);
        assertEquals(1, result.settingsFiles);
        assertNotNull(result.backupDir);
    }

    @Test void changedTargetPackAvailabilityRejectsReviewedImportBeforeWriting(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", VERSION, null);
        MigrationPlan plan = selectPacks(preview);
        Files.delete(target.resolve("resourcepacks/shared.zip"));

        assertThrows(MigrationPreview.PreflightFailure.class,
            () -> preview.importInto(target, "", VERSION, plan, null));
        assertEquals(TARGET_OPTIONS, text(target.resolve("options.txt")));
        assertFalse(Files.exists(target.resolve("resourcepacks/new.zip")));
        assertTrue(BackupCatalog.list(target).isEmpty());
    }

    @Test void exportUsesReviewedSelectionAndProducesVerifiedArchive(@TempDir Path root) throws IOException {
        Path source = source(root);
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.EXPORT, source, source, "", VERSION, null);
        MigrationPlan plan = selectPacks(preview);
        Path destination = root.resolve("migration.zip");
        MigrationReport result = preview.exportTo(source, destination, false, "Fixture", VERSION, "", plan, null);

        assertEquals(destination, result.outputZip);
        try (DataSource exported = DataSource.openResolved(destination)) {
            exported.verifyContents(null);
            assertArrayEquals(Files.readAllBytes(source.resolve("resourcepacks/new.zip")),
                exported.readFile("resourcepacks/new.zip"));
            String options = new String(exported.readFile("options.txt"), StandardCharsets.UTF_8);
            assertTrue(options.contains("resourcePacks:[\"shared.zip\",\"new.zip\",\"missing.zip\"]"), options);
        }
        assertEquals(SOURCE_OPTIONS, text(source.resolve("options.txt")));
    }

    @Test void corruptedUnselectedArchivePayloadRejectsImportBeforeWriting(@TempDir Path root) throws IOException {
        Path source = source(root);
        Path target = target(root);
        byte[] options = SOURCE_OPTIONS.getBytes(StandardCharsets.UTF_8);
        byte[] pack = Files.readAllBytes(source.resolve("resourcepacks/new.zip"));
        String manifest = "{\"formatVersion\":1,\"items\":[],\"sha256\":{"
            + "\"options.txt\":\"" + Sha256.toHex(Sha256.sha256Digest().digest(options)) + "\","
            + "\"resourcepacks/new.zip\":\"" + Sha256.toHex(Sha256.sha256Digest().digest(pack)) + "\","
            + "\"screenshots/damaged.png\":\"0000000000000000000000000000000000000000000000000000000000000000\"}}";
        Path archive = root.resolve("damaged.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
            zip.write(manifest.getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("options.txt"));
            zip.write(options);
            zip.putNextEntry(new ZipEntry("resourcepacks/new.zip"));
            zip.write(pack);
            zip.putNextEntry(new ZipEntry("screenshots/damaged.png"));
            zip.write(new byte[]{1, 2, 3});
        }
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.ZIP, archive, target, "", VERSION, null);
        MigrationPlan plan = selectPacks(preview);
        assertTrue(preview.items.stream().anyMatch(item -> item.category == MigrationItem.Category.SHOTS && !item.selected()));
        IOException invalid = assertThrows(IOException.class, () -> preview.importInto(target, "", VERSION, plan, null));
        assertEquals(DataSource.invalid().getMessage(), invalid.getMessage());
        assertEquals(TARGET_OPTIONS, text(target.resolve("options.txt")));
        assertFalse(Files.exists(target.resolve("resourcepacks/new.zip")));
        assertTrue(BackupCatalog.list(target).isEmpty());
    }

    private static MigrationPlan selectPacks(MigrationPreview preview) {
        boolean order = false, pack = false;
        for (MigrationItem item : preview.items) {
            boolean chosen = item.category == MigrationItem.Category.PACK_ORDER
                || item.category == MigrationItem.Category.PACKS;
            item.choose(chosen);
            if (item.selected() && item.category == MigrationItem.Category.PACK_ORDER) order = true;
            if (item.selected() && item.category == MigrationItem.Category.PACKS) pack = true;
        }
        assertTrue(order, "Pack order must participate in the real preview");
        assertTrue(pack, "Pack content must participate in the real preview");
        return new MigrationPlan(preview.items, false);
    }

    private static Path source(Path root) throws IOException {
        Path source = Files.createDirectory(root.resolve("source"));
        Files.write(source.resolve("options.txt"), SOURCE_OPTIONS.getBytes(StandardCharsets.UTF_8));
        pack(Files.createDirectory(source.resolve("resourcepacks")).resolve("new.zip"));
        return source;
    }

    private static Path target(Path root) throws IOException {
        Path target = Files.createDirectory(root.resolve("target"));
        Files.write(target.resolve("options.txt"), TARGET_OPTIONS.getBytes(StandardCharsets.UTF_8));
        pack(Files.createDirectory(target.resolve("resourcepacks")).resolve("shared.zip"));
        return target;
    }

    private static void pack(Path file) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry("pack.mcmeta"));
            out.write("{\"pack\":{\"pack_format\":1,\"description\":\"Fixture\"}}".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String text(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
