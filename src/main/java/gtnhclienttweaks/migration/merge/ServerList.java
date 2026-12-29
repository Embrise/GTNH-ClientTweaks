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
        int srcCount = countServers(srcBytes);
        if (dstBytes == null) {
            return new MergeResult(srcBytes, true, srcCount, 0, null);
        }
        NbtIo.Compound srcRoot = NbtIo.readAuto(srcBytes);
        NbtIo.Compound dstRoot = NbtIo.readAuto(dstBytes);
        NbtIo.ListTag srcList = srcRoot.getList("servers");
        NbtIo.ListTag dstList = dstRoot.getList("servers");
        if (dstList.items.isEmpty() && dstList.elementType == NbtIo.TAG_END) {
            dstList = new NbtIo.ListTag((byte) NbtIo.TAG_COMPOUND);
        }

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
            dstList.add(server.copy());
            added++;
        }

        if (added == 0) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        dstRoot.put("servers", dstList);
        return new MergeResult(NbtIo.writeUncompressed(dstRoot), true, added, 0, null);
    }

    private static String normalizeIp(String ip) {
        return ip == null ? "" : ip.trim().toLowerCase(Locale.ROOT);
    }
}
