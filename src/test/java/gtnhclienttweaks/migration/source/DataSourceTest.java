package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.TransferManifest.FileInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DataSourceTest {
    private static final String ABC_SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test void directoryAndVerifiedArchiveReadTheSameBytes(@TempDir Path game) throws IOException {
        byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);
        assertEquals(ABC_SHA, Sha256.computeSha256(Files.write(game.resolve("options.txt"), bytes)));
        Files.createDirectories(game.resolve("resourcepacks/sub"));
        for (String path : Arrays.asList("resourcepacks/pack.zip", "resourcepacks/sub/nested.txt"))
            Files.write(game.resolve(path), bytes);
        Path archive = archive(game, bytes);
        try (DataSource local = DataSource.openResolved(game);
             DataSource zip = DataSource.openResolved(archive)) {
            assertEquals(game.toAbsolutePath().normalize(), local.localRoot());
            assertFalse(local.isArchive());
            assertTrue(zip.isArchive());
            assertNull(zip.localRoot());
            zip.verifyContents(null);
            assertArrayEquals(bytes, local.readFile("options.txt"));
            assertArrayEquals(bytes, zip.readFile("options.txt"));
            for (DataSource source : new DataSource[]{local, zip}) {
                List<Long> observed = source.observedFileStamp("options.txt");
                assertEquals(observed, source.freshStamps(Collections.singleton("options.txt")).get("options.txt"));
                assertEquals(Arrays.asList("pack.zip", "sub"), source.listChildren("resourcepacks", p -> fail(p)));
                assertEquals(Collections.singletonList("sub"), source.listDirectories("resourcepacks", p -> fail(p)));
                List<String> files = source.listFilesRecursive("resourcepacks", p -> fail(p));
                assertEquals(Arrays.asList("resourcepacks/pack.zip", "resourcepacks/sub/nested.txt"), files);
                assertEquals(files, new java.util.ArrayList<>(source.completeTreeStamps("resourcepacks").keySet()));
                assertThrows(IOException.class, () -> source.readFile("resourcepacks/missing.txt"));
            }
            List<Long> observed = local.observedFileStamp("options.txt");
            Files.write(game.resolve("options.txt"), new byte[]{1, 2, 3, 4});
            assertNotEquals(observed, local.freshStamps(Collections.singleton("options.txt")).get("options.txt"));
        }
    }

    @Test void rejectsArchiveWithMismatchedPayload(@TempDir Path game) throws IOException {
        try (DataSource zip = DataSource.openResolved(archive(game, new byte[]{1, 2, 3}))) {
            assertThrows(IOException.class, () -> zip.verifyContents(null));
        }
    }

    @Test void oldManifestAndUnlistedFilesAreRejectedEvenForAnEmptySelection(@TempDir Path game) throws IOException {
        Path path = game.resolve("foreign.zip");
        for (String name : List.of("gtnh-migration-manifest.json", TransferManifest.ENTRY)) {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("{\"formatVersion\":1,\"items\":[],\"sha256\":{}}".getBytes(StandardCharsets.UTF_8));
            }
            assertNull(ArchiveDiscovery.peek(path));
            assertThrows(IOException.class, () -> DataSource.openResolved(path));
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            TransferManifest.write(zip, "Player", "GTNH 2.9.3", "", ITEMS, java.util.Map.of(), null);
            zip.putNextEntry(new ZipEntry("options.txt"));
            zip.write(1);
        }
        assertThrows(IOException.class, () -> DataSource.openResolved(path));
    }

    @Test void malformedIndexNeverReachesImport(@TempDir Path game) throws IOException {
        Path path = game.resolve("incomplete.zip");
        String listing = "{\"producer\":\"2.9-0.4.2-beta1\",\"instance\":\"local\",\"pack\":\"GTNH 2.9.3\","
            + "\"created\":\"2026-01-01 12:00:00\",\"note\":\"\",\"categories\":[\"GAME\"],\"worlds\":[]";
        String entry = ",\"files\":{\"options.txt\":{\"size\":3,\"sha256\":\"" + ABC_SHA + "\"}}";
        for (String bad : List.of("", entry.replace(ABC_SHA, " " + ABC_SHA), entry.replace("3,", "-1,"),
                entry.replace("3,", "3.0,"), entry.replace("options.txt", "../options.txt"),
                entry + ",\"extra\":false", entry + ",\"mods\":[]")) {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
                zip.putNextEntry(new ZipEntry(TransferManifest.ENTRY));
                zip.write((listing + bad + "}").getBytes(StandardCharsets.UTF_8));
                zip.putNextEntry(new ZipEntry("options.txt"));
                zip.write("abc".getBytes(StandardCharsets.UTF_8));
            }
            assertNull(ArchiveDiscovery.peek(path), bad);
            assertThrows(IOException.class, () -> DataSource.openResolved(path), bad);
        }
    }

    @Test void rejectsIncorrectFileSizeBeforeReadingPayload(@TempDir Path game) throws IOException {
        Path file = archive(game, new byte[]{1, 2});
        assertThrows(IOException.class, () -> DataSource.openResolved(file));
    }

    private static final List<MigrationItem> ITEMS = List.of(
        MigrationItem.simple(MigrationItem.Category.PACKS, "pack.zip", ""));

    private static Path archive(Path game, byte[] bytes) throws IOException {
        Path file = game.resolve("migration.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            TransferManifest.write(zip, "Fixture", "GTNH 2.9.3", "", ITEMS, java.util.Map.of(
                "options.txt", new FileInfo(3, ABC_SHA), "resourcepacks/pack.zip", new FileInfo(3, ABC_SHA), "resourcepacks/sub/nested.txt", new FileInfo(3, ABC_SHA)), null);
            zip.putNextEntry(new ZipEntry("options.txt"));
            zip.write(bytes);
            for (String path : Arrays.asList("resourcepacks/pack.zip", "resourcepacks/sub/nested.txt")) {
                zip.putNextEntry(new ZipEntry(path));
                zip.write("abc".getBytes(StandardCharsets.UTF_8));
            }
        }
        return file;
    }
}
