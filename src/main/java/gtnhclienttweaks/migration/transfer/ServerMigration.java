package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.merge.ServerList;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class ServerMigration implements NativeFeature {
    @Override public Category category() { return Category.SERVERS_DAT; }

    @Override public void scan(Scan scan) {
        var src = scan.src();
        var snapshot = scan.snapshot();
        var coverage = scan.coverage();
        var items = scan.items();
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

    @Override public Risk risk(Check check, MigrationItem item) throws IOException {
        return null;
    }

    @Override public void stage(ImportSession session, MigrationItem item, Set<String> identicalTiles) throws IOException {
        MigrationProgress.report(session.progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeServers"));
        if (!session.processed.add("servers.dat")) {
            session.estimate.advance();
            return;
        }
        Path dst = session.targetRoot.resolve("servers.dat");
        byte[] dstBytes = session.snapshot.target(session.targetRoot, "servers.dat");
        MergeResult res = ServerList.mergeServersDat(selectedBytes(session.snapshot.source(session.src, "servers.dat"), session.items), dstBytes);
        if (res.changed) {
            session.writeMerged(dst, dstBytes, res.data);
        }
        session.addedServers += res.addedCount;
        session.estimate.advance();
    }

    static byte[] selectedBytes(byte[] data, List<MigrationItem> items) throws IOException {
        NbtIo.Compound root = NbtIo.readAuto(data);
        NbtIo.ListTag servers = root.getList("servers");
        Set<Integer> selected = new HashSet<>();
        for (MigrationItem item : items) {
            if (!(item.data() instanceof gtnhclienttweaks.migration.model.MigrationData.Server server) || !item.selected()) continue;
            int i = server.index();
            if (i < 0 || i >= servers.size() || !(servers.items.get(i) instanceof NbtIo.Compound)
                || !item.sourceKey.equals(((NbtIo.Compound)servers.items.get(i)).getString("ip", "").trim()))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.policy.serversChanged"));
            selected.add(i);
        }
        for (int i = servers.size() - 1; i >= 0; i--) if (!selected.contains(i)) servers.items.remove(i);
        return NbtIo.writeUncompressed(root);
    }

    static void verifySelected(DataSource src, List<MigrationItem> items) throws IOException {
        if (items.stream().anyMatch(item -> item.selected() && item.data() instanceof gtnhclienttweaks.migration.model.MigrationData.Server))
            selectedBytes(src.readFile("servers.dat"), items);
    }
}
