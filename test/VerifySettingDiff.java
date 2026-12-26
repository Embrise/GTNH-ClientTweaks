import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SkipReason;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.PackCatalog;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Both diff views must classify the result of their real native merge without blurring equality rules. */
public final class VerifySettingDiff {
    private static final String OPTIONS = "options.txt";
    private static final String RULES = "config/InfernalMobs.cfg";
    private static final String ELITE = "general.I:eliteRarity";
    private static final String ULTRA = "general.I:ultraRarity";
    private static final String INFERNO = "general.I:infernoRarity";

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8); }
    private static void put(Path root, String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes(content));
    }
    private static MigrationItem item(Category category, String path) {
        MigrationItem result = MigrationItem.simple(category, path, "Example");
        result.files.add(path);
        result.choose(true);
        return result;
    }

    public static void run() throws Exception {
        Path root = Files.createTempDirectory("setting-diff");
        try {
            personal(root);
            custom(root);
            skipReasons(root);
            reviewedScope(root);
        } finally {
            try (java.util.stream.Stream<Path> tree = Files.walk(root)) {
                for (Path path : (Iterable<Path>) tree.sorted(Comparator.reverseOrder())::iterator)
                    Files.deleteIfExists(path);
            }
        }
    }

    private static void personal(Path root) throws Exception {
        Path src = Files.createDirectory(root.resolve("personal-source"));
        Path dst = Files.createDirectory(root.resolve("personal-target"));
        Path fresh = Files.createDirectory(root.resolve("personal-fresh"));
        String original = "mouseSensitivity:0.50\ngamma:0.1\nclouds:true\nlastServer:example.test\n";
        String filtered = "mouseSensitivity:0.50\ngamma:0.1\nclouds:true\n";
        String existing = "mouseSensitivity:0.5\ngamma:0.1\nunknownSetting:keep\n";
        put(src, OPTIONS, original);
        put(dst, OPTIONS, existing);
        EnumSet<Category> chosen = EnumSet.of(Category.GAME);
        try (DataSource source = DataSource.open(src)) {
            MigrationItem settings = item(Category.GAME, OPTIONS);
            String summary = PersonalSettings.preview(source, settings, dst, new SettingsSnapshot(), false, new ScanCoverage());
            FilePreview preview = settings.filePreviews.get(OPTIONS);
            check(preview.same == 1 && preview.skipped() == 1 && preview.changes.size() == 1
                && "0.5".equals(preview.changes.get("mouseSensitivity").before)
                && "0.50".equals(preview.changes.get("mouseSensitivity").value)
                && preview.notes.isEmpty() && preview.skippedSettings.get("clouds") == SkipReason.TARGET_KEY_MISSING
                && summary.equals(L10n.tr("gtnhclienttweaks.migration.personal.previewSkip", 1, 1, 1)),
                "Raw personal equality must distinguish 0.5 from 0.50, and a missing existing key is skipped");
            List<String> warnings = new ArrayList<>();
            byte[] merged = PersonalSettings.merge(OPTIONS, bytes(original), bytes(existing), chosen, null, warnings,
                "", Collections.singletonList(settings));
            check(text(merged).equals(existing.replace("0.5", "0.50")) && warnings.isEmpty(),
                "Reviewed merge changes only previewed raw value; known skips are not reapplied");
            check(text(PersonalSettings.merge(OPTIONS, bytes(original), bytes(existing), chosen, null, warnings, ""))
                .equals(text(merged)) && warnings.size() == 1, "Unreviewed low-level merge still reports native skips");

            MigrationItem first = item(Category.GAME, OPTIONS);
            PersonalSettings.preview(source, first, fresh, new SettingsSnapshot(), false, new ScanCoverage());
            FilePreview firstView = first.filePreviews.get(OPTIONS);
            check(firstView.same == 0 && firstView.skipped() == 0 && firstView.changes.size() == 3
                && firstView.changes.values().stream().allMatch(change -> change.before == null),
                "First-time writable personal settings show no prior value");
            warnings.clear();
            check(text(PersonalSettings.merge(OPTIONS, bytes(original), null, chosen, null, warnings, "",
                Collections.singletonList(first))).equals(filtered) && warnings.isEmpty(), "Fresh import matches the preview");

            MigrationItem export = item(Category.GAME, OPTIONS);
            PersonalSettings.preview(source, export, src, new SettingsSnapshot(), true, new ScanCoverage());
            FilePreview exported = export.filePreviews.get(OPTIONS);
            check(exported.same == 0 && exported.skipped() == 0 && exported.changes.size() == 3
                && exported.changes.values().stream().allMatch(change -> change.before == null)
                && text(PersonalSettings.filter(OPTIONS, bytes(original), chosen, "", Collections.singletonList(export)))
                    .equals(filtered), "Personal export shows the actual whitelisted native payload, not target values");
        }
    }

    private static void skipReasons(Path root) throws Exception {
        Path src = Files.createDirectory(root.resolve("skip-source"));
        Path dst = Files.createDirectory(root.resolve("skip-target"));
        put(src, OPTIONS, "key_key.jump:1\nkey_key.forward:2\nkey_key.back:3\ngamma:0.5\n");
        put(dst, OPTIONS, "key_key.jump:INVALID\nkey_key.back:3\ngamma:0.2\n");
        MigrationPreview result = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
        FilePreview readOnly = result.coverage.readOnlySettings(Category.KEYS).get(OPTIONS);
        check(readOnly != null && readOnly.same == 1 && readOnly.skipped() == 2
            && readOnly.skippedSettings.get("key_key.forward") == SkipReason.TARGET_KEY_MISSING
            && readOnly.skippedSettings.get("key_key.jump") == SkipReason.TARGET_VALUE_UNSUPPORTED
            && result.items.stream().noneMatch(item -> item.category == Category.KEYS)
            && result.items.stream().anyMatch(item -> item.category == Category.GAME && item.settingCount() == 1)
            && result.coverage.status(Category.KEYS) == ScanCoverage.Status.SKIPPED_FIELDS
            && result.coverage.fileErrors(Category.KEYS).isEmpty(),
            "Read-only field skips survive the actual scan without entering the plan, and share options.txt safely");
        gtnhclienttweaks.ui.migration.VerifyMigrationDetailAdjustments.checkReadOnlyScan(result);
    }

    private static void reviewedScope(Path root) throws Exception {
        Path src = Files.createDirectories(root.resolve("review-source/GTNH_2.9.0"));
        Path dst = Files.createDirectories(root.resolve("review-target/GTNH_2.9.3"));
        String video = "config/angelica-options.json";
        String source = "gamma:0.5\nclouds:true\n";
        String target = "gamma:0.1\ngamma:0.5\n";
        put(src, OPTIONS, source);
        put(dst, OPTIONS, target);
        put(src, video, "{\"quality\":{\"biome_blend_radius\":7}}\n");
        put(dst, video, "{\"quality\":{\"biome_blend_radius\":1}}\n");
        MigrationPreview result = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
        gtnhclienttweaks.migration.model.MigrationPlan.apply(result.items, gtnhclienttweaks.migration.model.MigrationPlan.Preset.ALL);
        MigrationItem game = result.items.stream().filter(i -> i.category == Category.GAME).findFirst().get();
        check(game.filePreviews.get(OPTIONS).same == 1 && game.filePreviews.get(OPTIONS).skipped() == 1
            && game.filePreviews.get(OPTIONS).changes.isEmpty() && game.selectedFiles().equals(Collections.singletonList(video))
            && !game.includesFile(OPTIONS) && !game.includesSetting(OPTIONS, "gamma"),
            "Select-all cannot make a read-only sibling a selected file");
        gtnhclienttweaks.migration.model.MigrationReport report = result.importInto(dst, "", "",
            new gtnhclienttweaks.migration.model.MigrationPlan(result.items, false), m -> {});
        check(Arrays.equals(bytes(target), Files.readAllBytes(dst.resolve(OPTIONS))) && report.settingsFiles == 1
            && text(Files.readAllBytes(dst.resolve(video))).contains("7") && !report.warnings.isEmpty(),
            "Real select-all imports valid sibling, retains observation warning and preserves duplicate-key file byte-for-byte");
        put(src, OPTIONS, source + "mouseSensitivity:0.7\n");
        put(dst, OPTIONS, target + "mouseSensitivity:0.1\n");
        result = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
        gtnhclienttweaks.migration.model.MigrationPlan.apply(result.items, gtnhclienttweaks.migration.model.MigrationPlan.Preset.ALL);
        result.importInto(dst, "", "", new gtnhclienttweaks.migration.model.MigrationPlan(result.items, false), m -> {});
        check(Arrays.equals(bytes(target + "mouseSensitivity:0.7\n"), Files.readAllBytes(dst.resolve(OPTIONS))),
            "Real select-all in one file changes only selected difference, not equal duplicate or missing key");

        // Exercise the actual ZIP writer with a supplied reviewed item whose first candidate has no payload.
        MigrationItem archived = item(Category.GAME, OPTIONS);
        archived.files.add(video);
        archived.filePreviews.put(OPTIONS, new FilePreview());
        FilePreview selected = new FilePreview();
        selected.changes.put("biome_blend_radius", new MigrationItem.SettingChange(null, "7"));
        archived.filePreviews.put(video, selected);
        Path zip = root.resolve("review-export.zip");
        gtnhclienttweaks.migration.transfer.MigrationEngine.executeExport(src, Collections.singletonList(archived), zip, "Fixture", m -> {});
        try (DataSource exported = DataSource.open(zip)) {
            check(!exported.exists(OPTIONS) && exported.exists(video), "ZIP contains only actual selected payload");
        }
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(zip.toFile())) {
            java.util.zip.ZipEntry manifest = z.getEntry(gtnhclienttweaks.migration.source.SourceInfo.MANIFEST_ENTRY);
            try (java.io.InputStream in = z.getInputStream(manifest)) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[1024]; int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                Map<String,Object> m = gtnhclienttweaks.codec.MiniJson.asObject(gtnhclienttweaks.codec.MiniJson.parse(text(out.toByteArray())));
                List<Object> entries = gtnhclienttweaks.codec.MiniJson.asArray(m.get("items"));
                check(entries.size() == 1 && video.equals(gtnhclienttweaks.codec.MiniJson.asObject(entries.get(0)).get("key")),
                    "ZIP manifest representative is an actual exported path");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void custom(Path root) throws Exception {
        Path src = root.resolve("custom-source/GTNH_2.9.0");
        Path dst = root.resolve("custom-target/GTNH_2.9.3");
        Path fresh = Files.createDirectory(root.resolve("custom-fresh"));
        String original = "general {\n    I:eliteRarity=100\n    I:ultraRarity=25\n    I:infernoRarity=18\n    I:unlisted=9\n}\n";
        String existing = "general {\n    I:eliteRarity=0100\n    I:ultraRarity=15\n    I:unlisted=4\n}\n";
        put(src, RULES, original);
        put(dst, RULES, existing);
        // All currently shipped curated defaults are the same across the supported versions.
        // Inject a changed destination baseline in this process, then restore the real catalog.
        java.lang.reflect.Field field = PackCatalog.class.getDeclaredField("DEFAULTS");
        field.setAccessible(true);
        Map<String,Object> defaults = (Map<String,Object>) field.get(null);
        Map<String,Object> rules = (Map<String,Object>) defaults.get(RULES);
        Object previous = rules.get(ULTRA);
        String sourceDefault = PackCatalog.defaultValue(RULES, "2.9.0", ULTRA);
        check("10".equals(sourceDefault), "Synthetic fixture depends on the known source default");
        Map<String,Object> changedDefaults = new LinkedHashMap<>();
        changedDefaults.put("2.9.0", sourceDefault);
        changedDefaults.put("2.9.3", "11");
        rules.put(ULTRA, changedDefaults);
        try (DataSource source = DataSource.open(src)) {
            String version = source.modpackVersion();
            MigrationItem settings = item(Category.CUSTOM_CFG, RULES);
            String summary = CustomConfigs.preview(source, settings, dst, "2.9.3", false,
                new SettingsSnapshot(), new ScanCoverage());
            FilePreview preview = settings.filePreviews.get(RULES);
            check(preview.same == 1 && preview.skipped() == 1 && preview.changes.size() == 1
                && "15".equals(preview.changes.get(ULTRA).before) && "25".equals(preview.changes.get(ULTRA).value)
                && !preview.changes.containsKey(ELITE) && !preview.changes.containsKey(INFERNO)
                && summary.equals(L10n.tr("gtnhclienttweaks.migration.personal.previewSkip", 1, 1, 1)),
                "Gameplay rules compare native scalar values: numeric-equivalent 0100 is same, missing rule skipped");
            check(preview.notes.size() == 1 && L10n.tr("gtnhclienttweaks.migration.customCfg.defaultChanged", "10", "11")
                .equals(preview.notes.get(ULTRA)), "A changed default annotates only the actual changed key, using both baselines");
            List<String> warnings = new ArrayList<>();
            check(text(CustomConfigs.merge(settings, bytes(original), bytes(existing), warnings, version))
                .equals(existing.replace("=15", "=25")) && warnings.isEmpty(),
                "Reviewed custom merge preserves numeric formatting and applies just the previewed change");
            check(text(CustomConfigs.merge(item(Category.CUSTOM_CFG, RULES), bytes(original), bytes(existing), warnings, version))
                .equals(existing.replace("=15", "=25")) && warnings.size() == 1, "Unreviewed custom merge still reports skips");

            MigrationItem absent = item(Category.CUSTOM_CFG, RULES);
            CustomConfigs.preview(source, absent, fresh, "2.9.3", false, new SettingsSnapshot(), new ScanCoverage());
            FilePreview absentView = absent.filePreviews.get(RULES);
            check(absentView.same == 0 && absentView.skipped() == 3 && absentView.changes.isEmpty() && absentView.notes.isEmpty()
                && absentView.skippedSettings.values().stream().allMatch(reason -> reason == SkipReason.TARGET_FILE_MISSING),
                "Missing custom target is not a first-time writable native file");
            warnings.clear();
            check(CustomConfigs.merge(absent, bytes(original), null, warnings, version) == null && warnings.isEmpty(),
                "Reviewed merge never tries to write absent gameplay config files");
            check(CustomConfigs.merge(item(Category.CUSTOM_CFG, RULES), bytes(original), null, warnings, version) == null
                && warnings.size() == 1, "Unreviewed merge still reports missing gameplay config");

            MigrationItem export = item(Category.CUSTOM_CFG, RULES);
            CustomConfigs.preview(source, export, src, "2.9.0", true, new SettingsSnapshot(), new ScanCoverage());
            FilePreview exported = export.filePreviews.get(RULES);
            check(exported.same == 0 && exported.skipped() == 0 && exported.notes.isEmpty()
                && new ArrayList<>(exported.changes.keySet()).equals(Arrays.asList(ELITE, ULTRA, INFERNO))
                && exported.changes.get(ELITE).before.equals(PackCatalog.defaultValue(RULES, version, ELITE))
                && exported.changes.get(ULTRA).before.equals(sourceDefault),
                "Custom export displays source defaults, not target values, in source order");
            String filtered = text(CustomConfigs.filter(export, bytes(original), version));
            check(filtered.contains("I:eliteRarity=100") && filtered.contains("I:ultraRarity=25")
                && filtered.contains("I:infernoRarity=18") && !filtered.contains("unlisted"),
                "Actual custom export payload contains only the previewed modified rules");
        } finally {
            if (previous == null) rules.remove(ULTRA);
            else rules.put(ULTRA, previous);
        }
    }
}
