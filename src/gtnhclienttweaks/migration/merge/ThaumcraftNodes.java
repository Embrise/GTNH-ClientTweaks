package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ThaumcraftNodes {
    private ThaumcraftNodes() {}

    public static int countTcNodes(byte[] jsonBytes) {
        try {
            List<Object> arr = MiniJson.asArray(MiniJson.parse(new String(jsonBytes, StandardCharsets.UTF_8)));
            return arr != null ? arr.size() : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public static MergeResult mergeTcNodes(byte[] srcBytes, byte[] dstBytes) {
        List<Object> srcList = parseJsonArraySafe(srcBytes);
        if (srcList == null || srcList.isEmpty()) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        if (dstBytes == null) {
            return new MergeResult(srcBytes, true, srcList.size(), 0, null);
        }
        List<Object> dstList = parseJsonArraySafe(dstBytes);
        if (dstList == null) {
            return new MergeResult(dstBytes, false, 0, 0, L10n.tr("gtnhclienttweaks.migration.warn.tcInvalid"));
        }

        Set<String> seen = new HashSet<>();
        for (Object item : dstList) {
            String key = tcNodeKey(item);
            if (key != null) seen.add(key);
        }

        int added = 0;
        for (Object item : srcList) {
            String key = tcNodeKey(item);
            if (key != null && seen.add(key)) {
                dstList.add(item);
                added++;
            }
        }
        if (added == 0) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        byte[] out = (MiniJson.toJson(dstList, true) + "\n").getBytes(StandardCharsets.UTF_8);
        return new MergeResult(out, true, added, 0, null);
    }

    private static List<Object> parseJsonArraySafe(byte[] jsonBytes) {
        try {
            return MiniJson.asArray(MiniJson.parse(new String(jsonBytes, StandardCharsets.UTF_8)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String tcNodeKey(Object item) {
        Map<String, Object> obj = MiniJson.asObject(item);
        if (obj == null) return null;
        return MiniJson.asInt(obj.get("dimID"), 0) + ":"
            + MiniJson.asInt(obj.get("x"), 0) + ":"
            + MiniJson.asInt(obj.get("y"), 0) + ":"
            + MiniJson.asInt(obj.get("z"), 0);
    }
}
