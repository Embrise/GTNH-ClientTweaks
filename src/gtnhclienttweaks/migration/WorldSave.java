package gtnhclienttweaks.migration;

import gtnhclienttweaks.codec.NbtIo;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import gtnhclienttweaks.L10n;
import java.util.*;

/** World identity comes from native metadata. Never resolve a display name as a path. */
final class WorldSave {
    final String folder, root, label, id;
    final long played;
    final Map<String, List<Long>> stamps = new LinkedHashMap<>();
    final List<String> companions = new ArrayList<>();

    private static NbtIo.Compound metadata(DataSource src, String path) throws IOException {
        if (src.size(path) > 16777216) throw DataSource.ZipDataSource.invalid();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        src.transfer(path, bytes, new byte[8192]);
        return NbtIo.readAuto(bytes.toByteArray());
    }

    private WorldSave(DataSource src, String folder) throws IOException {
        this.folder = folder;
        root = "saves/" + folder;
        if (!DataSource.validateZipPath(root).equals(root)) throw DataSource.ZipDataSource.invalid();
        for (String path : src.completeTree(root)) {
            stamps.put(path, Arrays.asList(src.size(path), src.lastModified(path)));
        }
        String level = root + "/level.dat";
        if (!stamps.containsKey(level)) throw DataSource.ZipDataSource.invalid();
        NbtIo.Compound data = metadata(src, level).getCompound("Data");
        if (data.isEmpty()) throw DataSource.ZipDataSource.invalid();
        label = data.getString("LevelName", folder);
        NbtIo.Tag time = data.get("LastPlayed");
        played = time instanceof NbtIo.LongTag ? ((NbtIo.LongTag) time).value : src.lastModified(level);
        String vp = root + "/data/visualprospecting.dat";
        id = stamps.containsKey(vp) ? metadata(src, vp).getCompound("data").getString("wId", "") : "";
        if (!id.isEmpty() && (id.contains("/") || !DataSource.validateZipPath(id).equals(id)))
            throw DataSource.ZipDataSource.invalid();
        String map = "journeymap/data/sp/" + folder;
        if (src.exists(map)) companions.add(map);
        String nodes = "TCNodeTracker/" + folder;
        if (!folder.equalsIgnoreCase("sp_world") && src.exists(nodes + "/nodes.json")) companions.add(nodes);
        if (!id.isEmpty()) {
            String server = "visualprospecting/server/" + id;
            if (src.exists(server)) companions.add(server);
            for (String player : src.listChildren("visualprospecting/client")) {
                String client = "visualprospecting/client/" + player + "/" + id;
                if (src.exists(client)) companions.add(client);
            }
        }
    }

    void verify(DataSource src) throws IOException {
        WorldSave now = new WorldSave(src, folder);
        if (!now.stamps.equals(stamps) || !now.id.equals(id) || !now.label.equals(label) || now.played != played)
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.changed", folder));
    }

    List<String> payload() {
        List<String> files = new ArrayList<>();
        for (String path : stamps.keySet()) {
            if (!path.equalsIgnoreCase(root + "/session.lock")) files.add(path);
        }
        return files;
    }

    int stage(DataSource src, MigrationBackup backup, MigrationItem.ProgressListener progress) throws IOException {
        verify(src);
        List<String> files = payload();
        Path dest = backup.newTree(root);
        byte[] buffer = new byte[65536];
        int n = 0;
        for (String file : files) {
            if (progress != null && n % 32 == 0)
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.copy", folder, n + 1, files.size()));
            Path target = dest.resolve(file.substring(root.length() + 1)).normalize();
            if (!target.startsWith(dest)) throw DataSource.ZipDataSource.invalid();
            Files.createDirectories(target.getParent());
            try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                src.transfer(file, out, buffer);
            }
            long modified = src.lastModified(file);
            if (modified > 0) Files.setLastModifiedTime(target, FileTime.fromMillis(modified));
            n++;
        }
        verify(src);
        return n;
    }

    static void scan(DataSource src, String folder, List<MigrationItem> items, Set<String> vpIds) {
        try {
            WorldSave save = new WorldSave(src, folder);
            if (!save.id.isEmpty()) vpIds.add(save.id);
            MigrationItem item = new MigrationItem(MigrationItem.Category.WORLD, save.root, folder,
                null, save.label, false);
            item.world = save;
            item.worldId = save.id;
            item.files.addAll(save.payload());
            items.add(item);
        } catch (IOException | IllegalArgumentException ignored) {
            // A damaged save must never become a partial copy or hide other valid saves.
        }
    }
}
