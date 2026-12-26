"""Portable Java core check: actual source, existing synthetic tests, no game dependencies."""

import shutil
import subprocess
import tempfile
import time
from pathlib import Path


def write_build_version(path, version):
    path.write_text("package gtnhclienttweaks.common; public final class BuildVersion { "
                    f'public static final String VALUE = "{version}"; }}\n', encoding="utf-8")


def check_java(root, version, quick=False):
    source = root / "src/gtnhclienttweaks"
    tests = root / "test"
    # Real migration UI uses the existing client test stubs. Forge hooks, ASM and templates stay full-only.
    production = [p for folder in ("migration", "codec", "common", "config")
                  for p in sorted((source / folder).rglob("*.java"))]
    production += [source / name for name in ("update/UpdateManifest.java",
                                             "update/UpdateFiles.java", "update/UpdateApplier.java")]
    production += sorted((source / "ui/migration").glob("*.java"))
    production += [source / "ui/shared" / (name + ".java") for name in ("UiChrome", "DesktopActions", "SingleClickScreen")]
    fixtures = [tests / name for name in (
        "VerifyPortableJava.java", "VerifyVersionCases.java", "VerifyUpdateFileSafety.java",
        "gtnhclienttweaks/testing/LinkFixtures.java",
        "VerifyBackupOwnership.java", "VerifyWorldTargetIdentity.java", "VerifyTransferGuards.java",
        "VerifyArchiveBoundaries.java", "gtnhclienttweaks/migration/transfer/VerifyObservedAddition.java",
        "gtnhclienttweaks/migration/transfer/VerifyStagedDate.java",
        "VerifyNativeBoundaries.java", "VerifyInputBudgets.java",
        "VerifyMigrationSelection.java", "VerifyModRiskCoverage.java",
        "gtnhclienttweaks/migration/source/VerifyPreviewWalkSafety.java",
        "gtnhclienttweaks/migration/source/VerifyPathObservation.java",
        "VerifyBackupPathPerformance.java", "VerifyTransferMetadataPerformance.java",
        "VerifyCommitProgress.java", "VerifyImportEstimate.java", "VerifyScanCoverage.java",
        "VerifyLegacyDefaults.java", "VerifyPersonalPreview.java", "VerifyPackOrderCalculation.java",
        "VerifySelectedPaths.java", "VerifySettingDiff.java", "VerifyGroupSummary.java",
        "VerifyGroupDisplayUnits.java", "VerifyExportClassification.java", "VerifyModMetadata.java",
    )]
    fixtures += [tests / "gtnhclienttweaks/ui/migration" / (name + ".java") for name in (
        "VerifyTreeState", "VerifyDetailConsistency", "VerifySettingPresentation", "VerifyFileSettingView",
        "VerifyCompareTable", "VerifyExplicitReading", "VerifyObservationHelp", "VerifyModMetadataRows",
        "VerifyMigrationDetailAdjustments",
        "VerifyImportReviewLayout", "VerifyBusyProgress", "VerifyImportProgress",
    )]
    fixtures += sorted((tests / "net/minecraft").rglob("*.java"))
    fixtures += sorted((tests / "org/lwjgl/input").glob("*.java"))
    with tempfile.TemporaryDirectory(prefix="ct-java-core-") as folder:
        work = Path(folder)
        classes, home, temporary = (work / name for name in ("classes", "home", "tmp"))
        for path in (classes, home, temporary):
            path.mkdir()
        generated = work / "BuildVersion.java"
        write_build_version(generated, version)
        for asset in (root / "assets").rglob("*"):
            if asset.is_file() and asset.suffix in (".json", ".lang", ".properties"):
                output = classes / asset.relative_to(root)
                output.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(asset, output)
        start = time.monotonic()
        print(f"Portable Java: {len(production)} production sources, {len(fixtures)} test/stub sources; no GTNH dependencies.",
              flush=True)
        subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-proc:none", "-encoding", "UTF-8",
                        "-cp", str(classes), "-d", str(classes), *map(str, [*production, generated, *fixtures])],
                       cwd=work, check=True)
        print(f"Timing portable Java compilation: {time.monotonic() - start:.3f}s", flush=True)
        start = time.monotonic()
        subprocess.run(["java", "-Xverify:all", "-Djava.awt.headless=true",
                        "-Duser.home=" + str(home), "-Djava.io.tmpdir=" + str(temporary),
                        "-cp", str(classes), "VerifyPortableJava", str(tests / "version-cases.tsv"),
                        *(["--quick"] if quick else [])],
                       cwd=work, check=True)
        print(f"Timing portable Java tests: {time.monotonic() - start:.3f}s", flush=True)
