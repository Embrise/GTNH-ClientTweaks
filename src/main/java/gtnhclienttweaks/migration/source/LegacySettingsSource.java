package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.LegacyPreferences;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Present an unupgraded instance as current settings without writing to the source. */
final class LegacySettingsSource extends DirDataSource {
    static DirDataSource open(Path root, String label) {
        if (Files.notExists(root.resolve(ConfigStore.FILE), LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(root.resolve(LegacyPreferences.FILE), LinkOption.NOFOLLOW_LINKS))
            return new LegacySettingsSource(root, label);
        return new DirDataSource(root, label, root.toString());
    }

    private LegacySettingsSource(Path root, String label) {
        super(root, label, root.toString());
    }

    private boolean inherited(String path) {
        return ConfigStore.FILE.equals(path) && Files.notExists(localRoot().resolve(path), LinkOption.NOFOLLOW_LINKS);
    }

    @Override public boolean exists(String path, Consumer<String> unreadable) {
        if (!inherited(path)) return super.exists(path, unreadable);
        return super.exists(LegacyPreferences.FILE, ignored -> unreadable.accept(path));
    }

    @Override public List<Long> fileStamp(String path) throws IOException {
        return super.fileStamp(inherited(path) ? LegacyPreferences.FILE : path);
    }

    @Override public OpenedFile openObserved(String path) throws IOException {
        if (!inherited(path)) return super.openObserved(path);
        try (OpenedFile file = super.openObserved(LegacyPreferences.FILE)) {
            byte[] raw = file.read();
            byte[] fields = LegacyPreferences.convert(raw);
            // The preview compares bytes. Keep source changes visible even for discarded keys.
            String marker = "#legacy " + Sha256.toHex(Sha256.sha256Digest().digest(raw)) + "\n";
            byte[] header = marker.getBytes(StandardCharsets.US_ASCII);
            byte[] data = java.util.Arrays.copyOf(header, header.length + fields.length);
            System.arraycopy(fields, 0, data, header.length, fields.length);
            return new OpenedFile(new ByteArrayInputStream(data), data.length, file.modified);
        }
    }
}
