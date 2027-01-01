package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.LegacyPreferences;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.ZipFile;
import static gtnhclienttweaks.migration.source.DataSource.invalid;

/** Read-only format 1 adapter. Validate original ZIP bytes before applying any selected preferences. */
final class LegacyArchive extends TransferManifest {
    static final String MANIFEST = "gtnh-migration-manifest.json";
    private static final Set<String> EARLY = Set.of("formatVersion", "exportedAt", "sourceInstance", "items");
    private static final Set<String> FIELDS = Set.of("formatVersion", "exportedAt", "sourceInstance", "items",
        "modVersion", "modpackVersion", "note", "extraMods", "sha256");

    private LegacyArchive(DiscoveredSource source, Map<String, FileInfo> files, Map<String, Object> mods) {
        super(source, files, mods);
    }

    static LegacyArchive read(ZipFile zip, Path path, Map<String, Object> data) throws IOException {
        if (zip.getEntry(ENTRY) != null || !FIELDS.containsAll(data.keySet())
                || !(data.get("formatVersion") instanceof Number format) || !"1".equals(format.toString())) throw invalid();
        String created = text(data, "exportedAt");
        LocalDateTime.parse(created, TIME);
        Map<SummaryGroup, Integer> counts = new EnumMap<>(SummaryGroup.class);
        List<String> worlds = new ArrayList<>();
        List<Object> items = MiniJson.asArray(data.get("items"));
        if (items == null || items.isEmpty()) throw invalid();
        for (Object item : items) {
            Map<String, Object> row = MiniJson.asObject(item);
            if (row == null) throw invalid();
            Category category = Category.valueOf(text(row, "category"));
            counts.merge(category.summaryGroup(), 1, Integer::sum);
            if (category == Category.WORLD) worlds.add(text(row, "summary"));
        }

        // Only 0.2.x used the four-field header without hashes. Missing hashes in later files are damage.
        boolean early = EARLY.equals(data.keySet());
        Map<String, Object> hashes = MiniJson.asObject(data.get("sha256"));
        if (!early && (hashes == null || hashes.size() != zip.size() - 1)) throw invalid();
        Map<String, Object> mods = MiniJson.asObject(data.get("extraMods"));
        if (mods == null && data.containsKey("extraMods")) throw invalid();
        Map<String, FileInfo> index = new LinkedHashMap<>();
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            MigrationProgress.checkCancelled();
            var entry = entries.nextElement();
            String name = entry.getName();
            if (MANIFEST.equals(name)) continue;
            if (entry.isDirectory() || entry.getSize() < 0 || entry.getCrc() < 0 || name.isEmpty()
                    || !name.equals(DataSource.validateZipPath(name)) || name.equalsIgnoreCase(ConfigStore.FILE)) throw invalid();
            String hash = early ? null : text(hashes, name);
            if (!early && !Sha256.isValidSha256(hash)) throw invalid();
            if (index.put(canonical(name), new FileInfo(entry.getSize(), hash)) != null) throw invalid();
        }
        if (index.isEmpty() || index.size() != zip.size() - 1) throw invalid();
        var source = DiscoveredSource.archive(path, text(data, "sourceInstance"), optional(data, "modpackVersion"),
            created, SourceInfo.normalizeNote(optional(data, "note")), early ? "" : text(data, "modVersion"),
            Files.size(path), Files.getLastModifiedTime(path).toMillis(), counts, index.size(), worlds);
        return new LegacyArchive(source, index, mods);
    }

    private static String optional(Map<String, Object> data, String name) throws IOException {
        return data.containsKey(name) ? text(data, name) : "";
    }

    private static String canonical(String name) {
        if (MANIFEST.equals(name)) return ENTRY;
        return LegacyPreferences.FILE.equals(name) ? ConfigStore.FILE : name;
    }

    @Override String logicalName(String name) { return canonical(name); }

    @Override boolean matches(String path, byte[] digest) {
        return files.get(path).sha256() == null || super.matches(path, digest);
    }

    @Override DataSource.OpenedFile payload(String name, DataSource.OpenedFile file) throws IOException {
        if (!LegacyPreferences.FILE.equals(name)) return file;
        try (file) {
            byte[] data = LegacyPreferences.convert(file.read());
            return new DataSource.OpenedFile(new ByteArrayInputStream(data), data.length, file.modified);
        }
    }

    static void discover(Path game, Set<Path> seen, List<DiscoveredSource> results) {
        for (String dir : List.of("clienttweaks/packages", "gtnh-migration-exports")) {
            try (var files = Files.newDirectoryStream(LocalPaths.checkedPath(game, game.resolve(dir)))) {
                for (Path path : files) {
                    MigrationProgress.checkCancelled();
                    if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")
                            || !Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) || !seen.add(path)) continue;
                    try (ZipFile zip = new ZipFile(path.toFile())) {
                        if (zip.getEntry(MANIFEST) != null) results.add(TransferManifest.read(zip, path).source);
                    } catch (IOException invalid) { /* Manual selection still reports the error. */ }
                }
            } catch (IOException absent) { /* Old directories are optional. */ }
        }
    }
}
