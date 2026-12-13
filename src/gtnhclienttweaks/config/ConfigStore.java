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
    public static final int CURRENT_VERSION = 1;

    private static final String KEY_VERSION = "configVersion";
    private static final String KEY_FRACTIONAL_SCALE = "fractionalGuiScale";
    private static final String KEY_STORAGE_LAYOUT = "storageLayout";
    private static final String KEY_SCALE = "scale";
    private static final String KEY_CHECK_UPDATES = "checkUpdates";
    public static final String MAIN_BUTTON = "showMainSettings";
    public static final String PAUSE_BUTTON = "showPauseSettings";
    private static final String LEGACY_BALANCED_STORAGE = "balancedStorage";

    private ConfigStore() {}

    public static Properties load() throws IOException {
        return load(PATH);
    }

    public static Properties load(Path file) throws IOException {
        Properties p = new Properties();
        if (Files.notExists(file)) {
            applyDefaults(p);
            write(file, p);
            return p;
        }
        try (Reader reader = Files.newBufferedReader(file)) {
            p.load(reader);
        }
        int version = parseVersion(p.getProperty(KEY_VERSION));
        if (version > CURRENT_VERSION) {
            // Preserve newer config files untouched on disk; callers use per-key fallbacks.
            return p;
        }
        boolean changed = false;
        if (version < CURRENT_VERSION) {
            if (version <= 0) {
                migrateV0ToV1(p);
            }
            changed = true;
        }
        if (normalizeKeys(p)) {
            changed = true;
        }
        if (changed) {
            try {
                write(file, p);
            } catch (IOException e) {
                System.err.println("[GTNH-ClientTweaks] Cannot write migrated configuration: " + e);
            }
        }
        return p;
    }

    public static void write(Properties settings) throws IOException {
        write(PATH, settings);
    }

    public static void write(Path file, Properties settings) throws IOException {
        settings.setProperty(KEY_VERSION, Integer.toString(CURRENT_VERSION));
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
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

    public static boolean checkUpdatesEnabled(Properties p) {
        return readBoolean(p, KEY_CHECK_UPDATES, true);
    }

    public static void setCheckUpdates(Properties p, boolean enabled) {
        p.setProperty(KEY_CHECK_UPDATES, Boolean.toString(enabled));
    }

    private static void applyDefaults(Properties p) {
        p.setProperty(KEY_VERSION, Integer.toString(CURRENT_VERSION));
        p.setProperty(KEY_FRACTIONAL_SCALE, "true");
        p.setProperty(KEY_STORAGE_LAYOUT, Layout.ADAPTIVE.name());
        p.setProperty(KEY_SCALE, "3.0");
        p.setProperty(KEY_CHECK_UPDATES, "true");
        p.setProperty(MAIN_BUTTON, "true");
        p.setProperty(PAUSE_BUTTON, "true");
    }

    private static int parseVersion(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void migrateV0ToV1(Properties p) {
        String existingLayout = p.getProperty(KEY_STORAGE_LAYOUT);
        if (parseLayoutOrNull(existingLayout) == null && p.containsKey(LEGACY_BALANCED_STORAGE)) {
            boolean balanced = readBoolean(p, LEGACY_BALANCED_STORAGE, true);
            p.setProperty(KEY_STORAGE_LAYOUT, (balanced ? Layout.ADAPTIVE : Layout.ORIGINAL).name());
        }
        p.remove(LEGACY_BALANCED_STORAGE);
    }

    private static boolean normalizeKeys(Properties p) {
        boolean changed = false;

        String verStr = Integer.toString(CURRENT_VERSION);
        if (!verStr.equals(p.getProperty(KEY_VERSION))) {
            p.setProperty(KEY_VERSION, verStr);
            changed = true;
        }

        String rawFrac = p.getProperty(KEY_FRACTIONAL_SCALE);
        String normFrac = Boolean.toString(readBoolean(p, KEY_FRACTIONAL_SCALE, true));
        if (!normFrac.equals(rawFrac)) {
            p.setProperty(KEY_FRACTIONAL_SCALE, normFrac);
            changed = true;
        }

        String rawLayout = p.getProperty(KEY_STORAGE_LAYOUT);
        Layout layout = parseLayoutOrNull(rawLayout);
        String normLayout = (layout != null ? layout : Layout.ADAPTIVE).name();
        if (!normLayout.equals(rawLayout)) {
            p.setProperty(KEY_STORAGE_LAYOUT, normLayout);
            changed = true;
        }

        String rawScale = p.getProperty(KEY_SCALE);
        String normScale = normalizeScale(rawScale);
        if (!normScale.equals(rawScale)) {
            p.setProperty(KEY_SCALE, normScale);
            changed = true;
        }

        String rawUpdates = p.getProperty(KEY_CHECK_UPDATES);
        String normUpdates = Boolean.toString(readBoolean(p, KEY_CHECK_UPDATES, true));
        if (!normUpdates.equals(rawUpdates)) {
            p.setProperty(KEY_CHECK_UPDATES, normUpdates);
            changed = true;
        }

        for (String key : new String[]{MAIN_BUTTON, PAUSE_BUTTON}) {
            String value = Boolean.toString(readBoolean(p, key, true));
            if (!value.equals(p.getProperty(key))) {
                p.setProperty(key, value);
                changed = true;
            }
        }
        return changed;
    }

    private static Layout parseLayoutOrNull(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        for (Layout mode : Layout.values()) {
            if (mode.name().equalsIgnoreCase(trimmed)) return mode;
        }
        return null;
    }
}
