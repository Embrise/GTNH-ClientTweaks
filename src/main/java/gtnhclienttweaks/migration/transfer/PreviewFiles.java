package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationData;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.source.TransferManifest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** File observations shared by preview, preflight and the last check before publication. */
final class PreviewFiles {
    final Mode mode;
    final Path game;
    final String baseline, player;
    final SettingsSnapshot settings = new SettingsSnapshot();
    private final String diskVersion, sourceVersion;
    private final List<Long> manifest;
    private final Map<String, List<Long>> stamps = new HashMap<>();

    PreviewFiles(Mode mode, DataSource src, Path game, String targetVersion, String uuid) throws IOException {
        player = SourceInfo.normalizeUuid(uuid);
        this.mode = mode;
        this.game = game.toAbsolutePath().normalize();
        sourceVersion = src.modpackVersion();
        diskVersion = importing() ? SourceInfo.detectModpackVersion(game, null) : sourceVersion;
        baseline = version(targetVersion);
        manifest = src.isArchive() ? src.fileStamp(TransferManifest.ENTRY) : null;
    }

    boolean importing() { return mode != Mode.EXPORT; }

    String version(String fallback) { return diskVersion.isEmpty() ? fallback : diskVersion; }

    void verifySource(DataSource src) throws IOException {
        if (src.isArchive() != (mode == Mode.ZIP)
                || !sourceVersion.equals(src.modpackVersion())
                || (manifest != null && !manifest.equals(src.fileStamp(TransferManifest.ENTRY)))) throw stale();
        if (!importing()) return;
        if (!diskVersion.equals(SourceInfo.detectModpackVersion(game, null))
                || (src.localRoot() != null && Files.isSameFile(game, src.localRoot()))) throw stale();
    }

    private static boolean compareBytes(MigrationItem item) {
        return item.data() instanceof MigrationData.Settings
            || item.data() instanceof MigrationData.PackSequence || item.data() instanceof MigrationData.Server;
    }

    void seal(DataSource src, List<MigrationItem> items) throws IOException {
        Set<String> seen = new HashSet<>();
        for (MigrationItem item : items) {
            if (item.world() != null) continue;
            for (String path : item.files()) {
                if (!seen.add(path)) continue;
                MigrationProgress.checkCancelled();
                if (!compareBytes(item)) stamps.put(path, src.observedFileStamp(path));
                else if (importing()) settings.target(game, path);
            }
        }
        settings.seal();
    }

    /** WorldSave separately verifies complete trees, companions and session locks. */
    void verify(DataSource src, List<MigrationItem> selected) throws IOException {
        Set<String> ordinary = new LinkedHashSet<>(), checked = new HashSet<>();
        for (MigrationItem item : selected) {
            if (item.world() != null) continue;
            for (String path : item.selectedFiles()) {
                MigrationProgress.checkCancelled();
                if (!compareBytes(item)) ordinary.add(path);
                else if (checked.add(path)) settings.verify(src, game, path, importing());
            }
        }
        if (!ordinary.isEmpty()) {
            for (var entry : src.freshStamps(ordinary).entrySet())
                if (!entry.getValue().equals(stamps.get(entry.getKey()))) throw stale();
        }
        if (importing()) ExtraFiles.verifyPackOrder(selected, game);
    }

    static IOException stale() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
    }
}
