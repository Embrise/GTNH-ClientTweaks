package gtnhclienttweaks.migration.model;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class DiscoveredSource {
    public final Path path;
    public final boolean isZip;
    public final String displayName;
    public final String subtitle;
    public final String sourceInstance;
    public final String modpackVersion;
    public final String exportedAt;
    public final String note;
    public final String modVersion;
    public final long fileSize;
    public final long lastModified;
    public final int personalCount;
    public final int multiplayerCount;
    public final int worldCount;
    public final int extraCount;
    public final int customCfgCount;
    public final int fileCount;
    public final List<String> worldNames;

    public DiscoveredSource(Path path, boolean isZip, String displayName, String subtitle) {
        this(path, isZip, displayName, subtitle, "", "", "", "", "", 0L, 0L);
    }

    public DiscoveredSource(
        Path path,
        boolean isZip,
        String displayName,
        String subtitle,
        String sourceInstance,
        String modpackVersion,
        String exportedAt,
        String note,
        long fileSize,
        long lastModified
    ) {
        this(path, isZip, displayName, subtitle, sourceInstance, modpackVersion, exportedAt, note, "", fileSize, lastModified);
    }

    public DiscoveredSource(
        Path path,
        boolean isZip,
        String displayName,
        String subtitle,
        String sourceInstance,
        String modpackVersion,
        String exportedAt,
        String note,
        String modVersion,
        long fileSize,
        long lastModified
    ) {
        this(path, isZip, displayName, subtitle, sourceInstance, modpackVersion, exportedAt, note, modVersion,
            fileSize, lastModified, 0, 0, 0, 0, 0, Collections.<String>emptyList());
    }

    public DiscoveredSource(
        Path path,
        boolean isZip,
        String displayName,
        String subtitle,
        String sourceInstance,
        String modpackVersion,
        String exportedAt,
        String note,
        String modVersion,
        long fileSize,
        long lastModified,
        int personalCount,
        int multiplayerCount,
        int worldCount,
        int extraCount,
        int fileCount,
        List<String> worldNames
    ) {
        this(path, isZip, displayName, subtitle, sourceInstance, modpackVersion, exportedAt, note, modVersion,
            fileSize, lastModified, personalCount, multiplayerCount, worldCount, extraCount, 0, fileCount, worldNames);
    }

    public DiscoveredSource(
        Path path,
        boolean isZip,
        String displayName,
        String subtitle,
        String sourceInstance,
        String modpackVersion,
        String exportedAt,
        String note,
        String modVersion,
        long fileSize,
        long lastModified,
        int personalCount,
        int multiplayerCount,
        int worldCount,
        int extraCount,
        int customCfgCount,
        int fileCount,
        List<String> worldNames
    ) {
        this.path = path;
        this.isZip = isZip;
        this.displayName = displayName;
        this.subtitle = subtitle;
        this.sourceInstance = sourceInstance == null ? "" : sourceInstance;
        this.modpackVersion = modpackVersion == null ? "" : modpackVersion;
        this.exportedAt = exportedAt == null ? "" : exportedAt;
        this.note = note == null ? "" : note;
        this.modVersion = modVersion == null ? "" : modVersion;
        this.fileSize = fileSize;
        this.lastModified = lastModified;
        this.personalCount = personalCount;
        this.multiplayerCount = multiplayerCount;
        this.worldCount = worldCount;
        this.extraCount = extraCount;
        this.customCfgCount = customCfgCount;
        this.fileCount = fileCount;
        this.worldNames = worldNames == null || worldNames.isEmpty()
            ? Collections.<String>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(worldNames));
    }
}
