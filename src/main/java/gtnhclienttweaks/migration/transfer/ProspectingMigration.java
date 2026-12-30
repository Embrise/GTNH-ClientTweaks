package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.merge.Prospecting;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class ProspectingMigration implements NativeFeature {
    @Override public Category category() { return Category.VP_CLIENT; }

    @Override public void scan(Scan scan) {
        List<String> vpPlayers = scan.children("visualprospecting/client", category());
        for (String pUuid : vpPlayers) {
            MigrationProgress.checkCancelled();
            for (String worldDir : scan.children("visualprospecting/client/" + pUuid, category())) {
                MigrationProgress.checkCancelled();
                if (scan.vpServerDirs().contains(worldDir) || matchesAnySave(worldDir, scan.saveNames())) continue;
                MigrationItem item = buildVpItem(
                    scan,
                    "visualprospecting/client/" + pUuid + "/" + worldDir, worldDir, pUuid
                );
                if (item != null) scan.items().add(item);
            }
        }
    }

    @Override public Risk risk(Check check, MigrationItem item) throws IOException {
        if (!SourceInfo.normalizeUuid(item.prospecting().playerUuid()).equals(SourceInfo.normalizeUuid(check.player())))
            return Risk.VP_PLAYER;
        return check.compare(item, Risk.VP_CONFLICT, false, false);
    }

    @Override public void stage(ImportSession session, MigrationItem item, Set<String> identicalTiles) throws IOException {
        Path dstDir = session.targetRoot.resolve(item.sourceRelDir);
        for (String file : item.files()) {
            String fn = file.substring(item.sourceRelDir.length()+1);
            if (!fn.startsWith("DIM") || !fn.endsWith(".dat")) continue;
            MigrationProgress.report(session.progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeVp", item.category.tag(), fn));
            Path dstFile = session.backup.checkTarget(dstDir.resolve(fn));
            byte[] dstBytes = session.readTarget(dstFile);
            byte[] input;
            long modified;
            try (DataSource.OpenedFile observed = session.src.openObserved(file)) {
                input = observed.read();
                modified = observed.modified;
            }
            if (java.util.Arrays.equals(input, dstBytes)) continue;
            MergeResult res = Prospecting.mergeVpDim(input, dstBytes);
            if (res.warning != null) session.warnings.add(item.sourceKey + "/" + fn + ": " + res.warning);
            if (res.changed) {
                session.writeMerged(dstFile, dstBytes, res.data);
                if (dstBytes == null) session.backup.preserveAdditionDate(dstFile, modified, session.warnings);
            }
            session.addedVeins += res.addedCount;
            session.addedFluids += res.secondaryAddedCount;
        }
        session.estimate.advance();
    }

    private MigrationItem buildVpItem(Scan scan, String relDir, String worldDir, String playerUuid) {
        var cat = category();
        var coverage = scan.coverage();
        int dimCount = 0, veins = 0, fluids = 0;
        List<String> files = new ArrayList<>();
        for (String fn : scan.src().listChildren(relDir, path -> coverage.fileError(cat, path, Status.READ))) {
            if (fn.matches("DIM-?[0-9]+[.]dat")) {
                String path = relDir + "/" + fn;
                byte[] bytes = scan.read(path, cat);
                if (bytes == null) continue;
                try {
                    Prospecting.VpDimStats stats = Prospecting.inspectVpDim(bytes);
                    if (stats.version < 2 || stats.version > 3 || !fn.equals("DIM"+stats.dimId+".dat")) {
                        coverage.fileError(cat, path, Status.INVALID);
                        continue;
                    }
                    files.add(path);
                    dimCount++;
                    veins += stats.oreVeins;
                    fluids += stats.undergroundFluids;
                } catch (IOException invalid) {
                    coverage.fileError(cat, path, Status.INVALID);
                }
            }
        }
        if (dimCount == 0) return null;
        MigrationItem item = MigrationItem.prospecting(relDir, worldDir, playerUuid,
            L10n.tr("gtnhclienttweaks.migration.item.vp", dimCount, veins, fluids), veins == 0 && fluids == 0);
        item.files().addAll(files);
        return item;
    }

    private static boolean matchesAnySave(String worldDir, Set<String> saveNames) {
        if (worldDir == null || saveNames.isEmpty()) return false;
        for (String save : saveNames) {
            if (worldDir.equals(save) || worldDir.startsWith(save + "_")) return true;
        }
        return false;
    }

}
