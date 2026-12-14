package gtnhclienttweaks.migration;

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
                    null, address + " · 补充缺少的地址", false);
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
                throw new IOException("服务器列表已变化，请重新读取");
            selected.add(i);
        }
        for (int i = servers.size() - 1; i >= 0; i--) if (!selected.contains(i)) servers.items.remove(i);
        return NbtIo.writeUncompressed(root);
    }

    static void prepare(DataSource src, List<MigrationItem> items, Path target, String player) {
        boolean export = src instanceof DataSource.DirDataSource
            && ((DataSource.DirDataSource)src).root.toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize());
        for (MigrationItem it : items) {
            try {
                it.assess(export ? null : risk(src, it, target, player));
            } catch (IOException ex) {
                it.assess("无法读取原文件，请检查来源后重试");
            }
        }
    }

    static void verify(DataSource src, List<MigrationItem> items, Path target, String player) throws IOException {
        boolean hasServers = false;
        for (MigrationItem it : items) {
            if (!it.selected) continue;
            if (it.category == Category.SERVERS_DAT) hasServers = true;
            if (!it.approved(risk(src, it, target, player)))
                throw new IOException(it.category.tag + " 存在变化，请重新读取并确认");
        }
        if (hasServers) servers(src, items);
    }

    private static String risk(DataSource src, MigrationItem it, Path target, String player) throws IOException {
        switch (it.category) {
            case TC_NODES:
                return "换档或更换地址后可能混入旧节点，请确认仍是同一世界";
            case VP_CLIENT:
                if (!MigrationEngine.normalizeUuid(it.playerUuid).equals(MigrationEngine.normalizeUuid(player)))
                    return "该记录属于其他账号目录，当前账号可能无法直接读取";
                break;
            case NEI_GLOBAL:
            case JM_MP:
                break;
            default:
                return null;
        }
        boolean unknownWorld = it.category == Category.JM_MP && it.worldId == null
            && Files.isDirectory(target.resolve(it.sourceRelDir));
        for (String path : it.files) {
            Path file = target.resolve(path);
            if (!unknownWorld && (!Files.exists(file) || Files.size(file) == 0)) continue;
            if (Files.isRegularFile(file) && Files.size(file) == src.size(path) && Arrays.equals(Files.readAllBytes(file), src.readFile(path))) continue;
            if (unknownWorld) return "该地图目录缺少世界标识，请确认与当前服务器为同一世界";
            if (it.category == Category.NEI_GLOBAL)
                return "本机已有不同书签或收藏，合并后可能出现重复项";
            if (it.category == Category.VP_CLIENT)
                return "本机已有不同的矿脉记录，请确认服务器未换档";
            return "本机已有该世界的地图或路标，合并时将保留本机已探索区域";
        }
        return null;
    }
}
