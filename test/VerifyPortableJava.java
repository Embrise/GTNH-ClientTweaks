import gtnhclienttweaks.migration.source.VerifyPathObservation;
import gtnhclienttweaks.migration.source.VerifyPreviewWalkSafety;
import java.nio.file.Paths;
import gtnhclienttweaks.ui.migration.*;

/** Real core and selected migration UI, without Forge, ASM, or a real game. */
public final class VerifyPortableJava {
    private interface Test { void run() throws Exception; }

    private static void test(String label, Test action) throws Exception {
        long start = System.nanoTime();
        action.run();
        System.out.printf(java.util.Locale.ROOT, "%s passed (%.3fs)%n", label, (System.nanoTime() - start) / 1e9);
    }

    public static void main(String[] args) throws Exception {
        boolean quick = args.length == 2 && "--quick".equals(args[1]);
        test("Version and independent update filenames", () -> VerifyVersionCases.run(Paths.get(args[0])));
        migrationChecks(quick);
        test("Update file publication and rollback", VerifyUpdateFileSafety::run);
        test("UI tree state", VerifyTreeState::run);
        test("UI detail consistency", VerifyDetailConsistency::run);
        test("UI settings presentation", VerifySettingPresentation::run);
        test("UI file settings", VerifyFileSettingView::run);
        test("UI compare table", VerifyCompareTable::run);
        test("UI explicit reading", VerifyExplicitReading::run);
        test("UI observation help", VerifyObservationHelp::run);
        test("UI import confirmation layout", VerifyImportReviewLayout::run);
        System.out.println("VerifyPortableJava: selected core and UI tests passed (not full product/Forge verification)");
    }

    /** Shared synthetic migration regressions; Gradle runs them once via verifyCore. */
    static void migrationChecks(boolean quick) throws Exception {
        test("Backup ownership and rollback", VerifyBackupOwnership::run);
        test("Destination world identity", VerifyWorldTargetIdentity::run);
        test("Reviewed transfer guards", VerifyTransferGuards::run);
        test("Archive boundaries", VerifyArchiveBoundaries::run);
        test("Native input boundaries", VerifyNativeBoundaries::run);
        test("Input budgets", VerifyInputBudgets::run);
        test("Migration selection and permissions", VerifyMigrationSelection::run);
        test("Mod inventory and world risk", () -> VerifyModRiskCoverage.run(VerifyModMetadataRows::targetOnlyDisabled));
        test("Preview walk safety", VerifyPreviewWalkSafety::run);
        if (quick) {
            System.out.println("QUICK: not running 2,800/20,000-file metadata or batch backup/restore budget groups.");
        } else {
            test("Metadata and 2,800/20,000-file budgets", VerifyPathObservation::run);
            test("Batch backup and restore budgets", VerifyBackupPathPerformance::run);
        }
        test("Transfer metadata budget", VerifyTransferMetadataPerformance::run);
        test("Commit progress", VerifyCommitProgress::run);
        test("Import estimate", VerifyImportEstimate::run);
        test("Scan coverage", VerifyScanCoverage::run);
        test("Official legacy defaults (synthetic)", VerifyLegacyDefaults::run);
        test("Personal settings preview", VerifyPersonalPreview::run);
        test("Pack ordering", VerifyPackOrderCalculation::run);
        test("Selected paths", VerifySelectedPaths::run);
        test("Settings differences", VerifySettingDiff::run);
        test("Group counts", VerifyGroupSummary::run);
        test("Group display units", VerifyGroupDisplayUnits::run);
        test("Export classification", VerifyExportClassification::run);
        test("Mod metadata and rows", VerifyModMetadata::run);
        test("UI busy progress", VerifyBusyProgress::run);
        test("UI actual import progress", VerifyImportProgress::run);
    }
}
