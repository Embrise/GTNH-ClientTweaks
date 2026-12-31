package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.Sha256;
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
            assertEquals(BuildVersion.VALUE, zip.sourceModVersion());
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

    private static final String FILE = "{\"size\":3,\"sha256\":\"" + ABC_SHA + "\"}";
    private static final String MANIFEST = "{\"formatVersion\":2,\"modVersion\":\"" + BuildVersion.VALUE + "\","
        + "\"exportedAt\":\"2026-12-31 15:00:00\",\"sourceInstance\":\"Fixture\",\"modpackVersion\":\"GTNH 2.9.3\","
        + "\"note\":\"\",\"items\":[{\"category\":\"GAME\"},{\"category\":\"PACKS\"}],"
        + "\"files\":{\"options.txt\":" + FILE + ",\"resourcepacks/pack.zip\":" + FILE
        + ",\"resourcepacks/sub/nested.txt\":" + FILE + "}}";

    @Test void rejectsUnsupportedArchiveWithoutChangingIt(@TempDir Path game) throws IOException {
        for (String metadata : List.of(
                "{\"formatVersion\":1,\"items\":[]}",
                MANIFEST.replace("\"formatVersion\":2", "\"formatVersion\":1"),
                MANIFEST.replace("\"formatVersion\":2", "\"formatVersion\":3"),
                MANIFEST.replace("\"formatVersion\":2", "\"formatVersion\":\"2\""),
                MANIFEST.replace("\"formatVersion\":2,", ""),
                MANIFEST.replace("\"formatVersion\":2,", "\"formatVersion\":2,\"hashes\":{},"),
                MANIFEST.replace("\"size\":3", "\"size\":3,\"ignored\":true"),
                MANIFEST.replace("\"category\":\"GAME\"", "\"category\":\"GAME\",\"title\":\"old\""),
                MANIFEST.replace(BuildVersion.VALUE, "0.5.0"),
                MANIFEST.replace(BuildVersion.VALUE, "2.8-0.5.0"),
                MANIFEST.replace(BuildVersion.VALUE, ""),
                MANIFEST.replace("\"modVersion\":\"" + BuildVersion.VALUE + "\",", ""))) {
            Path path = archive(game, "abc".getBytes(StandardCharsets.UTF_8), metadata);
            byte[] original = Files.readAllBytes(path);
            assertNull(ArchiveDiscovery.peek(path));
            assertRejected(path);
            assertArrayEquals(original, Files.readAllBytes(path));
        }
    }

    @Test void rejectsIncompleteOrAmbiguousListingMetadata(@TempDir Path game) throws IOException {
        for (String metadata : List.of(
                MANIFEST.replace("\"exportedAt\":\"2026-12-31 15:00:00\",", ""),
                MANIFEST.replace("2026-12-31", "2026-11-31"),
                MANIFEST.replace("\"items\":", "\"other\":"),
                MANIFEST.replace("\"GAME\"", "\"UNKNOWN\""),
                MANIFEST.replace("\"GAME\"", "\"WORLD\""),
                MANIFEST.replace("\"note\":\"\"", "\"note\":null"))) {
            Path path = archive(game, "abc".getBytes(StandardCharsets.UTF_8), metadata);
            assertNull(ArchiveDiscovery.peek(path));
            assertRejected(path);
        }
    }

    @Test void requiresExactFileInventoryWithSizeAndDigest(@TempDir Path game) throws IOException {
        for (String metadata : List.of(
                MANIFEST.replace("\"files\":", "\"other\":"),
                MANIFEST.replace("\"options.txt\":" + FILE + ",", ""),
                MANIFEST.replace("options.txt", "other.txt"),
                MANIFEST.replace("\"size\":3,", ""),
                MANIFEST.replace("\"size\":3", "\"size\":2"),
                MANIFEST.replace("\"size\":3", "\"size\":3.0"),
                MANIFEST.replace("\"size\":3", "\"size\":\"3\""),
                MANIFEST.replace("\"size\":3", "\"size\":-1"),
                MANIFEST.replace(FILE, "{\"size\":3}"),
                MANIFEST.replace(ABC_SHA, "bad"),
                MANIFEST.replace("\"sha256\":", "\"sha256\":null,\"sha256\":"))) {
            Path path = archive(game, "abc".getBytes(StandardCharsets.UTF_8), metadata);
            assertRejected(path);
        }
    }

    private static void assertRejected(Path path) {
        assertThrows(IOException.class, () -> {
            try (DataSource ignored = DataSource.openResolved(path)) { fail("Accepted invalid archive"); }
        });
    }

    private static Path archive(Path game, byte[] bytes) throws IOException {
        return archive(game, bytes, MANIFEST);
    }

    private static Path archive(Path game, byte[] bytes, String manifest) throws IOException {
        Path file = game.resolve("migration.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
            zip.write(manifest.getBytes(StandardCharsets.UTF_8));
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
