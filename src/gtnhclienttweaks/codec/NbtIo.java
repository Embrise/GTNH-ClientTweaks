package gtnhclienttweaks.codec;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Pure Java 8 Minecraft 1.7.10 NBT reader/writer supporting all 12 tag types.
 */
public final class NbtIo {
    public static final int TAG_END = 0;
    public static final int TAG_BYTE = 1;
    public static final int TAG_SHORT = 2;
    public static final int TAG_INT = 3;
    public static final int TAG_LONG = 4;
    public static final int TAG_FLOAT = 5;
    public static final int TAG_DOUBLE = 6;
    public static final int TAG_BYTE_ARRAY = 7;
    public static final int TAG_STRING = 8;
    public static final int TAG_LIST = 9;
    public static final int TAG_COMPOUND = 10;
    public static final int TAG_INT_ARRAY = 11;

    private NbtIo() {}

    public interface Tag {
        int typeId();
        Tag copy();
    }

    public static final class ByteTag implements Tag {
        public final byte value;
        public ByteTag(byte value) { this.value = value; }
        public int typeId() { return TAG_BYTE; }
        public Tag copy() { return this; }
        public boolean equals(Object o) { return o instanceof ByteTag && ((ByteTag) o).value == value; }
        public int hashCode() { return Byte.hashCode(value); }
    }

    public static final class ShortTag implements Tag {
        public final short value;
        public ShortTag(short value) { this.value = value; }
        public int typeId() { return TAG_SHORT; }
        public Tag copy() { return this; }
        public boolean equals(Object o) { return o instanceof ShortTag && ((ShortTag) o).value == value; }
        public int hashCode() { return Short.hashCode(value); }
    }

    public static final class IntTag implements Tag {
        public final int value;
        public IntTag(int value) { this.value = value; }
        public int typeId() { return TAG_INT; }
        public Tag copy() { return this; }
        public boolean equals(Object o) { return o instanceof IntTag && ((IntTag) o).value == value; }
        public int hashCode() { return Integer.hashCode(value); }
    }

    public static final class LongTag implements Tag {
        public final long value;
        public LongTag(long value) { this.value = value; }
        public int typeId() { return TAG_LONG; }
        public Tag copy() { return this; }
        public boolean equals(Object o) { return o instanceof LongTag && ((LongTag) o).value == value; }
        public int hashCode() { return Long.hashCode(value); }
    }

    public static final class FloatTag implements Tag {
        public final float value;
        public FloatTag(float value) { this.value = value; }
        public int typeId() { return TAG_FLOAT; }
        public Tag copy() { return this; }
        public boolean equals(Object o) {
            return o instanceof FloatTag && Float.floatToIntBits(((FloatTag) o).value) == Float.floatToIntBits(value);
        }
        public int hashCode() { return Float.floatToIntBits(value); }
    }

    public static final class DoubleTag implements Tag {
        public final double value;
        public DoubleTag(double value) { this.value = value; }
        public int typeId() { return TAG_DOUBLE; }
        public Tag copy() { return this; }
        public boolean equals(Object o) {
            return o instanceof DoubleTag && Double.doubleToLongBits(((DoubleTag) o).value) == Double.doubleToLongBits(value);
        }
        public int hashCode() { return Long.hashCode(Double.doubleToLongBits(value)); }
    }

    public static final class ByteArrayTag implements Tag {
        public final byte[] value;
        public ByteArrayTag(byte[] value) { this.value = value != null ? value : new byte[0]; }
        public int typeId() { return TAG_BYTE_ARRAY; }
        public Tag copy() { return new ByteArrayTag(Arrays.copyOf(value, value.length)); }
        public boolean equals(Object o) { return o instanceof ByteArrayTag && Arrays.equals(((ByteArrayTag) o).value, value); }
        public int hashCode() { return Arrays.hashCode(value); }
    }

    public static final class StringTag implements Tag {
        public final String value;
        public StringTag(String value) { this.value = value != null ? value : ""; }
        public int typeId() { return TAG_STRING; }
        public Tag copy() { return this; }
        public boolean equals(Object o) { return o instanceof StringTag && ((StringTag) o).value.equals(value); }
        public int hashCode() { return value.hashCode(); }
    }

    public static final class ListTag implements Tag {
        public byte elementType;
        public final List<Tag> items = new ArrayList<>();

        public ListTag() { this.elementType = TAG_END; }
        public ListTag(byte elementType) { this.elementType = elementType; }
        public int typeId() { return TAG_LIST; }

        public void add(Tag tag) {
            if (items.isEmpty()) {
                elementType = (byte) tag.typeId();
            } else if (tag.typeId() != (elementType & 0xff)) {
                throw new IllegalArgumentException("Incompatible NBT list element type: " + tag.typeId());
            }
            items.add(tag);
        }

        public int size() { return items.size(); }

        public String getString(int index) {
            Tag t = items.get(index);
            return t instanceof StringTag ? ((StringTag) t).value : "";
        }

        public Compound getCompound(int index) {
            Tag t = items.get(index);
            return t instanceof Compound ? (Compound) t : new Compound();
        }

        public Tag copy() {
            ListTag copy = new ListTag(elementType);
            for (Tag item : items) copy.items.add(item.copy());
            return copy;
        }

        public boolean equals(Object o) {
            if (!(o instanceof ListTag)) return false;
            ListTag other = (ListTag) o;
            return (items.isEmpty() && other.items.isEmpty())
                || (elementType == other.elementType && items.equals(other.items));
        }

        public int hashCode() { return items.hashCode(); }
    }

    public static final class IntArrayTag implements Tag {
        public final int[] value;
        public IntArrayTag(int[] value) { this.value = value != null ? value : new int[0]; }
        public int typeId() { return TAG_INT_ARRAY; }
        public Tag copy() { return new IntArrayTag(Arrays.copyOf(value, value.length)); }
        public boolean equals(Object o) { return o instanceof IntArrayTag && Arrays.equals(((IntArrayTag) o).value, value); }
        public int hashCode() { return Arrays.hashCode(value); }
    }

    public static final class Compound implements Tag {
        public final Map<String, Tag> entries = new LinkedHashMap<>();

        public int typeId() { return TAG_COMPOUND; }

        public boolean hasKey(String key) { return entries.containsKey(key); }

        public boolean isEmpty() { return entries.isEmpty(); }

        public Tag get(String key) { return entries.get(key); }

        public void put(String key, Tag tag) { entries.put(key, tag); }

        public void putByte(String key, byte v) { entries.put(key, new ByteTag(v)); }

        public void putShort(String key, short v) { entries.put(key, new ShortTag(v)); }

        public void putInt(String key, int v) { entries.put(key, new IntTag(v)); }

        public void putLong(String key, long v) { entries.put(key, new LongTag(v)); }

        public void putFloat(String key, float v) { entries.put(key, new FloatTag(v)); }

        public void putDouble(String key, double v) { entries.put(key, new DoubleTag(v)); }

        public void putByteArray(String key, byte[] v) { entries.put(key, new ByteArrayTag(v)); }

        public void putString(String key, String v) { entries.put(key, new StringTag(v)); }

        public void putIntArray(String key, int[] v) { entries.put(key, new IntArrayTag(v)); }

        public int getInt(String key, int fallback) {
            Tag t = entries.get(key);
            if (t instanceof IntTag) return ((IntTag) t).value;
            if (t instanceof ShortTag) return ((ShortTag) t).value;
            if (t instanceof ByteTag) return ((ByteTag) t).value;
            if (t instanceof LongTag) return (int) ((LongTag) t).value;
            return fallback;
        }

        public byte getByte(String key, byte fallback) {
            Tag t = entries.get(key);
            if (t instanceof ByteTag) return ((ByteTag) t).value;
            if (t instanceof IntTag) return (byte) ((IntTag) t).value;
            return fallback;
        }

        public String getString(String key, String fallback) {
            Tag t = entries.get(key);
            return t instanceof StringTag ? ((StringTag) t).value : fallback;
        }

        public int[] getIntArray(String key) {
            Tag t = entries.get(key);
            return t instanceof IntArrayTag ? ((IntArrayTag) t).value : new int[0];
        }

        public byte[] getByteArray(String key) {
            Tag t = entries.get(key);
            return t instanceof ByteArrayTag ? ((ByteArrayTag) t).value : new byte[0];
        }

        public Compound getCompound(String key) {
            Tag t = entries.get(key);
            return t instanceof Compound ? (Compound) t : new Compound();
        }

        public ListTag getList(String key) {
            Tag t = entries.get(key);
            return t instanceof ListTag ? (ListTag) t : new ListTag();
        }

        public Compound copy() {
            Compound copy = new Compound();
            for (Map.Entry<String, Tag> e : entries.entrySet()) {
                copy.entries.put(e.getKey(), e.getValue().copy());
            }
            return copy;
        }

        public boolean equals(Object o) {
            return o instanceof Compound && ((Compound) o).entries.equals(entries);
        }

        public int hashCode() { return entries.hashCode(); }
    }

    public static boolean isGzipped(byte[] data) {
        return data != null && data.length >= 2 && (data[0] & 0xff) == 0x1f && (data[1] & 0xff) == 0x8b;
    }

    private static final long NBT_LIMIT = 128L * 1024 * 1024;

    /** Bound decompressed bytes independently from the comparatively small compressed input. */
    private static final class DecodedInput extends FilterInputStream {
        private long remaining = NBT_LIMIT;
        DecodedInput(InputStream in) { super(in); }
        @Override public int read() throws IOException {
            if (remaining == 0) throw limit();
            int n = in.read();
            if (n >= 0) remaining--;
            return n;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (remaining == 0) throw limit();
            int n = in.read(b, off, (int)Math.min(len, remaining));
            if (n > 0) remaining -= n;
            return n;
        }
    }

    /** An additional conservative aggregate budget for decoded objects, arrays and list slots. */
    private static final class AllocationBudget {
        private long remaining = NBT_LIMIT;
        void reserve(long bytes) throws IOException {
            if (bytes < 0 || bytes > remaining) throw limit();
            remaining -= bytes;
        }
    }

    private static IOException limit() { return new IOException("NBT decoding exceeds 128 MiB budget"); }

    public static Compound readAuto(byte[] data) throws IOException {
        if (data == null || data.length == 0) {
            throw new IOException("Empty NBT payload");
        }
        if (data.length > BoundedInput.MAX_BYTES) throw limit();
        if (isGzipped(data)) {
            try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(data));
                 DataInputStream in = new DataInputStream(new BufferedInputStream(new DecodedInput(gz)))) {
                return readRoot(in, new AllocationBudget());
            }
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return readRoot(in, new AllocationBudget());
        }
    }

    public static byte[] writeCompressed(Compound root) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(baos);
             DataOutputStream out = new DataOutputStream(gz)) {
            writeRoot(root, out);
        }
        return baos.toByteArray();
    }

    public static byte[] writeUncompressed(Compound root) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            writeRoot(root, out);
        }
        return baos.toByteArray();
    }

    private static Compound readRoot(DataInput in, AllocationBudget budget) throws IOException {
        int type = in.readUnsignedByte();
        if (type == TAG_END) return new Compound();
        if (type != TAG_COMPOUND) {
            throw new IOException("Root NBT tag must be TAG_Compound, got " + type);
        }
        budget.reserve(2L * in.readUTF().length());
        return (Compound) readPayload(TAG_COMPOUND, in, 0, budget);
    }

    private static void writeRoot(Compound root, DataOutput out) throws IOException {
        out.writeByte(TAG_COMPOUND);
        out.writeUTF("");
        writePayload(root, out);
    }

    private static Tag readPayload(int type, DataInput in, int depth, AllocationBudget budget) throws IOException {
        if (depth > 512) throw new IOException("NBT nesting depth exceeded 512");
        budget.reserve(32);
        switch (type) {
            case TAG_BYTE: return new ByteTag(in.readByte());
            case TAG_SHORT: return new ShortTag(in.readShort());
            case TAG_INT: return new IntTag(in.readInt());
            case TAG_LONG: return new LongTag(in.readLong());
            case TAG_FLOAT: return new FloatTag(in.readFloat());
            case TAG_DOUBLE: return new DoubleTag(in.readDouble());
            case TAG_BYTE_ARRAY: {
                int len = in.readInt();
                if (len < 0 || len > 67108864) throw new IOException("Invalid byte array length: " + len);
                budget.reserve(len);
                byte[] arr = new byte[len];
                in.readFully(arr);
                return new ByteArrayTag(arr);
            }
            case TAG_STRING: {
                String text = in.readUTF();
                budget.reserve(2L * text.length());
                return new StringTag(text);
            }
            case TAG_LIST: {
                byte elemType = in.readByte();
                int len = in.readInt();
                if (len < 0 || (len > 0 && (elemType <= TAG_END || elemType > TAG_INT_ARRAY)))
                    throw new IOException("Invalid NBT list: " + len);
                budget.reserve(8L * len);
                ListTag list = new ListTag(elemType);
                for (int i = 0; i < len; i++) {
                    if (elemType == TAG_END) break;
                    list.items.add(readPayload(elemType & 0xff, in, depth + 1, budget));
                }
                return list;
            }
            case TAG_COMPOUND: {
                Compound c = new Compound();
                while (true) {
                    int childType = in.readUnsignedByte();
                    if (childType == TAG_END) break;
                    String name = in.readUTF();
                    budget.reserve(64L + 2L * name.length());
                    c.entries.put(name, readPayload(childType, in, depth + 1, budget));
                }
                return c;
            }
            case TAG_INT_ARRAY: {
                int len = in.readInt();
                if (len < 0 || len > 16777216) throw new IOException("Invalid int array length: " + len);
                budget.reserve(4L * len);
                int[] arr = new int[len];
                for (int i = 0; i < len; i++) arr[i] = in.readInt();
                return new IntArrayTag(arr);
            }
            default:
                throw new IOException("Unknown NBT tag type: " + type);
        }
    }

    private static void writePayload(Tag tag, DataOutput out) throws IOException {
        switch (tag.typeId()) {
            case TAG_BYTE: out.writeByte(((ByteTag) tag).value); break;
            case TAG_SHORT: out.writeShort(((ShortTag) tag).value); break;
            case TAG_INT: out.writeInt(((IntTag) tag).value); break;
            case TAG_LONG: out.writeLong(((LongTag) tag).value); break;
            case TAG_FLOAT: out.writeFloat(((FloatTag) tag).value); break;
            case TAG_DOUBLE: out.writeDouble(((DoubleTag) tag).value); break;
            case TAG_BYTE_ARRAY: {
                byte[] arr = ((ByteArrayTag) tag).value;
                out.writeInt(arr.length);
                out.write(arr);
                break;
            }
            case TAG_STRING: out.writeUTF(((StringTag) tag).value); break;
            case TAG_LIST: {
                ListTag list = (ListTag) tag;
                byte elemType = list.items.isEmpty() ? TAG_END : (byte) list.items.get(0).typeId();
                out.writeByte(elemType);
                out.writeInt(list.items.size());
                for (Tag item : list.items) {
                    writePayload(item, out);
                }
                break;
            }
            case TAG_COMPOUND: {
                Compound c = (Compound) tag;
                for (Map.Entry<String, Tag> e : c.entries.entrySet()) {
                    Tag child = e.getValue();
                    out.writeByte(child.typeId());
                    out.writeUTF(e.getKey());
                    writePayload(child, out);
                }
                out.writeByte(TAG_END);
                break;
            }
            case TAG_INT_ARRAY: {
                int[] arr = ((IntArrayTag) tag).value;
                out.writeInt(arr.length);
                for (int v : arr) out.writeInt(v);
                break;
            }
            default:
                throw new IOException("Unsupported NBT tag type: " + tag.typeId());
        }
    }
}
