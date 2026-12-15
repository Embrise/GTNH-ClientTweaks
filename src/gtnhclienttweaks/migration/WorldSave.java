package gtnhclienttweaks.migration;

import gtnhclienttweaks.codec.NbtIo;
import java.io.*;
import gtnhclienttweaks.migration.MigrationItem.Companion;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import gtnhclienttweaks.L10n;
import java.util.*;

/** World identity comes from native metadata. Never resolve a display name as a path. */
final class WorldSave {
    final String folder, root, label, id;
    final long played;
    private final byte[] session;
    final Map<String, List<Long>> stamps = new LinkedHashMap<>();
    final Map<String, Companion> parts = new LinkedHashMap<>();
    final EnumSet<Companion> selected = EnumSet.of(Companion.MAP, Companion.PROSPECTING);

    private void link(DataSource src, String dir, Companion part) throws IOException {
        if (!src.exists(dir)) return;
        if (!DataSource.validateZipPath(dir).equals(dir)) throw DataSource.ZipDataSource.invalid();
        List<String> files = src.completeTree(dir);
        if (part == Companion.NODES) files.removeIf(file -> !file.equals(dir + "/nodes.json"));
        if (files.isEmpty()) return;
        parts.put(dir, part);
        for (String file : files) stamps.put(file, Arrays.asList(src.size(file), src.lastModified(file)));
    }

    static NbtIo.Compound metadata(DataSource src, String path) throws IOException {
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
        session = readSession(src);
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
        link(src, map, Companion.MAP);
        String nodes = "TCNodeTracker/" + folder;
        if (!folder.equalsIgnoreCase("sp_world") && src.exists(nodes + "/nodes.json")) link(src, nodes, Companion.NODES);
        if (!id.isEmpty()) {
            String server = "visualprospecting/server/" + id;
            link(src, server, Companion.PROSPECTING);
            for (String player : src.listChildren("visualprospecting/client")) {
                String client = "visualprospecting/client/" + player + "/" + id;
                link(src, client, Companion.PROSPECTING);
            }
        }
    }

    private byte[] readSession(DataSource src) throws IOException {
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

    void verify(DataSource src) throws IOException {
        WorldSave now = new WorldSave(src, folder);
        if (!Arrays.equals(session, now.session) || !now.stamps.equals(stamps)
                || !now.id.equals(id) || !now.label.equals(label) || now.played != played)
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.changed", folder));
    }

    private List<String> roots() {
        List<String> roots = new ArrayList<>();
        for (Map.Entry<String, Companion> part : parts.entrySet())
            if (selected.contains(part.getValue())) roots.add(part.getKey());
        roots.add(root); // Publish level.dat and the entire save last.
        return roots;
    }

    private List<String> files(String dir) {
        List<String> files = new ArrayList<>();
        for (String path : stamps.keySet()) {
            if (path.startsWith(dir + "/") && !path.equalsIgnoreCase(root + "/session.lock")) files.add(path);
        }
        return files;
    }

    List<String> payload() {
        List<String> result = new ArrayList<>();
        for (String dir : roots()) result.addAll(files(dir));
        return result;
    }

    int stage(DataSource src, MigrationBackup backup, WorldTargets.Copy copy, MigrationItem.ProgressListener progress) throws IOException {
        verify(src);
        int total = payload().size(), n = 0;
        byte[] buffer = new byte[65536];
        for (String dir : roots()) {
            Path dest = backup.newTree(copy.destination(dir));
            for (String file : files(dir)) {
                if (progress != null && n % 32 == 0)
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.copy", folder, n + 1, total), n, total);
                Path target = dest.resolve(file.substring(dir.length() + 1)).normalize();
                if (!target.startsWith(dest)) throw DataSource.ZipDataSource.invalid();
                Files.createDirectories(target.getParent());
                try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
                    src.transfer(file, out, buffer, progress);
                }
                long modified = src.lastModified(file);
                if (modified > 0) Files.setLastModifiedTime(target, FileTime.fromMillis(modified));
                n++;
            }
            if (dir.equals(root)) copy.adjust(dest);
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
