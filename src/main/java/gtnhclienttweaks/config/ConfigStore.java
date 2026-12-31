package gtnhclienttweaks.config;

import gtnhclienttweaks.common.PropertyFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.UnaryOperator;

/** The plugin, settings screen and migration preview share one preferences format. */
public final class ConfigStore {
    public static final String RELATIVE_PATH = "config/GTNH-ClientTweaks/settings.properties";
    public static final Path PATH = Paths.get(RELATIVE_PATH);
    private static final String VERSION = "configVersion", SCHEMA = "3";
    private static final String LAYOUT = "storageLayout", SCALE = "scale";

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
        private final boolean editable;
        public final StorageLayout layout;
        public final int halfBase;

        private Options(boolean editable, EnumSet<Toggle> enabled, StorageLayout layout, int halfBase) {
            this.editable = editable;
            this.enabled = enabled;
            this.layout = layout;
            this.halfBase = halfBase;
        }

        public boolean editable() { return editable; }
        public boolean enabled(Toggle toggle) { return enabled.contains(toggle); }

        public Options toggle(Toggle toggle) {
            EnumSet<Toggle> next = enabled.clone();
            if (!next.remove(toggle)) next.add(toggle);
            return new Options(editable, next, layout, halfBase);
        }

        public Options withLayout(StorageLayout next) {
            return new Options(editable, enabled, next, halfBase);
        }

        public Options withHalfBase(int next) {
            if (next != 0 && !validHalfBase(next))
                throw new IllegalArgumentException("Invalid half-scale base: " + next);
            return new Options(editable, enabled, layout, next);
        }

        public Options resetPreferences() {
            Options defaults = defaults();
            return new Options(editable, defaults.enabled, defaults.layout, halfBase);
        }

        private Properties properties() {
            Properties p = new Properties();
            p.setProperty(VERSION, SCHEMA);
            for (Toggle toggle : Toggle.values()) p.setProperty(toggle.key, Boolean.toString(enabled(toggle)));
            p.setProperty(LAYOUT, layout.name());
            p.setProperty(SCALE, formatHalfBase(halfBase));
            return p;
        }
    }

    public static Options defaults() { return decode(null); }

    private static Options decode(Properties raw) {
        boolean editable = raw == null || supported(raw);
        if (!editable || raw == null) raw = new Properties();
        EnumSet<Toggle> enabled = EnumSet.noneOf(Toggle.class);
        for (Toggle toggle : Toggle.values()) {
            Boolean value = parseBoolean(raw.getProperty(toggle.key));
            if (value == null ? toggle.fallback : value) enabled.add(toggle);
        }
        StorageLayout layout = StorageLayout.parse(raw.getProperty(LAYOUT));
        Integer half = parseHalfBase(raw.getProperty(SCALE));
        return new Options(editable, enabled, layout == null ? StorageLayout.ADAPTIVE : layout, half == null ? 0 : half);
    }

    public static Options load() throws IOException { return load(PATH); }

    public static synchronized Options load(Path file) throws IOException {
        Properties raw = read(file);
        Options options = decode(raw);
        if (raw == null) PropertyFiles.store(file, options.properties(), "GTNH-ClientTweaks");
        return options;
    }

    public static Options edit(UnaryOperator<Options> change) throws IOException { return edit(PATH, change); }

    // Reopen before every edit. A migration or an external editor may have changed the file.
    public static synchronized Options edit(Path file, UnaryOperator<Options> change) throws IOException {
        Properties raw = read(file);
        Options current = decode(raw);
        if (!current.editable()) throw new IOException("Unsupported configuration format");
        Options next = change.apply(current);
        if (!next.editable()) throw new IOException("Cannot save read-only preferences");
        Properties saved = next.properties();
        if (raw != null) raw.forEach(saved::putIfAbsent);
        if (!saved.equals(raw)) PropertyFiles.store(file, saved, "GTNH-ClientTweaks");
        return next;
    }

    private static Properties read(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid configuration path");
        Properties p = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            p.load(reader);
        }
        return p;
    }

    public static boolean supported(Properties raw) { return SCHEMA.equals(raw.getProperty(VERSION)); }

    public static String header() { return VERSION + "=" + SCHEMA; }

    // A partial export carries its schema and just the valid, explicitly selected preferences.
    public static Map<String, String> preferences(Properties raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (!supported(raw)) return result;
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

    private static Boolean parseBoolean(String raw) {
        if (raw == null) return null;
        if ("true".equalsIgnoreCase(raw.trim())) return true;
        if ("false".equalsIgnoreCase(raw.trim())) return false;
        return null;
    }

    private static boolean validHalfBase(int base) {
        return base >= 2 && base * 320L + 160 <= Integer.MAX_VALUE;
    }

    // Vanilla stores the integer step. Only a selected half step needs a matching base here.
    private static Integer parseHalfBase(String raw) {
        if (raw == null) return null;
        String scale = raw.trim();
        if ("vanilla".equals(scale)) return 0;
        if (!scale.matches("[1-9][0-9]{0,6}[.]5")) return null;
        int base = Integer.parseInt(scale.substring(0, scale.length() - 2));
        return validHalfBase(base) ? base : null;
    }

    private static String formatHalfBase(int base) {
        return base == 0 ? "vanilla" : base + ".5";
    }
}
