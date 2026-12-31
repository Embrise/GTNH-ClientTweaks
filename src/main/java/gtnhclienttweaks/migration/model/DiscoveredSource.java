package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Display metadata only. Never use a listed name or count to choose the files to import. */
public final class DiscoveredSource {
    public final Path path;
    public final boolean isZip;
    public final String displayName, subtitle, sourceInstance, modpackVersion;
    public final String exportedAt, note, modVersion;
    public final long fileSize, lastModified;
    public final Map<SummaryGroup, Integer> counts;
    public final int fileCount;
    public final List<String> worldNames;

    public static DiscoveredSource directory(Path path, String name, String subtitle, String pack, long modified) {
        return new DiscoveredSource(path, false, name, subtitle, name, pack, "", "", "", 0, modified,
            Map.of(), 0, List.of());
    }

    public static DiscoveredSource archive(Path path, String instance, String pack, String time, String note,
            String producer, long size, long modified, Map<SummaryGroup, Integer> counts, int files, List<String> worlds) {
        return new DiscoveredSource(path, true, path.getFileName().toString(), path.getParent().toString(),
            instance, pack, time, note, producer, size, modified, counts, files, worlds);
    }

    /** The temporary archive was verified before publication. Only its location changes. */
    public DiscoveredSource publishedAt(Path target) {
        if (!isZip) throw new IllegalStateException("Only archives can be published");
        return archive(target, sourceInstance, modpackVersion, exportedAt, note, modVersion,
            fileSize, lastModified, counts, fileCount, worldNames);
    }

    private DiscoveredSource(Path path, boolean zip, String name, String subtitle, String instance, String pack,
            String time, String note, String producer, long size, long modified,
            Map<SummaryGroup, Integer> counts, int files, List<String> worlds) {
        this.path = path;
        isZip = zip;
        displayName = name;
        this.subtitle = subtitle;
        sourceInstance = instance;
        modpackVersion = pack;
        exportedAt = time;
        this.note = note;
        modVersion = producer;
        fileSize = size;
        lastModified = modified;
        this.counts = Map.copyOf(counts);
        fileCount = files;
        worldNames = List.copyOf(worlds);
    }
}
