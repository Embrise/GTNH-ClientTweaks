package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.model.MigrationReport.Change;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.merge.JourneyMap;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class JourneyMapMigration implements NativeFeature {
    @Override public Category category() { return Category.JM_MP; }

    @Override public void scan(Scan scan) {
        for (String folder : scan.children("journeymap/data/mp", category())) {
            MigrationProgress.checkCancelled();
            MigrationItem item = buildJmItem(scan, "journeymap/data/mp/" + folder, folder);
            if (item != null) scan.items().add(item);
        }
    }

    @Override public Risk risk(Check check, MigrationItem item) throws IOException {
        if (check.observed() == null) throw DataSource.invalid();
        var world = item.journey().worldId() == null ? check.observed().attributes(check.target().resolve(item.sourceRelDir)) : null;
        boolean unknown = world != null && world.isDirectory();
        Risk conflict = unknown ? Risk.JM_UNKNOWN_WORLD : Risk.JM_CONFLICT;
        return ConflictPolicy.compareExisting(check, item, conflict, unknown, (path, size) -> {
            if (check.unchanged() != null && !item.hasRisk() && !check.src().isArchive()
                    && path.endsWith(".png") && size <= gtnhclienttweaks.codec.BoundedInput.MAX_BYTES)
                check.unchanged().add(path);
        });
    }

    @Override public void stage(ImportSession session, MigrationItem item) throws IOException {
        Path dstDir = session.targetRoot.resolve(item.sourceRelDir);
        Set<String> existingWaypointKeys = collectTargetWaypointKeys(session, dstDir.resolve("waypoints"));
        List<String> srcFiles = item.files();
        String prefix = item.sourceRelDir + "/";
        int idx = 0;
        for (String f : srcFiles) {
            idx++;
            // Preflight compared these bytes. Skip staging only; final verification reads them again.
            if (!f.startsWith(prefix) || session.unchanged.contains(f)) {
                session.advanceFile();
                continue;
            }
            String sub = f.substring(prefix.length());
            if (idx == 1 || idx % 40 == 0 || idx == srcFiles.size()) {
                MigrationProgress.report(session.progress, L10n.tr("gtnhclienttweaks.migration.progress.migrateJm",
                    item.category.tag(), idx, srcFiles.size()), idx - 1, srcFiles.size());
            }
            byte[] srcBytes;
            long modified;
            try (DataSource.OpenedFile observed = session.src.openObserved(f)) {
                srcBytes = observed.read();
                modified = observed.modified;
            }
            if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                String wpFileName = sub.substring("waypoints/".length());
                if (existingWaypointKeys.add(JourneyMap.waypointDedupKey(srcBytes, wpFileName))) {
                    Path dst = uniqueSibling(session, dstDir.resolve("waypoints"), wpFileName);
                    session.writeNew(dst, srcBytes, modified, Change.WAYPOINTS);
                }
            } else if (sub.endsWith(".png")) {
                Path dstFile = dstDir.resolve(sub);
                if (!session.writeNewIfAbsent(dstFile, srcBytes, modified, Change.TILES)) {
                    byte[] current = gtnhclienttweaks.codec.BoundedInput.read(session.checkTarget(dstFile));
                    if (!Arrays.equals(srcBytes, current)) {
                        byte[] merged = JourneyMap.mergeJmTilePng(srcBytes, current);
                        if (merged != null) session.writeMerged(dstFile, current, merged, Change.TILES);
                    }
                }
            }
            session.advanceFile();
        }
    }

    private MigrationItem buildJmItem(Scan scan, String relDir, String folder) {
        var cat = category();
        var coverage = scan.coverage();
        List<String> files = scan.src().listFilesRecursive(relDir, path -> coverage.fileError(cat, path, Status.READ));
        if (files.isEmpty() && scan.children(relDir, cat).isEmpty()) return null;
        List<String> valid = new ArrayList<>();
        Set<String> dims = new HashSet<>();
        int tiles = 0, waypoints = 0;
        String prefix = relDir + "/";
        for (String f : files) {
            MigrationProgress.checkCancelled();
            if (!f.startsWith(prefix)) continue;
            String sub = f.substring(prefix.length());
            if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                byte[] bytes = scan.read(f, cat);
                if (bytes == null) continue;
                try {
                    if (MiniJson.parse(new String(bytes, StandardCharsets.UTF_8)) instanceof java.util.Map) {
                        valid.add(f);
                        waypoints++;
                        continue;
                    }
                } catch (IllegalArgumentException invalid) {
                    // Report malformed JSON and non-object roots alike.
                }
                coverage.fileError(cat, f, Status.INVALID);
            } else if (sub.startsWith("DIM")) {
                int slash = sub.indexOf('/');
                if (slash > 0) dims.add(sub.substring(0, slash));
                if (sub.endsWith(".png")) {
                    valid.add(f);
                    tiles++;
                }
            }
        }
        if (valid.isEmpty() && files.stream().anyMatch(coverage.fileErrors(cat)::containsKey)) return null;
        MigrationItem item = MigrationItem.journey(relDir, folder, JourneyMap.extractJmWorldId(folder),
            L10n.tr("gtnhclienttweaks.migration.item.jm", dims.size(), waypoints, tiles), tiles == 0 && waypoints == 0);
        item.files().addAll(valid);
        return item;
    }

    private Set<String> collectTargetWaypointKeys(ImportSession session, Path waypointsDir) throws IOException {
        Set<String> keys = new HashSet<>();
        session.checkTarget(waypointsDir);
        if (Files.notExists(waypointsDir)) return keys;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(waypointsDir, "*.json")) {
            for (Path p : ds) {
                keys.add(JourneyMap.waypointDedupKey(gtnhclienttweaks.codec.BoundedInput.read(session.checkTarget(p)),
                    p.getFileName().toString()));
            }
        } catch (java.nio.file.DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        return keys;
    }

    private static Path uniqueSibling(ImportSession session, Path dir, String fileName) {
        Path p = dir.resolve(fileName);
        if (session.available(p)) return p;
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 2; i < 10000; i++) {
            Path cand = dir.resolve(stem + "_" + i + ext);
            if (session.available(cand)) return cand;
        }
        return dir.resolve(stem + "_" + System.currentTimeMillis() + ext);
    }
}
