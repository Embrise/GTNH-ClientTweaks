package gtnhclienttweaks.config;

import gtnhclienttweaks.common.PropertyFiles;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/** The properties format is a persistence contract; client code only edits typed options. */
public final class ConfigStore {
    public static final Path PATH = Paths.get("config", "GTNH-ClientTweaks.properties");
    private static final int CURRENT_VERSION = 2;
    private static final String VERSION = "configVersion", LAYOUT = "storageLayout", SCALE = "scale";

    private ConfigStore() {}

    public enum Toggle {
        SCALE_PATCH("fractionalGuiScale", false),
        STATION_PATCH("storageLayoutEnabled", true),
        VERTICAL_SORT("verticalStorageButtons", true),
        UPDATES("checkUpdates", true);

        private final String key;
        private final boolean fallback;
        Toggle(String key, boolean fallback) {
            this.key = key;
            this.fallback = fallback;
        }
    }

    public static final class Options {
        private final EnumSet<Toggle> enabled;
        private final int version;
        public final StorageLayout layout;
        public final int halfBase;

        private Options(int version, EnumSet<Toggle> enabled, StorageLayout layout, int halfBase) {
            this.version = version;
            this.enabled = enabled;
            this.layout = layout;
            this.halfBase = halfBase;
        }

        public boolean editable() { return version <= CURRENT_VERSION; }
        public boolean enabled(Toggle toggle) { return enabled.contains(toggle); }

        public Options toggle(Toggle toggle) {
            EnumSet<Toggle> next = enabled.clone();
            if (!next.remove(toggle)) next.add(toggle);
            return new Options(version, next, layout, halfBase);
        }

        public Options withLayout(StorageLayout next) {
            return new Options(version, enabled, next, halfBase);
        }

        public Options withHalfBase(int next) {
            if (next != 0 && (next < 2 || next * 320L + 160 > Integer.MAX_VALUE))
                throw new IllegalArgumentException("Invalid half-scale base: " + next);
            return new Options(version, enabled, layout, next);
        }

        public Options resetPreferences() {
            return defaults().withHalfBase(halfBase);
        }

        private Properties properties() {
            Properties p = new Properties();
            p.setProperty(VERSION, Integer.toString(CURRENT_VERSION));
            for (Toggle toggle : Toggle.values()) p.setProperty(toggle.key, Boolean.toString(enabled(toggle)));
            p.setProperty(LAYOUT, layout.name());
            p.setProperty(SCALE, formatHalfBase(halfBase));
            return p;
        }
    }

    public static Options defaults() {
        return decode(new Properties());
    }

    private static Options decode(Properties raw) {
        EnumSet<Toggle> enabled = EnumSet.noneOf(Toggle.class);
        for (Toggle toggle : Toggle.values()) {
            Boolean explicit = parseBoolean(raw.getProperty(toggle.key));
            if (explicit == null ? toggle.fallback : explicit) enabled.add(toggle);
        }
        StorageLayout layout = StorageLayout.parse(raw.getProperty(LAYOUT));
        Integer half = parseHalfBase(raw.getProperty(SCALE));
        return new Options(version(raw), enabled, layout == null ? StorageLayout.ADAPTIVE : layout,
            half == null ? 0 : half);
    }

    public static Options load() throws IOException { return load(PATH); }

    public static Options load(Path file) throws IOException {
        Properties old = readExisting(file);
        Options options = old == null ? defaults() : decode(old);
        if (!options.editable()) return options;
        // v2 files from before the placement option are valid without this key.
        if (old != null) old.putIfAbsent(Toggle.VERTICAL_SORT.key, Boolean.toString(Toggle.VERTICAL_SORT.fallback));
        Properties normalized = options.properties();
        if (!normalized.equals(old)) publish(file, old, normalized);
        return options;
    }

    // Read the latest snapshot before every edit. Keep the original untouched for newer schemas.
    public static Options edit(UnaryOperator<Options> change) throws IOException {
        return edit(PATH, change);
    }

    public static Options edit(Path file, UnaryOperator<Options> change) throws IOException {
        Properties old = readExisting(file);
        Options options = old == null ? defaults() : decode(old);
        if (!options.editable()) throw new IOException("Newer configuration is read-only");
        Options next = change.apply(options);
        if (!next.editable()) throw new IOException("Newer configuration is read-only");
        Properties normalized = next.properties();
        if (!normalized.equals(old)) publish(file, old, normalized);
        return next;
    }

    private static Properties readExisting(Path file) throws IOException {
        if (Files.notExists(file)) return null;
        Properties p = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            p.load(reader);
        }
        return p;
    }

    private static void publish(Path file, Properties old, Properties next) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Path backup = null;
        if (old != null && version(old) < CURRENT_VERSION) {
            backup = parent.resolve(file.getFileName() + ".upgrade-" + UUID.randomUUID() + ".bak");
            Files.copy(file, backup);
        }
        PropertyFiles.store(file, next, "GTNH-ClientTweaks");
        if (backup != null) pruneBackups(parent, file, backup);
    }

    private static void pruneBackups(Path parent, Path file, Path newest) {
        Pattern owned = Pattern.compile(Pattern.quote(file.getFileName() + ".upgrade-")
            + "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}[.]bak");
        List<Path> older = new ArrayList<>();
        try (var files = Files.newDirectoryStream(parent)) {
            for (Path path : files) {
                if (!path.equals(newest) && owned.matcher(path.getFileName().toString()).matches()
                        && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) older.add(path);
            }
            older.sort((a, b) -> Long.compare(b.toFile().lastModified(), a.toFile().lastModified()));
            for (int i = 2; i < older.size(); i++) Files.deleteIfExists(older.get(i));
        } catch (IOException | DirectoryIteratorException e) {
            System.err.println("[GTNH-ClientTweaks] Cannot prune configuration backups: " + e);
        }
    }

    // Migration only carries explicit, valid preferences; missing keys belong to local defaults.
    public static Map<String, String> preferences(Properties raw) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Toggle toggle : Toggle.values()) {
            Boolean value = parseBoolean(raw.getProperty(toggle.key));
            if (value != null) result.put(toggle.key, value.toString());
        }
        StorageLayout layout = StorageLayout.parse(raw.getProperty(LAYOUT));
        if (layout != null) result.put(LAYOUT, layout.name());
        Integer half = parseHalfBase(raw.getProperty(SCALE));
        if (half != null) result.put(SCALE, formatHalfBase(half));
        return result;
    }

    public static boolean isPreference(String key) {
        if (LAYOUT.equals(key) || SCALE.equals(key)) return true;
        for (Toggle toggle : Toggle.values()) if (toggle.key.equals(key)) return true;
        return false;
    }

    public static boolean newer(Properties raw) { return version(raw) > CURRENT_VERSION; }

    private static Boolean parseBoolean(String raw) {
        if (raw == null) return null;
        String val = raw.trim();
        if ("true".equalsIgnoreCase(val)) return true;
        if ("false".equalsIgnoreCase(val)) return false;
        return null;
    }

    private static Integer parseHalfBase(String raw) {
        if (raw != null) {
            try {
                double value = Double.parseDouble(raw.trim());
                if (value == 3.0) return 0;
                if (value >= 2.5 && value * 320 <= Integer.MAX_VALUE && value % 1 == .5)
                    return (int) value;
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static String formatHalfBase(int half) {
        return half == 0 ? "3.0" : half + ".5";
    }

    private static int version(Properties raw) {
        try {
            return Integer.parseInt(raw.getProperty(VERSION, "").trim());
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }
}