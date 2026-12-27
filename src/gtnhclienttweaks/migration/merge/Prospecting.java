package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.common.L10n;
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

    private static boolean supported(int version) {
        return version == 2 || version == 3;
    }

    private static IOException invalid() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.warn.vpInvalid"));
    }

    private static int intField(NbtIo.Compound tag, String key, int fallback) throws IOException {
        NbtIo.Tag value = tag.get(key);
        if (value == null) return fallback;
        if (value instanceof NbtIo.IntTag || value instanceof NbtIo.ShortTag || value instanceof NbtIo.ByteTag)
            return tag.getInt(key, fallback);
        if (value instanceof NbtIo.LongTag) {
            long number = ((NbtIo.LongTag) value).value;
            if (number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE) return (int) number;
        }
        throw invalid();
    }

    public static VpDimStats inspectVpDim(byte[] raw) throws IOException {
        NbtIo.Compound root = NbtIo.readAuto(raw);
        int version = intField(root, "version", 2);
        int dimId = intField(root, "dim", 0);
        // Unsupported versions are identified without interpreting their potentially new shape.
        if (!supported(version)) return new VpDimStats(version, dimId, 0, 0);
        return new VpDimStats(version, dimId, parseVpOres(root, version, null), parseVpFluids(root, null));
    }

    public static MergeResult mergeVpDim(byte[] srcRaw, byte[] dstRaw) throws IOException {
        try {
            return mergeValidated(srcRaw, dstRaw);
        } catch (java.io.InterruptedIOException interrupted) {
            throw interrupted;
        } catch (IOException malformed) {
            // Never rebuild a partially parsed dimension, including a corrupt destination.
            // A skipped DIM is reported by the caller; healthy sibling dimensions may still merge.
            return new MergeResult(dstRaw, false, 0, 0, L10n.tr("gtnhclienttweaks.migration.warn.vpInvalid"));
        }
    }

    private static MergeResult mergeValidated(byte[] srcRaw, byte[] dstRaw) throws IOException {
        NbtIo.Compound srcRoot = NbtIo.readAuto(srcRaw);
        int srcVer = intField(srcRoot, "version", 2);
        if (!supported(srcVer)) return unsupportedVersion(dstRaw, srcVer);
        if (dstRaw == null) {
            int ores = parseVpOres(srcRoot, srcVer, null), fluids = parseVpFluids(srcRoot, null);
            intField(srcRoot, "dim", 0);
            return new MergeResult(srcRaw, true, ores, fluids, null);
        }
        NbtIo.Compound dstRoot = NbtIo.readAuto(dstRaw);
        int dstVer = intField(dstRoot, "version", 2);
        if (!supported(dstVer)) return unsupportedVersion(dstRaw, dstVer);
        int srcDim = intField(srcRoot, "dim", 0), dstDim = intField(dstRoot, "dim", srcDim);
        if (srcRoot.hasKey("dim") && dstRoot.hasKey("dim") && srcDim != dstDim) throw invalid();

        int dimId = dstDim;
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

        if ((long) fluids.size() * 64 * Integer.BYTES > gtnhclienttweaks.codec.BoundedInput.MAX_BYTES) throw invalid();
        NbtIo.Compound out = new NbtIo.Compound();
        out.putInt("version", 3);
        out.putInt("dim", dimId);
        out.put("ores", encodeVpOres(ores));
        out.put("fluids", encodeVpFluids(fluids));
        return new MergeResult(NbtIo.writeCompressed(out), true, addedOres, addedFluids, null);
    }

    private static MergeResult unsupportedVersion(byte[] target, int version) {
        return new MergeResult(target, false, 0, 0,
            L10n.tr("gtnhclienttweaks.migration.warn.vpVersion", version));
    }

    private static NbtIo.Compound compound(NbtIo.Compound root, String key) throws IOException {
        NbtIo.Tag tag = root.get(key);
        if (tag == null) return new NbtIo.Compound();
        if (!(tag instanceof NbtIo.Compound)) throw invalid();
        return (NbtIo.Compound) tag;
    }

    private static int[] integers(NbtIo.Compound tag, String key) throws IOException {
        if (tag.hasKey(key) && !(tag.get(key) instanceof NbtIo.IntArrayTag)) throw invalid();
        return tag.getIntArray(key);
    }

    private static byte[] flags(NbtIo.Compound tag, String key, int count) throws IOException {
        if (!tag.hasKey(key)) return new byte[0]; // Historical data may omit optional flags.
        if (!(tag.get(key) instanceof NbtIo.ByteArrayTag)) throw invalid();
        byte[] values = tag.getByteArray(key);
        if (values.length != count) throw invalid();
        return values;
    }

    private static NbtIo.ListTag strings(NbtIo.Compound tag, String key) throws IOException {
        if (tag.hasKey(key) && !(tag.get(key) instanceof NbtIo.ListTag)) throw invalid();
        NbtIo.ListTag values = tag.getList(key);
        if (values.size() != 0 && values.elementType != NbtIo.TAG_STRING) throw invalid();
        return values;
    }

    /** Validate the complete native record arrays even when only counting for preview. */
    private static int parseVpOres(NbtIo.Compound root, int version, Map<Long, OreRecord> out) throws IOException {
        NbtIo.Compound oresTag = compound(root, "ores");
        if (oresTag.isEmpty()) return 0;
        int[] chunkX = integers(oresTag, "chunkX"), chunkZ = integers(oresTag, "chunkZ");
        int count = chunkX.length;
        if (chunkZ.length != count) throw invalid();
        byte[] depleted = flags(oresTag, "depleted", count);
        boolean paletteFormat = version >= 3 && oresTag.hasKey("palette");
        NbtIo.ListTag names = strings(oresTag, paletteFormat ? "palette" : "veinTypeNames");
        int[] indexes = paletteFormat ? integers(oresTag, "veinTypeIndex") : null;
        byte[] source = paletteFormat ? flags(oresTag, "source", count) : new byte[0];
        if (paletteFormat ? indexes.length != count : names.size() != count) throw invalid();
        for (int i = 0; i < count; i++) {
            int index = paletteFormat ? indexes[i] : i;
            if (index < 0 || index >= names.size()) throw invalid();
            String veinName = names.getString(index);
            if (veinName.isEmpty() || i < depleted.length && depleted[i] != 0 && depleted[i] != 1) throw invalid();
            if (out != null) putOreMerged(out, new OreRecord(chunkX[i], chunkZ[i], veinName,
                i < depleted.length && depleted[i] == 1, i < source.length ? source[i] : 0));
        }
        return count;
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

    private static int parseVpFluids(NbtIo.Compound root, Map<Long, FluidRecord> out) throws IOException {
        NbtIo.Compound fluidsTag = compound(root, "fluids");
        if (fluidsTag.isEmpty()) return 0;
        NbtIo.ListTag palette = strings(fluidsTag, "palette");
        int[] chunkX = integers(fluidsTag, "chunkX"), chunkZ = integers(fluidsTag, "chunkZ");
        int[] fluidTypeIndex = integers(fluidsTag, "fluidTypeIndex");
        int[] chunkData = integers(fluidsTag, "chunkData");
        int stride = intField(fluidsTag, "chunkDataSize", 64);
        int count = chunkX.length;
        // Retain the historical shorter-record padding policy, but reject extra values
        // that cannot be represented in the native 64-value output, truncated arrays
        // and overflow before reading any records.
        if (chunkZ.length != count || fluidTypeIndex.length != count || stride <= 0 || stride > 64
                || (long) count * stride != chunkData.length
                || (long) count * 64 * Integer.BYTES > gtnhclienttweaks.codec.BoundedInput.MAX_BYTES) throw invalid();
        for (int i = 0; i < count; i++) {
            int fIdx = fluidTypeIndex[i];
            if (fIdx < 0 || fIdx >= palette.size()) throw invalid();
            String fluidName = palette.getString(fIdx);
            if (fluidName.isEmpty()) throw invalid();
            long offset = (long) i * stride;
            if (offset < 0 || offset + stride > chunkData.length) throw invalid();
            if (out != null) {
                int[] data64 = new int[64];
                System.arraycopy(chunkData, (int) offset, data64, 0, stride);
                long key = chunkKey(chunkX[i], chunkZ[i]);
                out.put(key, new FluidRecord(chunkX[i], chunkZ[i], fluidName, data64));
            }
        }
        return count;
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
