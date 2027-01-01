package gtnhclienttweaks.config;

import gtnhclienttweaks.codec.BoundedInput;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Properties;

/** One read-only decoder for old preferences in instances, archives and backups. */
public final class LegacyPreferences {
    public static final String FILE = "config/GTNH-ClientTweaks.properties";

    private LegacyPreferences() {}

    /** Install a native file once in the running instance. Never edit the original. */
    public static void upgrade(Path game) {
        Path current = game.resolve(ConfigStore.FILE), old = game.resolve(FILE);
        try {
            if (!Files.notExists(current, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS)) return;
            byte[] settings = convert(BoundedInput.read(old));
            if (settings.length == 0) return;
            Path temp = Files.createTempFile(current.getParent(), "clienttweaks-", ".tmp");
            try {
                Files.write(temp, settings);
                Files.move(temp, current); // Never replace preferences created by another writer.
            } catch (FileAlreadyExistsException alreadyUpgraded) {
                // The current file takes precedence.
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | SecurityException failure) {
            System.err.println("[GTNH-ClientTweaks] Cannot import legacy preferences: " + failure);
        }
    }

    /** Only explicit, valid choices may cross the boundary. Invalid individual fields used to be ignored. */
    public static byte[] convert(byte[] bytes) throws IOException {
        Properties old = new Properties();
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (text.indexOf('\0') >= 0) throw new IOException("Invalid legacy preferences");
            old.load(new StringReader(text));
            String version = old.getProperty("configVersion", "").trim();
            if (!version.isEmpty() && !"2".equals(version)) throw new IOException("Unsupported legacy preferences");

            Properties values = new Properties();
            copySwitch(old, "fractionalGuiScale", values, "scale.enabled");
            copySwitch(old, "checkUpdates", values, "updates.check");
            copySwitch(old, "verticalStorageButtons", values, "station.verticalButtons");
            // Before layout selection existed, balancedStorage was the patch switch.
            boolean early = version.isEmpty() && !old.containsKey("storageLayout") && !old.containsKey("storageLayoutEnabled");
            copySwitch(old, early ? "balancedStorage" : "storageLayoutEnabled", values, "station.enabled");
            String layout = old.getProperty("storageLayout", "").trim();
            for (StorageLayout mode : StorageLayout.values())
                if (mode.name().equalsIgnoreCase(layout)) values.setProperty("station.layout", mode.name());
            copyScale(old.getProperty("scale"), values);

            StringBuilder result = new StringBuilder();
            ConfigStore.preferences(values).forEach((key, value) -> result.append(key).append('=').append(value).append('\n'));
            return result.toString().getBytes(StandardCharsets.UTF_8);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid legacy preferences", invalid);
        }
    }

    private static void copySwitch(Properties old, String from, Properties values, String to) {
        String value = old.getProperty(from, "").trim();
        if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) values.setProperty(to, value);
    }

    private static void copyScale(String scale, Properties values) {
        if (scale == null) return;
        try {
            double value = Double.parseDouble(scale.trim());
            // Minecraft stores the integer. The old 3.0 meant no half step, even at other scales.
            if (value == 3) values.setProperty("scale.half", "off");
            else if (value >= 2.5 && value * 320 <= Integer.MAX_VALUE && value % 1 == 0.5)
                values.setProperty("scale.half", (int) value + ".5");
        } catch (NumberFormatException ignored) {
            // Keep the remaining valid fields.
        }
    }
}
