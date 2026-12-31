package gtnhclienttweaks.config;

import gtnhclienttweaks.common.PropertyFiles;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.UnaryOperator;

/** The startup plugin, options screen and transfer preview use the same preference keys. */
public final class ConfigStore {
    public static final String FILE = "config/clienttweaks.properties";
    private static final String LAYOUT = "station.layout", HALF = "scale.half";

    private ConfigStore() {}

    public enum Toggle {
        SCALE_PATCH("scale.enabled", false),
        STATION_PATCH("station.enabled", true),
        VERTICAL_SORT("station.verticalButtons", true),
        UPDATES("updates.check", true);

        private final String key;
        private final boolean initial;

        Toggle(String key, boolean initial) {
            this.key = key;
            this.initial = initial;
        }
    }

    public static final class Options {
        private final EnumSet<Toggle> enabled;
        public final StorageLayout layout;
        public final int halfBase;

        private Options(EnumSet<Toggle> enabled, StorageLayout layout, int halfBase) {
            if (halfBase != 0 && (halfBase < 2 || halfBase * 320L + 160 > Integer.MAX_VALUE))
                throw new IllegalArgumentException("Invalid half step");
            this.enabled = enabled;
            this.layout = layout;
            this.halfBase = halfBase;
        }

        public boolean enabled(Toggle toggle) { return enabled.contains(toggle); }

        public Options toggle(Toggle toggle) {
            EnumSet<Toggle> next = enabled.clone();
            if (!next.remove(toggle)) next.add(toggle);
            return new Options(next, layout, halfBase);
        }

        public Options withLayout(StorageLayout mode) { return new Options(enabled, mode, halfBase); }
        public Options withHalfBase(int base) { return new Options(enabled, layout, base); }
        public Options resetPreferences() { return defaults().withHalfBase(halfBase); }

        private Map<String, String> fields() {
            Map<String, String> values = new LinkedHashMap<>();
            for (Toggle toggle : Toggle.values()) values.put(toggle.key, Boolean.toString(enabled(toggle)));
            values.put(LAYOUT, layout.name());
            values.put(HALF, halfBase == 0 ? "off" : halfBase + ".5");
            return values;
        }
    }

    public static Options defaults() { return decode(new Properties()); }

    private static Options decode(Properties values) {
        EnumSet<Toggle> enabled = EnumSet.noneOf(Toggle.class);
        for (Toggle toggle : Toggle.values()) {
            String value = values.getProperty(toggle.key, Boolean.toString(toggle.initial)).trim();
            if ("true".equalsIgnoreCase(value)) enabled.add(toggle);
            else if (!"false".equalsIgnoreCase(value)) throw new IllegalArgumentException(toggle.key);
        }
        StorageLayout layout = StorageLayout.valueOf(values.getProperty(LAYOUT, "ADAPTIVE").trim());
        String scale = values.getProperty(HALF, "off").trim();
        int half = 0;
        if (!scale.equals("off")) {
            if (!scale.matches("[1-9][0-9]*[.]5")) throw new IllegalArgumentException(HALF);
            half = Integer.parseInt(scale.substring(0, scale.length() - 2));
        }
        Options result = new Options(enabled, layout, half);
        if (!result.fields().keySet().containsAll(values.keySet()))
            throw new IllegalArgumentException("Unrecognized ClientTweaks preferences");
        return result;
    }

    /** Only keys explicitly present in a source file are eligible for transfer. */
    public static Map<String, String> preferences(Properties values) {
        Map<String, String> explicit = decode(values).fields();
        explicit.keySet().retainAll(values.keySet());
        return explicit;
    }

    public static Options load() throws IOException { return load(Paths.get(FILE)); }

    public static Options load(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return defaults();
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid settings file");
        Properties values = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            values.load(reader);
            return decode(values);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid ClientTweaks preferences", invalid);
        }
    }

    public static Options edit(UnaryOperator<Options> change) throws IOException {
        return edit(Paths.get(FILE), change);
    }

    /** Load is read-only. Each edit uses the latest disk values, including the video slider. */
    public static synchronized Options edit(Path file, UnaryOperator<Options> change) throws IOException {
        Options next = change.apply(load(file));
        Properties values = new Properties();
        values.putAll(next.fields());
        PropertyFiles.store(file, values, "GTNH-ClientTweaks");
        return next;
    }
}
