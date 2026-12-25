import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;

/** Native settings preview must constrain the actual import/export payload, not just its summary. */
public final class VerifyPersonalPreview {
    private static final String MAP = "journeymap/config/5.2/journeymap.";
    private static final String MINI = MAP + "minimap.config";
    private static final String FULL = MAP + "fullmap.config";
    private static final String WAYPOINT = MAP + "waypoint.config";
    private static final String OPTIONS = "options.txt";
    private static final String LOCAL = "// local\r\n{\n  \"zoomLevel\": 1\n}\n";
    private static final String REMOTE = "// old\n{\n  \"zoomLevel\": 4\n}\n";
    private static final String BAD_JSON = "{\n  \"zoomLevel\": 4,\n  \"showGrid\": true\n";
    private static final byte[] BAD_ENCODING = brokenEncoding();

    private static byte[] brokenEncoding() {
        byte[] prefix = "// invalid bytes: ".getBytes(StandardCharsets.UTF_8);
        byte[] suffix = "\n{\n  \"zoomLevel\": 4\n}\n".getBytes(StandardCharsets.UTF_8);
        byte[] bytes = Arrays.copyOf(prefix, prefix.length + 1 + suffix.length);
        bytes[prefix.length] = (byte) 0xff;
        System.arraycopy(suffix, 0, bytes, prefix.length + 1, suffix.length);
        return bytes;
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static void put(Path root, String path, String value) throws Exception {
        put(root, path, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void put(Path root, String path, byte[] value) throws Exception {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, value);
    }

    private static void importGoodSibling(MigrationPreview.Mode mode, Path source, Path target) throws Exception {
        MigrationPreview preview = MigrationPreview.read(mode, source, target, "", "", message -> {});
        MigrationItem map = preview.items.stream().filter(i -> i.category == Category.MAP_PREFS).findFirst()
            .orElseThrow(() -> new AssertionError("Readable sibling disappeared"));
        check(map.files.equals(Collections.singletonList(FULL))
            && map.filePreviews.keySet().equals(Collections.singleton(FULL))
            && map.filePreviews.get(FULL).changes.containsKey("zoomLevel"),
            "Only the successfully previewed native file belongs to the selected payload");
        check(preview.coverage.fileErrors(Category.MAP_PREFS).get(MINI) == Status.READ
            && preview.coverage.fileErrors(Category.MAP_PREFS).get(WAYPOINT) == Status.PARSE
            && preview.coverage.status(Category.MAP_PREFS) == Status.AVAILABLE,
            "Keep file-specific read/parse errors while the category remains selectable");
        MigrationPlan.apply(preview.items, MigrationPlan.Preset.ALL);
        MigrationPlan plan = new MigrationPlan(preview.items, false);
        check(plan.selection().stream().anyMatch(i -> i.category == Category.MAP_PREFS
            && i.files.equals(Collections.singletonList(FULL))), "Bulk selection cannot resurrect failed files");
        if (mode == MigrationPreview.Mode.INSTANCE)
            check(plan.selection().stream().noneMatch(i -> i.category == Category.PACK_ORDER
                || i.category == Category.GAME || i.category == Category.KEYS),
                "Unreadable shared options.txt must not re-enter via pack order");
        MigrationReport report = preview.importInto(target, "", "", plan, message -> {});
        check(report.filesWritten == 1
            && new String(Files.readAllBytes(target.resolve(FULL)), StandardCharsets.UTF_8).equals(LOCAL.replace(": 1", ": 4")),
            "A real import must edit the good sibling and only the good sibling");
        check(Files.isDirectory(target.resolve(MINI))
            && new String(Files.readAllBytes(target.resolve(MINI).resolve("keep")), StandardCharsets.UTF_8).equals("untouched")
            && Arrays.equals(Files.readAllBytes(target.resolve(WAYPOINT)), BAD_ENCODING),
            "The failed target files must be byte-for-byte untouched");
    }

    public static void run() throws Exception {
        Path root = Files.createTempDirectory("personal-preview-errors");
        try {
            Path src = Files.createDirectory(root.resolve("source"));
            Path target = Files.createDirectory(root.resolve("target"));
            Path zip = root.resolve("settings.zip");
            for (String file : Arrays.asList(MINI, FULL, WAYPOINT)) put(src, file, REMOTE);
            // A directory at a file path reliably causes read failure on Windows and Linux without ACL tricks.
            put(target, MINI + "/keep", "untouched");
            put(target, FULL, LOCAL);
            put(target, WAYPOINT, BAD_ENCODING);
            put(src, OPTIONS, "gamma:0.7\nkey_key.jump:5\nresourcePacks:[\"example.zip\"]\n");
            put(target, OPTIONS + "/keep", "untouched");
            importGoodSibling(MigrationPreview.Mode.INSTANCE, src, target);
            check(new String(Files.readAllBytes(target.resolve(OPTIONS).resolve("keep")), StandardCharsets.UTF_8).equals("untouched"),
                "No shared settings/order path may modify an unreadable target");
            MigrationPreview same = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, target, "", "", message -> {});
            check(same.items.stream().noneMatch(i -> i.category == Category.MAP_PREFS)
                && same.coverage.status(Category.MAP_PREFS) != Status.SAME
                && same.coverage.fileErrors(Category.MAP_PREFS).size() == 2,
                "A matching good sibling cannot make failed siblings appear identical");
            // Export a valid native package; its import must follow the same review and isolation rules.
            MigrationPreview export = MigrationPreview.read(MigrationPreview.Mode.EXPORT, src, src, "", "", message -> {});
            MigrationPlan.apply(export.items, MigrationPlan.Preset.ALL);
            export.exportTo(src, zip, false, "Fixture", "", "", new MigrationPlan(export.items, false), message -> {});
            put(target, FULL, LOCAL);
            importGoodSibling(MigrationPreview.Mode.ZIP, zip, target);

            // A syntactically damaged target may contain a matching value. It still must not be rewritten or counted as identical.
            put(target, WAYPOINT, BAD_JSON);
            put(target, FULL, LOCAL);
            MigrationPreview malformed = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, target, "", "", message -> {});
            check(malformed.coverage.fileErrors(Category.MAP_PREFS).get(WAYPOINT) == Status.PARSE,
                "A malformed JourneyMap JSON object cannot appear as a good preview");
            MigrationPlan.apply(malformed.items, MigrationPlan.Preset.ALL);
            malformed.importInto(target, "", "", new MigrationPlan(malformed.items, false), message -> {});
            check(new String(Files.readAllBytes(target.resolve(WAYPOINT)), StandardCharsets.UTF_8).equals(BAD_JSON), "Malformed target is preserved");

            // A source with a recognizable setting but invalid encoding must never enter an archive.
            put(src, MINI, BAD_ENCODING);
            MigrationPreview filtered = MigrationPreview.read(MigrationPreview.Mode.EXPORT, src, src, "", "", message -> {});
            check(filtered.coverage.fileErrors(Category.MAP_PREFS).get(MINI) == Status.PARSE
                && filtered.items.stream().filter(i -> i.category == Category.MAP_PREFS).allMatch(i -> !i.files.contains(MINI)),
                "Corrupt source bytes cannot become valid settings via replacement decoding");
            MigrationPlan.apply(filtered.items, MigrationPlan.Preset.ALL);
            Path filteredZip = root.resolve("filtered.zip");
            filtered.exportTo(src, filteredZip, false, "Fixture", "", "",
                new MigrationPlan(filtered.items, false), message -> {});
            try (DataSource archive = DataSource.openResolved(filteredZip)) {
                check(!archive.exists(MINI) && archive.exists(FULL), "Filtered native ZIP must omit the failed source");
            }
        } finally {
            try (java.util.stream.Stream<Path> tree = Files.walk(root)) {
                for (Path path : (Iterable<Path>) tree.sorted(Comparator.reverseOrder())::iterator)
                    Files.deleteIfExists(path);
            }
        }
    }
}
