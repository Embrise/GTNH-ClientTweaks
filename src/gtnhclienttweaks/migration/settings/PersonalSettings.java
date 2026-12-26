package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.DefaultChange;
import gtnhclienttweaks.migration.pack.PackCatalog;
import gtnhclienttweaks.migration.model.MigrationItem.SkipReason;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Native files, filtered on both sides. Never install an entire foreign config directory. */
public final class PersonalSettings {
    public static final String OPTIONS = "options.txt";
    static final String RESOURCE_PACKS = "resourcePacks";
    static final String TWEAKS = "config/GTNH-ClientTweaks.properties";
    static final String NEI = "config/NEI/client.cfg";
    static final String MAP = "journeymap/config/5.2/journeymap.";
    static final List<String> MAP_FILES = Arrays.asList(MAP+"minimap.config", MAP+"minimap2.config",
        MAP+"fullmap.config", MAP+"waypoint.config");
    private static final Pattern JSON_LINE = Pattern.compile(
        "^(\\s*\"(\\w+)\"\\s*:\\s*)(true|false|-?\\d+(?:\\.\\d+)?|\"[\\w .,:;/()+-]+\")\\s*,?\\s*$");
    private static final Pattern DISPLAY = Pattern.compile(
        "show[A-Z]\\w*|enabled|shape|position|timeFormat|sizePercent|frameAlpha|terrainAlpha|orientation|" +
        "rotationSmoothing|compassFontScale|reticleOrientation|preferredMapType|fontScale|textureSmall|" +
        "locationFormatVerbose|locationFormat|entityIconSetName|entityScale|entityBlur|zoomLevel|" +
        "managerEnabled|beaconEnabled|autoHideLabel|boldLabel|maxDistance|createDeathpoints|deleteDeathpointOnArrival");

    public static boolean supports(String path) {
        return OPTIONS.equals(path) || TWEAKS.equals(path) || NEI.equals(path)
            || MAP_FILES.contains(path) || ModPreferences.supports(path);
    }

    public static void scan(DataSource src, List<MigrationItem> items, ScanCoverage coverage, SettingsSnapshot snapshot) {
        scan(src, items, coverage, snapshot, null);
    }

    public static void scan(DataSource src, List<MigrationItem> items, ScanCoverage coverage, SettingsSnapshot snapshot,
                            String targetVersion) {
        add(src, items, coverage, snapshot, targetVersion, Category.GAME, "gtnhclienttweaks.migration.personal.gameDesc", ModPreferences.GAME);
        add(src, items, coverage, snapshot, targetVersion, Category.KEYS, "gtnhclienttweaks.migration.personal.keysDesc", ModPreferences.KEYS);
        add(src, items, coverage, snapshot, targetVersion, Category.TWEAKS, "gtnhclienttweaks.migration.personal.tweaksDesc", Collections.singletonList(TWEAKS));
        add(src, items, coverage, snapshot, targetVersion, Category.NEI_PREFS, "gtnhclienttweaks.migration.personal.neiDesc", Collections.singletonList(NEI));
        add(src, items, coverage, snapshot, targetVersion, Category.MAP_PREFS, "gtnhclienttweaks.migration.personal.mapDesc", MAP_FILES);
    }

    private static void add(DataSource src, List<MigrationItem> items, ScanCoverage coverage, SettingsSnapshot snapshot, String targetVersion, Category cat, String descKey, List<String> paths) {
        List<String> files = new ArrayList<>();
        int count = 0;
        for (String path : paths) {
            if (!src.exists(path, p -> coverage.fileError(cat, p, Status.READ))) continue;
            try {
                if (coverage.status(cat) == Status.NONE) coverage.record(cat, Status.NO_KEYS);
                byte[] data = snapshot.source(src, path);
                if (invalidConfig(path, data)) {
                    coverage.fileError(cat, path, Status.PARSE);
                    continue;
                }
                int n = previewValues(src, path, data, EnumSet.of(cat), targetVersion).size();
                if (n > 0) {
                    files.add(path);
                    count += n;
                }
            } catch (IOException e) { coverage.fileError(cat, path, Status.READ); }
        }
        if (count == 0) return;
        MigrationItem item = MigrationItem.simple(cat, files.get(0),
            L10n.tr("gtnhclienttweaks.migration.personal.summary", count, L10n.tr(descKey)));
        item.files.addAll(files);
        items.add(item);
    }

    private static boolean invalidConfig(String path, byte[] data) {
        // A missing / empty target is handled by the native-file merger; corrupt bytes are not.
        if (data == null || data.length == 0) return false;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            if (text.indexOf('\u0000') >= 0) return true;
            if (TWEAKS.equals(path)) {
                new Properties().load(new java.io.StringReader(text));
            } else if (ModPreferences.json(path)) {
                return MiniJson.asObject(MiniJson.parseMetadata(text)) == null;
            } else if (ModPreferences.supports(path)) {
                return ForgeConfig.parse(data, null, null, null) == null;
            } else if (MAP_FILES.contains(path)) {
                // JourneyMap writes a comment header before its JSON object.
                String body = text.startsWith("\ufeff") ? text.substring(1).trim() : text.trim();
                while (body.startsWith("//")) {
                    int end = body.indexOf('\n');
                    if (end < 0) return true;
                    body = body.substring(end + 1).trim();
                }
                return MiniJson.asObject(MiniJson.parseMetadata(body)) == null;
            } else if (NEI.equals(path)) {
                // Accept both native nested cfg and the flat, dotted keys in archived settings.
                int depth = 0;
                for (String line : text.split("\\r?\\n")) {
                    if (line.trim().equals("{")) depth++;
                    else if (line.trim().equals("}") && --depth < 0) return true;
                }
                return depth != 0;
            }
            return false;
        } catch (IllegalArgumentException | IOException invalid) {
            return true;
        }
    }

    /** Pack order shares options.txt with preferences and must obey the same target check. */
    public static boolean previewPackOrder(Path game, SettingsSnapshot snapshot, ScanCoverage coverage) {
        try {
            if (!invalidConfig(OPTIONS, snapshot.target(game, OPTIONS))) return true;
            coverage.fileError(Category.PACKS, OPTIONS, Status.PARSE);
        } catch (IOException failure) {
            coverage.fileError(Category.PACKS, OPTIONS, Status.READ);
        }
        return false;
    }

    public static String preview(DataSource src, MigrationItem item, Path game, SettingsSnapshot snapshot,
            boolean exporting, ScanCoverage coverage) {
        return preview(src, item, game, snapshot, exporting, coverage, null);
    }

    public static String preview(DataSource src, MigrationItem item, Path game, SettingsSnapshot snapshot,
            boolean exporting, ScanCoverage coverage, String targetVersion) {
        item.filePreviews.clear();
        int changed = 0, same = 0, skipped = 0;
        Set<Category> chosen = EnumSet.of(item.category);
        for (Iterator<String> files = item.files.iterator(); files.hasNext();) {
            String path = files.next();
            try {
                byte[] source = snapshot.source(src, path);
                if (invalidConfig(path, source)) {
                    coverage.fileError(item.category, path, Status.PARSE);
                    files.remove();
                    continue;
                }
                Map<String,String> from = previewValues(src, path, source, chosen, exporting ? null : targetVersion);
                if (exporting) {
                    // There is no target on export. Show the actual whitelisted payload.
                    MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
                    from.forEach((key, value) -> preview.changes.put(key, change(null, value)));
                    item.filePreviews.put(path, preview);
                    continue;
                }
                byte[] target = snapshot.target(game, path);
                boolean absent = target == null || target.length == 0;
                if (invalidConfig(path, target)) {
                    coverage.fileError(item.category, path, Status.PARSE);
                    files.remove();
                    continue;
                }
                if (protectedConfig(path, target)) {
                    coverage.fileError(item.category, path, Status.SKIPPED);
                    files.remove();
                    continue;
                }
                Set<String> observed = new HashSet<>();
                Map<String,String> current = absent ? Collections.emptyMap() : read(path, target, chosen, observed);
                // Matching unchanged official baselines remain uninteresting. When the pack
                // deliberately changed a default, offer it only as a manual choice; ZIP payloads
                // retain the original explicit-export comparison policy.
                if (!(src instanceof DataSource.ZipDataSource)) {
                    boolean suppressed = from.entrySet().removeIf(entry -> defaultPair(path, entry.getKey(),
                        entry.getValue(), current.get(entry.getKey()), src.modpackVersion(), targetVersion)
                        && legacyDefault(path, entry.getKey(), entry.getValue(), src.modpackVersion(), targetVersion) == null);
                    if (suppressed && from.isEmpty()) {
                        files.remove();
                        continue;
                    }
                }
                // Run the same native-file transformation as import, entirely in memory.
                byte[] merged = apply(path, target, chosen, new LinkedHashMap<>(from), new ArrayList<>());
                Map<String,String> planned = merged == null ? Collections.emptyMap() : read(path, merged, chosen);
                Map<String,DefaultChange> oldDefaults = new LinkedHashMap<>();
                from.forEach((key, value) -> {
                    DefaultChange defaults = legacyDefault(path, key, value, src.modpackVersion(), targetVersion);
                    if (defaults != null) {
                        boolean both = !(src instanceof DataSource.ZipDataSource)
                            && defaultValueEquals(path, key, defaults.targetDefault, current.get(key));
                        oldDefaults.put(key, both
                            ? new DefaultChange(defaults.sourceDefault, defaults.targetDefault, true) : defaults);
                    }
                });
                MigrationItem.FilePreview preview = classifyChanges(from, current, planned,
                    (key, actual, requested) -> requested.equals(actual)
                        || ModPreferences.supports(path) && !ModPreferences.json(path)
                            && PackCatalog.sameValue(key, actual, requested)
                        || oldDefaults.containsKey(key) && defaultValueEquals(path, key, actual, requested),
                    key -> skipReason(absent, observed, current, key, from.get(key), path));
                for (String key : preview.changes.keySet()) {
                    DefaultChange defaults = oldDefaults.get(key);
                    if (defaults != null) preview.legacyDefaults.put(key, defaults);
                }
                item.filePreviews.put(path, preview);
                changed += preview.changes.size() - preview.bothDefaultCount();
                same += preview.same;
                skipped += preview.skipped();
            } catch (IOException failure) {
                // A failed file is an observation, not part of the selectable or executable payload.
                coverage.fileError(item.category, path, Status.READ);
                files.remove();
            }
        }
        if (exporting) return item.detailSummary;
        return skipped == 0
            ? L10n.tr("gtnhclienttweaks.migration.personal.preview", changed, same)
            : L10n.tr("gtnhclienttweaks.migration.personal.previewSkip", changed, same, skipped);
    }

    private static boolean compatible(String path, String before, String after) {
        return !MAP_FILES.contains(path) || (before.startsWith("\"") == after.startsWith("\"")
            && before.matches("true|false") == after.matches("true|false"));
    }

    @FunctionalInterface
    interface ValueEquality {
        boolean same(String key, String actual, String requested);
    }

    /** A valid source may still lack an eligible target. Use only keys seen by the native parser. */
    static SkipReason skipReason(boolean absent, Set<String> observed, Map<String,String> current,
                                 String key, String value, String path) {
        if (absent) return SkipReason.TARGET_FILE_MISSING;
        String before = current.get(key);
        if (before != null) return path != null && !compatible(path, before, value)
            ? SkipReason.INCOMPATIBLE_TYPE : SkipReason.NO_COMPATIBLE_VALUE;
        if (observed.contains(key)) return SkipReason.TARGET_VALUE_UNSUPPORTED;
        // The line-oriented map and Forge scalar parsers intentionally ignore unsupported forms.
        // Don't claim literal absence when the parser cannot prove that.
        return OPTIONS.equals(path) || ModPreferences.json(path) || TWEAKS.equals(path)
            ? SkipReason.TARGET_KEY_MISSING : SkipReason.NO_COMPATIBLE_VALUE;
    }

    /** Classify the intended values against the real in-memory native merge, not a second merge policy. */
    static MigrationItem.FilePreview classifyChanges(Map<String,String> from, Map<String,String> current,
            Map<String,String> planned, ValueEquality equality, java.util.function.Function<String,SkipReason> reason) {
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        for (Map.Entry<String,String> entry : from.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            String before = current.get(key), after = planned.get(key);
            if (before != null && equality.same(key, before, value)) preview.same++;
            else if (after != null && equality.same(key, after, value))
                preview.changes.put(key, change(before, value));
            else preview.skippedSettings.put(key, reason.apply(key));
        }
        return preview;
    }

    static MigrationItem.SettingChange change(String before, String value) {
        return new MigrationItem.SettingChange(before == null ? null : displayValue(before), displayValue(value));
    }

    static String displayValue(String value) {
        if (value == null) return "—";
        if ("true".equals(value)) return L10n.tr("gtnhclienttweaks.migration.diff.on");
        if ("false".equals(value)) return L10n.tr("gtnhclienttweaks.migration.diff.off");
        return value;
    }

    public static boolean isValidPackName(String name) {
        return name != null && !name.isEmpty() && !name.equals(".") && !name.equals("..")
            && name.indexOf('/') < 0 && name.indexOf('\\') < 0
            && name.indexOf('\0') < 0 && name.indexOf('\r') < 0 && name.indexOf('\n') < 0;
    }

    static List<String> parseResourcePacks(String raw) {
        if (raw == null) return null;
        try {
            List<Object> arr = MiniJson.asArray(MiniJson.parse(raw));
            if (arr == null) return null;
            Set<String> unique = new LinkedHashSet<>();
            for (Object entry : arr) {
                if (entry instanceof String) {
                    String name = (String) entry;
                    if (isValidPackName(name)) unique.add(name);
                }
            }
            return new ArrayList<>(unique);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Filter a parsed native order by packs actually available after the selected import. */
    public static final class PackOrderResult {
        public final List<String> kept;
        public final int missing;
        public final List<String> missingNames;

        private PackOrderResult(List<String> kept, List<String> missingNames) {
            this.kept = Collections.unmodifiableList(kept);
            this.missingNames = Collections.unmodifiableList(missingNames);
            this.missing = missingNames.size();
        }

        public int requested() { return kept.size() + missing; }
        public boolean canApply() { return !kept.isEmpty(); }
        public boolean matchesTarget(List<String> current) { return canApply() && kept.equals(current); }
    }

    public static PackOrderResult resolvePackOrder(List<String> sourceOrder, Set<String> available) {
        List<String> kept = new ArrayList<>(), missing = new ArrayList<>();
        for (String name : sourceOrder) {
            if (available != null && available.contains(name)) kept.add(name);
            else missing.add(name);
        }
        return new PackOrderResult(kept, missing);
    }

    static String formatResourcePacks(List<String> packs) {
        return MiniJson.toJson(packs, false);
    }

    static List<String> readResourcePacks(byte[] data) {
        if (data == null || data.length == 0 || invalidConfig(OPTIONS, data)) return Collections.emptyList();
        String text = new String(data, StandardCharsets.UTF_8);
        for (String raw : text.split("\n", -1)) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) continue;
            int sep = line.indexOf(':');
            if (sep < 1) continue;
            if (RESOURCE_PACKS.equals(line.substring(0, sep).trim())) {
                List<String> parsed = parseResourcePacks(line.substring(sep + 1).trim());
                return parsed != null ? parsed : Collections.emptyList();
            }
        }
        return Collections.emptyList();
    }

    public static List<String> readResourcePacks(DataSource src, SettingsSnapshot snapshot) {
        if (src == null || !src.exists(OPTIONS)) return Collections.emptyList();
        try {
            return readResourcePacks(snapshot.source(src, OPTIONS));
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    public static List<String> readResourcePacks(Path gameDir, SettingsSnapshot snapshot) {
        if (gameDir == null) return Collections.emptyList();
        try {
            return readResourcePacks(snapshot.target(gameDir, OPTIONS));
        } catch (IOException e) {
            return Collections.emptyList();
        }
    }

    private static boolean allowed(String path, String key, String value, Set<Category> chosen) {
        if (OPTIONS.equals(path)) {
            if (RESOURCE_PACKS.equals(key)) {
                return chosen.contains(Category.PACK_ORDER) && parseResourcePacks(value) != null;
            }
            if (key.startsWith("key_")) {
                return chosen.contains(Category.KEYS) && VanillaOptions.binding(value);
            }
            return chosen.contains(Category.GAME) && VanillaOptions.allowed(key, value);
        }
        if (TWEAKS.equals(path)) {
            return chosen.contains(Category.TWEAKS) && ConfigStore.isPreference(key);
        }
        if (NEI.equals(path)) {
            return chosen.contains(Category.NEI_PREFS) && value.matches("true|false|-?\\d+|0x[0-9a-fA-F]+")
                && key.matches("inventory\\.(hidden|itemIDs|itempanelScale|showHotkeys|showItemQuantityWidget|" +
                    "(bookmarks|favorites|itemzoom|search|tooltip|history|guirecipe)\\.\\w+)|world\\.panels\\.(items|bookmarks)\\.\\w+")
                && !key.endsWith(".worldSpecific");
        }
        return chosen.contains(Category.MAP_PREFS) && MAP_FILES.contains(path) && DISPLAY.matcher(key).matches();
    }

    // Controlling's MixinGameSettings normally omits NONE when saving. The explicit
    // single :NONE suffix is also unmodified; real/unknown modifiers must stay distinct.
    private static boolean defaultValueEquals(String path, String key, String a, String b) {
        if (OPTIONS.equals(path) && ("key_key.openCompendium".equals(key)
                || "key_key.gt.open_radial_menu".equals(key) || "key_key.placeItem".equals(key))) {
            if (a != null && a.matches("-?\\d+:NONE")) a = a.substring(0, a.length() - 5);
            if (b != null && b.matches("-?\\d+:NONE")) b = b.substring(0, b.length() - 5);
        }
        return PackCatalog.sameValue(key, a, b);
    }

    private static boolean defaultPair(String path, String key, String source, String target,
            String sourceVersion, String targetVersion) {
        String sourceDefault = PackCatalog.defaultValue(path, sourceVersion, key);
        String targetDefault = PackCatalog.defaultValue(path, targetVersion, key);
        return sourceDefault != null && targetDefault != null && target != null
            && defaultValueEquals(path, key, sourceDefault, source)
            && defaultValueEquals(path, key, targetDefault, target);
    }

    private static DefaultChange legacyDefault(String path, String key, String value, String sourceVersion, String targetVersion) {
        String sourceDefault = PackCatalog.defaultValue(path, sourceVersion, key);
        String targetDefault = PackCatalog.defaultValue(path, targetVersion, key);
        return sourceDefault != null && targetDefault != null
            && defaultValueEquals(path, key, sourceDefault, value) && !defaultValueEquals(path, key, sourceDefault, targetDefault)
            ? new DefaultChange(sourceDefault, targetDefault) : null;
    }

    private static Map<String,String> previewValues(DataSource src, String path, byte[] data,
            Set<Category> chosen, String targetVersion) {
        Map<String,String> values = sourceValues(path, data, chosen, src.modpackVersion());
        if (data == null || data.length == 0 || invalidConfig(path, data)) return values;
        Map<String,String> raw = read(path, data, chosen);
        for (Map.Entry<String,String> entry : raw.entrySet()) {
            if (legacyDefault(path, entry.getKey(), entry.getValue(), src.modpackVersion(), targetVersion) != null
                    || src instanceof DataSource.ZipDataSource)
                values.putIfAbsent(entry.getKey(), entry.getValue());
        }
        return values;
    }

    private static Map<String,String> sourceValues(String path, byte[] data, Set<Category> chosen, String version) {
        if (data == null || data.length == 0 || invalidConfig(path, data)) return new LinkedHashMap<>();
        Map<String,String> values = read(path, data, chosen);
        ModPreferences.removeDefaults(path, version, values);
        return values;
    }

    private static Map<String,String> read(String path, byte[] data, Set<Category> chosen) {
        return read(path, data, chosen, null);
    }

    private static Map<String,String> read(String path, byte[] data, Set<Category> chosen, Set<String> observed) {
        if (TWEAKS.equals(path) && chosen.contains(Category.TWEAKS)) {
            Properties p = new Properties();
            try {
                p.load(new java.io.StringReader(new String(data, StandardCharsets.UTF_8)));
                if (observed != null) observed.addAll(p.stringPropertyNames());
                return ConfigStore.preferences(p);
            } catch (IOException | IllegalArgumentException e) {
                return Collections.emptyMap();
            }
        }
        Map<String,String> values = new LinkedHashMap<>();
        process(path, data, chosen, values, null, observed);
        return values;
    }

    /** Preserve destination comments, order, unsupported options and nested NEI sections. */
    private static String process(String path, byte[] data, Set<Category> chosen,
                                  Map<String,String> found, Map<String,String> replacements) {
        return process(path, data, chosen, found, replacements, null);
    }

    private static String process(String path, byte[] data, Set<Category> chosen,
                                  Map<String,String> found, Map<String,String> replacements, Set<String> observed) {
        String text = new String(data, StandardCharsets.UTF_8);
        if (ModPreferences.json(path)) return ModPreferences.processJson(path, text, chosen, found, replacements, observed);
        if (ModPreferences.supports(path)) {
            ForgeConfig.Result res = ForgeConfig.parse(data,
                (k, v) -> chosen.contains(Category.GAME) && ModPreferences.allowed(path, k, v),
                found, replacements, observed);
            return res != null && res.changed ? res.text : text;
        }
        // JourneyMap writes CRLF in its header and LF in the JSON body.
        String[] lines = text.split("\n", -1);
        Deque<String> sections = new ArrayDeque<>();
        String header = "";
        boolean json = MAP_FILES.contains(path);
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String end = raw.endsWith("\r") ? "\r" : "";
            String line = raw.substring(0, raw.length()-end.length());
            String trimmed = line.trim(), key, value;
            int from, to;
            if (json) {
                Matcher match = JSON_LINE.matcher(line);
                if (!match.matches()) continue;
                key = match.group(2);
                value = match.group(3);
                from = match.start(3);
                to = match.end(3);
            } else {
                if (NEI.equals(path)) {
                    if (trimmed.equals("{")) sections.addLast(header);
                    else if (trimmed.equals("}") && !sections.isEmpty()) sections.removeLast();
                    else if (trimmed.matches("[\\w.]+")) header = trimmed;
                }
                int sep = line.indexOf(OPTIONS.equals(path) ? ':' : '=');
                if (sep < 1 || trimmed.startsWith("#")) continue;
                key = line.substring(0, sep).trim();
                if (!sections.isEmpty()) key = String.join(".", sections) + "." + key;
                value = line.substring(sep+1).trim();
                from = sep+1;
                to = line.length();
            }
            if (observed != null) observed.add(key);
            if (!allowed(path, key, value, chosen)) continue;
            if (found != null) found.put(key, value);
            if (replacements != null && replacements.containsKey(key)) {
                String next = replacements.get(key);
                if (!compatible(path, value, next)) {
                    if (found != null) found.remove(key); // Merge reports unconsumed keys as skipped.
                    continue;
                }
                if (OPTIONS.equals(path) && RESOURCE_PACKS.equals(key)) {
                    List<String> nextPacks = parseResourcePacks(next);
                    List<String> curPacks = parseResourcePacks(value);
                    if (nextPacks != null && nextPacks.equals(curPacks)) continue;
                }
                if (!next.equals(value)) lines[i] = line.substring(0, from) + next + line.substring(to) + end;
            }
        }
        return String.join("\n", lines);
    }

    /** A file shared by categories only receives choices that actually include that file. */
    private static Set<Category> pathCategories(String path, Set<Category> chosen, List<MigrationItem> items) {
        if (items.isEmpty()) return chosen;
        Set<Category> result = EnumSet.noneOf(Category.class);
        for (MigrationItem item : items)
            if (chosen.contains(item.category) && item.includesFile(path)) result.add(item.category);
        return result;
    }

    private static Map<String,String> selectedValues(String path, byte[] source, Set<Category> chosen,
                                                      String version, List<MigrationItem> items) {
        Map<String,String> values = sourceValues(path, source, chosen, version);
        if (source != null && !invalidConfig(path, source)) {
            Map<String,String> raw = read(path, source, chosen);
            for (MigrationItem item : items) {
                if (!item.category.personal() || !chosen.contains(item.category) || !item.includesFile(path)
                        || item.filePreviews.isEmpty()) continue;
                for (String key : item.filePreviews.get(path).changes.keySet())
                    if (item.includesSetting(path, key) && raw.containsKey(key)) values.putIfAbsent(key, raw.get(key));
            }
        }
        // options.txt is written once for game settings, bindings and resource pack order.
        // Full and partial reviewed choices both restrict the actual keys to their own preview.
        // In particular, do not reapply equal/unsupported values when another key in this file is selected.
        for (MigrationItem item : items) {
            if (!item.category.personal() || !chosen.contains(item.category) || !item.includesFile(path)
                    || !item.partial() && item.filePreviews.isEmpty()) continue;
            values.keySet().removeIf(key -> {
                if (OPTIONS.equals(path)) {
                    if (RESOURCE_PACKS.equals(key)) return false;
                    Category owner = key.startsWith("key_") ? Category.KEYS : Category.GAME;
                    if (owner != item.category) return false;
                }
                return !item.includesSetting(path, key);
            });
        }
        return values;
    }

    public static byte[] filter(String path, byte[] source, Set<Category> chosen, String version) {
        return filter(path, source, chosen, version, Collections.emptyList());
    }

    public static byte[] filter(String path, byte[] source, Set<Category> chosen, String version,
                                List<MigrationItem> items) {
        Set<Category> included = pathCategories(path, chosen, items);
        Map<String,String> values = selectedValues(path, source, included, version, items);
        if (OPTIONS.equals(path) && values.containsKey(RESOURCE_PACKS)) {
            List<String> parsed = parseResourcePacks(values.get(RESOURCE_PACKS));
            if (parsed == null || parsed.isEmpty()) values.remove(RESOURCE_PACKS);
            else values.put(RESOURCE_PACKS, formatResourcePacks(parsed));
        }
        return formatEntries(path, values);
    }

    private static byte[] formatEntries(String path, Map<String,String> values) {
        if (ModPreferences.supports(path)) return ModPreferences.exportFile(path, values).getBytes(StandardCharsets.UTF_8);
        List<String> out = new ArrayList<>();
        boolean json = MAP_FILES.contains(path);
        for (Map.Entry<String,String> entry : values.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            if (json) out.add("  \"" + key + "\": " + value);
            else out.add(key + (OPTIONS.equals(path) ? ":" : "=") + value);
        }
        String text = json ? "{\n" + String.join(",\n", out) + "\n}\n" : String.join("\n", out) + "\n";
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String label(String path) {
        if (ModPreferences.supports(path)) return path.substring(path.lastIndexOf('/') + 1);
        if (path.equals(OPTIONS)) return L10n.tr("gtnhclienttweaks.migration.personal.label.options");
        if (path.equals(NEI)) return L10n.tr("gtnhclienttweaks.migration.personal.label.nei");
        if (path.endsWith(".minimap2.config")) return L10n.tr("gtnhclienttweaks.migration.personal.label.minimap2");
        if (path.endsWith(".minimap.config")) return L10n.tr("gtnhclienttweaks.migration.personal.label.minimap");
        if (path.endsWith(".waypoint.config")) return L10n.tr("gtnhclienttweaks.migration.personal.label.waypoint");
        if (path.endsWith(".fullmap.config")) return L10n.tr("gtnhclienttweaks.migration.personal.label.fullmap");
        return L10n.tr("gtnhclienttweaks.migration.personal.label.tweaks");
    }

    private static boolean protectedConfig(String path, byte[] target) {
        if (!TWEAKS.equals(path) || target == null) return false;
        Properties p = new Properties();
        try {
            p.load(new java.io.StringReader(new String(target, StandardCharsets.UTF_8)));
            return ConfigStore.newer(p);
        } catch (IOException | IllegalArgumentException e) {
            return true;
        }
    }

    public static byte[] merge(String path, byte[] source, byte[] target, Set<Category> chosen,
                        Set<String> availablePacks, List<String> warnings, String version) {
        return merge(path, source, target, chosen, availablePacks, warnings, version, Collections.emptyList());
    }

    public static byte[] merge(String path, byte[] source, byte[] target, Set<Category> chosen,
                        Set<String> availablePacks, List<String> warnings, String version, List<MigrationItem> items) {
        Set<Category> included = pathCategories(path, chosen, items);
        if (invalidConfig(path, source) || invalidConfig(path, target)) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnInvalidFile", label(path)));
            return target;
        }
        Map<String,String> values = selectedValues(path, source, included, version, items);
        if (protectedConfig(path, target)) {
            warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnNewer"));
            return target;
        }
        if (OPTIONS.equals(path) && included.contains(Category.PACK_ORDER)) {
            values.remove(RESOURCE_PACKS);
            PackOrderResult order = resolvePackOrder(readResourcePacks(source), availablePacks);
            if (order.requested() > 0) {
                if (!order.canApply()) {
                    // Do not clear the target order when none of the requested packs can be enabled.
                    warnings.add(L10n.tr("gtnhclienttweaks.migration.packOrder.warnNone", order.missing));
                } else {
                    values.put(RESOURCE_PACKS, formatResourcePacks(order.kept));
                    if (order.missing > 0) {
                        warnings.add(L10n.tr("gtnhclienttweaks.migration.packOrder.warnPartial", order.kept.size(), order.missing));
                    }
                }
            }
        }
        return apply(path, target, included, values, warnings);
    }

    private static byte[] apply(String path, byte[] target, Set<Category> chosen,
                                Map<String,String> values, List<String> warnings) {
        if (values.isEmpty()) return target;
        if (target == null || target.length == 0) {
            if (ModPreferences.supports(path) || NEI.equals(path) || MAP_FILES.contains(path)) {
                warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnNoFile", label(path), values.size()));
                return target;
            }
            return formatEntries(path, values);
        }
        Map<String,String> existing = new LinkedHashMap<>();
        String result = process(path, target, chosen, existing, values);
        values.keySet().removeAll(existing.keySet());
        if (TWEAKS.equals(path)) {
            if (!values.isEmpty() && !result.endsWith("\n")) result += "\n";
            for (Map.Entry<String,String> e : values.entrySet()) result += e.getKey()+"="+e.getValue()+"\n";
        } else {
            if (OPTIONS.equals(path) && values.containsKey(RESOURCE_PACKS)) {
                String packLine = values.remove(RESOURCE_PACKS);
                String nl = result.contains("\r\n") ? "\r\n" : "\n";
                if (!result.isEmpty() && !result.endsWith("\n")) result += nl;
                result += RESOURCE_PACKS + ":" + packLine + nl;
            }
            if (!values.isEmpty()) {
                warnings.add(L10n.tr("gtnhclienttweaks.migration.personal.warnSkippedKeys", label(path), values.size()));
            }
        }
        return result.getBytes(StandardCharsets.UTF_8);
    }
}
