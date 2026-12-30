package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.source.DataSource;
import java.nio.file.Path;
import java.io.IOException;
import java.util.List;
import java.util.Set;

/** The fixed native migration features. A feature owns its source observation, risk and writes. */
sealed interface NativeFeature permits ProspectingMigration, JourneyMapMigration,
        ThaumcraftMigration, BookmarkMigration, ServerMigration {
    List<NativeFeature> MULTIPLAYER = List.of(new ProspectingMigration(), new JourneyMapMigration(), new ThaumcraftMigration());
    List<NativeFeature> SETTINGS = List.of(new BookmarkMigration(), new ServerMigration());

    static NativeFeature forCategory(Category category) {
        for (NativeFeature feature : MULTIPLAYER) if (feature.category() == category) return feature;
        for (NativeFeature feature : SETTINGS) if (feature.category() == category) return feature;
        return null;
    }

    Category category();
    void scan(Scan scan);
    Risk risk(Check check, MigrationItem item) throws IOException;
    void stage(ImportSession session, MigrationItem item, Set<String> identicalTiles) throws IOException;

    record Scan(DataSource src, List<MigrationItem> items, Set<String> saveNames, Set<String> vpServerDirs,
                ScanCoverage coverage, SettingsSnapshot snapshot) {
        List<String> children(String dir, Category category) {
            return src.listDirectories(dir, path -> coverage.fileError(category, path, ScanCoverage.Status.READ));
        }
        byte[] read(String path, Category category) {
            try { return src.readFile(path); }
            catch (IOException failure) {
                coverage.fileError(category, path, ScanCoverage.Status.READ);
                return null;
            }
        }
    }

    record Check(DataSource src, Path target, String player, DataSource.PathObservation observed,
                 Set<String> identicalTiles) {
        Risk compare(MigrationItem item, Risk conflict, boolean unknownWorld, boolean tiles) throws IOException {
            return ConflictPolicy.compareExisting(this, item, conflict, unknownWorld, tiles);
        }
    }
}