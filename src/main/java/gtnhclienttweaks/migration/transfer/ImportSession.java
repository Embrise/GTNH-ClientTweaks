package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.MigrationProgress.ImportStage;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.model.MigrationData;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationReport.Change;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.SettingsReview;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.ByteArrayInputStream;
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
    private final PreviewFiles files;
    final List<MigrationItem> items;
    final Path targetRoot;
    final MigrationProgress.Listener progress;
    private final BackupTransaction backup;
    private final MigrationProgress.ImportEstimate estimate;
    private final List<String> importedWorlds = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    final Set<String> unchanged;
    private final Set<String> processed = new HashSet<>();
    private WorldTargets targets;
    private int filesWritten;
    private final Map<Change, Integer> changes = new EnumMap<>(Change.class);

    void count(Change type, int amount) {
        if (amount > 0) changes.merge(type, amount, Integer::sum);
    }

    ImportSession(DataSource src, List<MigrationItem> items, MigrationProgress.Listener progress,
                  BackupTransaction backup, PreviewFiles files, Set<String> unchanged) {
        this.unchanged = unchanged;
        this.files = files;
        this.snapshot = files.settings;
        this.src = src;
        this.items = items;
        this.targetRoot = files.game;
        this.progress = progress;
        this.backup = backup;
        this.estimate = new MigrationProgress.ImportEstimate(progress, preparationUnits(items));
    }

    private static long preparationUnits(List<MigrationItem> items) {
        long units = 0;
        for (MigrationItem item : items) if (item.selected()) {
            units += item.world() != null ? item.world().payloadSize()
                : item.category.extra() || item.category == MigrationItem.Category.JM_MP ? item.files().size() : 1;
        }
        return units;
    }

    void advanceFile() { estimate.advance(); }

    boolean firstVisit(String path) { return processed.add(path); }

    void warn(String label, String warning) {
        if (warning != null) warnings.add(label + ": " + warning);
    }

    MigrationReport run() throws IOException {
        Map<MigrationItem.Category, List<String>> extras = new EnumMap<>(MigrationItem.Category.class);
        int extraFiles = 0;

        for (MigrationItem item : items) {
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
                feature.stage(this, item);
                if (item.category != MigrationItem.Category.JM_MP) estimate.advance();
            }
        }

        for (Map.Entry<MigrationItem.Category, List<String>> entry : extras.entrySet()) {
            extraFiles += ExtraFiles.copy(entry.getKey(), entry.getValue(), src, targetRoot, backup, warnings, progress, estimate);
        }
        ImportStage.VERIFY_WORLDS.report(progress, L10n.tr("gtnhclienttweaks.migration.worker.recheckingImport"));
        for (MigrationItem item : items) if (item.world() != null) WorldSave.verify(src, item.world());
        ImportStage.VERIFY_CONFLICTS.report(progress, null);
        if (!ConflictPolicy.verify(src, items, targetRoot, files.player).containsAll(unchanged))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
        ImportStage.VERIFY_FILES.report(progress, null);
        files.verify(src, items);
        backup.commit(progress, targets == null ? null : () -> targets.verifyIdentities(targetRoot));
        count(Change.EXTRAS, extraFiles);
        return new MigrationReport(filesWritten + extraFiles, backup.dir, changes, warnings, importedWorlds);
    }

    /** Preserve the known warnings even though read-only observations are never applied. */
    private void reportKnownSkipped(MigrationItem item) {
        if (!(item.data() instanceof MigrationData.Settings)) return;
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
            if (!firstVisit(path)) continue;
            byte[] before = snapshot.target(targetRoot, path);
            byte[] after = rules
                ? CustomConfigs.merge(item, before, warnings)
                : PersonalSettings.merge(path, before, warnings, items);
            if (after != null && !java.util.Arrays.equals(before, after)) {
                writeMerged(targetRoot.resolve(path), before, after, Change.SETTINGS);
            }
        }
    }

    void writeMerged(Path target, byte[] original, byte[] result, Change type) throws IOException {
        backup.writeMerged(target, original, result);
        recordWrite(target, 0, type, 1);
    }

    void writeMerged(Path target, byte[] original, MergeResult result, Change type) throws IOException {
        writeMerged(target, original, result, type, 0);
    }

    void writeMerged(Path target, byte[] original, MergeResult result, Change type, long modified) throws IOException {
        if (!result.changed) return;
        backup.writeMerged(target, original, result.data);
        recordWrite(target, original == null ? modified : 0, type, result.addedCount);
    }

    void writeNew(Path target, byte[] bytes, long modified, Change type) throws IOException {
        backup.writeNew(target, new ByteArrayInputStream(bytes));
        recordWrite(target, modified, type, 1);
    }

    boolean writeNewIfAbsent(Path target, byte[] bytes, long modified, Change type) throws IOException {
        if (!backup.writeNewIfAbsent(target, new ByteArrayInputStream(bytes))) return false;
        recordWrite(target, modified, type, 1);
        return true;
    }

    private void recordWrite(Path target, long additionDate, Change type, int amount) throws IOException {
        if (additionDate > 0) backup.preserveAdditionDate(target, additionDate, warnings);
        filesWritten++;
        count(type, amount);
    }

    boolean available(Path target) {
        return !Files.exists(target) && !backup.reserved(target);
    }

    Path checkTarget(Path path) throws IOException { return backup.checkTarget(path); }

    byte[] readTarget(Path path) throws IOException {
        Path checked = checkTarget(path);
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
