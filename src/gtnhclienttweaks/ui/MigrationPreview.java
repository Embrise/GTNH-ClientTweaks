package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.DataSource;
import gtnhclienttweaks.migration.MigrationEngine;
import gtnhclienttweaks.migration.MigrationItem;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.ui.MigrationHome.Task;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** One worker result. Labels, selectable data and mod differences come from the same opened source. */
final class MigrationPreview {
    final DiscoveredSource source;
    final List<MigrationItem> items;
    final ModCheck mods;

    private MigrationPreview(DiscoveredSource source, List<MigrationItem> items, ModCheck mods) {
        this.source = source;
        this.items = items;
        this.mods = mods;
    }

    static MigrationPreview read(Task task, Path path, Path game, String uuid, String targetVersion,
                                 MigrationItem.ProgressListener listener) throws IOException {
        // The running game is already resolved. Only user-selected inputs can be launcher folders.
        Path actual = task == Task.EXPORT ? game.toAbsolutePath().normalize() : DataSource.resolveSourcePath(path);
        if (!Files.exists(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notFound"));
        if (task != Task.EXPORT && Files.isSameFile(game, actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.sameDir"));
        if (task == Task.ZIP && !Files.isRegularFile(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notZip"));
        if (task == Task.INSTANCE && !Files.isDirectory(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notDir"));
        try (DataSource src = DataSource.openResolved(actual)) {
            DiscoveredSource source = new DiscoveredSource(actual, task == Task.ZIP, src.displayName(),
                src.subtitle(), src.sourceInstance(), src.modpackVersion(), src.exportedAt(), src.sourceNote(),
                src.sourceModVersion(), task == Task.ZIP ? Files.size(actual) : 0L, 0L);
            List<MigrationItem> list = MigrationEngine.scanSource(src, game, uuid, listener);
            list.removeIf(it -> it.empty);
            ModCheck check = null;
            if (task != Task.EXPORT) {
                listener.onProgress(L10n.tr("gtnhclienttweaks.mods.scanning"));
                check = ModCheck.compare(src, actual, game, targetVersion, listener);
            }
            return new MigrationPreview(source, list, check);
        }
    }
}
