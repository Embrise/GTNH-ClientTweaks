package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.MigrationItem.Category;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Plan and recheck the same native paths. A display name is never a destination. */
final class MigrationPolicy {
    private MigrationPolicy() {}

    static void addServers(DataSource src, List<MigrationItem> items) {
        if (!src.exists("servers.dat")) return;
        try {
            int index = -1;
            for (NbtIo.Tag tag : NbtIo.readAuto(src.readFile("servers.dat")).getList("servers").items) {
                index++;
                if (!(tag instanceof NbtIo.Compound)) continue;
                NbtIo.Compound server = (NbtIo.Compound) tag;
                String address = server.getString("ip", "").trim();
                if (address.isEmpty()) continue;
                MigrationItem row = new MigrationItem(Category.SERVERS_DAT, "servers.dat", address,
                    null, L10n.tr("gtnhclienttweaks.migration.item.server", address), false);
                row.serverIndex = index;
                row.serverLabel = server.getString("name", "").trim();
                if (row.serverLabel.isEmpty()) row.serverLabel = address;
                row.files.add("servers.dat");
                items.add(row);
            }
        } catch (IOException ignored) {
            // Do not offer a corrupt server list.
        }
    }

    static byte[] servers(DataSource src, List<MigrationItem> items) throws IOException {
        NbtIo.Compound root = NbtIo.readAuto(src.readFile("servers.dat"));
        NbtIo.ListTag servers = root.getList("servers");
        Set<Integer> selected = new HashSet<>();
        for (MigrationItem item : items) {
            if (item.category != Category.SERVERS_DAT || !item.selected) continue;
            int i = item.serverIndex;
            if (i < 0 || i >= servers.size() || !(servers.items.get(i) instanceof NbtIo.Compound)
                || !item.sourceKey.equals(((NbtIo.Compound)servers.items.get(i)).getString("ip", "").trim()))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.policy.serversChanged"));
            selected.add(i);
        }
        for (int i = servers.size() - 1; i >= 0; i--) if (!selected.contains(i)) servers.items.remove(i);
        return NbtIo.writeUncompressed(root);
    }

    static boolean recommended(MigrationItem item) {
        return !item.empty && item.category != Category.WORLD && !item.category.extra() && item.category != Category.PACK_ORDER
            && item.category != Category.TC_NODES && item.category != Category.CUSTOM_CFG && item.risk() == null;
    }

    static void prepare(DataSource src, List<MigrationItem> items, Path target, String player) {
        boolean export = src instanceof DataSource.DirDataSource
            && ((DataSource.DirDataSource)src).root.toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize());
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
            if (!it.selected) continue;
            if (it.category == Category.SERVERS_DAT) hasServers = true;
            if (!it.approved(risk(src, it, target, player)))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.policy.needsConfirm", it.category.tag()));
        }
        if (hasServers) servers(src, items);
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
