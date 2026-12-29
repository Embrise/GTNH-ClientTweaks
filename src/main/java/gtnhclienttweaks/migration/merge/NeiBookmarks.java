package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.codec.MiniJson;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class NeiBookmarks {
    private NeiBookmarks() {}

    public static MergeResult mergeNeiFavorites(byte[] srcBytes, byte[] dstBytes) {
        List<String> srcLines = splitNonEmptyLines(srcBytes);
        if (srcLines.isEmpty()) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        if (dstBytes == null) {
            return new MergeResult(srcBytes, true, srcLines.size(), 0, null);
        }
        List<String> dstLines = splitNonEmptyLines(dstBytes);
        Set<String> seen = new LinkedHashSet<>(dstLines);
        int added = 0;
        for (String line : srcLines) {
            if (seen.add(line)) added++;
        }
        if (added == 0) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        return new MergeResult(joinLines(seen), true, added, 0, null);
    }

    public static MergeResult mergeNeiBookmarks(byte[] srcBytes, byte[] dstBytes) {
        List<String> srcLines = splitNonEmptyLines(srcBytes);
        if (srcLines.isEmpty()) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        if (dstBytes == null) {
            return new MergeResult(srcBytes, true, countBookmarkEntries(srcLines), 0, null);
        }
        List<String> dstLines = splitNonEmptyLines(dstBytes);
        if (dstLines.isEmpty()) {
            return new MergeResult(srcBytes, true, countBookmarkEntries(srcLines), 0, null);
        }

        // A second header starts another NEI page. Never flatten those groups into page one.
        if (srcLines.stream().filter(l -> l.startsWith(";")).count() > 1
                || dstLines.stream().filter(l -> l.startsWith(";")).count() > 1) {
            if (Collections.indexOfSubList(dstLines, srcLines) >= 0)
                return new MergeResult(dstBytes, false, 0, 0, null);
            List<String> pages = new ArrayList<>(dstLines);
            if (!srcLines.get(0).startsWith(";")) pages.add("; {\"groups\":{}}");
            pages.addAll(srcLines);
            return new MergeResult(joinLines(pages), true, countBookmarkEntries(srcLines), 0, null);
        }
        Map<String, Object> dstGroups = new LinkedHashMap<>();
        List<String> dstEntries = new ArrayList<>();
        parseBookmarksFile(dstLines, dstGroups, dstEntries);

        Map<String, Object> srcGroups = new LinkedHashMap<>();
        List<String> srcEntries = new ArrayList<>();
        parseBookmarksFile(srcLines, srcGroups, srcEntries);

        int maxId = 0;
        for (String gid : dstGroups.keySet()) {
            maxId = Math.max(maxId, parsePositiveInt(gid, 0));
        }
        for (String line : dstEntries) {
            maxId = Math.max(maxId, extractBookmarkGroupId(line));
        }

        Map<Integer, Integer> groupRemap = new HashMap<>();
        groupRemap.put(0, 0);
        boolean groupsChanged = false;
        for (Map.Entry<String, Object> e : srcGroups.entrySet()) {
            int oldId = parsePositiveInt(e.getKey(), -1);
            if (oldId < 0) continue;
            if (oldId == 0) {
                if (!dstGroups.containsKey("0")) {
                    dstGroups.put("0", e.getValue());
                    groupsChanged = true;
                }
                continue;
            }
            String oldKey = Integer.toString(oldId);
            if (!dstGroups.containsKey(oldKey)) {
                dstGroups.put(oldKey, e.getValue());
                groupRemap.put(oldId, oldId);
                maxId = Math.max(maxId, oldId);
                groupsChanged = true;
            } else {
                int newId = ++maxId;
                dstGroups.put(Integer.toString(newId), e.getValue());
                groupRemap.put(oldId, newId);
                groupsChanged = true;
            }
        }

        Set<String> mergedEntries = new LinkedHashSet<>(dstEntries);
        int addedEntries = 0;
        for (String line : srcEntries) {
            String rewritten = rewriteBookmarkGroupId(line, groupRemap, dstGroups, maxId);
            int gid = extractBookmarkGroupId(rewritten);
            if (gid > maxId) maxId = gid;
            if (mergedEntries.add(rewritten)) {
                addedEntries++;
            }
        }

        if (addedEntries == 0 && !groupsChanged) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }

        StringBuilder sb = new StringBuilder();
        if (!dstGroups.isEmpty()) {
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("groups", dstGroups);
            sb.append("; ").append(MiniJson.toJson(header, false)).append('\n');
        }
        for (String entry : mergedEntries) {
            sb.append(entry).append('\n');
        }
        return new MergeResult(sb.toString().getBytes(StandardCharsets.UTF_8), true, addedEntries, 0, null);
    }

    private static void parseBookmarksFile(List<String> lines, Map<String, Object> groupsOut, List<String> entriesOut) {
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i == 0 && line.startsWith(";")) {
                String jsonPart = line.substring(1).trim();
                try {
                    Map<String, Object> header = MiniJson.asObject(MiniJson.parse(jsonPart));
                    Map<String, Object> groups = header != null ? MiniJson.asObject(header.get("groups")) : null;
                    if (groups != null) {
                        groupsOut.putAll(groups);
                        continue;
                    }
                } catch (RuntimeException ignored) {
                }
            }
            if (!line.startsWith(";")) {
                entriesOut.add(line);
            }
        }
    }

    private static int countBookmarkEntries(List<String> lines) {
        int count = 0;
        for (String line : lines) {
            if (!line.startsWith(";")) count++;
        }
        return count;
    }

    private static int parsePositiveInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int extractBookmarkGroupId(String line) {
        try {
            Map<String, Object> obj = MiniJson.asObject(MiniJson.parse(line));
            return obj != null ? MiniJson.asInt(obj.get("groupId"), 0) : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static String rewriteBookmarkGroupId(
        String line, Map<Integer, Integer> groupRemap, Map<String, Object> dstGroups, int currentMaxId
    ) {
        try {
            Map<String, Object> obj = MiniJson.asObject(MiniJson.parse(line));
            if (obj == null || !obj.containsKey("groupId")) return line;
            int oldId = MiniJson.asInt(obj.get("groupId"), 0);
            Integer mapped = groupRemap.get(oldId);
            if (mapped == null) {
                if (oldId == 0) {
                    mapped = 0;
                } else {
                    String key = Integer.toString(oldId);
                    mapped = !dstGroups.containsKey(key) ? oldId : currentMaxId + 1;
                }
                groupRemap.put(oldId, mapped);
            }
            if (mapped.intValue() == oldId) return line;
            obj.put("groupId", mapped);
            return MiniJson.toJson(obj, false);
        } catch (RuntimeException e) {
            return line;
        }
    }

    private static List<String> splitNonEmptyLines(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        String[] raw = text.split("\\r?\\n");
        List<String> list = new ArrayList<>();
        for (String line : raw) {
            if (!line.trim().isEmpty()) list.add(line);
        }
        return list;
    }

    private static byte[] joinLines(java.util.Collection<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) sb.append(line).append('\n');
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
