package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.model.MigrationReport.Change;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.merge.NeiBookmarks;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class BookmarkMigration implements NativeFeature {
    @Override public Category category() { return Category.NEI_GLOBAL; }

    @Override public void scan(Scan scan) {
        for (String name : new String[]{"bookmarks.ini", "favorites.ini"}) {
            MigrationProgress.checkCancelled();
            String file = "saves/NEI/global/" + name;
            if (!scan.src().exists(file, p -> scan.coverage().fileError(Category.NEI_GLOBAL, p, Status.READ))) continue;
            int count = countNonCommentLines(scan.src(), file, scan.coverage());
            if (count == 0) continue;
            MigrationItem item = MigrationItem.simple(Category.NEI_GLOBAL, file,
                L10n.tr(name.equals("bookmarks.ini")
                    ? "gtnhclienttweaks.migration.item.neiBookmarks"
                    : "gtnhclienttweaks.migration.item.neiFavorites", count));
            item.files().add(file);
            scan.items().add(item);
        }
    }

    @Override public Risk risk(Check check, MigrationItem item) throws IOException {
        return check.compare(item, Risk.NEI_CONFLICT);
    }

    @Override public void stage(ImportSession session, MigrationItem item) throws IOException {
        MigrationProgress.report(session.progress, L10n.tr("gtnhclienttweaks.migration.progress.mergeNei"));
        for (String rel : item.files()) {
            boolean isBookmarks = rel.endsWith("bookmarks.ini");
            Path dst = session.backup.checkTarget(session.targetRoot.resolve(rel));
            byte[] dstBytes = session.readTarget(dst);
            byte[] original = session.src.readFile(rel);
            if (java.util.Arrays.equals(original, dstBytes)) continue;
            MergeResult res = isBookmarks
                ? NeiBookmarks.mergeNeiBookmarks(original, dstBytes)
                : NeiBookmarks.mergeNeiFavorites(original, dstBytes);
            if (res.changed) {
                session.writeMerged(dst, dstBytes, res.data);
            }
            session.count(Change.BOOKMARKS, res.addedCount);
        }
        session.estimate.advance();
    }

    private static int countNonCommentLines(DataSource src, String relPath, ScanCoverage coverage) {
        try {
            String text = new String(src.readFile(relPath), StandardCharsets.UTF_8);
            int c = 0;
            for (String line : text.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith(";")) c++;
            }
            return c;
        } catch (IOException e) {
            coverage.fileError(Category.NEI_GLOBAL, relPath, Status.READ);
            return 0;
        }
    }
}
