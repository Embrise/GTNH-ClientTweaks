package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.LocalPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** One read per side for the small native files used to compute a preview. Never caches world or map data. */
public final class SettingsSnapshot {
    private final Map<String,byte[]> originals = new HashMap<>();
    private final Map<String,byte[]> targets = new HashMap<>();
    private long retainedBytes;

    private byte[] retain(byte[] bytes) throws IOException {
        if (bytes != null) {
            if (retainedBytes + bytes.length > 128L * 1024 * 1024)
                throw new IOException("Settings preview exceeds the 128 MiB snapshot budget");
            retainedBytes += bytes.length;
        }
        return bytes;
    }

    public byte[] source(DataSource src, String path) throws IOException {
        if (!originals.containsKey(path)) {
            if (reviewed) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
            originals.put(path, retain(src.readFile(path)));
        }
        return originals.get(path);
    }

    public byte[] target(Path root, String path) throws IOException {
        if (!targets.containsKey(path)) {
            if (reviewed) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
            targets.put(path, retain(read(LocalPaths.checkedPath(root, root.resolve(path)))));
        }
        return targets.get(path);
    }

    private static byte[] read(Path file) throws IOException {
        return Files.notExists(file) ? null : BoundedInput.read(file);
    }

    private boolean reviewed;
    public void seal() { reviewed = true; }

    public boolean contains(String path) { return originals.containsKey(path); }

    public void verify(DataSource src, Path game, String path, boolean importing) throws IOException {
        if (!src.exists(path) || !Arrays.equals(originals.get(path), src.readFile(path))
                || (importing && (!targets.containsKey(path) || !Arrays.equals(targets.get(path), read(LocalPaths.checkedPath(game, game.resolve(path))))))) {
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
        }
    }
}
