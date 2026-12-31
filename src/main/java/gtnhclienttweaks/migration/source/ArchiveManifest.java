package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static gtnhclienttweaks.migration.source.DataSource.invalid;

/** One wire format for export, discovery and import. Only the optional mod inventory may be omitted. */
public final class ArchiveManifest {
    private static final int FORMAT = 2, MAX_BYTES = 16 * 1024 * 1024;
    private static final Set<String> FIELDS = Set.of("formatVersion", "modVersion", "exportedAt", "sourceInstance",
        "modpackVersion", "note", "extraMods", "items", "files");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT);

    record FileInfo(long size, String sha256) {}
    record Item(MigrationItem.Category category, String world) {}

    final String sourceInstance, modpackVersion, note, modVersion, exportedAt;
    final Map<String, Object> extraMods;
    final List<Item> items = new ArrayList<>();
    final Map<String, FileInfo> files = new LinkedHashMap<>();

    public ArchiveManifest(String instance, String pack, String note, Map<String, Object> extraMods) {
        this(instance == null ? "" : instance, pack == null ? "" : pack, SourceInfo.normalizeNote(note),
            BuildVersion.VALUE, TIME.format(LocalDateTime.now()), extraMods);
    }

    private ArchiveManifest(String instance, String pack, String note, String version, String time,
                            Map<String, Object> extraMods) {
        this.sourceInstance = instance.trim();
        this.modpackVersion = pack.trim();
        this.note = note;
        this.modVersion = version;
        this.exportedAt = time;
        this.extraMods = extraMods;
    }

    public int itemCount() { return items.size(); }

    public void addItem(MigrationItem item) {
        // The listing needs counts and world titles, never server addresses or localized detail strings.
        items.add(new Item(item.category, item.world() == null ? "" : item.world().label));
    }

    public void addFile(String path, long size, String sha256) throws IOException {
        if (size < 0 || !Sha256.isValidSha256(sha256)
                || path.isEmpty() || path.equals(SourceInfo.MANIFEST_ENTRY)
                || files.putIfAbsent(path, new FileInfo(size, sha256)) != null) throw invalid();
    }

    public void write(ZipOutputStream zip) throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("formatVersion", FORMAT);
        root.put("modVersion", modVersion);
        root.put("exportedAt", exportedAt);
        root.put("sourceInstance", sourceInstance);
        root.put("modpackVersion", modpackVersion);
        root.put("note", note);
        if (extraMods != null) root.put("extraMods", extraMods);
        List<Object> rows = new ArrayList<>();
        for (Item item : items) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("category", item.category.name());
            if (item.category == MigrationItem.Category.WORLD) row.put("world", item.world);
            rows.add(row);
        }
        root.put("items", rows);
        Map<String, Object> index = new LinkedHashMap<>();
        for (var file : files.entrySet()) {
            MigrationProgress.checkCancelled();
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("size", file.getValue().size);
            info.put("sha256", file.getValue().sha256);
            index.put(file.getKey(), info);
        }
        root.put("files", index);
        byte[] metadata = (MiniJson.toJson(root, false) + "\n").getBytes(StandardCharsets.UTF_8);
        if (metadata.length > MAX_BYTES) throw invalid();
        zip.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
        zip.write(metadata);
        zip.closeEntry();
    }

    /** Read only the bounded manifest. Opening for import also checks every ZIP entry against the index. */
    static ArchiveManifest read(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry(SourceInfo.MANIFEST_ENTRY);
        if (entry == null || entry.isDirectory() || entry.getSize() < 0 || entry.getSize() > MAX_BYTES
                || entry.getCrc() < 0) throw invalid();
        try (var file = new DataSource.OpenedFile(zip.getInputStream(entry), entry.getSize(), entry.getTime(), entry.getCrc())) {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.read())).toString();
            Map<String, Object> root = MiniJson.asObject(MiniJson.parseMetadata(text));
            if (root == null || !(root.get("formatVersion") instanceof Number format)) throw invalid();
            String version = MiniJson.asString(root.get("modVersion"), "");
            if (!Integer.toString(FORMAT).equals(format.toString())
                    || !VersionRules.sameTrack(VersionRules.parse(BuildVersion.VALUE), VersionRules.parse(version)))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.ds.version"));
            if (!FIELDS.containsAll(root.keySet())) throw invalid();
            String time = string(root, "exportedAt");
            LocalDateTime.parse(time, TIME);
            String note = string(root, "note");
            if (!note.equals(SourceInfo.normalizeNote(note))) throw invalid();
            var mods = MiniJson.asObject(root.get("extraMods"));
            if (mods == null && root.containsKey("extraMods")) throw invalid();
            var manifest = new ArchiveManifest(string(root, "sourceInstance"), string(root, "modpackVersion"),
                note, version, time, mods);
            var items = MiniJson.asArray(root.get("items"));
            var files = MiniJson.asObject(root.get("files"));
            if (items == null || items.isEmpty() || files == null || files.isEmpty()
                    || files.size() != zip.size() - 1) throw invalid();
            for (Object raw : items) {
                MigrationProgress.checkCancelled();
                var row = MiniJson.asObject(raw);
                var category = MigrationItem.Category.valueOf(string(row, "category"));
                String world = category == MigrationItem.Category.WORLD ? string(row, "world") : "";
                if (row.size() != (category == MigrationItem.Category.WORLD ? 2 : 1)) throw invalid();
                manifest.items.add(new Item(category, world));
            }
            for (var e : files.entrySet()) {
                MigrationProgress.checkCancelled();
                var info = MiniJson.asObject(e.getValue());
                if (info == null || info.size() != 2 || !(info.get("size") instanceof Number size)) throw invalid();
                long length = Long.parseLong(size.toString());
                if (!Long.toString(length).equals(size.toString())) throw invalid();
                manifest.addFile(e.getKey(), length, string(info, "sha256"));
            }
            return manifest;
        } catch (IllegalArgumentException | DateTimeException | java.nio.charset.CharacterCodingException ex) {
            throw invalid();
        }
    }

    private static String string(Map<String, Object> fields, String key) throws IOException {
        if (fields == null || !(fields.get(key) instanceof String value)) throw invalid();
        return value;
    }
}
