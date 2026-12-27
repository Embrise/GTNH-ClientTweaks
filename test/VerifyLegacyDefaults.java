import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.pack.PackCatalog;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public final class VerifyLegacyDefaults {
    private static final String OPTIONS = "options.txt", HRTF = "config/lwjgl3ify.cfg";
    private static final String P = "key_key.openCompendium", O = "key_key.gt.open_radial_menu",
        V = "key_key.placeItem", SOUND = "openalcontext.B:enableHRTF", JUMP = "key_key.jump";

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static void put(Path root, String path, String text) throws Exception {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }
    private static String read(Path root, String path) throws Exception {
        return new String(Files.readAllBytes(root.resolve(path)), StandardCharsets.UTF_8);
    }
    private static MigrationItem item(MigrationPreview preview, Category cat) {
        return preview.items.stream().filter(i -> i.category == cat).findFirst().orElseThrow(AssertionError::new);
    }
    private static void target(Path dst) throws Exception {
        put(dst, OPTIONS, P + ":0\n" + O + ":0\n" + V + ":0\n" + JUMP + ":1\nmouseSensitivity:0.5\n");
        put(dst, HRTF, "openalcontext {\n B:enableHRTF=true\n}\n");
    }
    private static MigrationPreview readPreview(MigrationPreview.Mode mode, Path src, Path dst) throws Exception {
        return MigrationPreview.read(mode, src, dst, "", "GTNH 2.9.3", m -> {});
    }

    public static void run() throws Exception {
        check("0".equals(PackCatalog.defaultValue(OPTIONS, "GTNH 2.9.1", P))
            && "24".equals(PackCatalog.defaultValue(OPTIONS, "GTNH 2.9.2", O))
            && "0".equals(PackCatalog.defaultValue(OPTIONS, "GTNH 2.9.2", V))
            && PackCatalog.defaultValue(OPTIONS, "unknown", P) == null, "Verified version-specific key defaults");
        String[][] defaults = {{"25", "24", "47"}, {"0", "24", "0"}, {"0", "24", "0"}, {"0", "0", "0"}};
        String[] keysToCheck = {P, O, V};
        for (int v = 0; v < defaults.length; v++) for (int k = 0; k < keysToCheck.length; k++)
            check(defaults[v][k].equals(PackCatalog.defaultValue(OPTIONS, "GTNH 2.9." + v, keysToCheck[k])),
                "Every observed registration remains unchanged");
        java.lang.reflect.Field field = PackCatalog.class.getDeclaredField("ROOT");
        field.setAccessible(true);
        java.util.Map<?,?> catalog = (java.util.Map<?,?>)field.get(null);
        java.util.List<Object> versions = gtnhclienttweaks.codec.MiniJson.asArray(catalog.get("versions"));
        versions.add("2.9.999");
        try {
            check(PackCatalog.hasVersion("GTNH 2.9.999") && PackCatalog.defaultValue(OPTIONS, "2.9.999", P) == null
                && PackCatalog.defaultValue(OPTIONS, "2.9.999", O) == null && PackCatalog.defaultValue(OPTIONS, "2.9.999", V) == null,
                "Even a recognized new catalog version does not inherit unverified registration defaults");
        } finally { versions.remove("2.9.999"); }
        java.util.Map<String,Object> groups = gtnhclienttweaks.codec.MiniJson.asObject(catalog.get("defaults"));
        java.util.Map<String,Object> registered = gtnhclienttweaks.codec.MiniJson.asObject(groups.get(OPTIONS));
        Object original = registered.get(P);
        for (Object malformed : new Object[]{null, "25", 25, java.util.Collections.singletonMap("2.9.0", "bad"),
                java.util.Collections.singletonMap("2.9.0", "99999999999999")}) {
            try {
                if (malformed == null) registered.remove(P);
                else registered.put(P, malformed);
                check(PackCatalog.defaultValue(OPTIONS, "2.9.0", P) == null, "No assumed or malformed key default");
            } finally { registered.put(P, original); }
        }
        Path root = Files.createTempDirectory("ct-defaults");
        try {
            Path src = Files.createDirectories(root.resolve("source/GTNH_2.9.0"));
            Path dst = Files.createDirectories(root.resolve("target/GTNH_2.9.3"));
            Files.createDirectories(src.resolve("mods"));
            Files.createDirectories(dst.resolve("mods"));
            put(src, OPTIONS, P + ":25:NONE\n" + O + ":24\n" + V + ":47\n" + JUMP + ":57\nmouseSensitivity:0.7\n");
            put(src, HRTF, "openalcontext {\n B:enableHRTF=false\n}\n");
            target(dst);
            MigrationPreview preview = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            MigrationItem keys = item(preview, Category.KEYS), game = item(preview, Category.GAME);
            MigrationSelection selection = new MigrationSelection(preview.items);
            check(keys.ordinarySettingCount() == 1 && keys.bothDefaultSettingCount() == 3
                && game.ordinarySettingCount() == 1 && game.bothDefaultSettingCount() == 1
                && keys.summaryLegacyCount() == 0 && game.summaryLegacyCount() == 0
                && keys.offeredSettingCount() == 1 && game.offeredSettingCount() == 1
                && keys.selectedBothDefaultSettingCount() == 0 && game.selectedBothDefaultSettingCount() == 0,
                "Different untouched official baselines are visible manual choices, not offered ordinary totals");
            MigrationSelection.GroupSummary summary = MigrationSelection.summarizeGroup(java.util.Arrays.asList(keys, game));
            check(summary.displaySelected == 2 && summary.displayTotal == 2
                && summary.bothDefaultTotal == 4 && summary.bothDefaultSelected == 0 && summary.legacyTotal == 0,
                "Unselected baseline differences don't affect totals or extra legacy summary");
            selection.apply(MigrationPlan.Preset.ALL);
            MigrationPlan baseline = new MigrationPlan(preview.items, false);
            check(baseline.legacyTotal == 0 && baseline.legacySelected == 0 && baseline.changes == 2,
                "Untouched official defaults must not enter bulk execution or extra review summary");
            selection.apply(MigrationPlan.Preset.CLEAR);
            check(selection.toggleSetting(keys, OPTIONS, O) && selection.toggleSetting(game, HRTF, SOUND),
                "Manually selecting the official old value is allowed");
            check(keys.offeredCount(OPTIONS) == 2 && keys.selectedBothDefaultCount(OPTIONS) == 1
                && game.offeredCount(HRTF) == 1 && game.selectedBothDefaultCount(HRTF) == 1,
                "A selected official baseline difference increases its own offered count");
            MigrationPlan both = new MigrationPlan(preview.items, false);
            check(both.changes == 2 && both.legacyDefaults.isEmpty() && both.legacyTotal == 0,
                "Frozen manual choices enter the plan but not the extra summary");
            check(selection.toggleFile(keys, OPTIONS) && keys.includesSetting(OPTIONS, O),
                "File bulk operations preserve manual official baseline choice");
            selection.apply(MigrationPlan.Preset.ALL);
            check(keys.selectedBothDefaultSettingCount() == 1 && game.selectedBothDefaultSettingCount() == 1,
                "Select all preserves existing official manual choices without adding others");
            selection.apply(MigrationPlan.Preset.CLEAR);
            check(!keys.selected() && !game.selected() && both.changes == 2
                && both.selection().stream().anyMatch(i -> i.includesSetting(HRTF, SOUND)),
                "Clear removes live manual choices but cannot mutate frozen execution");
            Path zip = root.resolve("explicit-legacy.zip");
            MigrationEngine.executeExport(src, both.selection(), zip, "Fixture", "GTNH 2.9.0", "", false, m -> {});
            try (DataSource archive = DataSource.openResolved(zip)) {
                String payload = new String(archive.readFile(OPTIONS), StandardCharsets.UTF_8);
                check(payload.contains(O + ":24") && !payload.contains(P + ":") && !payload.contains(V + ":")
                    && !payload.contains(JUMP + ":"), "Export includes only explicitly selected baseline key");
                check(new String(archive.readFile(HRTF), StandardCharsets.UTF_8).contains("enableHRTF=false"),
                    "Export must not refilter explicitly selected official old sound value");
            }
            preview.importInto(dst, "", "GTNH 2.9.3", both, m -> {});
            check(read(dst, OPTIONS).contains(O + ":24") && read(dst, OPTIONS).contains(P + ":0")
                && read(dst, OPTIONS).contains(JUMP + ":1") && read(dst, HRTF).contains("enableHRTF=false"),
                "Manual baseline import really changes only selected values");
            target(dst);
            preview = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            selection = new MigrationSelection(preview.items);
            selection.apply(MigrationPlan.Preset.ALL);
            preview.importInto(dst, "", "GTNH 2.9.3", new MigrationPlan(preview.items, false), m -> {});
            check(read(dst, OPTIONS).contains(P + ":0") && read(dst, OPTIONS).contains(O + ":0")
                && read(dst, OPTIONS).contains(V + ":0") && read(dst, OPTIONS).contains(JUMP + ":57")
                && read(dst, HRTF).equals("openalcontext {\n B:enableHRTF=true\n}\n"),
                "Ordinary bulk migration cannot rewrite unselected official baseline differences");
            // Manual baseline choices must not swallow genuine neighboring diagnostics.
            put(src, OPTIONS, P + ":25:NONE\n" + O + ":24\n" + V + ":47\nkey_key_inventory:18\nkey_fixture_missing:19\n");
            put(dst, OPTIONS, P + ":0\n" + O + ":0\n" + V + ":0\nkey_key_inventory:18\n");
            MigrationPreview diagnostic = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            MigrationItem diagnosticKeys = item(diagnostic, Category.KEYS);
            MigrationItem.FilePreview observed = diagnosticKeys.filePreviews.get(OPTIONS);
            check(observed != null && observed.bothDefaultCount() == 3 && observed.same == 1
                    && observed.skippedSettings.size() == 1 && observed.skippedSettings.containsKey("key_fixture_missing")
                    && diagnosticKeys.ordinarySettingCount() == 0 && diagnosticKeys.offeredSettingCount() == 0,
                "Genuine same and skipped siblings remain separate from three optional baseline differences");
            selection = new MigrationSelection(diagnostic.items);
            selection.apply(MigrationPlan.Preset.ALL);
            check(!diagnosticKeys.selected(), "A direct baseline-only item is never bulk-selected");
            MigrationItem bookmark = MigrationItem.simple(Category.NEI_GLOBAL, "bookmarks", "Bookmark");
            bookmark.choose(true);
            List<MigrationItem> mixed = java.util.Arrays.asList(bookmark, diagnosticKeys);
            MigrationSelection.GroupSummary mixedSummary = MigrationSelection.summarizeGroup(mixed);
            check(mixedSummary.countUnit == MigrationSelection.CountUnit.ITEMS
                    && mixedSummary.displayTotal == 1 && mixedSummary.displaySelected == 1 && !mixedSummary.partial()
                    && mixedSummary.bothDefaultOnlyTotal == 1 && mixedSummary.bothDefaultOnlySelected == 0,
                "Unselected baseline-only item does not make a mixed group falsely partial");
            check(selection.toggleSetting(diagnosticKeys, OPTIONS, P) && diagnosticKeys.offeredSettingCount() == 1,
                "A direct baseline-only item is hand-selectable");
            mixedSummary = MigrationSelection.summarizeGroup(mixed);
            check(mixedSummary.displayTotal == 2 && mixedSummary.displaySelected == 2 && !mixedSummary.partial()
                    && mixedSummary.bothDefaultOnlySelected == 1,
                "Manually selected baseline-only item enters the mixed item denominator");
            put(src, OPTIONS, P + ":25:NONE\n" + O + ":24\n" + V + ":47\n" + JUMP + ":57\nmouseSensitivity:0.7\n");
            // A target with customized values is not an untouched pack baseline.
            put(dst, OPTIONS, P + ":31\n" + O + ":32\n" + V + ":33\n" + JUMP + ":1\nmouseSensitivity:0.5\n");
            preview = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            keys = item(preview, Category.KEYS); game = item(preview, Category.GAME);
            selection = new MigrationSelection(preview.items);
            check(keys.ordinarySettingCount() == 1 && keys.legacyDefaultCount() == 3
                && game.ordinarySettingCount() == 1 && game.bothDefaultSettingCount() == 1 && game.summaryLegacyCount() == 0
                && keys.selectedLegacyDefaultCount() == 0,
                "Customized target values retain the explicit old-default alternatives");
            selection.apply(MigrationPlan.Preset.ALL);
            check(keys.selectedOrdinarySettingCount() == 1 && keys.selectedLegacyDefaultCount() == 0,
                "Select all never adds old defaults");
            check(selection.toggleSetting(keys, OPTIONS, P), "Explicit previous default is selectable");
            selection.toggleFile(keys, OPTIONS);
            check(keys.includesSetting(OPTIONS, P) && !keys.includesSetting(OPTIONS, JUMP), "File toggle affects ordinary fields only");
            selection.apply(MigrationPlan.Preset.ALL);
            check(keys.includesSetting(OPTIONS, P) && keys.includesSetting(OPTIONS, JUMP), "All preserves explicit old choice");
            selection.toggleGroup(java.util.Arrays.asList(keys, game));
            check(keys.includesSetting(OPTIONS, P) && !keys.includesSetting(OPTIONS, JUMP), "Parent toggle preserves explicit old choice");
            selection.apply(MigrationPlan.Preset.CLEAR);
            check(!keys.selected() && !game.selected(), "Clear explicitly removes all choices");
            selection.apply(MigrationPlan.Preset.RECOMMENDED);
            MigrationPlan ordinary = new MigrationPlan(preview.items, false);
            check(ordinary.legacyTotal == 3 && ordinary.legacySelected == 0, "Review accounts for unselected defaults");
            preview.importInto(dst, "", "GTNH 2.9.3", ordinary, m -> {});
            check(read(dst, OPTIONS).contains(P + ":31") && read(dst, OPTIONS).contains(JUMP + ":57")
                && read(dst, OPTIONS).contains("mouseSensitivity:0.7") && read(dst, HRTF).contains("enableHRTF=true"),
                "Real default import applies ordinary fields and leaves old-default fields alone");
            target(dst);
            put(dst, OPTIONS, P + ":31\n" + O + ":32\n" + V + ":33\n" + JUMP + ":1\nmouseSensitivity:0.5\n");
            preview = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            keys = item(preview, Category.KEYS); game = item(preview, Category.GAME);
            selection = new MigrationSelection(preview.items);
            selection.apply(MigrationPlan.Preset.CLEAR);
            selection.toggleSetting(keys, OPTIONS, O);
            MigrationPlan manual = new MigrationPlan(preview.items, false);
            check(manual.legacySelected == 1 && manual.withConfirmations(true, false).legacyDefaults == manual.legacyDefaults,
                "Plan freezes selected defaults and shares immutable review entries");
            selection.apply(MigrationPlan.Preset.CLEAR);
            check(manual.legacySelected == 1 && manual.selection().stream().anyMatch(i -> i.includesSetting(OPTIONS, O)),
                "Frozen plan ignores subsequent live selection");
            preview.importInto(dst, "", "GTNH 2.9.3", manual, m -> {});
            check(read(dst, OPTIONS).contains(O + ":24") && read(dst, OPTIONS).contains(P + ":31")
                && read(dst, HRTF).contains("enableHRTF=true"), "Explicit old defaults really migrate without touching untaken defaults");
            target(dst);
            MigrationPreview archived = readPreview(MigrationPreview.Mode.ZIP, zip, dst);
            keys = item(archived, Category.KEYS); game = item(archived, Category.GAME);
            check(keys.ordinarySettingCount() == 0 && keys.summaryLegacyCount() == 1 && game.summaryLegacyCount() == 1
                && keys.bothDefaultSettingCount() == 0 && game.bothDefaultSettingCount() == 0,
                "Old ZIP explicit payload stays visible, including legacy-only categories");
            selection = new MigrationSelection(archived.items);
            selection.apply(MigrationPlan.Preset.ALL);
            check(!keys.selected() && !game.selected(), "Legacy-only items are not bulk-selected");
            selection.toggleSetting(keys, OPTIONS, O);
            selection.toggleSetting(game, HRTF, SOUND);
            archived.importInto(dst, "", "GTNH 2.9.3", new MigrationPlan(archived.items, false), m -> {});
            check(read(dst, OPTIONS).contains(O + ":24") && read(dst, HRTF).contains("enableHRTF=false"),
                "Explicit ZIP legacy values can be migrated, not silently dropped");
            // Controlling explicitly serializes NONE in some historical options. Real
            // modifiers are custom preferences, and equivalent NONE target values are not changes.
            put(src, OPTIONS, P + ":25:NONE\n" + O + ":24:SHIFT\n" + V + ":47\n");
            put(dst, OPTIONS, P + ":31\n" + O + ":0\n" + V + ":47:NONE\n");
            preview = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            keys = item(preview, Category.KEYS);
            check(keys.legacyDefaultCount() == 1 && keys.filePreviews.get(OPTIONS).legacyDefaults.containsKey(P)
                    && keys.ordinarySettingCount() == 1 && keys.includesSetting(OPTIONS, O)
                    && !keys.includesSetting(OPTIONS, P) && !keys.filePreviews.get(OPTIONS).changes.containsKey(V)
                    && keys.filePreviews.get(OPTIONS).same == 1,
                "NONE is equivalent only for reliable legacy defaults, genuine SHIFT stays ordinary");
            preview.importInto(dst, "", "GTNH 2.9.3", new MigrationPlan(preview.items, false), m -> {});
            check(read(dst, OPTIONS).contains(O + ":24:SHIFT") && read(dst, OPTIONS).contains(P + ":31")
                    && read(dst, OPTIONS).contains(V + ":47:NONE"),
                "Native import preserves raw modifiers and semantically identical target fields");

        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(path);
            }
        }
    }
}
