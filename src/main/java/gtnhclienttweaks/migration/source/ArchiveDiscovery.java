package gtnhclienttweaks.migration.source;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipFile;

/** Lightweight archive listings for this instance and its siblings. Full validation happens on import. */
public final class ArchiveDiscovery {
    private ArchiveDiscovery() {}

    public static List<DiscoveredSource> find(Path current, MigrationProgress.Listener progress) {
        current = current.toAbsolutePath().normalize();
        Path currentInstance = current.getParent();
        Path instancesRoot = currentInstance != null ? currentInstance.getParent() : null;

        Set<Path> instances = new LinkedHashSet<>();
        instances.add(current);
        if (instancesRoot != null && Files.isDirectory(instancesRoot)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(instancesRoot)) {
                for (Path candidate : ds) {
                    MigrationProgress.checkCancelled();
                    if (!Files.isDirectory(candidate) || isSamePathSafe(candidate, currentInstance)) continue;
                    Path mcDir = findInstanceMcDir(candidate);
                    if (mcDir != null) instances.add(mcDir);
                }
            } catch (IOException ignored) {}
        }
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.findingZips"));
        List<DiscoveredSource> zips = new ArrayList<>();
        Set<Path> seenZips = new HashSet<>();
        for (Path game : instances) {
            collectZips(ClientTweaksPaths.packages(game), seenZips, zips);
            LegacyArchive.discover(game, seenZips, zips);
        }
        zips.sort(Comparator.comparing((DiscoveredSource zip) -> zip.exportedAt)
            .thenComparingLong(zip -> zip.lastModified).reversed());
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
                    out.add(source != null ? source : DiscoveredSource.archive(norm, "", "", "", "", "",
                        sizeSafe(norm), lastModifiedSafe(norm), java.util.Map.of(), 0, List.of()));
                }
            }
        } catch (IOException ignored) {}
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
            return TransferManifest.read(zip, zipPath).source;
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
