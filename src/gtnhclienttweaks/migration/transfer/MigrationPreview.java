package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.MigrationProgress;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One worker result. Labels, selectable data and mod differences come from the same opened source. */
public final class MigrationPreview {
    public enum Mode { INSTANCE, ZIP, EXPORT }

    public final DiscoveredSource source;
    public final List<MigrationItem> items;
    public final ModCheck mods;
    public final ScanCoverage coverage;

    private final Map<String,String> stamps = new HashMap<>();

    // WorldSave verifies its own trees and session locks. Hash settings even on coarse timestamp filesystems.
    private void checkFiles(DataSource src, Path game, boolean verify) throws IOException {
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (MigrationItem item : items) {
            if ((verify && !item.selected) || item.category == MigrationItem.Category.WORLD) continue;
            boolean settings = item.category.personal() || item.category == MigrationItem.Category.CUSTOM_CFG
                || item.category == MigrationItem.Category.PACK_ORDER || item.category == MigrationItem.Category.SERVERS_DAT;
            for (String path : item.files) {
                if (!seen.add(path)) continue;
                MigrationProgress.checkCancelled();
                String stamp;
                if (settings) {
                    if (verify && !src.exists(path)) throw stale();
                    stamp = Sha256.toHex(Sha256.sha256Digest().digest(src.readFile(path)));
                    Path target = game.resolve(path);
                    if (mods != null && Files.isRegularFile(target)) stamp += Sha256.computeSha256(target);
                } else {
                    stamp = src.exists(path) + ":" + src.size(path) + ":" + src.lastModified(path);
                }
                if (!verify) stamps.put(path, stamp);
                else if (!stamp.equals(stamps.get(path))) throw stale();
            }
        }
    }

    private static IOException stale() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
    }

    public void verify(DataSource src, Path game, String version, MigrationItem.ProgressListener listener) throws IOException {
        if (!source.modpackVersion.equals(src.modpackVersion())) throw stale();
        if (mods != null && items.stream().anyMatch(i -> i.selected && i.category == MigrationItem.Category.WORLD)
                && !mods.sameInventory(ModCheck.compare(src, source.path, game, version, listener))) throw stale();
        checkFiles(src, game, true);
    }

    public MigrationReport importInto(Path game, String uuid, String version, MigrationPlan plan,
                               MigrationItem.ProgressListener listener) throws IOException {
        try (DataSource src = DataSource.openResolved(source.path)) {
            verify(src, game, version, listener);
            return MigrationEngine.executeImport(src, plan.selected, game, uuid, listener);
        }
    }

    public MigrationReport exportTo(Path game, Path zip, boolean overwrite, String instance, String version,
                             String note, MigrationPlan plan, MigrationItem.ProgressListener listener) throws IOException {
        try (DataSource src = DataSource.openResolved(game)) {
            verify(src, game, version, listener);
        }
        return MigrationEngine.executeExport(game, plan.selected, zip, instance, version, note,
            overwrite, listener, plan.shareMods);
    }

    private MigrationPreview(DiscoveredSource source, List<MigrationItem> items, ModCheck mods,
                             ScanCoverage coverage) {
        this.coverage = coverage;
        this.source = source;
        this.items = items;
        this.mods = mods;
    }

    public static MigrationPreview read(Mode task, Path path, Path game, String uuid, String targetVersion,
                                 MigrationItem.ProgressListener listener) throws IOException {
        // The running game is already resolved. Only user-selected inputs can be launcher folders.
        Path actual = task == Mode.EXPORT ? game.toAbsolutePath().normalize() : DataSource.resolveSourcePath(path);
        if (!Files.exists(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notFound"));
        if (task != Mode.EXPORT && Files.isSameFile(game, actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.sameDir"));
        if (task == Mode.ZIP && !Files.isRegularFile(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notZip"));
        if (task == Mode.INSTANCE && !Files.isDirectory(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notDir"));
        try (DataSource src = DataSource.openResolved(actual)) {
            DiscoveredSource source = new DiscoveredSource(actual, task == Mode.ZIP, src.displayName(),
                src.subtitle(), src.sourceInstance(), src.modpackVersion(), src.exportedAt(), src.sourceNote(),
                src.sourceModVersion(), task == Mode.ZIP ? Files.size(actual) : 0L, 0L);
            ScanCoverage coverage = new ScanCoverage();
            List<MigrationItem> list = MigrationEngine.scanSource(src, game, uuid, listener, coverage);
            // Keep read-only observations out of presets, totals and the execution plan.
            list.removeIf(item -> !coverage.selectable(item));
            ModCheck check = null;
            if (task != Mode.EXPORT) {
                listener.onProgress(L10n.tr("gtnhclienttweaks.mods.scanning"));
                check = ModCheck.compare(src, actual, game, targetVersion, listener);
            }
            MigrationPreview result = new MigrationPreview(source, list, check, coverage);
            result.checkFiles(src, game, false);
            return result;
        }
    }
}
