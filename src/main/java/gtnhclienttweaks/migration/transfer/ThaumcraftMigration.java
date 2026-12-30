package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.merge.ThaumcraftNodes;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class ThaumcraftMigration implements NativeFeature {
    @Override public Category category() { return Category.TC_NODES; }

    @Override public void scan(Scan scan) {
        for (String folder : scan.children("TCNodeTracker", category())) {
            MigrationProgress.checkCancelled();
            if (scan.saveNames().contains(folder) || folder.equals("sp_world")) continue;
            String jsonRel = "TCNodeTracker/" + folder + "/nodes.json";
            if (!scan.src().exists(jsonRel, p -> scan.coverage().fileError(Category.TC_NODES, p, Status.READ))) continue;
            byte[] bytes = scan.read(jsonRel, category());
            if (bytes == null) continue;
            int count = ThaumcraftNodes.countTcNodes(bytes);
            if (count < 0) {
                scan.coverage().fileError(Category.TC_NODES, jsonRel, Status.INVALID);
                continue;
            }
            MigrationItem tcItem = MigrationItem.nodes(
                "TCNodeTracker/" + folder, folder, L10n.tr("gtnhclienttweaks.migration.item.tcNodes", count), count == 0);
            tcItem.files().add(jsonRel);
            scan.items().add(tcItem);
        }
    }

    @Override public Risk risk(Check check, MigrationItem item) throws IOException {
        return Risk.TC_NODES;
    }

    @Override public void stage(ImportSession session, MigrationItem item, Set<String> identicalTiles) throws IOException {
        MigrationProgress.report(session.progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeTc", item.sourceKey));
        Path dstFile = session.backup.checkTarget(session.targetRoot.resolve(item.sourceRelDir).resolve("nodes.json"));
        byte[] dstBytes = session.readTarget(dstFile);
        MergeResult res = ThaumcraftNodes.mergeTcNodes(session.src.readFile(item.sourceRelDir + "/nodes.json"), dstBytes);
        if (res.warning != null) session.warnings.add(item.sourceKey + ": " + res.warning);
        if (res.changed) {
            session.writeMerged(dstFile, dstBytes, res.data);
        }
        session.addedNodes += res.addedCount;
        session.estimate.advance();
    }


}
