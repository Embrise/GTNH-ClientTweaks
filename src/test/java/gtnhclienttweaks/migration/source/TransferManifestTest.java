package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class TransferManifestTest {
    // Fixed names from the 0.4.1 and clienttweaks.json writers. The summaries deliberately
    // describe more than the payload. Only the actual files may populate a review.
    private static final String LEGACY = """
        {"formatVersion":1,"exportedAt":"2026-12-01 11:22:33","sourceInstance":"Old",
         "modVersion":"2.9-0.4.1","modpackVersion":"GTNH 2.9.3","items":[
          {"category":"GAME"},{"category":"KEYS"},{"category":"TWEAKS"},{"category":"NEI_PREFS"},
          {"category":"MAP_PREFS"},{"category":"VP_CLIENT"},{"category":"JM_MP"},{"category":"TC_NODES"},
          {"category":"NEI_GLOBAL"},{"category":"SERVERS_DAT"},{"category":"PLANS"},{"category":"PACK_ORDER"},
          {"category":"PACKS"},{"category":"SHADERS"},{"category":"WORLD","summary":"Workshop"},
          {"category":"SHOTS"},{"category":"CUSTOM_CFG"},{"category":"JM_MP"}],
         "sha256":{"options.txt":"fdd5e4ccf7881da787952f535a381265e66a7700037c5f587329b52bcdbdc008"}}
        """;
    private static final String CURRENT = """
        {"producer":"Fixture","created":"2026-12-01 11:22:33","instance":"New","pack":"GTNH 2.9.3","note":"",
         "categories":["GAME","KEYS","TWEAKS","NEI_PREFS","MAP_PREFS","VP_CLIENT","JM_MP","TC_NODES",
          "NEI_GLOBAL","SERVERS_DAT","PLANS","PACK_ORDER","PACKS","SHADERS","WORLD","SHOTS","CUSTOM_CFG","JM_MP"],
         "worlds":["Workshop"],"files":{"options.txt":{
          "size":16,"sha256":"fdd5e4ccf7881da787952f535a381265e66a7700037c5f587329b52bcdbdc008"}}}
        """;

    @Test void bothFormatsKeepHistoricalCategoryNamesAndRescanActualFiles(@TempDir Path root) throws IOException {
        Path game = Files.createDirectory(root.resolve("game"));
        for (var sample : Map.of("gtnh-migration-manifest.json", LEGACY, "clienttweaks.json", CURRENT).entrySet()) {
            Path path = archive(root, sample.getKey(), sample.getValue());
            try (DataSource data = DataSource.openResolved(path)) {
                data.verifyContents(null);
                assertEquals(Map.of(SummaryGroup.PERSONAL, 6, SummaryGroup.MULTIPLAYER, 5,
                    SummaryGroup.EXTRAS, 5, SummaryGroup.WORLD, 1, SummaryGroup.CUSTOM_CFG, 1), data.description().counts);
                assertEquals(List.of("Workshop"), data.description().worldNames);
            }
            var preview = MigrationPreview.read(Mode.ZIP, path, game, "", "2.9.3", null);
            assertEquals(1, preview.items.size());
            assertEquals(List.of("options.txt"), preview.items.get(0).files());

            Path unknown = archive(root, sample.getKey(), sample.getValue().replace("NEI_GLOBAL", "UNKNOWN"));
            assertThrows(IOException.class, () -> DataSource.openResolved(unknown));
        }
    }

    private static Path archive(Path root, String name, String manifest) throws IOException {
        Path file = root.resolve("fixture.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(manifest.getBytes(UTF_8));
            zip.putNextEntry(new ZipEntry("options.txt"));
            zip.write("fullscreen:true\n".getBytes(UTF_8));
        }
        return file;
    }
}
