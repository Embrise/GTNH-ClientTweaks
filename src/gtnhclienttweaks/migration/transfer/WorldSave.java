package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.MigrationItem.Companion;
import gtnhclienttweaks.migration.model.WorldSnapshot;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** World identity comes from native metadata. Never resolve a display name as a path. */
final class WorldSave {
    private WorldSave() {}

    private static void link(DataSource src, Map<String, List<Long>> stamps, Map<String, Companion> parts,
                             String dir, Companion part, boolean preview) throws IOException {
        if (!exists(src, dir)) return;
        if (!DataSource.validateZipPath(dir).equals(dir)) throw DataSource.ZipDataSource.invalid();
        Map<String,List<Long>> files = preview ? src.previewTreeStamps(dir) : src.completeTreeStamps(dir);
        if (part == Companion.NODES) files.keySet().removeIf(file -> !file.equals(dir + "/nodes.json"));
        if (files.isEmpty()) return;
        parts.put(dir, part);
        stamps.putAll(files);
    }

    static boolean exists(DataSource src, String path) throws IOException {
        List<String> errors = new ArrayList<>();
        boolean present = src.exists(path, errors::add);
        if (!errors.isEmpty()) throw DataSource.ZipDataSource.invalid();
        return present;
    }

    static NbtIo.Compound metadata(DataSource src, String path) throws IOException {
        try (DataSource.OpenedFile opened = src.openObserved(path)) {
            if (opened.size > 16777216) throw DataSource.ZipDataSource.invalid();
            return NbtIo.readAuto(opened.read());
        }
    }

    /** A missing VP file is handled by the caller; an existing identity must be explicit. */
    static String prospectingId(DataSource src, String path) throws IOException {
        NbtIo.Tag group = metadata(src, path).get("data");
        if (!(group instanceof NbtIo.Compound)) throw DataSource.ZipDataSource.invalid();
        NbtIo.Tag field = ((NbtIo.Compound) group).get("wId");
        if (!(field instanceof NbtIo.StringTag)) throw DataSource.ZipDataSource.invalid();
        String id = ((NbtIo.StringTag) field).value;
        if (!id.isEmpty() && (id.contains("/") || !DataSource.validateZipPath(id).equals(id)))
            throw DataSource.ZipDataSource.invalid();
        return id;
    }

    private static WorldSnapshot read(DataSource src, String folder, boolean preview) throws IOException {
        Map<String, List<Long>> stamps = new LinkedHashMap<>();
        String root = "saves/" + folder;
        if (!DataSource.validateZipPath(root).equals(root)) throw DataSource.ZipDataSource.invalid();
        stamps.putAll(preview ? src.previewTreeStamps(root) : src.completeTreeStamps(root));
        byte[] session = readSession(src, root, folder);
        String level = root + "/level.dat";
        if (!stamps.containsKey(level)) throw DataSource.ZipDataSource.invalid();
        NbtIo.Compound data = metadata(src, level).getCompound("Data");
        if (data.isEmpty()) throw DataSource.ZipDataSource.invalid();
        String label = data.getString("LevelName", folder);
        NbtIo.Tag time = data.get("LastPlayed");
        long played = time instanceof NbtIo.LongTag ? ((NbtIo.LongTag) time).value : stamps.get(level).get(1);
        String vp = root + "/data/visualprospecting.dat";
        String id = stamps.containsKey(vp) ? prospectingId(src, vp) : "";
        Map<String, Companion> parts = new LinkedHashMap<>();
        String map = "journeymap/data/sp/" + folder;
        link(src, stamps, parts, map, Companion.MAP, preview);
        String nodes = "TCNodeTracker/" + folder;
        if (!folder.equalsIgnoreCase("sp_world") && exists(src, nodes + "/nodes.json")) link(src, stamps, parts, nodes, Companion.NODES, preview);
        if (!id.isEmpty()) {
            String server = "visualprospecting/server/" + id;
            link(src, stamps, parts, server, Companion.PROSPECTING, preview);
            List<String> errors = new ArrayList<>();
            List<String> players = src.listDirectories("visualprospecting/client", errors::add);
            if (!errors.isEmpty()) throw DataSource.ZipDataSource.invalid();
            for (String player : players) {
                String client = "visualprospecting/client/" + player + "/" + id;
                link(src, stamps, parts, client, Companion.PROSPECTING, preview);
            }
        }
        return new WorldSnapshot(folder, label, id, played, session, stamps, parts);
    }

    private static byte[] readSession(DataSource src, String root, String folder) throws IOException {
        String path = root + "/session.lock";
        if (!(src instanceof DataSource.DirDataSource) || !exists(src, path)) return null;
        Path base = ((DataSource.DirDataSource) src).root;
        Path file = DataSource.checkedPath(base, base.resolve(path));
        if (Files.size(file) > 4096) throw DataSource.ZipDataSource.invalid();
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(file, StandardOpenOption.READ);
             java.nio.channels.FileLock lock = channel.tryLock(0, Long.MAX_VALUE, true)) {
            if (lock != null) return gtnhclienttweaks.codec.BoundedInput.read(file);
        } catch (java.nio.channels.OverlappingFileLockException busy) {
            // Another integrated server holds the lock.
        }
        throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.changed", folder));
    }

    static void verify(DataSource src, WorldSnapshot save) throws IOException {
        WorldSnapshot now = read(src, save.folder, false);
        if (!save.sameSource(now))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.changed", save.folder));
    }

    static void scan(DataSource src, String folder, List<MigrationItem> items, Set<String> vpIds,
                     ScanCoverage coverage) {
        try {
            WorldSnapshot save = read(src, folder, true);
            if (!save.id.isEmpty()) vpIds.add(save.id);
            items.add(MigrationItem.world(save));
        } catch (IOException | IllegalArgumentException invalid) {
            if (invalid instanceof InterruptedIOException) Thread.currentThread().interrupt();
            gtnhclienttweaks.migration.MigrationProgress.checkCancelled();
            coverage.fileError(MigrationItem.Category.WORLD, "saves/" + folder, ScanCoverage.Status.WORLD_READ);
        }
    }
}
