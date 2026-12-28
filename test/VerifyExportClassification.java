import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.ArchiveDiscovery;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Discovery metadata and the export completion summary must count the same categories. */
public final class VerifyExportClassification {
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static void group(Map<Category, SummaryGroup> expected, SummaryGroup value, Category... categories) {
        for (Category category : categories) check(expected.put(category, value) == null, "Duplicate fixture category");
    }

    private static Map<Category, SummaryGroup> expectedGroups() {
        Map<Category, SummaryGroup> expected = new EnumMap<>(Category.class);
        group(expected, SummaryGroup.PERSONAL, Category.GAME, Category.KEYS, Category.TWEAKS,
            Category.NEI_PREFS, Category.MAP_PREFS, Category.NEI_GLOBAL);
        group(expected, SummaryGroup.MULTIPLAYER, Category.SERVERS_DAT, Category.JM_MP, Category.VP_CLIENT, Category.TC_NODES);
        group(expected, SummaryGroup.WORLD, Category.WORLD);
        group(expected, SummaryGroup.EXTRAS, Category.PLANS, Category.PACK_ORDER, Category.PACKS, Category.SHADERS, Category.SHOTS);
        group(expected, SummaryGroup.CUSTOM_CFG, Category.CUSTOM_CFG);
        check(expected.size() == Category.values().length, "Every category needs an explicit summary expectation");
        return expected;
    }

    private static String formatted(Method format, int[] counts) throws Exception {
        return (String) format.invoke(null, counts[0], counts[1], counts[2], counts[3], counts[4], 0);
    }

    private static Map<String, Object> row(String category, String key, String summary) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("category", category);
        row.put("key", key);
        row.put("summary", summary);
        return row;
    }

    private static void writeZip(Path zip, List<Object> rows, boolean withHashes) throws Exception {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("formatVersion", 1);
        manifest.put("sourceInstance", "Fixture");
        manifest.put("modpackVersion", "GTNH 2.9.3");
        manifest.put("exportedAt", "2026-12-24 00:00:00");
        manifest.put("note", "Fixture note");
        manifest.put("modVersion", "2.9-0.4.1");
        manifest.put("items", rows);
        if (withHashes) {
            // Discovery only summarizes hashes here; full import validation remains separate.
            Map<String, Object> hashes = new LinkedHashMap<>();
            String digest = String.join("", Collections.nCopies(64, "0"));
            hashes.put("options.txt", digest);
            hashes.put("saves/World/level.dat", digest);
            manifest.put("sha256", hashes);
        }
        try (ZipOutputStream stream = new ZipOutputStream(Files.newOutputStream(zip), StandardCharsets.UTF_8)) {
            stream.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
            stream.write(MiniJson.toJson(manifest, false).getBytes(StandardCharsets.UTF_8));
            stream.closeEntry();
            stream.putNextEntry(new ZipEntry("saves/World/"));
            stream.closeEntry();
            stream.putNextEntry(new ZipEntry("options.txt"));
            stream.write(1);
            stream.closeEntry();
            stream.putNextEntry(new ZipEntry("saves/World/level.dat"));
            stream.write(2);
            stream.closeEntry();
        }
    }

    public static void run() throws Exception {
        Map<Category, SummaryGroup> expected = expectedGroups();
        Class<?> detail = Class.forName("gtnhclienttweaks.ui.migration.DetailContent");
        Method summary = detail.getDeclaredMethod("buildExportSummary", List.class);
        Method format = detail.getDeclaredMethod("formatCategoryCounts",
            int.class, int.class, int.class, int.class, int.class, int.class);
        summary.setAccessible(true);
        format.setAccessible(true);
        List<MigrationItem> items = new ArrayList<>();
        List<Object> zipRows = new ArrayList<>();
        for (Category category : Category.values()) {
            SummaryGroup group = expected.get(category);
            check(category.summaryGroup() == group, category + " summary classification");
            MigrationItem item = MigrationItem.simple(category, "fixture-" + category.name(), "Fixture");
            item.choose(true);
            items.add(item);
            int[] counts = new int[5];
            counts[group.ordinal()] = 1;
            check(formatted(format, counts).equals(summary.invoke(null, Collections.singletonList(item))),
                "Export completion count of " + category);
            zipRows.add(row(category.name(), category == Category.WORLD ? "world1" : "fixture",
                category == Category.WORLD ? "Fixture World" : "Fixture"));
        }
        MigrationItem unselected = MigrationItem.simple(Category.PACK_ORDER, "not-selected", "Fixture");
        unselected.choose(false);
        items.add(unselected);
        check(formatted(format, new int[]{6, 4, 1, 5, 1}).equals(summary.invoke(null, items)),
            "Combined summary, selected-only, original display order");

        zipRows.add(row("WORLD", "world2", "Fixture World"));
        zipRows.add(row("WORLD", "Fallback World", ""));
        zipRows.add(row("FUTURE_CATEGORY", "unknown", ""));
        zipRows.add(row("", "blank", ""));
        zipRows.add("not an object");
        Path root = Files.createTempDirectory("export-classification");
        try {
            for (boolean withHashes : new boolean[]{false, true}) {
                Path zip = root.resolve(withHashes ? "hashes.zip" : "legacy.zip");
                writeZip(zip, zipRows, withHashes);
                DiscoveredSource source = ArchiveDiscovery.peek(zip);
                check(source != null && source.personalCount == 6 && source.multiplayerCount == 4
                    && source.worldCount == 3 && source.extraCount == 5 && source.customCfgCount == 1 && source.fileCount == 2,
                    "Both archive formats count known items and payload files, ignoring unknown categories");
                check(source.worldNames.equals(Arrays.asList("Fixture World", "Fallback World")),
                    "World summary names are deduplicated and fall back to the manifest key");
                check("Fixture".equals(source.sourceInstance) && "GTNH 2.9.3".equals(source.modpackVersion)
                    && "Fixture note".equals(source.note) && "2.9-0.4.1".equals(source.modVersion),
                    "Unchanged archive metadata");
            }
        } finally {
            try (java.util.stream.Stream<Path> stream = Files.walk(root)) {
                for (Path path : (Iterable<Path>) stream.sorted(Comparator.reverseOrder())::iterator)
                    Files.deleteIfExists(path);
            }
        }
    }
}
