package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.merge.*;
import gtnhclienttweaks.migration.merge.JourneyMap;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.merge.NeiBookmarks;
import gtnhclienttweaks.migration.merge.Prospecting;
import gtnhclienttweaks.migration.merge.ServerList;
import gtnhclienttweaks.migration.merge.ThaumcraftNodes;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One import transaction. All handlers stage into the same backup before commit. */
final class ImportSession {
    private final DataSource src;
    private final SettingsSnapshot snapshot;
    private final List<MigrationItem> items;
    private final Path targetRoot;
    private final MigrationItem.ProgressListener progress;
    private final BackupTransaction backup;
    private final MigrationProgress.ImportEstimate estimate;
    private final List<String> importedWorlds = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private final Set<String> processed = new HashSet<>();
    private WorldTargets targets;
    private int filesWritten, settingsFiles;
    private int addedVeins, addedFluids, addedWaypoints, mergedTiles;
    private int addedNodes, addedNeiLines, addedServers;

    ImportSession(DataSource src, List<MigrationItem> items, Path targetRoot,
                    MigrationItem.ProgressListener progress, BackupTransaction backup, SettingsSnapshot snapshot) {
        this.snapshot = snapshot;
        this.src = src;
        this.items = items;
        this.targetRoot = targetRoot;
        this.progress = progress;
        this.backup = backup;
        this.estimate = new MigrationProgress.ImportEstimate(progress, items);
    }

    MigrationReport run(Set<MigrationItem.Category> chosen, String player, MigrationPreview.SourceCheck sourceCheck) throws IOException {
        Set<String> availablePacks = Collections.emptySet();
        for (MigrationItem order : items) {
            if (!order.selected() || order.category != MigrationItem.Category.PACK_ORDER) continue;
            Set<String> existing = snapshot.reviewed() ? order.targetExistingPacks : ExtraFiles.listPackNames(targetRoot);
            availablePacks = ExtraFiles.availablePacks(existing, items);
            break;
        }
        Map<MigrationItem.Category, List<String>> extras = new EnumMap<>(MigrationItem.Category.class);
        int itemsProcessed = 0, extraFiles = 0;

        for (MigrationItem item : items) {
            if (!item.selected()) continue;
            itemsProcessed++;
            reportKnownSkipped(item);
            if (item.category.personal() || item.category == MigrationItem.Category.PACK_ORDER) {
                preferences(item, chosen, availablePacks);
                estimate.advance();
                continue;
            }
            if (item.category.extra()) {
                extras.computeIfAbsent(item.category, k -> new ArrayList<>()).addAll(item.files);
                continue;
            }
            switch (item.category) {
                case WORLD: world(item); break;
                case VP_CLIENT: prospecting(item); break;
                case JM_MP: journeyMap(item); break;
                case TC_NODES: nodes(item); break;
                case NEI_GLOBAL: nei(item); break;
                case SERVERS_DAT: servers(); break;
                case CUSTOM_CFG: customConfig(item); break;
            }
            if (item.category != MigrationItem.Category.WORLD && item.category != MigrationItem.Category.JM_MP)
                estimate.advance();
        }

        for (Map.Entry<MigrationItem.Category, List<String>> entry : extras.entrySet()) {
            extraFiles += ExtraFiles.copy(entry.getKey(), entry.getValue(), src, targetRoot, backup, warnings, progress, estimate);
        }
        MigrationProgress.importProgress(progress, L10n.tr("gtnhclienttweaks.migration.worker.recheckingImport"), 75);
        for (MigrationItem item : items) if (item.selected() && item.world() != null) WorldSave.verify(src, item.world());
        MigrationProgress.importProgress(progress, null, 78);
        for (String path : processed) snapshot.verify(src, targetRoot, path, true);
        if (snapshot.reviewed()) ExtraFiles.verifyPackOrder(items, targetRoot);
        MigrationProgress.importProgress(progress, null, 80);
        sourceCheck.verify(src);
        MigrationProgress.importProgress(progress, null, 82);
        ConflictPolicy.verify(src, items, targetRoot, player);
        MigrationProgress.importProgress(progress, null, 85);
        backup.commit(progress, targets == null ? null : () -> targets.verifyIdentities(targetRoot));
        return new MigrationReport(
            itemsProcessed, filesWritten + extraFiles, settingsFiles, extraFiles, addedVeins, addedFluids,
            addedWaypoints, mergedTiles, addedNodes, addedNeiLines, addedServers,
            backup.dir, null, warnings, importedWorlds
        );
    }

    /** Preserve the known warnings even though read-only observations are never applied. */
    private void reportKnownSkipped(MigrationItem item) {
        item.filePreviews.forEach((path, preview) -> {
            if (!item.reportsSkipped(path) || preview.skipped() == 0) return;
            boolean absent = preview.skippedSettings.values().stream().allMatch(
                reason -> reason == MigrationItem.SkipReason.TARGET_FILE_MISSING);
            warnings.add(L10n.tr(absent ? "gtnhclienttweaks.migration.personal.warnNoFile"
                : "gtnhclienttweaks.migration.personal.warnSkippedKeys", path, preview.skipped()));
        });
    }

    private void preferences(MigrationItem item, Set<MigrationItem.Category> chosen,
                             Set<String> availablePacks) throws IOException {
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.importItem", item.category.tag()));
        for (String path : item.selectedFiles()) {
            if (!processed.add(path)) continue;
            Path file = targetRoot.resolve(path);
            byte[] before = snapshot.target(targetRoot, path);
            byte[] after = PersonalSettings.merge(path, snapshot.source(src, path), before, chosen, availablePacks,
                warnings, src.modpackVersion(), items);
            if (after != null && !java.util.Arrays.equals(before, after)) {
                backup.writeMerged(file, before, after);
                settingsFiles++;
                filesWritten++;
            }
        }
    }

    private void customConfig(MigrationItem item) throws IOException {
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.importItem", item.sourceKey));
        for (String path : item.selectedFiles()) {
            if (!processed.add(path)) continue;
            Path file = targetRoot.resolve(path);
            byte[] before = snapshot.target(targetRoot, path);
            byte[] after = CustomConfigs.merge(item, snapshot.source(src, path), before, warnings, src.modpackVersion());
            if (after != null && !java.util.Arrays.equals(before, after)) {
                backup.writeMerged(file, before, after);
                settingsFiles++;
                filesWritten++;
            }
        }
    }

    private void world(MigrationItem item) throws IOException {
        if (targets == null) {
            targets = new WorldTargets(targetRoot);
            if (targets.unknownTargetIdentity)
                warnings.add(L10n.tr("gtnhclienttweaks.migration.world.unknownTargetIdentity"));
        }
        WorldTargets.Copy copy = targets.new Copy(item.world());
        filesWritten += copy.stage(src, backup, progress, estimate);
        importedWorlds.add(L10n.tr("gtnhclienttweaks.migration.world.added", copy.label, "saves/" + copy.folder));
    }

    private void prospecting(MigrationItem item) throws IOException {
        Path dstDir = targetRoot.resolve(item.sourceRelDir);
        for (String file : item.files) {
            String fn = file.substring(item.sourceRelDir.length()+1);
            if (!fn.startsWith("DIM") || !fn.endsWith(".dat")) continue;
            MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeVp", item.category.tag(), fn));
            Path dstFile = DataSource.checkedPath(targetRoot, dstDir.resolve(fn));
            byte[] dstBytes = Files.isRegularFile(dstFile) ? gtnhclienttweaks.codec.BoundedInput.read(dstFile) : null;
            byte[] input;
            long modified;
            try (DataSource.OpenedFile observed = src.openObserved(file)) {
                input = observed.read();
                modified = observed.modified;
            }
            if (java.util.Arrays.equals(input, dstBytes)) continue;
            MergeResult res = Prospecting.mergeVpDim(input, dstBytes);
            if (res.warning != null) warnings.add(item.displayName + "/" + fn + ": " + res.warning);
            if (res.changed) {
                backup.writeMerged(dstFile, dstBytes, res.data);
                if (dstBytes == null) preserveDate(modified, backup.staged(dstFile), warnings);
                filesWritten++;
            }
            addedVeins += res.addedCount;
            addedFluids += res.secondaryAddedCount;
        }
    }

    private void journeyMap(MigrationItem item) throws IOException {
        Path dstDir = targetRoot.resolve(item.sourceRelDir);
        Set<String> existingWaypointKeys = collectTargetWaypointKeys(dstDir.resolve("waypoints"));
        List<String> srcFiles = item.files;
        String prefix = item.sourceRelDir + "/";
        int idx = 0;
        for (String f : srcFiles) {
            idx++;
            if (!f.startsWith(prefix)) {
                estimate.advance();
                continue;
            }
            String sub = f.substring(prefix.length());
            if (idx == 1 || idx % 40 == 0 || idx == srcFiles.size()) {
                MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.migrateJm",
                    item.category.tag(), idx, srcFiles.size()), idx - 1, srcFiles.size());
            }
            byte[] srcBytes;
            long modified;
            try (DataSource.OpenedFile observed = src.openObserved(f)) {
                srcBytes = observed.read();
                modified = observed.modified;
            }
            if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                String wpFileName = sub.substring("waypoints/".length());
                if (existingWaypointKeys.add(JourneyMap.waypointDedupKey(srcBytes, wpFileName))) {
                    Path dst = uniqueSibling(backup, dstDir.resolve("waypoints"), wpFileName);
                    backup.writeNew(dst, new java.io.ByteArrayInputStream(srcBytes));
                    preserveDate(modified, backup.staged(dst), warnings);
                    filesWritten++;
                    addedWaypoints++;
                }
            } else if (sub.endsWith(".png")) {
                Path dstFile = dstDir.resolve(sub);
                if (backup.writeNewIfAbsent(dstFile, new java.io.ByteArrayInputStream(srcBytes))) {
                    preserveDate(modified, backup.staged(dstFile), warnings);
                    filesWritten++;
                    mergedTiles++;
                } else {
                    byte[] current = gtnhclienttweaks.codec.BoundedInput.read(DataSource.checkedPath(targetRoot, dstFile));
                    if (java.util.Arrays.equals(srcBytes, current)) {
                        estimate.advance();
                        continue;
                    }
                    byte[] merged = JourneyMap.mergeJmTilePng(srcBytes, current);
                    if (merged != null) {
                        backup.writeMerged(dstFile, current, merged);
                        filesWritten++;
                        mergedTiles++;
                    }
                }
            }
            estimate.advance();
        }
    }

    private void nodes(MigrationItem item) throws IOException {
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeTc", item.displayName));
        Path dstFile = DataSource.checkedPath(targetRoot, targetRoot.resolve(item.sourceRelDir).resolve("nodes.json"));
        byte[] dstBytes = Files.isRegularFile(dstFile) ? gtnhclienttweaks.codec.BoundedInput.read(dstFile) : null;
        MergeResult res = ThaumcraftNodes.mergeTcNodes(src.readFile(item.sourceRelDir + "/nodes.json"), dstBytes);
        if (res.warning != null) warnings.add(item.displayName + ": " + res.warning);
        if (res.changed) {
            backup.writeMerged(dstFile, dstBytes, res.data);
            filesWritten++;
        }
        addedNodes += res.addedCount;
    }

    private void nei(MigrationItem item) throws IOException {
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeNei"));
        for (String rel : item.files) {
            boolean isBookmarks = rel.endsWith("bookmarks.ini");
            Path dst = DataSource.checkedPath(targetRoot, targetRoot.resolve(rel));
            byte[] dstBytes = Files.isRegularFile(dst) ? gtnhclienttweaks.codec.BoundedInput.read(dst) : null;
            byte[] original = src.readFile(rel);
            if (java.util.Arrays.equals(original, dstBytes)) continue;
            MergeResult res = isBookmarks
                ? NeiBookmarks.mergeNeiBookmarks(original, dstBytes)
                : NeiBookmarks.mergeNeiFavorites(original, dstBytes);
            if (res.changed) {
                backup.writeMerged(dst, dstBytes, res.data);
                filesWritten++;
            }
            addedNeiLines += res.addedCount;
        }
    }

    private void servers() throws IOException {
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeServers"));
        if (!processed.add("servers.dat")) return;
        Path dst = targetRoot.resolve("servers.dat");
        byte[] dstBytes = snapshot.target(targetRoot, "servers.dat");
        MergeResult res = ServerList.mergeServersDat(ConflictPolicy.servers(snapshot.source(src, "servers.dat"), items), dstBytes);
        if (res.changed) {
            backup.writeMerged(dst, dstBytes, res.data);
            filesWritten++;
        }
        addedServers += res.addedCount;
    }

    // Only new exploration files keep the source date. A real merge is a new revision.
    private static void preserveDate(long modified, Path dst, List<String> warnings) {
        if (modified <= 0) return;
        try {
            Files.setLastModifiedTime(dst, java.nio.file.attribute.FileTime.fromMillis(modified));
        } catch (IOException | UnsupportedOperationException ex) {
            String note = L10n.tr("gtnhclienttweaks.migration.warn.preserveDate");
            if (!warnings.contains(note)) warnings.add(note);
        }
    }

    private Set<String> collectTargetWaypointKeys(Path waypointsDir) throws IOException {
        Set<String> keys = new HashSet<>();
        DataSource.checkedPath(targetRoot, waypointsDir);
        if (Files.notExists(waypointsDir)) return keys;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(waypointsDir, "*.json")) {
            for (Path p : ds) {
                DataSource.checkedPath(targetRoot, p);
                keys.add(JourneyMap.waypointDedupKey(gtnhclienttweaks.codec.BoundedInput.read(p), p.getFileName().toString()));
            }
        } catch (java.nio.file.DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        return keys;
    }

    private static Path uniqueSibling(BackupTransaction backup, Path dir, String fileName) {
        Path p = dir.resolve(fileName);
        if (!Files.exists(p) && !backup.reserved(p)) return p;
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 2; i < 10000; i++) {
            Path cand = dir.resolve(stem + "_" + i + ext);
            if (!Files.exists(cand) && !backup.reserved(cand)) return cand;
        }
        return dir.resolve(stem + "_" + System.currentTimeMillis() + ext);
    }
}
