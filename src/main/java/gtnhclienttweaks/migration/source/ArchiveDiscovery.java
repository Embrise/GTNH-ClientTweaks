package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import gtnhclienttweaks.migration.source.DataSource.ZipDataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Lightweight archive listings for this instance and its siblings. Full validation happens on import. */
public final class ArchiveDiscovery {
    private ArchiveDiscovery() {}

    public static List<DiscoveredSource> find(Path current, MigrationItem.ProgressListener progress) {
        Path currentInstance = current.getParent();
        Path instancesRoot = currentInstance != null ? currentInstance.getParent() : null;

        Set<Path> exportDirs = new LinkedHashSet<>();
        exportDirs.addAll(ClientTweaksPaths.packageRoots(current));
        if (instancesRoot != null && Files.isDirectory(instancesRoot)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(instancesRoot)) {
                for (Path candidate : ds) {
                    MigrationProgress.checkCancelled();
                    if (!Files.isDirectory(candidate) || isSamePathSafe(candidate, currentInstance)) continue;
                    Path mcDir = findInstanceMcDir(candidate);
                    if (mcDir != null) exportDirs.addAll(ClientTweaksPaths.packageRoots(mcDir));
                }
            } catch (IOException ignored) {}
        }
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingZips"));
        List<DiscoveredSource> zips = new ArrayList<>();
        Set<Path> seenZips = new HashSet<>();
        for (Path exportDir : exportDirs) collectZips(exportDir, seenZips, zips);
        // Parse each date once, including malformed dates which fall back to the file timestamp.
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        format.setLenient(false);
        Map<DiscoveredSource, Long> times = new IdentityHashMap<>();
        for (DiscoveredSource zip : zips) {
            MigrationProgress.checkCancelled();
            times.put(zip, zipTimestamp(zip, format));
        }
        zips.sort(Comparator.comparingLong((DiscoveredSource zip) -> times.get(zip)).reversed());
        return zips;
    }

    private static void collectZips(Path dir, Set<Path> seen, List<DiscoveredSource> out) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                MigrationProgress.checkCancelled();
                if (!Files.isRegularFile(p)) continue;
                String fn = p.getFileName().toString();
                if (!fn.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                Path norm = p.toAbsolutePath().normalize();
                if (seen.add(norm)) {
                    DiscoveredSource source = peek(norm);
                    // Keep damaged archives visible so the player can open them for a precise error.
                    out.add(source != null ? source : new DiscoveredSource(norm, true, fn, norm.getParent().toString(),
                        "", "", "", "", "", sizeSafe(norm), lastModifiedSafe(norm)));
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static long zipTimestamp(DiscoveredSource source, SimpleDateFormat fmt) {
        if (source.exportedAt != null && !source.exportedAt.isEmpty()) {
            try {
                return fmt.parse(source.exportedAt).getTime();
            } catch (ParseException ignored) {
            }
        }
        return source.lastModified;
    }

    private static Path findInstanceMcDir(Path instanceDir) {
        Path dotMc = instanceDir.resolve(".minecraft");
        if (Files.isDirectory(dotMc)) return dotMc;
        Path mc = instanceDir.resolve("minecraft");
        return Files.isDirectory(mc) ? mc : null;
    }

    public static DiscoveredSource peek(Path zipPath) {
        MigrationProgress.checkCancelled();
        if (zipPath == null || !Files.isRegularFile(zipPath)) return null;
        zipPath = zipPath.toAbsolutePath().normalize();
        try (ZipFile zip = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            ZipEntry manifest = zip.getEntry(SourceInfo.MANIFEST_ENTRY);
            if (manifest == null || manifest.isDirectory() || manifest.getSize() < 0
                    || manifest.getSize() > ZipDataSource.MAX_MANIFEST) {
                return null;
            }
            byte[] raw = ZipDataSource.readEntry(zip, manifest);
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            Map<String, Object> obj = MiniJson.asObject(MiniJson.parseMetadata(text));
            List<Object> items = obj == null ? null : MiniJson.asArray(obj.get("items"));
            if (obj == null || !(obj.get("formatVersion") instanceof Number)
                    || !"1".equals(obj.get("formatVersion").toString())
                    || items == null) {
                return null;
            }
            String src = MiniJson.asString(obj.get("sourceInstance"), "").trim();
            String packVer = MiniJson.asString(obj.get("modpackVersion"), "").trim();
            String at = MiniJson.asString(obj.get("exportedAt"), "").trim();
            String note = SourceInfo.normalizeNote(MiniJson.asString(obj.get("note"), ""));
            String modVer = MiniJson.asString(obj.get("modVersion"), "").trim();
            Map<SummaryGroup, Integer> counts = new EnumMap<>(SummaryGroup.class);
            Set<String> worldSet = new LinkedHashSet<>();
            for (Object entry : items) {
                Map<String, Object> row = MiniJson.asObject(entry);
                if (row == null) continue;
                String catName = MiniJson.asString(row.get("category"), "").trim();
                if (catName.isEmpty()) continue;
                try {
                    SummaryGroup group = MigrationItem.Category.valueOf(catName).summaryGroup();
                    counts.merge(group, 1, Integer::sum);
                    if (group == SummaryGroup.WORLD) {
                        String worldTitle = MiniJson.asString(row.get("summary"), "").trim();
                        if (worldTitle.isEmpty()) worldTitle = MiniJson.asString(row.get("key"), "").trim();
                        if (!worldTitle.isEmpty()) worldSet.add(worldTitle);
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
            int fileCount = 0;
            Map<String, Object> sha = MiniJson.asObject(obj.get("sha256"));
            if (sha != null) {
                fileCount = sha.size();
            } else {
                Enumeration<? extends ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    MigrationProgress.checkCancelled();
                    ZipEntry ze = en.nextElement();
                    if (!ze.isDirectory() && !SourceInfo.MANIFEST_ENTRY.equals(ze.getName())) {
                        fileCount++;
                    }
                }
            }
            return new DiscoveredSource(zipPath, true, zipPath.getFileName().toString(), zipPath.getParent().toString(),
                src, packVer, at, note, modVer, sizeSafe(zipPath), lastModifiedSafe(zipPath),
                counts.getOrDefault(SummaryGroup.PERSONAL, 0), counts.getOrDefault(SummaryGroup.MULTIPLAYER, 0),
                counts.getOrDefault(SummaryGroup.WORLD, 0), counts.getOrDefault(SummaryGroup.EXTRAS, 0),
                counts.getOrDefault(SummaryGroup.CUSTOM_CFG, 0), fileCount, new ArrayList<>(worldSet));
        } catch (MigrationProgress.CancelledException cancelled) {
            throw cancelled;
        } catch (java.io.InterruptedIOException cancelled) {
            Thread.currentThread().interrupt();
            throw new MigrationProgress.CancelledException();
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isSamePathSafe(Path a, Path b) {
        if (a == null || b == null) return false;
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
        }
    }

    private static long sizeSafe(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0L;
        }
    }

    private static long lastModifiedSafe(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }
}
