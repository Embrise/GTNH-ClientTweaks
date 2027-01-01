package gtnhclienttweaks.migration.merge;

import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.codec.NbtIo.Compound;
import java.io.IOException;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProspectingTest {
    @Test void strongerEvidenceWinsButDepletionAndExistingFluidsSurvive() throws IOException {
        var local = dimension(3, new int[]{-3, 2}, "copper", "iron");
        local.getCompound("ores").putByteArray("source", new byte[]{2, 4});
        local.getCompound("ores").putByteArray("depleted", new byte[]{1, 0});
        local.put("fluids", fluids(new int[]{2}, new int[]{5, 6}, "oil"));
        var from = dimension(3, new int[]{-3, 2, 9}, "tin", "gold", "silver");
        from.getCompound("ores").putByteArray("source", new byte[]{1, 2, 4});
        from.getCompound("ores").putByteArray("depleted", new byte[]{0, 1, 0});
        from.put("fluids", fluids(new int[]{2, 9}, new int[]{7, 8, 11, 12}, "gas", "water"));
        byte[] source = NbtIo.writeCompressed(from);
        var first = Prospecting.mergeVpDim(source, NbtIo.writeUncompressed(local));
        assertNull(first.warning);
        assertTrue(first.changed);
        assertEquals(1, first.addedCount);
        assertEquals(1, first.secondaryAddedCount);
        var merged = NbtIo.readAuto(first.data);
        var ores = merged.getCompound("ores");
        assertArrayEquals(new int[]{-3, 2, 9}, ores.getIntArray("chunkX"));
        assertEquals("tin", ores.getList("palette").getString(ores.getIntArray("veinTypeIndex")[0]));
        assertEquals("iron", ores.getList("palette").getString(ores.getIntArray("veinTypeIndex")[1]));
        assertEquals("silver", ores.getList("palette").getString(ores.getIntArray("veinTypeIndex")[2]));
        assertArrayEquals(new byte[]{1, 4, 4}, ores.getByteArray("source"));
        assertArrayEquals(new byte[]{1, 1, 0}, ores.getByteArray("depleted"));
        var fluids = merged.getCompound("fluids");
        assertArrayEquals(new int[]{2, 9}, fluids.getIntArray("chunkX"));
        assertEquals("oil", fluids.getList("palette").getString(fluids.getIntArray("fluidTypeIndex")[0]));
        assertEquals("water", fluids.getList("palette").getString(fluids.getIntArray("fluidTypeIndex")[1]));
        int[] data = new int[128];
        data[0] = 5;
        data[1] = 6;
        data[64] = 11;
        data[65] = 12;
        assertArrayEquals(data, fluids.getIntArray("chunkData"));

        var repeat = Prospecting.mergeVpDim(source, first.data);
        assertFalse(repeat.changed);
        assertNull(repeat.warning);
        assertArrayEquals(first.data, repeat.data);
    }

    @Test void legacyNamesUpgradeOnlyOnChangeAndUnusableDimensionsStayIntact() throws IOException {
        var legacy = dimension(2, new int[]{1}, "copper");
        byte[] original = NbtIo.writeUncompressed(legacy);
        assertFalse(Prospecting.mergeVpDim(original, original).changed);
        var from = dimension(3, new int[]{2}, "tin");
        byte[] incoming = NbtIo.writeCompressed(from);
        var result = Prospecting.mergeVpDim(incoming, original);
        var stats = Prospecting.inspectVpDim(result.data);
        assertEquals(3, stats.version);
        assertEquals(2, stats.oreVeins);

        from.putInt("dim", -1);
        assertSkipped(NbtIo.writeCompressed(from), original);
        legacy.putInt("version", 4);
        assertSkipped(incoming, NbtIo.writeCompressed(legacy));
        legacy.putInt("version", 2);
        legacy.getCompound("ores").putIntArray("chunkZ", new int[0]);
        byte[] malformed = NbtIo.writeCompressed(legacy);
        assertThrows(IOException.class, () -> Prospecting.inspectVpDim(malformed));
        assertSkipped(incoming, malformed);
        assertSkipped(malformed, original);
    }

    private static void assertSkipped(byte[] source, byte[] target) throws IOException {
        var result = Prospecting.mergeVpDim(source, target);
        assertFalse(result.changed);
        assertNotNull(result.warning);
        assertArrayEquals(target, result.data);
    }

    private static Compound dimension(int version, int[] x, String... names) {
        var dim = new Compound();
        dim.putInt("dim", 0);
        dim.putInt("version", version);
        dim.put("ores", records(version, x, "veinType", names));
        return dim;
    }

    private static Compound fluids(int[] x, int[] data, String... names) {
        var fluids = records(3, x, "fluidType", names);
        fluids.putInt("chunkDataSize", 2);
        fluids.putIntArray("chunkData", data);
        return fluids;
    }

    private static Compound records(int version, int[] x, String type, String[] names) {
        var tag = new Compound();
        tag.putIntArray("chunkX", x);
        tag.putIntArray("chunkZ", new int[x.length]);
        var palette = new NbtIo.ListTag();
        for (String name : names) palette.add(new NbtIo.StringTag(name));
        if (version == 2) tag.put("veinTypeNames", palette);
        else {
            tag.put("palette", palette);
            tag.putIntArray(type + "Index", IntStream.range(0, x.length).toArray());
        }
        return tag;
    }
}
