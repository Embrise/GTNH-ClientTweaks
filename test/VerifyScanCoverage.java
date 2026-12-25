import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;

/** Both phases and all categories use the same path diagnostics. */
public final class VerifyScanCoverage {
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static MigrationItem preview(Category category, String path, int same, int skipped, boolean changed) {
        MigrationItem item = category == Category.CUSTOM_CFG
            ? MigrationItem.customCfg(path, path, "Fixture")
            : MigrationItem.simple(category, path, "Fixture");
        item.files.add(path);
        MigrationItem.FilePreview file = new MigrationItem.FilePreview();
        file.same = same;
        for (int i = 0; i < skipped; i++) file.skippedSettings.put("skipped" + i, MigrationItem.SkipReason.NO_COMPATIBLE_VALUE);
        if (changed) file.changes.put("setting", new MigrationItem.SettingChange("1", "2"));
        item.filePreviews.put(path, file);
        return item;
    }

    private static void checkReadOnly(Map<String, Status> map) {
        try {
            map.put("unexpected", Status.SAME);
            throw new AssertionError("Observation views must be read only");
        } catch (UnsupportedOperationException expected) {
            // Returned maps cannot mutate the scan.
        }
    }

    private static void observations() {
        ScanCoverage coverage = new ScanCoverage();
        String shared = "options.txt";
        coverage.fileError(Category.GAME, shared, Status.READ);
        coverage.summarize(Arrays.asList(preview(Category.GAME, shared, 1, 0, false),
            preview(Category.KEYS, shared, 1, 0, false)), false);
        check(coverage.fileErrors(Category.GAME).get(shared) == Status.READ
            && !coverage.matching(Category.GAME).containsKey(shared)
            && coverage.matching(Category.KEYS).get(shared) == Status.SAME,
            "A shared path is observed independently for each category and a failure beats same");

        Category cat = Category.CUSTOM_CFG;
        String failed = "config/unreadable.cfg", matched = "config/matched.cfg", changed = "config/changed.cfg";
        coverage.fileError(cat, failed, Status.READ);
        coverage.record(cat, Status.DEFAULTS);
        MigrationItem missingPreview = MigrationItem.customCfg(failed, failed, "Fixture");
        missingPreview.files.add(failed);
        coverage.summarize(Arrays.asList(missingPreview, preview(cat, matched, 1, 0, false)), false);
        check(coverage.status(cat) == Status.READ && coverage.fileErrors(cat).get(failed) == Status.READ
            && coverage.matching(cat).get(matched) == Status.SAME,
            "Generic skip/default or matching siblings cannot mask a precise read failure");
        checkReadOnly(coverage.fileErrors(cat));
        checkReadOnly(coverage.matching(cat));
        MigrationItem good = preview(cat, changed, 0, 0, true);
        coverage.summarize(Collections.singletonList(good), false);
        check(coverage.status(cat) == Status.AVAILABLE && coverage.fileErrors(cat).containsKey(failed)
            && coverage.matching(cat).containsKey(matched) && coverage.selectable(good),
            "One successful sibling keeps the group selectable without losing warnings or matches");
        coverage.fileError(cat, matched, Status.PARSE);
        check(coverage.fileErrors(cat).get(matched) == Status.PARSE && !coverage.matching(cat).containsKey(matched),
            "A later concrete failure supersedes matching for that very file");
        coverage.fileError(cat, changed, Status.PARSE);
        check(coverage.status(cat) != Status.AVAILABLE && !coverage.selectable(good),
            "A failed former preview cannot remain selectable");
        coverage.summarize(Collections.singletonList(good), false);
        good.choose(true);
        check(good.filePreviews.isEmpty() && good.selectedFiles().isEmpty(),
            "A contradicted custom rule is removed from both preview and actual payload");

        ScanCoverage mixedCoverage = new ScanCoverage();
        MigrationItem mixed = preview(Category.GAME, shared, 0, 0, true);
        String sibling = "config/lwjgl3ify.cfg";
        MigrationItem.FilePreview usable = new MigrationItem.FilePreview();
        usable.changes.put("setting", new MigrationItem.SettingChange("1", "2"));
        usable.skippedSettings.put("skipped", MigrationItem.SkipReason.NO_COMPATIBLE_VALUE);
        mixed.files.add(sibling);
        String missing = "config/angelica-options.json";
        mixed.files.add(missing); // a path with no FilePreview at all, not a legitimate read-only preview
        String unchanged = "config/game-identical.cfg";
        MigrationItem.FilePreview onlySame = new MigrationItem.FilePreview();
        onlySame.same = 1;
        mixed.files.add(unchanged);
        mixed.filePreviews.put(unchanged, onlySame);
        mixed.filePreviews.put(sibling, usable);
        mixedCoverage.fileError(Category.GAME, shared, Status.PARSE);
        mixedCoverage.summarize(Collections.singletonList(mixed), false);
        mixed.choose(true);
        check(mixedCoverage.status(Category.GAME) == Status.AVAILABLE && mixedCoverage.selectable(mixed)
            && mixed.files.equals(Arrays.asList(sibling, unchanged))
            && mixed.filePreviews.keySet().equals(new java.util.HashSet<>(Arrays.asList(sibling, unchanged)))
            && mixed.filePreviews.get(sibling).skipped() == 1 && mixedCoverage.fileErrors(Category.GAME).get(shared) == Status.PARSE
            && mixedCoverage.fileErrors(Category.GAME).get(missing) == Status.SKIPPED
            && mixedCoverage.matching(Category.GAME).get(unchanged) == Status.SAME,
            "A whole-file parse failure removes only that path; a sibling with changes and skipped keys remains selectable");
        MigrationPlan selectedOnly = new MigrationPlan(Collections.singletonList(mixed), false);
        check(selectedOnly.selection().get(0).selectedFiles().equals(Collections.singletonList(sibling))
            && !selectedOnly.selection().get(0).includesFile(unchanged)
            && !selectedOnly.selection().get(0).includesFile(shared) && !selectedOnly.selection().get(0).includesFile(missing),
            "An actual plan and file iterator cannot revive the rejected settings path");

        ScanCoverage empty = new ScanCoverage();
        empty.record(cat, Status.BASELINE);
        empty.summarize(Collections.singletonList(preview(cat, matched, 0, 0, false)), false);
        check(empty.status(cat) == Status.BASELINE && empty.matching(cat).isEmpty(),
            "An unknown baseline and empty preview do not establish equality");
        empty.summarize(Collections.singletonList(preview(cat, matched, 3, 1, false)), false);
        check(empty.fileErrors(cat).get(matched) == null && empty.matching(cat).isEmpty(),
            "Some matching keys plus skipped keys are not a matching file");
        ScanCoverage exporting = new ScanCoverage();
        exporting.summarize(Collections.singletonList(preview(cat, matched, 2, 0, false)), true);
        check(exporting.matching(cat).isEmpty(), "Export cannot claim a comparison against a target");
    }

    private static void put(Path root, String path, byte[] data) throws Exception {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, data);
    }

    private static void put(Path root, String path, String text) throws Exception {
        put(root, path, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] invalidUtf8(String otherwiseValid) {
        byte[] prefix = "# broken ".getBytes(StandardCharsets.UTF_8);
        byte[] valid = ("\n" + otherwiseValid).getBytes(StandardCharsets.UTF_8);
        byte[] result = Arrays.copyOf(prefix, prefix.length + 1 + valid.length);
        result[prefix.length] = (byte) 0xff;
        System.arraycopy(valid, 0, result, prefix.length + 1, valid.length);
        return result;
    }

    private static void customConfigs() throws Exception {
        Path root = Files.createTempDirectory("coverage-cfg");
        try {
            Path source = root.resolve("src/GTNH_2.9.0"), target = root.resolve("dst/GTNH_2.9.3");
            String pollution = "config/GregTech/Pollution.cfg";
            String machines = "config/GregTech/GregTech.cfg";
            String food = "config/SpiceOfLife.cfg";
            String bloodmoon = "config/RandomThings.cfg";
            String changed = "pollution {\n    B:\"Activate Pollution\"=false\n}\n";
            byte[] corrupt = invalidUtf8(changed);
            put(source, pollution, changed);
            // The recognizable setting equals the source, but the file itself is invalid.
            put(target, pollution, corrupt);
            put(source, machines, "gregtech {\n    machines {\n        B:machineExplosions=false\n    }\n}\n");
            put(target, machines, "gregtech {\n    machines {\n        B:machineExplosions=true\n    }\n}\n");
            put(source, food, "\" main \" {\n    B:food.modifier.enabled=false\n}\n");
            put(target, food, "\" main \" {\n    B:food.modifier.enabled=false\n}\n");
            put(source, bloodmoon, invalidUtf8("settings {\n    D:BloodMoonChance=0\n}\n"));
            MigrationPreview result = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", message -> {});
            Category cat = Category.CUSTOM_CFG;
            check(result.coverage.fileErrors(cat).get(pollution) == Status.PARSE
                && result.coverage.fileErrors(cat).get(bloodmoon) == Status.PARSE
                && !result.coverage.matching(cat).containsKey(pollution)
                && result.coverage.matching(cat).get(food) == Status.SAME
                && result.coverage.status(cat) == Status.AVAILABLE,
                "Real target/source parse errors and matching rules retain their distinct meanings");
            long machinesBytes = Files.size(source.resolve(machines));
            check(result.items.stream().filter(i -> i.category == cat).count() == 1
                && result.items.stream().anyMatch(i -> i.category == cat && i.sourceRelDir.equals(machines)
                    && i.files.equals(Collections.singletonList(machines)) && i.bytes == machinesBytes),
                "Only valid, changed gameplay rules are selectable");
            MigrationPlan.apply(result.items, MigrationPlan.Preset.ALL);
            result.importInto(target, "", "", new MigrationPlan(result.items, false), message -> {});
            check(Arrays.equals(Files.readAllBytes(target.resolve(pollution)), corrupt)
                && new String(Files.readAllBytes(target.resolve(machines)), StandardCharsets.UTF_8).contains("B:machineExplosions=false"),
                "Actual import must preserve corrupted target bytes and apply a sound sibling");
            Files.delete(target.resolve(pollution));
            Files.createDirectory(target.resolve(pollution));
            result = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", message -> {});
            check(result.coverage.fileErrors(cat).get(pollution) == Status.READ
                && !result.coverage.matching(cat).containsKey(pollution),
                "Unreadable target path keeps precise read failure rather than generic skip or match");
        } finally {
            try (java.util.stream.Stream<Path> tree = Files.walk(root)) {
                for (Path path : (Iterable<Path>) tree.sorted(Comparator.reverseOrder())::iterator)
                    Files.deleteIfExists(path);
            }
        }
    }

    public static void run() throws Exception {
        observations();
        customConfigs();
    }
}
