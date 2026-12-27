package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Plan and recheck the same native paths. A display name is never a destination. */
final class ConflictPolicy {
    private ConflictPolicy() {}

    static void addServers(DataSource src, List<MigrationItem> items, SettingsSnapshot snapshot, ScanCoverage coverage) {
        String file = "servers.dat";
        if (!src.exists(file, p -> coverage.fileError(Category.SERVERS_DAT, p, ScanCoverage.Status.READ))) return;
        byte[] bytes;
        try {
            bytes = snapshot.source(src, file);
        } catch (IOException unreadable) {
            coverage.fileError(Category.SERVERS_DAT, file, ScanCoverage.Status.READ);
            return;
        }
        try {
            NbtIo.Tag list = NbtIo.readAuto(bytes).get("servers");
            if (!(list instanceof NbtIo.ListTag)) {
                coverage.fileError(Category.SERVERS_DAT, file, ScanCoverage.Status.INVALID);
                return;
            }
            int index = -1;
            for (NbtIo.Tag tag : ((NbtIo.ListTag) list).items) {
                index++;
                NbtIo.Compound server = tag instanceof NbtIo.Compound ? (NbtIo.Compound) tag : null;
                String address = server == null ? "" : server.getString("ip", "").trim();
                if (address.isEmpty()) {
                    coverage.fileError(Category.SERVERS_DAT, file, ScanCoverage.Status.INVALID);
                    continue;
                }
                items.add(MigrationItem.server(index, address, server.getString("name", "").trim()));
            }
        } catch (IOException invalid) {
            coverage.fileError(Category.SERVERS_DAT, file, ScanCoverage.Status.INVALID);
        }
    }

    static byte[] servers(byte[] data, List<MigrationItem> items) throws IOException {
        NbtIo.Compound root = NbtIo.readAuto(data);
        NbtIo.ListTag servers = root.getList("servers");
        Set<Integer> selected = new HashSet<>();
        for (MigrationItem item : items) {
            if (item.category != Category.SERVERS_DAT || !item.selected()) continue;
            int i = item.serverIndex();
            if (i < 0 || i >= servers.size() || !(servers.items.get(i) instanceof NbtIo.Compound)
                || !item.sourceKey.equals(((NbtIo.Compound)servers.items.get(i)).getString("ip", "").trim()))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.policy.serversChanged"));
            selected.add(i);
        }
        for (int i = servers.size() - 1; i >= 0; i--) if (!selected.contains(i)) servers.items.remove(i);
        return NbtIo.writeUncompressed(root);
    }

    static void prepare(DataSource src, List<MigrationItem> items, Path target, String player) {
        boolean export = src.isSameRoot(target);
        DataSource.RootBoundary boundary = export ? null : new DataSource.RootBoundary(target);
        DataSource.PathObservation observed = null;
        if (!export) {
            try { observed = boundary.observe(src instanceof DataSource.DirDataSource); }
            catch (IOException unreadable) { /* Relevant categories report READ_ERROR below. */ }
        }
        for (MigrationItem it : items) {
            try {
                it.assessRisk(export ? null : risk(src, it, target, player, observed, boundary, null));
            } catch (IOException ex) {
                it.assessRisk(Risk.READ_ERROR);
            }
        }
    }

    static Set<String> verify(DataSource src, List<MigrationItem> items, Path target, String player) throws IOException {
        boolean hasServers = false;
        Set<String> identicalTiles = new HashSet<>();
        DataSource.RootBoundary boundary = new DataSource.RootBoundary(target);
        DataSource.PathObservation observed = boundary.observe(src instanceof DataSource.DirDataSource);
        for (MigrationItem it : items) {
            if (!it.selected()) continue;
            if (it.category == Category.SERVERS_DAT) hasServers = true;
            if (!it.approvedRisk(risk(src, it, target, player, observed, boundary, identicalTiles)))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.policy.needsConfirm", it.category.tag()));
        }
        observed.finish();
        if (hasServers) servers(src.readFile("servers.dat"), items);
        return identicalTiles;
    }

    private static Risk risk(DataSource src, MigrationItem it, Path target, String player,
                             DataSource.PathObservation observed, DataSource.RootBoundary boundary,
                             Set<String> identicalTiles) throws IOException {
        switch (it.category) {
            case TC_NODES:
                return Risk.TC_NODES;
            case VP_CLIENT:
                if (!SourceInfo.normalizeUuid(it.playerUuid).equals(SourceInfo.normalizeUuid(player)))
                    return Risk.VP_PLAYER;
                break;
            case NEI_GLOBAL:
            case JM_MP:
                break;
            default:
                return null;
        }
        if (observed == null) throw DataSource.ZipDataSource.invalid();
        java.nio.file.attribute.BasicFileAttributes world = it.category == Category.JM_MP && it.worldId == null
            ? observed.attributes(target.resolve(it.sourceRelDir)) : null;
        boolean unknownWorld = world != null && world.isDirectory();
        byte[] bufA = new byte[8192];
        byte[] bufB = new byte[8192];
        for (String path : it.files) {
            MigrationProgress.checkCancelled();
            Path file = target.resolve(path);
            java.nio.file.attribute.BasicFileAttributes attrs = observed.attributes(file);
            if (!unknownWorld && (attrs == null || attrs.size() == 0)) continue;
            if (attrs != null && attrs.isRegularFile()) {
                try (DataSource.OpenedFile opened = src.openObserved(path)) {
                    // A metadata sweep cannot authorize a later actual content read.
                    if (attrs.size() == opened.size) {
                        Path checked = src instanceof DataSource.DirDataSource ? boundary.check(file) : boundary.strictCheck(file);
                        if (streamsEqual(checked, opened.input, bufA, bufB)) {
                            if (identicalTiles != null && it.category == Category.JM_MP && !it.hasRisk()
                                    && path.endsWith(".png") && !(src instanceof DataSource.ZipDataSource)
                                    && opened.size <= gtnhclienttweaks.codec.BoundedInput.MAX_BYTES)
                                identicalTiles.add(path);
                            continue;
                        }
                    }
                }
            }
            if (unknownWorld) return Risk.JM_UNKNOWN_WORLD;
            if (it.category == Category.NEI_GLOBAL)
                return Risk.NEI_CONFLICT;
            if (it.category == Category.VP_CLIENT)
                return Risk.VP_CONFLICT;
            return Risk.JM_CONFLICT;
        }
        return null;
    }

    private static boolean streamsEqual(Path targetFile, java.io.InputStream inB, byte[] bufA, byte[] bufB)
            throws IOException {
        try (java.io.InputStream inA = Files.newInputStream(targetFile, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            while (true) {
                MigrationProgress.checkCancelled();
                int lenA = readChunk(inA, bufA);
                int lenB = readChunk(inB, bufB);
                if (lenA != lenB) return false;
                if (lenA == 0) return true;
                for (int i = 0; i < lenA; i++) {
                    if (bufA[i] != bufB[i]) return false;
                }
            }
        }
    }

    private static int readChunk(java.io.InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }
}
