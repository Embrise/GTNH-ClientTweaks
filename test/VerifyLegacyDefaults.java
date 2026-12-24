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
            check(keys.ordinarySettingCount() == 1 && keys.legacyDefaultCount() == 3
                && game.ordinarySettingCount() == 1 && game.legacyDefaultCount() == 1
                && keys.selectedLegacyDefaultCount() == 0 && game.selectedLegacyDefaultCount() == 0,
                "Initial selection isolates four previous official defaults from actual ordinary changes");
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
            check(ordinary.legacyTotal == 4 && ordinary.legacySelected == 0, "Review accounts for unselected defaults");
            preview.importInto(dst, "", "GTNH 2.9.3", ordinary, m -> {});
            check(read(dst, OPTIONS).contains(P + ":0") && read(dst, OPTIONS).contains(JUMP + ":57")
                && read(dst, OPTIONS).contains("mouseSensitivity:0.7") && read(dst, HRTF).contains("enableHRTF=true"),
                "Real default import applies ordinary fields and leaves old-default fields alone");
            target(dst);
            preview = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            keys = item(preview, Category.KEYS); game = item(preview, Category.GAME);
            selection = new MigrationSelection(preview.items);
            selection.apply(MigrationPlan.Preset.CLEAR);
            selection.toggleSetting(keys, OPTIONS, O);
            selection.toggleSetting(game, HRTF, SOUND);
            MigrationPlan manual = new MigrationPlan(preview.items, false);
            check(manual.legacySelected == 2 && manual.withConfirmations(true, false).legacyDefaults == manual.legacyDefaults,
                "Plan freezes selected defaults and shares immutable review entries");
            selection.apply(MigrationPlan.Preset.CLEAR);
            check(manual.legacySelected == 2 && manual.selection().stream().anyMatch(i -> i.includesSetting(HRTF, SOUND)),
                "Frozen plan ignores subsequent live selection");
            Path zip = root.resolve("explicit-legacy.zip");
            MigrationEngine.executeExport(src, manual.selection(), zip, "Fixture", "GTNH 2.9.0", "", false, m -> {});
            try (DataSource archive = DataSource.openResolved(zip)) {
                check(new String(archive.readFile(HRTF), StandardCharsets.UTF_8).contains("enableHRTF=false"),
                    "Export must not refilter explicit old default from payload");
                check(new String(archive.readFile(OPTIONS), StandardCharsets.UTF_8).contains(O + ":24"),
                    "Export preserves selected old key only");
            }
            preview.importInto(dst, "", "GTNH 2.9.3", manual, m -> {});
            check(read(dst, OPTIONS).contains(O + ":24") && read(dst, OPTIONS).contains(P + ":0")
                && read(dst, HRTF).contains("enableHRTF=false"), "Explicit old defaults really migrate");
            target(dst);
            MigrationPreview archived = readPreview(MigrationPreview.Mode.ZIP, zip, dst);
            keys = item(archived, Category.KEYS); game = item(archived, Category.GAME);
            check(keys.ordinarySettingCount() == 0 && keys.legacyDefaultCount() == 1 && game.legacyDefaultCount() == 1,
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
            put(dst, OPTIONS, P + ":0\n" + O + ":0\n" + V + ":47:NONE\n");
            preview = readPreview(MigrationPreview.Mode.INSTANCE, src, dst);
            keys = item(preview, Category.KEYS);
            check(keys.legacyDefaultCount() == 1 && keys.filePreviews.get(OPTIONS).legacyDefaults.containsKey(P)
                    && keys.ordinarySettingCount() == 1 && keys.includesSetting(OPTIONS, O)
                    && !keys.includesSetting(OPTIONS, P) && !keys.filePreviews.get(OPTIONS).changes.containsKey(V)
                    && keys.filePreviews.get(OPTIONS).same == 1,
                "NONE is equivalent only for reliable legacy defaults, genuine SHIFT stays ordinary");
            preview.importInto(dst, "", "GTNH 2.9.3", new MigrationPlan(preview.items, false), m -> {});
            check(read(dst, OPTIONS).contains(O + ":24:SHIFT") && read(dst, OPTIONS).contains(P + ":0")
                    && read(dst, OPTIONS).contains(V + ":47:NONE"),
                "Native import preserves raw modifiers and semantically identical target fields");

        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(path);
            }
        }
    }
}
