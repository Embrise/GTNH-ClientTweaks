package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.MigrationItem.Companion;
import gtnhclienttweaks.migration.MigrationItem.WorldSnapshot;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** World identity comes from native metadata. Never resolve a display name as a path. */
final class WorldSave {
    private WorldSave() {}

    private static void link(DataSource src, WorldSnapshot save, String dir, Companion part) throws IOException {
        if (!src.exists(dir)) return;
        if (!DataSource.validateZipPath(dir).equals(dir)) throw DataSource.ZipDataSource.invalid();
        List<String> files = src.completeTree(dir);
        if (part == Companion.NODES) files.removeIf(file -> !file.equals(dir + "/nodes.json"));
        if (files.isEmpty()) return;
        save.parts.put(dir, part);
        for (String file : files) save.stamps.put(file, Arrays.asList(src.size(file), src.lastModified(file)));
    }

    static NbtIo.Compound metadata(DataSource src, String path) throws IOException {
        if (src.size(path) > 16777216) throw DataSource.ZipDataSource.invalid();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        src.transfer(path, bytes, new byte[8192]);
        return NbtIo.readAuto(bytes.toByteArray());
    }

    private static WorldSnapshot read(DataSource src, String folder) throws IOException {
        Map<String, List<Long>> stamps = new LinkedHashMap<>();
        String root = "saves/" + folder;
        if (!DataSource.validateZipPath(root).equals(root)) throw DataSource.ZipDataSource.invalid();
        for (String path : src.completeTree(root)) {
            stamps.put(path, Arrays.asList(src.size(path), src.lastModified(path)));
        }
        byte[] session = readSession(src, root, folder);
        String level = root + "/level.dat";
        if (!stamps.containsKey(level)) throw DataSource.ZipDataSource.invalid();
        NbtIo.Compound data = metadata(src, level).getCompound("Data");
        if (data.isEmpty()) throw DataSource.ZipDataSource.invalid();
        String label = data.getString("LevelName", folder);
        NbtIo.Tag time = data.get("LastPlayed");
        long played = time instanceof NbtIo.LongTag ? ((NbtIo.LongTag) time).value : src.lastModified(level);
        String vp = root + "/data/visualprospecting.dat";
        String id = stamps.containsKey(vp) ? metadata(src, vp).getCompound("data").getString("wId", "") : "";
        if (!id.isEmpty() && (id.contains("/") || !DataSource.validateZipPath(id).equals(id)))
            throw DataSource.ZipDataSource.invalid();
        WorldSnapshot save = new WorldSnapshot(folder, label, id, played, session, stamps);
        String map = "journeymap/data/sp/" + folder;
        link(src, save, map, Companion.MAP);
        String nodes = "TCNodeTracker/" + folder;
        if (!folder.equalsIgnoreCase("sp_world") && src.exists(nodes + "/nodes.json")) link(src, save, nodes, Companion.NODES);
        if (!id.isEmpty()) {
            String server = "visualprospecting/server/" + id;
            link(src, save, server, Companion.PROSPECTING);
            for (String player : src.listChildren("visualprospecting/client")) {
                String client = "visualprospecting/client/" + player + "/" + id;
                link(src, save, client, Companion.PROSPECTING);
            }
        }
        return save;
    }

    private static byte[] readSession(DataSource src, String root, String folder) throws IOException {
        String path = root + "/session.lock";
        if (!(src instanceof DataSource.DirDataSource) || !src.exists(path)) return null;
        Path file = ((DataSource.DirDataSource) src).root.resolve(path);
        if (Files.size(file) > 4096) throw DataSource.ZipDataSource.invalid();
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(file, StandardOpenOption.READ);
             java.nio.channels.FileLock lock = channel.tryLock(0, Long.MAX_VALUE, true)) {
            if (lock != null) return Files.readAllBytes(file);
        } catch (java.nio.channels.OverlappingFileLockException busy) {
            // Another integrated server holds the lock.
        }
        throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.changed", folder));
    }

    static void verify(DataSource src, WorldSnapshot save) throws IOException {
        WorldSnapshot now = read(src, save.folder);
        if (!Arrays.equals(save.session, now.session) || !now.stamps.equals(save.stamps)
                || !now.id.equals(save.id) || !now.label.equals(save.label) || now.played != save.played)
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.changed", save.folder));
    }

    static void scan(DataSource src, String folder, List<MigrationItem> items, Set<String> vpIds) {
        try {
            WorldSnapshot save = read(src, folder);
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
