package gtnhclienttweaks.config;

import gtnhclienttweaks.station.Layout;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * Centralized versioned configuration store with startup migration, per-key fallback,
 * and forward-version preservation.
 */
public final class ConfigStore {
    public static final Path PATH = Paths.get("config", "GTNH-ClientTweaks.properties");
    public static final int CURRENT_VERSION = 2;

    private static final String KEY_VERSION = "configVersion";
    public static final String SCALE_PATCH = "fractionalGuiScale";
    public static final String STATION_PATCH = "storageLayoutEnabled";
    public static final String UPDATES = "checkUpdates";

    public static boolean enabled(Properties p, String key) {
        return readBoolean(p, key, !SCALE_PATCH.equals(key));
    }

    public static boolean checkUpdatesEnabled(Properties p) {
        return enabled(p, UPDATES);
    }

    public static Properties defaults() {
        return normalized(new Properties());
    }

    private static Properties normalized(Properties source) {
        Properties p = new Properties();
        p.setProperty(KEY_VERSION, Integer.toString(CURRENT_VERSION));
        for (String key : new String[]{SCALE_PATCH, STATION_PATCH, UPDATES})
            p.setProperty(key, Boolean.toString(enabled(source, key)));
        Layout.read(source).store(p);
        p.setProperty("scale", normalizeScale(source.getProperty("scale")));
        return p;
    }

    public static boolean validPreference(String key, String value) {
        if (KEY_VERSION.equals(key)) return false;
        Properties p = new Properties();
        p.setProperty(key, value);
        return value.equals(normalized(p).getProperty(key));
    }

    public static boolean newer(Properties p) {
        return parseVersion(p.getProperty(KEY_VERSION)) > CURRENT_VERSION;
    }

    private ConfigStore() {}

    public static Properties load() throws IOException {
        return load(PATH);
    }

    public static Properties load(Path file) throws IOException {
        if (Files.notExists(file)) {
            Properties p = defaults();
            write(file, p);
            return p;
        }
        Properties raw = read(file);
        if (newer(raw)) return raw;
        Properties p = normalized(raw);
        if (!raw.equals(p)) write(file, p);
        return p;
    }

    private static Properties read(Path file) throws IOException {
        Properties p = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            p.load(reader);
        }
        return p;
    }

    public static void write(Properties settings) throws IOException {
        write(PATH, settings);
    }

    public static void write(Path file, Properties settings) throws IOException {
        Properties old = Files.exists(file) ? read(file) : null;
        if (newer(settings) || old != null && newer(old))
            throw new IOException("Newer configuration is read-only");
        settings = normalized(settings);
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        if (old != null && parseVersion(old.getProperty(KEY_VERSION)) < CURRENT_VERSION) {
            Path backup = Files.createTempFile(parent, file.getFileName() + ".", ".bak");
            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
        }
        Path tmp = Files.createTempFile(parent, "clienttweaks", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(tmp)) {
                settings.store(writer, "GTNH-ClientTweaks");
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public static boolean readBoolean(Properties p, String key, boolean fallback) {
        String raw = p.getProperty(key);
        if (raw == null) return fallback;
        String trimmed = raw.trim();
        if ("true".equalsIgnoreCase(trimmed)) return true;
        if ("false".equalsIgnoreCase(trimmed)) return false;
        return fallback;
    }

    public static String normalizeScale(String raw) {
        if (raw != null) {
            try {
                double val = Double.parseDouble(raw.trim());
                if (val == 3.0d) return "3.0";
                if (val == 3.5d) return "3.5";
            } catch (NumberFormatException ignored) {
            }
        }
        return "3.0";
    }

    private static int parseVersion(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
