package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

/** Lightweight archive listings for this instance and its siblings. Full validation happens on import. */
public final class ArchiveDiscovery {
    private ArchiveDiscovery() {}

    public static List<DiscoveredSource> find(Path current, MigrationProgress.Listener progress) {
        current = current.toAbsolutePath().normalize();
        Path currentInstance = current.getParent();
        Path instancesRoot = currentInstance != null ? currentInstance.getParent() : null;

        Set<Path> exportDirs = new LinkedHashSet<>();
        exportDirs.add(ClientTweaksPaths.packages(current));
        if (instancesRoot != null && Files.isDirectory(instancesRoot)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(instancesRoot)) {
                for (Path candidate : ds) {
                    MigrationProgress.checkCancelled();
                    if (!Files.isDirectory(candidate) || isSamePathSafe(candidate, currentInstance)) continue;
                    Path mcDir = findInstanceMcDir(candidate);
                    if (mcDir != null) exportDirs.add(ClientTweaksPaths.packages(mcDir));
                }
            } catch (IOException ignored) {}
        }
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingZips"));
        List<DiscoveredSource> zips = new ArrayList<>();
        Set<Path> seenZips = new HashSet<>();
        for (Path exportDir : exportDirs) collectZips(exportDir, seenZips, zips);
        // Canonical local date/time strings sort in chronological order.
        zips.sort(Comparator.comparing((DiscoveredSource zip) -> zip.exportedAt).reversed());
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
                    if (source != null) out.add(source);
                }
            }
        } catch (IOException ignored) {
        }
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
            ArchiveManifest manifest = ArchiveManifest.read(zip);
            Map<SummaryGroup, Integer> counts = new EnumMap<>(SummaryGroup.class);
            List<String> worlds = new ArrayList<>();
            for (var item : manifest.items) {
                SummaryGroup group = item.category().summaryGroup();
                counts.merge(group, 1, Integer::sum);
                if (group == SummaryGroup.WORLD) worlds.add(item.world());
            }
            return new DiscoveredSource(zipPath, true, zipPath.getFileName().toString(), zipPath.getParent().toString(),
                manifest.sourceInstance, manifest.modpackVersion, manifest.exportedAt, manifest.note, manifest.modVersion,
                sizeSafe(zipPath), lastModifiedSafe(zipPath),
                counts.getOrDefault(SummaryGroup.PERSONAL, 0), counts.getOrDefault(SummaryGroup.MULTIPLAYER, 0),
                counts.getOrDefault(SummaryGroup.WORLD, 0), counts.getOrDefault(SummaryGroup.EXTRAS, 0),
                counts.getOrDefault(SummaryGroup.CUSTOM_CFG, 0), manifest.files.size(), worlds);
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
