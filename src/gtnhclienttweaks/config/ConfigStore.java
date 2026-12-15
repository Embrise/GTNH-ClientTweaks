package gtnhclienttweaks.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Properties;
import java.util.regex.Pattern;
import java.nio.file.LinkOption;
import java.nio.file.DirectoryStream;

/**
 * Centralized versioned configuration store with startup migration, per-key fallback,
 * and forward-version preservation.
 */
public final class ConfigStore {
    public static final Path PATH = Paths.get("config", "GTNH-ClientTweaks.properties");
    public static final int CURRENT_VERSION = 2;

    private static final String KEY_VERSION = "configVersion";
    private static final String SCALE = "scale";
    public static final String SCALE_PATCH = "fractionalGuiScale";
    public static final String STATION_PATCH = "storageLayoutEnabled";
    public static final String UPDATES = "checkUpdates";

    private static final int BACKUP_LIMIT = 3;
    private static final Properties DEFAULTS = createDefaults();

    private static Properties createDefaults() {
        Properties p = new Properties();
        p.setProperty(KEY_VERSION, Integer.toString(CURRENT_VERSION));
        p.setProperty(SCALE_PATCH, "false");
        p.setProperty(STATION_PATCH, "true");
        p.setProperty(UPDATES, "true");
        StorageLayout.ADAPTIVE.store(p);
        p.setProperty(SCALE, "3.0");
        return p;
    }

    public static boolean enabled(Properties p, String key) {
        return readBoolean(p, key, Boolean.parseBoolean(DEFAULTS.getProperty(key)));
    }

    public static boolean checkUpdatesEnabled(Properties p) {
        return enabled(p, UPDATES);
    }

    public static Properties defaults() {
        return (Properties) DEFAULTS.clone();
    }

    // 0.0.1/0.0.2 and unsaved 0.1.0 used a patch switch, not a layout choice.
    // Keep direct upgrades through the 0.3.x directory transition.
    // CONFIG_REVIEW 0.4.0
    private static void migrateLegacyStorage(Properties p) {
        if (parseVersion(p.getProperty(KEY_VERSION)) != 0 || p.containsKey(STATION_PATCH)
                || p.containsKey("storageLayout")) return;
        String old = p.getProperty("balancedStorage");
        if (old != null) p.setProperty(STATION_PATCH, old);
    }

    // Only explicit valid preferences cross instances. Defaults belong to local startup.
    public static Map<String,String> preferences(Properties source) {
        Properties p = (Properties) source.clone();
        migrateLegacyStorage(p);
        Map<String,String> result = new LinkedHashMap<>();
        for (String key : DEFAULTS.stringPropertyNames()) {
            if (KEY_VERSION.equals(key) || !p.containsKey(key)) continue;
            String value = p.getProperty(key).trim();
            if ("storageLayout".equals(key)) {
                StorageLayout mode = StorageLayout.read(p);
                if (mode.name().equalsIgnoreCase(value)) result.put(key, mode.name());
            } else if (SCALE.equals(key)) {
                String scale = parseScale(value);
                if (scale != null) result.put(key, scale);
            } else if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) {
                result.put(key, Boolean.toString(Boolean.parseBoolean(value)));
            }
        }
        return result;
    }

    private static Properties normalized(Properties source) {
        Properties p = defaults();
        p.putAll(preferences(source));
        return p;
    }

    public static boolean isPreference(String key) {
        return !KEY_VERSION.equals(key) && DEFAULTS.containsKey(key);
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
        Path backup = null;
        if (old != null && parseVersion(old.getProperty(KEY_VERSION)) < CURRENT_VERSION) {
            backup = parent.resolve(file.getFileName() + ".upgrade-" + java.util.UUID.randomUUID() + ".bak");
            Files.copy(file, backup);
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
        if (backup != null) pruneBackups(parent, file, backup);
    }

    private static void pruneBackups(Path parent, Path file, Path newest) {
        Pattern owned = Pattern.compile(Pattern.quote(file.getFileName() + ".upgrade-")
            + "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}[.]bak");
        List<Path> older = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(parent)) {
            for (Path path : files) {
                if (!path.equals(newest) && owned.matcher(path.getFileName().toString()).matches()
                        && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) older.add(path);
            }
            older.sort((a, b) -> Long.compare(b.toFile().lastModified(), a.toFile().lastModified()));
            for (int i = BACKUP_LIMIT - 1; i < older.size(); i++) Files.deleteIfExists(older.get(i));
        } catch (IOException | java.nio.file.DirectoryIteratorException e) {
            System.err.println("[GTNH-ClientTweaks] Cannot prune configuration backups: " + e);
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

    public static String scale(Properties settings) {
        return normalizeScale(settings.getProperty(SCALE));
    }

    public static void saveScale(String value) throws IOException {
        Properties settings = load();
        settings.setProperty(SCALE, normalizeScale(value));
        write(settings);
    }

    public static Properties resetPreferences(Properties current) {
        Properties next = defaults();
        next.setProperty(SCALE, scale(current));
        return next;
    }

    public static String normalizeScale(String raw) {
        String scale = parseScale(raw);
        return scale == null ? DEFAULTS.getProperty(SCALE) : scale;
    }

    private static String parseScale(String raw) {
        if (raw != null) {
            try {
                double val = Double.parseDouble(raw.trim());
                if (val == 3.0d) return "3.0";
                if (val == 3.5d) return "3.5";
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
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
