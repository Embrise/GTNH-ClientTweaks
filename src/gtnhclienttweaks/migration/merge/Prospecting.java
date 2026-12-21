package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.NbtIo;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Prospecting {
    private Prospecting() {}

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
}
