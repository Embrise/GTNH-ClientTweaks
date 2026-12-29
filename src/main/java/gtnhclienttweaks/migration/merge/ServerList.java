package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.codec.NbtIo;
import java.io.IOException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class ServerList {
    private ServerList() {}

    public static int countServers(byte[] nbtBytes) throws IOException {
        NbtIo.Compound root = NbtIo.readAuto(nbtBytes);
        return root.getList("servers").size();
    }

    public static MergeResult mergeServersDat(byte[] srcBytes, byte[] dstBytes) throws IOException {
        NbtIo.Compound srcRoot = NbtIo.readAuto(srcBytes);
        NbtIo.ListTag srcList = srcRoot.getList("servers");
        // Keep the source's other root tags on first import, but filter the list just as on merge.
        NbtIo.Compound dstRoot = dstBytes == null ? srcRoot : NbtIo.readAuto(dstBytes);
        NbtIo.ListTag dstList = dstBytes == null ? new NbtIo.ListTag() : dstRoot.getList("servers");

        Set<String> seenIps = new HashSet<>();
        for (NbtIo.Tag tag : dstList.items) {
            if (tag instanceof NbtIo.Compound) {
                String ip = normalizeIp(((NbtIo.Compound) tag).getString("ip", ""));
                if (!ip.isEmpty()) seenIps.add(ip);
            }
        }

        int added = 0;
        for (NbtIo.Tag tag : srcList.items) {
            if (!(tag instanceof NbtIo.Compound)) continue;
            NbtIo.Compound server = (NbtIo.Compound) tag;
            String ip = normalizeIp(server.getString("ip", ""));
            if (ip.isEmpty() || !seenIps.add(ip)) continue;
            dstList.add(server);
            added++;
        }

        if (dstBytes == null && added == srcList.size()) {
            return new MergeResult(srcBytes, true, added, 0, null);
        }
        if (added == 0 && dstBytes != null) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        dstRoot.put("servers", dstList);
        return new MergeResult(NbtIo.writeUncompressed(dstRoot), true, added, 0, null);
    }

    private static String normalizeIp(String ip) {
        return ip == null ? "" : ip.trim().toLowerCase(Locale.ROOT);
    }
}
