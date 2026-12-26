import gtnhclienttweaks.migration.source.VerifyPathObservation;
import gtnhclienttweaks.migration.source.VerifyPreviewWalkSafety;
import java.nio.file.Paths;

/** Core-only synthetic tests: no Forge, real game, ASM patches, UI, or official pack. */
public final class VerifyPortableJava {
    private interface Test { void run() throws Exception; }

    private static void test(String label, Test action) throws Exception {
        long start = System.nanoTime();
        action.run();
        System.out.printf(java.util.Locale.ROOT, "%s passed (%.3fs)%n", label, (System.nanoTime() - start) / 1e9);
    }

    public static void main(String[] args) throws Exception {
        test("Version and independent update filenames", () -> VerifyVersionCases.run(Paths.get(args[0])));
        test("Backup ownership and rollback", VerifyBackupOwnership::run);
        test("Destination world identity", VerifyWorldTargetIdentity::run);
        test("Reviewed transfer guards", VerifyTransferGuards::run);
        test("Archive boundaries", VerifyArchiveBoundaries::run);
        test("Native input boundaries", VerifyNativeBoundaries::run);
        test("Input budgets", VerifyInputBudgets::run);
        test("Migration selection and permissions", VerifyMigrationSelection::run);
        test("Mod inventory and world risk (core)", () -> VerifyModRiskCoverage.run(mods -> {}));
        test("Preview walk safety", VerifyPreviewWalkSafety::run);
        test("Metadata and 2,800/20,000-file budgets", VerifyPathObservation::run);
        test("Batch backup and restore budgets", VerifyBackupPathPerformance::run);
        test("Transfer metadata budget", VerifyTransferMetadataPerformance::run);
        test("Commit progress", VerifyCommitProgress::run);
        test("Import estimate", VerifyImportEstimate::run);
        test("Scan coverage", VerifyScanCoverage::run);
        System.out.println("VerifyPortableJava: selected core tests passed (not full product/Forge verification)");
    }
}
