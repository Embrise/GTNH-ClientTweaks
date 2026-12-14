package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.codec.NbtIo;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;

/**
 * Pure Java lossless inspection and merging helpers for VisualProspecting, JourneyMap,
 * TCNodeTracker, NEI global bookmarks/favorites, and servers.dat.
 */
public final class DataMergers {
    private static final Pattern JM_WORLD_ID_PATTERN = Pattern.compile(
        "_([0-9a-fA-F]{8}~[0-9a-fA-F]{4}~[0-9a-fA-F]{4}~[0-9a-fA-F]{4}~[0-9a-fA-F]{12})$"
    );

    private DataMergers() {}

    public static final class VpDimStats {
        public final int version;
        public final int dimId;
        public final int oreVeins;
        public final int undergroundFluids;

        public VpDimStats(int version, int dimId, int oreVeins, int undergroundFluids) {
            this.version = version;
            this.dimId = dimId;
            this.oreVeins = oreVeins;
            this.undergroundFluids = undergroundFluids;
        }
    }

    public static final class MergeResult {
        public final byte[] data;
        public final boolean changed;
        public final int addedCount;
        public final int secondaryAddedCount;
        public final String warning;

        public MergeResult(byte[] data, boolean changed, int addedCount, int secondaryAddedCount, String warning) {
            this.data = data;
            this.changed = changed;
            this.addedCount = addedCount;
            this.secondaryAddedCount = secondaryAddedCount;
            this.warning = warning;
        }
    }

    private static final class OreRecord {
        final int chunkX;
        final int chunkZ;
        String veinType;
        boolean depleted;
        byte source;

        OreRecord(int chunkX, int chunkZ, String veinType, boolean depleted, byte source) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.veinType = veinType;
            this.depleted = depleted;
            this.source = source;
        }
    }

    private static final class FluidRecord {
        final int chunkX;
        final int chunkZ;
        final String fluidName;
        final int[] data64;

        FluidRecord(int chunkX, int chunkZ, String fluidName, int[] data64) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.fluidName = fluidName;
            this.data64 = data64;
        }
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xffffffffL);
    }

    // VisualProspecting VeinSource trust levels:
    // id 0=UNKNOWN(trust 0), 1=GENERATED(3), 2=RESCAN(1), 3=API(2), 4=ADMIN(3)
    private static int veinSourceTrust(byte sourceId) {
        switch (sourceId) {
            case 2: return 1;
            case 3: return 2;
            case 1:
            case 4: return 3;
            default: return 0;
        }
    }

    public static VpDimStats inspectVpDim(byte[] raw) throws IOException {
        NbtIo.Compound root = NbtIo.readAuto(raw);
        int version = root.getInt("version", 2);
        int dimId = root.getInt("dim", 0);
        int ores = 0;
        if (root.hasKey("ores")) {
            NbtIo.Compound oresTag = root.getCompound("ores");
            int[] cx = oresTag.getIntArray("chunkX");
            ores = cx.length;
        }
        int fluids = 0;
        if (root.hasKey("fluids")) {
            NbtIo.Compound fluidsTag = root.getCompound("fluids");
            int[] cx = fluidsTag.getIntArray("chunkX");
            fluids = cx.length;
        }
        return new VpDimStats(version, dimId, ores, fluids);
    }

    public static MergeResult mergeVpDim(byte[] srcRaw, byte[] dstRaw) throws IOException {
        if (dstRaw == null) {
            VpDimStats stats = inspectVpDim(srcRaw);
            return new MergeResult(srcRaw, true, stats.oreVeins, stats.undergroundFluids, null);
        }
        NbtIo.Compound srcRoot = NbtIo.readAuto(srcRaw);
        NbtIo.Compound dstRoot = NbtIo.readAuto(dstRaw);
        int srcVer = srcRoot.getInt("version", 2);
        int dstVer = dstRoot.getInt("version", 2);
        if (srcVer > 3 || dstVer > 3) {
            return new MergeResult(dstRaw, false, 0, 0,
                L10n.tr("gtnhclienttweaks.migration.warn.vpVersion", Math.max(srcVer, dstVer)));
        }

        int dimId = dstRoot.hasKey("dim") ? dstRoot.getInt("dim", 0) : srcRoot.getInt("dim", 0);
        Map<Long, OreRecord> ores = new HashMap<>();
        parseVpOres(dstRoot, dstVer, ores);
        Map<Long, OreRecord> srcOres = new HashMap<>();
        parseVpOres(srcRoot, srcVer, srcOres);

        int addedOres = 0;
        boolean changed = false;
        for (Map.Entry<Long, OreRecord> e : srcOres.entrySet()) {
            long key = e.getKey().longValue();
            OreRecord src = e.getValue();
            OreRecord dst = ores.get(key);
            if (dst == null) {
                ores.put(key, src);
                addedOres++;
                changed = true;
            } else {
                if (veinSourceTrust(src.source) > veinSourceTrust(dst.source)) {
                    if (!dst.veinType.equals(src.veinType) || dst.source != src.source) {
                        dst.veinType = src.veinType;
                        dst.source = src.source;
                        changed = true;
                    }
                }
                if (src.depleted && !dst.depleted) {
                    dst.depleted = true;
                    changed = true;
                }
            }
        }

        Map<Long, FluidRecord> fluids = new HashMap<>();
        parseVpFluids(dstRoot, fluids);
        Map<Long, FluidRecord> srcFluids = new HashMap<>();
        parseVpFluids(srcRoot, srcFluids);

        int addedFluids = 0;
        for (Map.Entry<Long, FluidRecord> e : srcFluids.entrySet()) {
            if (!fluids.containsKey(e.getKey())) {
                fluids.put(e.getKey(), e.getValue());
                addedFluids++;
                changed = true;
            }
        }

        if (!changed) {
            return new MergeResult(dstRaw, false, 0, 0, null);
        }

        NbtIo.Compound out = new NbtIo.Compound();
        out.putInt("version", 3);
        out.putInt("dim", dimId);
        out.put("ores", encodeVpOres(ores));
        out.put("fluids", encodeVpFluids(fluids));
        return new MergeResult(NbtIo.writeCompressed(out), true, addedOres, addedFluids, null);
    }

    private static void parseVpOres(NbtIo.Compound root, int version, Map<Long, OreRecord> out) {
        if (!root.hasKey("ores")) return;
        NbtIo.Compound oresTag = root.getCompound("ores");
        if (oresTag.isEmpty()) return;

        int[] chunkX = oresTag.getIntArray("chunkX");
        int[] chunkZ = oresTag.getIntArray("chunkZ");
        byte[] depleted = oresTag.getByteArray("depleted");
        int count = Math.min(chunkX.length, chunkZ.length);
        if (count == 0) return;

        if (version >= 3 && oresTag.hasKey("palette")) {
            NbtIo.ListTag palette = oresTag.getList("palette");
            int[] veinTypeIndex = oresTag.getIntArray("veinTypeIndex");
            byte[] source = oresTag.getByteArray("source");
            count = Math.min(count, veinTypeIndex.length);
            for (int i = 0; i < count; i++) {
                int idx = veinTypeIndex[i];
                if (idx < 0 || idx >= palette.size()) continue;
                String veinName = palette.getString(idx);
                if (veinName.isEmpty()) continue;
                boolean dep = i < depleted.length && depleted[i] == 1;
                byte src = i < source.length ? source[i] : 0;
                putOreMerged(out, new OreRecord(chunkX[i], chunkZ[i], veinName, dep, src));
            }
        } else if (oresTag.hasKey("veinTypeNames")) {
            NbtIo.ListTag names = oresTag.getList("veinTypeNames");
            count = Math.min(count, names.size());
            for (int i = 0; i < count; i++) {
                String veinName = names.getString(i);
                if (veinName.isEmpty()) continue;
                boolean dep = i < depleted.length && depleted[i] == 1;
                putOreMerged(out, new OreRecord(chunkX[i], chunkZ[i], veinName, dep, (byte) 0));
            }
        }
    }

    private static void putOreMerged(Map<Long, OreRecord> map, OreRecord rec) {
        long key = chunkKey(rec.chunkX, rec.chunkZ);
        OreRecord prev = map.get(key);
        if (prev == null) {
            map.put(key, rec);
        } else {
            if (veinSourceTrust(rec.source) > veinSourceTrust(prev.source)) {
                prev.veinType = rec.veinType;
                prev.source = rec.source;
            }
            if (rec.depleted) prev.depleted = true;
        }
    }

    private static void parseVpFluids(NbtIo.Compound root, Map<Long, FluidRecord> out) {
        if (!root.hasKey("fluids")) return;
        NbtIo.Compound fluidsTag = root.getCompound("fluids");
        if (fluidsTag.isEmpty() || !fluidsTag.hasKey("palette")) return;

        NbtIo.ListTag palette = fluidsTag.getList("palette");
        int[] chunkX = fluidsTag.getIntArray("chunkX");
        int[] chunkZ = fluidsTag.getIntArray("chunkZ");
        int[] fluidTypeIndex = fluidsTag.getIntArray("fluidTypeIndex");
        int[] chunkData = fluidsTag.getIntArray("chunkData");
        int stride = fluidsTag.getInt("chunkDataSize", 64);
        if (stride <= 0) stride = 64;

        int count = Math.min(Math.min(chunkX.length, chunkZ.length), fluidTypeIndex.length);
        for (int i = 0; i < count; i++) {
            int fIdx = fluidTypeIndex[i];
            if (fIdx < 0 || fIdx >= palette.size()) continue;
            String fluidName = palette.getString(fIdx);
            if (fluidName.isEmpty()) continue;
            int offset = i * stride;
            if (offset + Math.min(64, stride) > chunkData.length) continue;
            int[] data64 = new int[64];
            System.arraycopy(chunkData, offset, data64, 0, Math.min(64, stride));
            long key = chunkKey(chunkX[i], chunkZ[i]);
            out.put(key, new FluidRecord(chunkX[i], chunkZ[i], fluidName, data64));
        }
    }

    private static NbtIo.Compound encodeVpOres(Map<Long, OreRecord> ores) {
        NbtIo.Compound tag = new NbtIo.Compound();
        if (ores.isEmpty()) return tag;
        long[] keys = new long[ores.size()];
        int k = 0;
        for (Long key : ores.keySet()) keys[k++] = key.longValue();
        Arrays.sort(keys);

        List<String> palette = new ArrayList<>();
        Map<String, Integer> paletteIndex = new HashMap<>();
        int[] chunkX = new int[keys.length];
        int[] chunkZ = new int[keys.length];
        int[] veinTypeIndex = new int[keys.length];
        byte[] depleted = new byte[keys.length];
        byte[] source = new byte[keys.length];

        for (int i = 0; i < keys.length; i++) {
            OreRecord rec = ores.get(keys[i]);
            Integer idx = paletteIndex.get(rec.veinType);
            if (idx == null) {
                idx = palette.size();
                paletteIndex.put(rec.veinType, idx);
                palette.add(rec.veinType);
            }
            chunkX[i] = rec.chunkX;
            chunkZ[i] = rec.chunkZ;
            veinTypeIndex[i] = idx.intValue();
            depleted[i] = (byte) (rec.depleted ? 1 : 0);
            source[i] = rec.source;
        }

        NbtIo.ListTag paletteTag = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        for (String name : palette) paletteTag.add(new NbtIo.StringTag(name));
        tag.put("palette", paletteTag);
        tag.putIntArray("chunkX", chunkX);
        tag.putIntArray("chunkZ", chunkZ);
        tag.putIntArray("veinTypeIndex", veinTypeIndex);
        tag.putByteArray("depleted", depleted);
        tag.putByteArray("source", source);
        return tag;
    }

    private static NbtIo.Compound encodeVpFluids(Map<Long, FluidRecord> fluids) {
        NbtIo.Compound tag = new NbtIo.Compound();
        if (fluids.isEmpty()) return tag;
        long[] keys = new long[fluids.size()];
        int k = 0;
        for (Long key : fluids.keySet()) keys[k++] = key.longValue();
        Arrays.sort(keys);

        List<String> palette = new ArrayList<>();
        Map<String, Integer> paletteIndex = new HashMap<>();
        int[] chunkX = new int[keys.length];
        int[] chunkZ = new int[keys.length];
        int[] fluidTypeIndex = new int[keys.length];
        int[] chunkData = new int[keys.length * 64];

        for (int i = 0; i < keys.length; i++) {
            FluidRecord rec = fluids.get(keys[i]);
            Integer idx = paletteIndex.get(rec.fluidName);
            if (idx == null) {
                idx = palette.size();
                paletteIndex.put(rec.fluidName, idx);
                palette.add(rec.fluidName);
            }
            chunkX[i] = rec.chunkX;
            chunkZ[i] = rec.chunkZ;
            fluidTypeIndex[i] = idx.intValue();
            System.arraycopy(rec.data64, 0, chunkData, i * 64, 64);
        }

        NbtIo.ListTag paletteTag = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        for (String name : palette) paletteTag.add(new NbtIo.StringTag(name));
        tag.put("palette", paletteTag);
        tag.putIntArray("chunkX", chunkX);
        tag.putIntArray("chunkZ", chunkZ);
        tag.putIntArray("fluidTypeIndex", fluidTypeIndex);
        tag.putIntArray("chunkData", chunkData);
        tag.putInt("chunkDataSize", 64);
        return tag;
    }

    // ---- JourneyMap helpers ----

    public static String extractJmWorldId(String folderName) {
        if (folderName == null) return null;
        Matcher m = JM_WORLD_ID_PATTERN.matcher(folderName);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    public static String waypointDedupKey(byte[] jsonBytes, String fallbackName) {
        try {
            String text = new String(jsonBytes, StandardCharsets.UTF_8);
            Map<String, Object> obj = MiniJson.asObject(MiniJson.parse(text));
            if (obj == null || !obj.containsKey("x") || !obj.containsKey("y") || !obj.containsKey("z")) {
                return "file:" + fallbackName;
            }
            String name = MiniJson.asString(obj.get("name"), fallbackName);
            int x = MiniJson.asInt(obj.get("x"), 0);
            int y = MiniJson.asInt(obj.get("y"), 0);
            int z = MiniJson.asInt(obj.get("z"), 0);
            List<Integer> dims = new ArrayList<>();
            List<Object> rawDims = MiniJson.asArray(obj.get("dimensions"));
            if (rawDims != null) {
                for (Object d : rawDims) {
                    if (d instanceof Number) dims.add(((Number) d).intValue());
                }
                Collections.sort(dims);
            }
            return "wp:" + name + "@" + x + "," + y + "," + z + ":" + dims;
        } catch (RuntimeException e) {
            return "file:" + fallbackName;
        }
    }

    /**
     * Merges source JourneyMap tile PNG into destination PNG.
     * Returns srcPng when dstPng is null, new PNG bytes when transparent pixels in dst were filled,
     * or null when dst already covers all non-transparent pixels or cannot be safely merged.
     */
    public static byte[] mergeJmTilePng(byte[] srcPng, byte[] dstPng) throws IOException {
        if (dstPng == null) return srcPng;
        BufferedImage srcImg = ImageIO.read(new ByteArrayInputStream(srcPng));
        BufferedImage dstImg = ImageIO.read(new ByteArrayInputStream(dstPng));
        if (srcImg == null || dstImg == null) return null;
        int w = dstImg.getWidth();
        int h = dstImg.getHeight();
        if (w <= 0 || h <= 0 || srcImg.getWidth() != w || srcImg.getHeight() != h) return null;

        BufferedImage srcArgb = toArgb(srcImg);
        BufferedImage dstArgb = toArgb(dstImg);
        int[] srcPixels = srcArgb.getRGB(0, 0, w, h, null, 0, w);
        int[] dstPixels = dstArgb.getRGB(0, 0, w, h, null, 0, w);

        boolean modified = false;
        for (int i = 0; i < dstPixels.length; i++) {
            int dstAlpha = (dstPixels[i] >>> 24) & 0xff;
            if (dstAlpha == 0) {
                int srcAlpha = (srcPixels[i] >>> 24) & 0xff;
                if (srcAlpha > 0) {
                    dstPixels[i] = srcPixels[i];
                    modified = true;
                }
            }
        }
        if (!modified) return null;

        dstArgb.setRGB(0, 0, w, h, dstPixels, 0, w);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (!ImageIO.write(dstArgb, "png", baos)) {
            return null;
        }
        return baos.toByteArray();
    }

    private static BufferedImage toArgb(BufferedImage img) {
        if (img.getType() == BufferedImage.TYPE_INT_ARGB) return img;
        BufferedImage copy = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = copy.createGraphics();
        try {
            g.drawImage(img, 0, 0, null);
        } finally {
            g.dispose();
        }
        return copy;
    }

    // ---- TCNodeTracker ----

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

    // ---- NEI Global Favorites & Bookmarks ----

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

    // ---- servers.dat ----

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
