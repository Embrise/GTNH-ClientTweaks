package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.model.MigrationData;

import gtnhclienttweaks.migration.model.SettingsReview;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One import transaction. All handlers stage into the same backup before commit. */
final class ImportSession {
    final DataSource src;
    final SettingsSnapshot snapshot;
    final List<MigrationItem> items;
    final Path targetRoot;
    final MigrationProgress.Listener progress;
    final BackupTransaction backup;
    final MigrationProgress.ImportEstimate estimate;
    private final List<String> importedWorlds = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();
    final Set<String> processed = new HashSet<>();
    private WorldTargets targets;
    int filesWritten;
    private int settingsFiles;
    int addedVeins, addedFluids, addedWaypoints, mergedTiles;
    int addedNodes, addedNeiLines, addedServers;

    ImportSession(DataSource src, List<MigrationItem> items, Path targetRoot,
                    MigrationProgress.Listener progress, BackupTransaction backup, SettingsSnapshot snapshot) {
        this.snapshot = snapshot;
        this.src = src;
        this.items = items;
        this.targetRoot = targetRoot;
        this.progress = progress;
        this.backup = backup;
        this.estimate = new MigrationProgress.ImportEstimate(progress, items);
    }

    MigrationReport run(String player, MigrationPreview.SourceCheck sourceCheck,
                        Set<String> identicalTiles) throws IOException {
        Map<MigrationItem.Category, List<String>> extras = new EnumMap<>(MigrationItem.Category.class);
        int itemsProcessed = 0, extraFiles = 0;

        for (MigrationItem item : items) {
            if (!item.selected()) continue;
            itemsProcessed++;
            reportKnownSkipped(item);
            if (item.data() instanceof MigrationData.Settings || item.data() instanceof MigrationData.PackSequence) {
                settings(item);
                estimate.advance();
                continue;
            }
            if (item.category.extra()) {
                extras.computeIfAbsent(item.category, k -> new ArrayList<>()).addAll(item.files());
                continue;
            }
            if (item.world() != null) world(item);
            else {
                NativeFeature feature = NativeFeature.forCategory(item.category);
                if (feature == null) throw new IllegalStateException("No migration implementation: " + item.category);
                feature.stage(this, item, identicalTiles);
            }
        }

        for (Map.Entry<MigrationItem.Category, List<String>> entry : extras.entrySet()) {
            extraFiles += ExtraFiles.copy(entry.getKey(), entry.getValue(), src, targetRoot, backup, warnings, progress, estimate);
        }
        MigrationProgress.importProgress(progress, L10n.tr("gtnhclienttweaks.migration.worker.recheckingImport"), 75);
        for (MigrationItem item : items) if (item.selected() && item.world() != null) WorldSave.verify(src, item.world());
        MigrationProgress.importProgress(progress, null, 78);
        for (String path : processed) snapshot.verify(src, targetRoot, path, true);
        ExtraFiles.verifyPackOrder(items, targetRoot);
        MigrationProgress.importProgress(progress, null, 80);
        sourceCheck.verify(src);
        MigrationProgress.importProgress(progress, null, 82);
        if (!ConflictPolicy.verify(src, items, targetRoot, player).containsAll(identicalTiles))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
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
        if (!(item.data() instanceof gtnhclienttweaks.migration.model.MigrationData.Settings)) return;
        item.settings().comparisons().forEach((path, preview) -> {
            if (!item.settings().reportsSkipped(path) || preview.skipped() == 0) return;
            boolean absent = preview.skippedSettings.values().stream().allMatch(
                reason -> reason == SettingsReview.SkipReason.TARGET_FILE_MISSING);
            warnings.add(L10n.tr(absent ? "gtnhclienttweaks.migration.personal.warnNoFile"
                : "gtnhclienttweaks.migration.personal.warnSkippedKeys", path, preview.skipped()));
        });
    }

    private void settings(MigrationItem item) throws IOException {
        boolean rules = item.category == MigrationItem.Category.CUSTOM_CFG;
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.importItem",
            rules ? item.sourceKey : item.category.tag()));
        for (String path : item.selectedFiles()) {
            if (!processed.add(path)) continue;
            byte[] before = snapshot.target(targetRoot, path);
            byte[] after = rules
                ? CustomConfigs.merge(item, before, warnings)
                : PersonalSettings.merge(path, before, warnings, items);
            if (after != null && !java.util.Arrays.equals(before, after)) {
                writeMerged(targetRoot.resolve(path), before, after);
                settingsFiles++;
            }
        }
    }

    void writeMerged(Path target, byte[] original, byte[] result) throws IOException {
        backup.writeMerged(target, original, result);
        filesWritten++;
    }

    byte[] readTarget(Path checked) throws IOException {
        return Files.isRegularFile(checked) ? gtnhclienttweaks.codec.BoundedInput.read(checked) : null;
    }

    private void world(MigrationItem item) throws IOException {
        if (targets == null) {
            targets = new WorldTargets(targetRoot);
            if (targets.unknownTargetIdentity)
                warnings.add(L10n.tr("gtnhclienttweaks.migration.world.unknownTargetIdentity"));
        }
        WorldTargets.Copy copy = targets.new Copy(item.world());
        filesWritten += copy.stage(src, backup, progress, estimate, warnings);
        importedWorlds.add(L10n.tr("gtnhclienttweaks.migration.world.added", copy.label, "saves/" + copy.folder));
    }

}
