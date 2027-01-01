package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.codec.MiniJson;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class NeiBookmarks {
    private static final String EMPTY_HEADER = "; {\"groups\":{}}";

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
        Set<String> seen = new HashSet<>(dstLines);
        int original = dstLines.size();
        for (String line : srcLines) {
            if (seen.add(line)) dstLines.add(line);
        }
        int added = dstLines.size() - original;
        if (added == 0) {
            return new MergeResult(dstBytes, false, 0, 0, null);
        }
        return new MergeResult(joinLines(dstLines), true, added, 0, null);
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

        Page src = readPage(srcLines);
        Page dst = readPage(dstLines);
        // Never flatten multiple pages or rewrite an ambiguous header or entry.
        if (src == null || dst == null || !dst.header.entrySet().containsAll(src.header.entrySet())) {
            if (containsPages(dstLines, srcLines))
                return new MergeResult(dstBytes, false, 0, 0, null);
            List<String> pages = new ArrayList<>(dstLines);
            if (!srcLines.get(0).startsWith(";")) pages.add(EMPTY_HEADER);
            pages.addAll(srcLines);
            return new MergeResult(joinLines(pages), true, countBookmarkEntries(srcLines), 0, null);
        }

        Map<Integer, Integer> additions = newGroups(src.groups, dst.groups);
        boolean addDefault = src.definitions.containsKey("0") && !dst.definitions.containsKey("0");
        if (addDefault) dst.definitions.put("0", src.definitions.get("0"));
        for (var entry : additions.entrySet()) {
            Object definition = src.definitions.get(entry.getKey().toString());
            if (definition != null) dst.definitions.put(entry.getValue().toString(), definition);
        }

        List<String> merged = new ArrayList<>(dst.entries.size() + src.entries.size());
        Set<String> seen = new HashSet<>();
        for (Bookmark bookmark : dst.entries) {
            merged.add(bookmark.line);
            if (bookmark.id == 0) seen.add(bookmark.line);
        }
        for (Bookmark bookmark : src.entries) {
            if (bookmark.id == 0) {
                if (seen.add(bookmark.line)) merged.add(bookmark.line);
            } else {
                Integer id = additions.get(bookmark.id);
                if (id != null) merged.add(bookmark.withId(id));
            }
        }

        int added = merged.size() - dst.entries.size();
        if (added == 0 && additions.isEmpty() && !addDefault)
            return new MergeResult(dstBytes, false, 0, 0, null);
        if (!dst.definitions.isEmpty() || dstLines.get(0).startsWith(";")) {
            dst.header.put("groups", dst.definitions);
            merged.add(0, "; " + MiniJson.toJson(dst.header, false));
        }
        return new MergeResult(joinLines(merged), true, added, 0, null);
    }

    // Only compare complete pages. An implicit first page gets an empty header when appended.
    private static boolean containsPages(List<String> target, List<String> source) {
        for (int start = 0; start <= target.size() - source.size(); start++) {
            if (start > 0 && !target.get(start).startsWith(";") && !EMPTY_HEADER.equals(target.get(start - 1))) continue;
            int end = start + source.size();
            if (end < target.size() && !target.get(end).startsWith(";")) continue;
            if (target.subList(start, end).equals(source)) return true;
        }
        return false;
    }

    // Only the top-level groupId is local to a page. Order and repeated entries are significant.
    private record Group(Object definition, List<Map<String, Object>> entries) {}

    private static Map<Integer, Integer> newGroups(Map<Integer, Group> source, Map<Integer, Group> target) {
        // One target group can account for at most one incoming group, even after renumbering.
        Map<Group, Integer> available = new HashMap<>();
        for (Group group : target.values()) available.merge(group, 1, Integer::sum);
        Map<Integer, Integer> additions = new LinkedHashMap<>();
        int next = 1;
        for (var entry : source.entrySet()) {
            int id = entry.getKey();
            if (!target.containsKey(id)) {
                additions.put(id, id);
                continue;
            }
            Group group = entry.getValue();
            int matches = available.getOrDefault(group, 0);
            if (matches > 0) {
                available.put(group, matches - 1);
                continue;
            }
            // Reserve even undeclared IDs on both sides before assigning a fresh one.
            while (target.containsKey(next) || source.containsKey(next)) next++;
            additions.put(id, next++);
        }
        return additions;
    }

    private record Bookmark(String line, int id, Map<String, Object> value) {
        String withId(int newId) {
            if (id == newId) return line;
            var copy = new LinkedHashMap<>(value);
            copy.put("groupId", newId);
            return MiniJson.toJson(copy, false);
        }
    }

    private static final class Page {
        Map<String, Object> header = new LinkedHashMap<>();
        Map<String, Object> definitions = new LinkedHashMap<>();
        final Map<Integer, Group> groups = new LinkedHashMap<>();
        final List<Bookmark> entries = new ArrayList<>();
    }

    private static Page readPage(List<String> lines) {
        Page page = new Page();
        try {
            int start = 0;
            if (lines.get(0).startsWith(";")) {
                page.header = MiniJson.asObject(MiniJson.parseMetadata(lines.get(0).substring(1).trim()));
                if (page.header == null) return null;
                page.definitions = MiniJson.asObject(page.header.remove("groups"));
                if (page.definitions == null) return null;
                for (var entry : page.definitions.entrySet()) {
                    int id = Integer.parseInt(entry.getKey());
                    if (id < 0 || !Integer.toString(id).equals(entry.getKey()) || entry.getValue() == null) return null;
                    if (id > 0) page.groups.put(id, new Group(entry.getValue(), new ArrayList<>()));
                }
                start = 1;
            }

            for (int i = start; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.startsWith(";")) return null;
                var value = MiniJson.asObject(MiniJson.parseMetadata(line));
                if (value == null) return null;
                int id = 0;
                if (value.containsKey("groupId")) {
                    if (!(value.get("groupId") instanceof Number number)) return null;
                    id = Integer.parseInt(number.toString());
                    if (id < 0) return null;
                }
                if (id > 0) {
                    value.put("groupId", 0);
                    page.groups.computeIfAbsent(id, key -> new Group(null, new ArrayList<>())).entries.add(value);
                }
                page.entries.add(new Bookmark(line, id, id == 0 ? null : value));
            }
            return page;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static int countBookmarkEntries(List<String> lines) {
        int count = 0;
        for (String line : lines) {
            if (!line.startsWith(";")) count++;
        }
        return count;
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
