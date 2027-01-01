package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import static gtnhclienttweaks.migration.source.DataSource.invalid;

/** A portable transfer lists its files once. The category list is display information only. */
public class TransferManifest {
    public static final String ENTRY = "clienttweaks.json";
    private static final int LIMIT = 16 * 1024 * 1024;
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
        .withResolverStyle(ResolverStyle.STRICT);

    private static final Set<String> FIELDS = Set.of("producer", "created", "instance", "pack",
        "note", "categories", "worlds", "files", "mods");

    public record FileInfo(long size, String sha256) {}

    final DiscoveredSource source;
    final Map<String, FileInfo> files;
    final Map<String, Object> mods;

    TransferManifest(DiscoveredSource source, Map<String, FileInfo> files, Map<String, Object> mods) {
        this.source = source;
        this.files = files;
        this.mods = mods;
    }

    public static void write(ZipOutputStream zip, String instance, String pack, String note,
            List<MigrationItem> selection, Map<String, FileInfo> files, Map<String, Object> mods) throws IOException {
        List<String> categories = new ArrayList<>(), worlds = new ArrayList<>();
        for (MigrationItem item : selection) {
            categories.add(item.category.name());
            if (item.world() != null) worlds.add(item.detailSummary);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("producer", BuildVersion.VALUE);
        data.put("created", TIME.format(LocalDateTime.now()));
        data.put("instance", instance == null ? "" : instance);
        data.put("pack", pack);
        data.put("note", SourceInfo.normalizeNote(note));
        data.put("categories", categories);
        data.put("worlds", worlds);
        Map<String, Object> index = new LinkedHashMap<>();
        for (var file : files.entrySet()) {
            MigrationProgress.checkCancelled();
            FileInfo info = file.getValue();
            index.put(file.getKey(), Map.of("size", info.size(), "sha256", info.sha256()));
        }
        data.put("files", index);
        if (mods != null) data.put("mods", mods);
        byte[] bytes = (MiniJson.toJson(data, false) + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT) throw invalid();
        zip.putNextEntry(new ZipEntry(ENTRY));
        zip.write(bytes);
        zip.closeEntry();
    }

    String logicalName(String name) { return name; }

    DataSource.OpenedFile payload(String name, DataSource.OpenedFile file) throws IOException { return file; }

    boolean matches(String path, byte[] digest) {
        return Sha256.toHex(digest).equalsIgnoreCase(files.get(path).sha256());
    }

    static TransferManifest read(ZipFile zip, Path path) throws IOException {
        boolean legacy = zip.getEntry(LegacyArchive.MANIFEST) != null;
        ZipEntry entry = zip.getEntry(legacy ? LegacyArchive.MANIFEST : ENTRY);
        if (entry == null) throw new IOException(L10n.tr("gtnhclienttweaks.migration.ds.version"));
        if (entry.isDirectory() || entry.getSize() < 0 || entry.getSize() > LIMIT || entry.getCrc() < 0) throw invalid();
        try (var input = new DataSource.OpenedFile(zip.getInputStream(entry), entry.getSize(), 0, entry.getCrc())) {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(input.read())).toString();
            Map<String, Object> data = MiniJson.asObject(MiniJson.parseMetadata(json));
            if (data == null) throw invalid();
            if (legacy) return LegacyArchive.read(zip, path, data);
            if (!FIELDS.containsAll(data.keySet())) throw invalid();
            Map<String, Object> mods = MiniJson.asObject(data.get("mods"));
            if (mods == null && data.containsKey("mods")) throw invalid();
            String note = text(data, "note");
            if (!note.equals(SourceInfo.normalizeNote(note))) throw invalid();
            String created = text(data, "created");
            LocalDateTime.parse(created, TIME);
            Map<SummaryGroup, Integer> counts = new EnumMap<>(SummaryGroup.class);
            for (String name : strings(data, "categories")) counts.merge(Category.valueOf(name).summaryGroup(), 1, Integer::sum);
            List<String> worlds = strings(data, "worlds");
            if (counts.isEmpty() || worlds.size() != counts.getOrDefault(SummaryGroup.WORLD, 0)) throw invalid();
            Map<String, Object> index = MiniJson.asObject(data.get("files"));
            if (index == null || index.isEmpty() || index.containsKey(ENTRY) || index.size() != zip.size() - 1)
                throw invalid();
            Map<String, FileInfo> files = new LinkedHashMap<>();
            for (var file : index.entrySet()) {
                MigrationProgress.checkCancelled();
                String name = file.getKey();
                Map<String, Object> info = MiniJson.asObject(file.getValue());
                if (name.isEmpty() || !name.equals(DataSource.validateZipPath(name))
                        || info == null || info.size() != 2 || !(info.get("size") instanceof Number bytes)
                        || !(info.get("sha256") instanceof String hash) || !Sha256.isValidSha256(hash)) throw invalid();
                long size = Long.parseLong(bytes.toString());
                if (size < 0 || !Long.toString(size).equals(bytes.toString())) throw invalid();
                files.put(name, new FileInfo(size, hash));
            }
            DiscoveredSource source = DiscoveredSource.archive(path, text(data, "instance"), text(data, "pack"),
                created, note, text(data, "producer"), Files.size(path), Files.getLastModifiedTime(path).toMillis(),
                counts, files.size(), worlds);
            return new TransferManifest(source, files, mods);
        } catch (IllegalArgumentException | java.time.DateTimeException malformed) {
            throw invalid();
        }
    }

    static String text(Map<String, Object> data, String key) throws IOException {
        if (!(data.get(key) instanceof String value)) throw invalid();
        return value;
    }

    private static List<String> strings(Map<String, Object> data, String key) throws IOException {
        List<Object> list = MiniJson.asArray(data.get(key));
        if (list == null) throw invalid();
        List<String> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof String value)) throw invalid();
            result.add(value);
        }
        return result;
    }
}
