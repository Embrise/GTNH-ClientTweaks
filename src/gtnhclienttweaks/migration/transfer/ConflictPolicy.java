package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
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
        if (!src.exists(file)) return;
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
        for (MigrationItem it : items) {
            try {
                it.assess(export ? null : risk(src, it, target, player));
            } catch (IOException ex) {
                it.assess(L10n.tr("gtnhclienttweaks.migration.policy.readError"));
            }
        }
    }

    static void verify(DataSource src, List<MigrationItem> items, Path target, String player) throws IOException {
        boolean hasServers = false;
        for (MigrationItem it : items) {
            if (!it.selected()) continue;
            if (it.category == Category.SERVERS_DAT) hasServers = true;
            if (!it.approved(risk(src, it, target, player)))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.policy.needsConfirm", it.category.tag()));
        }
        if (hasServers) servers(src.readFile("servers.dat"), items);
    }

    private static String risk(DataSource src, MigrationItem it, Path target, String player) throws IOException {
        switch (it.category) {
            case TC_NODES:
                return L10n.tr("gtnhclienttweaks.migration.risk.tcNodes");
            case VP_CLIENT:
                if (!SourceInfo.normalizeUuid(it.playerUuid).equals(SourceInfo.normalizeUuid(player)))
                    return L10n.tr("gtnhclienttweaks.migration.risk.vpPlayer");
                break;
            case NEI_GLOBAL:
            case JM_MP:
                break;
            default:
                return null;
        }
        boolean unknownWorld = it.category == Category.JM_MP && it.worldId == null
            && Files.isDirectory(target.resolve(it.sourceRelDir));
        byte[] bufA = new byte[8192];
        byte[] bufB = new byte[8192];
        for (String path : it.files) {
            MigrationProgress.checkCancelled();
            Path file = target.resolve(path);
            if (!unknownWorld && (!Files.exists(file) || Files.size(file) == 0)) continue;
            if (Files.isRegularFile(file) && Files.size(file) == src.size(path)
                    && streamsEqual(file, src, path, bufA, bufB)) continue;
            if (unknownWorld) return L10n.tr("gtnhclienttweaks.migration.risk.jmUnknownWorld");
            if (it.category == Category.NEI_GLOBAL)
                return L10n.tr("gtnhclienttweaks.migration.risk.neiConflict");
            if (it.category == Category.VP_CLIENT)
                return L10n.tr("gtnhclienttweaks.migration.risk.vpConflict");
            return L10n.tr("gtnhclienttweaks.migration.risk.jmConflict");
        }
        return null;
    }

    private static boolean streamsEqual(Path targetFile, DataSource src, String relPath, byte[] bufA, byte[] bufB)
            throws IOException {
        try (java.io.InputStream inA = Files.newInputStream(targetFile);
             java.io.InputStream inB = src.stream(relPath)) {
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
