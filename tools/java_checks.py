"""Portable Java core check: actual source, existing synthetic tests, no game dependencies."""

import json
import shutil
import subprocess
import time
from pathlib import Path
from tools import test_environment


def write_build_version(path, version, base):
    path.write_text("package gtnhclienttweaks.common; public final class BuildVersion { "
                    f'public static final String VALUE = "{version}"; '
                    f'public static final String DEV_BASE = {json.dumps(base)}; }}\n', encoding="utf-8")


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
    with test_environment.sandbox(root, "java") as work:
        classes, temporary = (work / name for name in ("classes", "tmp"))
        for path in (classes, temporary):
            path.mkdir()
        generated = work / "BuildVersion.java"
        metadata = json.loads((root / "mcmod.info").read_text(encoding="utf-8"))[0]
        write_build_version(generated, version, metadata.get("devBase", ""))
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
                       cwd=work, env=test_environment.isolated_env(temporary), check=True)
        print(f"Timing portable Java compilation: {time.monotonic() - start:.3f}s", flush=True)
        start = time.monotonic()
        subprocess.run(["java", "-Xverify:all", "-Djava.awt.headless=true",
                        "-Duser.home=" + str(work), "-Djava.io.tmpdir=" + str(temporary),
                        "-cp", str(classes), "VerifyPortableJava", str(tests / "version-cases.tsv"),
                        *(["--quick"] if quick else [])],
                       cwd=work, env=test_environment.isolated_env(temporary), check=True)
        print(f"Timing portable Java tests: {time.monotonic() - start:.3f}s", flush=True)

if __name__ == "__main__":
    import argparse
    from tools.checks import checked_version

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--quick", action="store_true", help="Skip the two explicit large filesystem budget groups")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    start = time.monotonic()
    version = checked_version(root)
    check_java(root, version, quick=args.quick)
    print(f"Portable Java core checks passed for {version}; total {time.monotonic() - start:.3f}s")
