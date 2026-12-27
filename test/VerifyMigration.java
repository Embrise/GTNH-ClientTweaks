import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.merge.*;
import gtnhclienttweaks.migration.merge.JourneyMap;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.merge.NeiBookmarks;
import gtnhclienttweaks.migration.merge.Prospecting;
import gtnhclienttweaks.migration.merge.ServerList;
import gtnhclienttweaks.migration.merge.ThaumcraftNodes;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

public class VerifyMigration {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static long timing(String group, long since) {
        long now = System.nanoTime();
        System.out.printf(java.util.Locale.ROOT, "Migration timing %s: %.3fs%n", group, (now - since) / 1_000_000_000.0);
        return now;
    }

    public static void main(String[] args) throws Exception {
        long phase = System.nanoTime();
        if ("1".equals(System.getenv("CLIENTTWEAKS_LARGE_WORLD_TEST"))) {
            testLargeWorld();
            phase = timing("1 GiB ZIP round trip", phase);
        }
        testExtraMods();
        for (int i = 0; i < args.length; i += 2) testFreshPack(args[i], java.nio.file.Paths.get(args[i + 1]));
        phase = timing("mod samples and available official packs", phase);
        testScanDiagnostics();
        VerifyPersonalPreview.run();
        VerifyMigrationSelection.run();
        VerifyGroupSummary.run();
        VerifyGroupDisplayUnits.run();
        VerifyLegacyDefaults.run();
        gtnhclienttweaks.ui.migration.VerifyBusyProgress.run();
        gtnhclienttweaks.ui.migration.VerifyImportProgress.run();
        gtnhclienttweaks.ui.VerifyStartupRecoveryNotice.run();
        phase = timing("scan, selection and interface regressions", phase);
        VerifyTransferGuards.run();
        gtnhclienttweaks.migration.source.VerifyPathObservation.run();
        gtnhclienttweaks.migration.source.VerifyPreviewWalkSafety.run();
        VerifyBackupPathPerformance.run();
        VerifyCommitProgress.run();
        VerifyImportEstimate.run();
        VerifyTransferMetadataPerformance.run();
        VerifyInputBudgets.run();
        VerifyScanCoverage.run();
        VerifySelectedPaths.run();
        VerifyExportClassification.run();
        VerifySettingDiff.run();
        VerifyModMetadata.run();
        VerifyModRiskCoverage.run(gtnhclienttweaks.ui.migration.VerifyModMetadataRows::targetOnlyDisabled);
        VerifyBackupOwnership.run();
        VerifyArchiveBoundaries.run();
        VerifyNativeBoundaries.run();
        VerifyPackOrderCalculation.run();
        phase = timing("path scale, transfer, backup and validation regressions", phase);
        testIncompletePacks();
        testExtraFileOwnership();
        testVanillaOptions();
        testSelectedSettings();
        testPreviewConsistency();
        testPreferencePolicy();
        testModPreferences();
        testCustomConfigs();
        testWorldScan();
        testWorldCopy();
        testCompanions();
        testWorldProtection();
        VerifyWorldTargetIdentity.run();
        testWorldPublicationRecovery();
        testCompleteTree();
        phase = timing("settings and world import regressions", phase);
        testNbtRoundTrip();
        testMiniJsonRoundTrip();
        testVpMergers();
        testJmHelpers();
        testTcNodesMerger();
        testNeiMergers();
        testServersDatMerger();
        testStorageDiscovery();
        testLegacyStorage();
        testLegacyJournal();
        testLegacyZipReexport();
        phase = timing("native merge and legacy data regressions", phase);
        testInstanceDiscovery();
        testCoreJarIdentityAndPruning();
        testFlatParentDoesNotHideNestedClient();
        testLauncherIdentityFallback();
        testDiskInstanceDiscovery();
        testKnownInstanceDiscovery();
        testUnusableKnownInstances();
        testFreshDiskWalk();
        testFullKnownInstanceCacheKeepsScanResults();
        testQuickAndDiskProgress();
        testLiveDiscoveryAndStoppedSave();
        testOverlappingStoppedSaves();
        phase = timing("synthetic instance discovery", phase);
        testEndToEndDirectoryImport();
        testEndToEndSelectiveZipExportAndImport();
        testZipSlipRejected();
        testPackIntegrity();
        testConfigStore();
        testReleaseUpgrades();
        testConfigBackupLimit();
        testPlayerMigration();
        testProtectedRestore();
        testRecoveryAndRetry();
        testRecommendations();
        testResourcePackOrder();
        testPackMetadataAndCustomName();
        timing("end-to-end imports, recovery and configuration", phase);
        System.out.println("VerifyMigration: all tests passed");
    }

    private static MigrationItem.ProgressListener changeOn(Path root, String phase, String value) {
        return message -> {
            if (!message.equals(phase)) return;
            try { put(root, "options.txt", "mouseSensitivity:" + value + "\n"); }
            catch (IOException e) { throw new AssertionError(e); }
        };
    }

    private static void expectStale(MigrationPreview preview, Path game, MigrationItem.ProgressListener progress) throws Exception {
        try {
            preview.importInto(game, "", "", new MigrationPlan(preview.items, false), progress);
            throw new AssertionError("Imported unreviewed settings");
        } catch (IOException expected) {
            check(expected.getMessage().equals(L10n.tr("gtnhclienttweaks.migration.err.stale")), expected.toString());
        }
        check(BackupTransaction.list(game).isEmpty(), "Stale input must not publish a backup");
    }

    private static void testScanDiagnostics() throws Exception {
        Path root = Files.createTempDirectory("scan-errors");
        try {
            Path src = root.resolve("source"), dst = Files.createDirectory(root.resolve("target"));
            String map = "journeymap/data/mp/Example/waypoints/";
            String vp = "visualprospecting/client/example/World_a/DIM0.dat";
            String nodes = "TCNodeTracker/Example/nodes.json";
            put(src, "saves/Broken/level.dat", "bad");
            put(src, "servers.dat", "bad");
            put(src, map + "bad.json", "[");
            put(src, nodes, "{}");
            put(src, vp, "bad");
            MigrationPreview p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
            check(p.items.isEmpty(), "Invalid records must stay out of the plan");
            check(p.coverage.fileErrors(MigrationItem.Category.VP_CLIENT).containsKey(vp)
                && p.coverage.fileErrors(MigrationItem.Category.TC_NODES).containsKey(nodes)
                && p.coverage.fileErrors(MigrationItem.Category.SERVERS_DAT).containsKey("servers.dat"),
                "Report malformed native data separately");
            gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkScanErrors(p, false);
            makeWorld(src, "Good", "");
            put(src, map + "good.json", "{}");
            Files.write(src.resolve("servers.dat"), NbtIo.writeCompressed(new NbtIo.Compound()));
            MigrationPreview mixed = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
            check(mixed.items.size() == 2 && mixed.items.stream().anyMatch(it ->
                it.category == MigrationItem.Category.JM_MP && it.files.equals(Collections.singletonList(map + "good.json"))),
                "Keep valid worlds and waypoints, filter damaged siblings");
            check(mixed.coverage.fileErrors(MigrationItem.Category.SERVERS_DAT).containsKey("servers.dat"),
                "Missing servers list differs from a valid empty list");
            gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkScanErrors(mixed, true);
            put(src, nodes, "[]");
            Files.write(src.resolve("servers.dat"), makeServersDat("Example", "example.test", "", (byte)0));
            MigrationPreview valid = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
            check(valid.coverage.fileErrors(MigrationItem.Category.TC_NODES).isEmpty()
                && valid.coverage.fileErrors(MigrationItem.Category.SERVERS_DAT).isEmpty(),
                "Empty node list and valid servers are not errors");
        } finally { deleteTree(root); }
    }

    /** Inject deterministic traversal failures and a competing writer without touching real player instances. */
    private static DataSource extraSource(Path source, Map<String,String> walkErrors, String racingPath,
            Path competingFile) {
        DataSource.DirDataSource delegate = new DataSource.DirDataSource(source, "Test", "Test");
        return new DataSource() {
            public String displayName() { return delegate.displayName(); }
            public String subtitle() { return delegate.subtitle(); }
            public boolean exists(String path) { return delegate.exists(path); }
            public List<String> listChildren(String dir) { return delegate.listChildren(dir); }
            public List<String> listChildren(String dir, java.util.function.Consumer<String> errors) {
                return delegate.listChildren(dir, errors);
            }
            public List<String> listFilesRecursive(String dir) { return listFilesRecursive(dir, path -> {}); }
            public List<String> listFilesRecursive(String dir, java.util.function.Consumer<String> errors) {
                List<String> files = delegate.listFilesRecursive(dir, errors);
                if (walkErrors.containsKey(dir)) errors.accept(walkErrors.get(dir));
                return files;
            }
            public byte[] readFile(String path) throws IOException { return delegate.readFile(path); }
            public java.io.InputStream stream(String path) throws IOException {
                java.io.InputStream in = delegate.stream(path);
                if (!path.equals(racingPath)) return in;
                return new java.io.InputStream() {
                    private boolean started;
                    private void race() throws IOException {
                        if (started) return;
                        started = true;
                        Files.createDirectories(competingFile.getParent());
                        Files.write(competingFile, "foreign".getBytes(StandardCharsets.UTF_8),
                            java.nio.file.StandardOpenOption.CREATE_NEW);
                    }
                    @Override public int read() throws IOException { race(); return in.read(); }
                    @Override public int read(byte[] b, int off, int len) throws IOException {
                        race(); return in.read(b, off, len);
                    }
                    @Override public void close() throws IOException { in.close(); }
                };
            }
            public long size(String path) { return delegate.size(path); }
            public long lastModified(String path) { return delegate.lastModified(path); }
            public void close() throws IOException { delegate.close(); }
        };
    }

    private static void testIncompletePacks() throws Exception {
        Path root = Files.createTempDirectory("incomplete-packs");
        try {
            Path source = root.resolve("source"), target = Files.createDirectory(root.resolve("target"));
            put(source, "resourcepacks/Good/pack.mcmeta", "{}");
            put(source, "resourcepacks/Bad/pack.mcmeta", "{}");
            put(source, "resourcepacks/Bad/assets/example/texture.png", "texture");
            put(source, "shaderpacks/Uncertain/shaders/example.fsh", "shader");
            put(source, "screenshots/good.png", "image");
            Map<String,String> errors = new java.util.LinkedHashMap<>();
            errors.put("resourcepacks", "resourcepacks/Bad/assets/unreadable");
            errors.put("shaderpacks", "shaderpacks");
            errors.put("screenshots", "screenshots/unreadable.png");
            gtnhclienttweaks.migration.model.ScanCoverage coverage = new gtnhclienttweaks.migration.model.ScanCoverage();
            try (DataSource src = extraSource(source, errors, null, null)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "", null, coverage);
                check(items.stream().anyMatch(i -> i.sourceKey.equals("resourcepacks/Good"))
                    && items.stream().noneMatch(i -> i.sourceKey.startsWith("resourcepacks/Bad")
                        || i.category == MigrationItem.Category.SHADERS)
                    && items.stream().anyMatch(i -> i.sourceKey.equals("screenshots/good.png")),
                    "Keep complete sibling packs and independently read files, never offer a partial pack");
                check(coverage.fileErrors(MigrationItem.Category.PACKS).containsKey(errors.get("resourcepacks"))
                    && coverage.fileErrors(MigrationItem.Category.SHADERS).containsKey(errors.get("shaderpacks"))
                    && coverage.fileErrors(MigrationItem.Category.SHOTS).containsKey(errors.get("screenshots")),
                    "Report actual extra traversal failures rather than treating them as absent");
            }
        } finally { deleteTree(root); }
    }

    private static void testExtraFileOwnership() throws Exception {
        Path root = Files.createTempDirectory("extra-ownership");
        try {
            Path source = root.resolve("source"), target = Files.createDirectory(root.resolve("target"));
            String racing = "screenshots/race.png", later = "screenshots/later.png", owned = "screenshots/owned.png",
                missingAnchor = "screenshots/no-anchor.png";
            put(source, racing, "source");
            try (DataSource src = extraSource(source, Collections.emptyMap(), racing, target.resolve(racing))) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                items.forEach(i -> i.choose(true));
                try {
                    MigrationEngine.executeImport(src, items, target, "", null);
                    throw new AssertionError("A competing writer during staging cannot be treated as an original");
                } catch (IOException expected) { }
            }
            check(get(target, racing).equals("foreign") && BackupTransaction.list(target).isEmpty(),
                "A failed extra addition must leave the competing file untouched");

            // Exercise the exact atomic publication primitive with a destination that appeared
            // after the caller's absence check, without relying on thread timing or filesystem speed.
            put(source, "screenshots/link.png", "payload");
            Path occupied = target.resolve(racing);
            java.lang.reflect.Method linkNew = BackupTransaction.class.getDeclaredMethod("linkNew", Path.class, Path.class);
            linkNew.setAccessible(true);
            try {
                linkNew.invoke(null, occupied, source.resolve("screenshots/link.png"));
                throw new AssertionError("Atomic addition must not replace an unexpectedly occupied name");
            } catch (java.lang.reflect.InvocationTargetException expected) {
                check(expected.getCause() instanceof IOException, "Unexpected publication failure");
            }
            check(get(target, racing).equals("foreign"), "No-replace primitive must preserve an existing name");

            // The backup is published before file application. A pending world tree keeps this
            // failed transaction inspectable, so manually recovering it exercises an unapplied owned add.
            Path failedTarget = Files.createDirectory(root.resolve("failed-target"));
            makeWorld(source, "RecoveryTest", "");
            try (DataSource src = DataSource.open(source)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, failedTarget, "");
                items.forEach(i -> i.choose(i.sourceKey.equals(racing) || i.category == MigrationItem.Category.WORLD));
                String applying = L10n.tr("gtnhclienttweaks.migration.backup.applying", 1, 1);
                try {
                    MigrationEngine.executeImport(src, items, failedTarget, "", message -> {
                        if (!applying.equals(message) || Files.exists(failedTarget.resolve(racing))) return;
                        try { put(failedTarget, racing, "source"); }
                        catch (IOException failure) { throw new AssertionError(failure); }
                    });
                    throw new AssertionError("A file that appears after staging cannot be overwritten");
                } catch (IOException expected) { }
            }
            check(BackupTransaction.list(failedTarget).isEmpty()
                && get(failedTarget, racing).equals("source"),
                "Completed rollback before starting world publication preserves the competing file without an interrupted entry");

            put(source, later, "identical");
            put(source, owned, "source-owned");
            put(source, missingAnchor, "no-anchor");
            Path backup;
            try (DataSource src = DataSource.open(source)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                items.forEach(i -> i.choose(i.sourceKey.equals(later) || i.sourceKey.equals(owned)
                    || i.sourceKey.equals(missingAnchor)));
                backup = MigrationEngine.executeImport(src, items, target, "", null).backupDir;
            }
            check("2".equals(String.valueOf(MiniJson.asObject(MiniJson.parseMetadata(get(backup, "manifest.json"))).get("formatVersion")))
                && get(backup, "manifest.json").contains("ownedAdds")
                && Files.isSameFile(target.resolve(later), backup.resolve("added").resolve(later)),
                "Publish durable ownership evidence alongside the v1 manifest");
            Files.delete(target.resolve(later));
            put(target, later, "identical");
            Files.delete(backup.resolve("added").resolve(missingAnchor));
            Files.delete(backup.resolve("complete"));
            BackupTransaction.restore(target, backup);
            check(get(target, later).equals("identical") && get(target, missingAnchor).equals("no-anchor")
                && !Files.exists(target.resolve(owned)) && get(target, racing).equals("foreign"),
                "Interrupted recovery must preserve same-content replacements or unprovable ownership but remove our own additions");
        } finally { deleteTree(root); }
    }

    private static void testVanillaOptions() throws Exception {
        Path root = Files.createTempDirectory("native-options");
        try {
            Path src = root.resolve("src"), dst = root.resolve("dst"), zip = root.resolve("settings.zip");
            String invalid = "guiScale:true\ninvertYMouse:42\nrenderDistance:en_US\nlang:5\nparticles:3\n"
                + "ao:0.5\ngamma:1e309\nchatVisibility:-1\nchatWidth:1.5\nmaxFps:999999999999\n"
                + "soundCategory_music:-0.1\nmipmapLevels:5\nanisotropicFiltering:3\nkey_key.jump:-101\n";
            String keep = "guiScale:3\ninvertYMouse:false\nrenderDistance:8\nlang:en_US\nparticles:1\n"
                + "ao:1\ngamma:0.3\nchatVisibility:1\nchatWidth:0.9\nmaxFps:60\n"
                + "soundCategory_music:0.25\nmipmapLevels:2\nanisotropicFiltering:4\nkey_key.jump:2\n";
            String valid = "mouseSensitivity:5.0E-1\nfov:-1.0\nclouds:true\nkey_key.sneak:-98:CONTROL\n";
            put(src, "options.txt", invalid);
            put(dst, "options.txt", keep + "mouseSensitivity:0.1\nfov:1\nclouds:false\nkey_key.sneak:2\n");
            MigrationPreview p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
            check(p.items.isEmpty(), "Bad types and out-of-range values are not selectable");
            put(src, "options.txt", invalid + valid);
            p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, dst, "", "", m -> {});
            MigrationPlan plan = new MigrationPlan(p.items, false);
            check(plan.changes == 4, "Only validated options appear in preview");
            MigrationReport report = p.importInto(dst, "", "", plan, m -> {});
            check(get(dst, "options.txt").equals(keep + valid), "Keep valid target values on direct import");
            BackupTransaction.restore(dst, report.backupDir);
            p = MigrationPreview.read(MigrationPreview.Mode.EXPORT, src, src, "", "", m -> {});
            p.exportTo(src, zip, false, "Example", "", "", new MigrationPlan(p.items, false), m -> {});
            try (DataSource archive = DataSource.openResolved(zip)) {
                check(valid.equals(new String(archive.readFile("options.txt"), StandardCharsets.UTF_8)), "ZIP field filter");
            }
            p = MigrationPreview.read(MigrationPreview.Mode.ZIP, zip, dst, "", "", m -> {});
            p.importInto(dst, "", "", new MigrationPlan(p.items, false), m -> {});
            check(get(dst, "options.txt").equals(keep + valid), "ZIP and directory imports agree");
        } finally { deleteTree(root); }
    }

    private static void testSelectedSettings() throws Exception {
        Path root = Files.createTempDirectory("selected-settings");
        try {
            Path src = root.resolve("source"), dst = root.resolve("game"), zip = root.resolve("partial.zip");
            String options = "options.txt", tweaks = "config/GTNH-ClientTweaks.properties", nei = "config/NEI/client.cfg";
            String mini = "journeymap/config/5.2/journeymap.minimap.config";
            String full = "journeymap/config/5.2/journeymap.fullmap.config";
            String local = "gamma:0.1\nfov:0\nkey_key.jump:2\nkey_key.sneak:3\nresourcePacks:[]\n";
            String expected = "gamma:0.7\nfov:0\nkey_key.jump:5\nkey_key.sneak:3\nresourcePacks:[\"demo.zip\"]\n";
            String localMap = "{\n  \"zoomLevel\": 1,\n  \"showGrid\": false\n}\n";
            String remoteMap = "{\n  \"zoomLevel\": 4,\n  \"showGrid\": true\n}\n";
            put(src, options, "gamma:0.7\nfov:1\nkey_key.jump:5\nkey_key.sneak:6\nresourcePacks:[\"demo.zip\"]\n");
            put(dst, options, local);
            put(dst, "resourcepacks/demo.zip", "example");
            put(src, tweaks, "fractionalGuiScale=true\nscale=3.5\n");
            put(dst, tweaks, "fractionalGuiScale=false\nscale=3.0\n");
            put(src, nei, "inventory\n{\n  hidden=true\n  itemIDs=1\n}\n");
            put(dst, nei, "inventory\n{\n  hidden=false\n  itemIDs=0\n}\n");
            for (String file : Arrays.asList(mini, full)) {
                put(src, file, remoteMap);
                put(dst, file, localMap);
            }
            for (boolean export : new boolean[]{false, true}) {
                MigrationPreview preview = MigrationPreview.read(export ? MigrationPreview.Mode.EXPORT
                    : MigrationPreview.Mode.INSTANCE, src, export ? src : dst, "", "", m -> {});
                MigrationPlan.apply(preview.items, MigrationPlan.Preset.CLEAR);
                for (MigrationItem item : preview.items) {
                    switch (item.category) {
                        case GAME: item.toggleSetting(options, "gamma"); break;
                        case KEYS: item.toggleSetting(options, "key_key.jump"); break;
                        case PACK_ORDER: item.choose(true); break;
                        case NEI_PREFS: item.toggleSetting(nei, "inventory.hidden"); break;
                        case TWEAKS: item.toggleSetting(tweaks, "scale"); break;
                        case MAP_PREFS:
                            item.toggleFile(mini);
                            item.toggleFile(full);
                            check(!item.partial() && item.selectedSettingCount() == 4, "Both files selected");
                            item.toggleFile(mini);
                            item.toggleSetting(full, "showGrid");
                            check(!item.includesSetting(mini, "zoomLevel") && item.includesSetting(full, "zoomLevel"),
                                "Same key in distinct files must not share selection");
                            break;
                        default: continue;
                    }
                    if (item.category != MigrationItem.Category.PACK_ORDER)
                        check(item.partial() && item.selectedSettingCount() == 1, "Partial " + item.category);
                }
                MigrationPlan plan = new MigrationPlan(preview.items, false);
                check(plan.changes == 5 && plan.selection().size() == 6, "Count selected settings, not all changes");
                MigrationPlan.apply(preview.items, MigrationPlan.Preset.ALL);
                plan.selection().forEach(item -> item.choose(false));
                // A completely deselected file is not part of the confirmed transaction.
                put(src, mini, remoteMap.replace(": 4", ": 3"));
                if (export) {
                    preview.exportTo(src, zip, false, "Example", "", "", plan, m -> {});
                    try (DataSource archive = DataSource.openResolved(zip)) {
                        check(!archive.exists(mini) && archive.exists(full), "Omit unchecked files");
                        check(new String(archive.readFile(options), StandardCharsets.UTF_8)
                            .equals("gamma:0.7\nkey_key.jump:5\nresourcePacks:[\"demo.zip\"]\n"), "Shared options ZIP");
                        check(new String(archive.readFile(tweaks), StandardCharsets.UTF_8).equals("scale=3.5\n")
                            && new String(archive.readFile(nei), StandardCharsets.UTF_8).equals("inventory.hidden=true\n")
                            && !new String(archive.readFile(full), StandardCharsets.UTF_8).contains("showGrid"),
                            "ZIP must omit unchecked settings");
                    }
                    preview = MigrationPreview.read(MigrationPreview.Mode.ZIP, zip, dst, "", "", m -> {});
                    MigrationPlan.apply(preview.items, MigrationPlan.Preset.ALL);
                    plan = new MigrationPlan(preview.items, false);
                }
                MigrationReport report = preview.importInto(dst, "", "", plan, m -> {});
                check(get(dst, options).equals(expected), "Game, bindings and pack order: " + get(dst, options));
                check(get(dst, tweaks).equals("fractionalGuiScale=false\nscale=3.5\n"), "Preserve unselected tweaks");
                check(get(dst, nei).equals("inventory\n{\n  hidden=true\n  itemIDs=0\n}\n"), "Preserve NEI sections");
                check(get(dst, mini).equals(localMap) && get(dst, full).equals(localMap.replace(": 1", ": 4")),
                    "Write one key in one map only");
                put(src, mini, remoteMap);
                BackupTransaction.restore(dst, report.backupDir);
                check(get(dst, options).equals(local) && get(dst, full).equals(localMap)
                    && get(dst, tweaks).equals("fractionalGuiScale=false\nscale=3.0\n")
                    && get(dst, nei).contains("hidden=false"), "Restore originals after partial merge");
            }
        } finally { deleteTree(root); }
    }

    private static void testPreviewConsistency() throws Exception {
        Path root = Files.createTempDirectory("preview-consistency");
        try {
            Path src = root.resolve("source"), game = root.resolve("game");
            put(src, "options.txt", "mouseSensitivity:0.5\n");
            put(game, "options.txt", "mouseSensitivity:0.1\n");
            MigrationPreview p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, game, "", "",
                changeOn(src, L10n.tr("gtnhclienttweaks.mods.scanning"), "0.9"));
            expectStale(p, game, m -> {});
            check(get(game, "options.txt").contains("0.1"), "Drift during mod scan");
            p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, game, "", "", m -> {});
            String importing = L10n.tr("gtnhclienttweaks.migration.progress.importItem", MigrationItem.Category.GAME.tag());
            expectStale(p, game, changeOn(game, importing, "0.8"));
            check(get(game, "options.txt").contains("0.8"), "Preserve concurrent target edit");
            p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, game, "", "", m -> {});
            expectStale(p, game, changeOn(src, importing, "0.7"));
            p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, game, "", "", m -> {});
            put(game, "config/GTNewHorizons/dreamcraft.cfg", "S:ModPackVersion=2.9.3\n");
            expectStale(p, game, m -> {});
            put(src, "options.txt", "resourcePacks:[\"demo.zip\"]\n");
            put(game, "resourcepacks/demo.zip", "demo");
            p = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, src, game, "", "", m -> {});
            MigrationPlan.apply(p.items, MigrationPlan.Preset.ALL);
            Files.delete(game.resolve("resourcepacks/demo.zip"));
            expectStale(p, game, m -> {});

            put(src, "options.txt", "mouseSensitivity:0.5\n");
            makeWorld(src, "Example", "");
            put(src, "journeymap/data/sp/Example/tile.png", "tile");
            p = MigrationPreview.read(MigrationPreview.Mode.EXPORT, src, src, "", "", m -> {});
            MigrationPlan.apply(p.items, MigrationPlan.Preset.ALL);
            MigrationPlan plan = new MigrationPlan(p.items, false);
            for (MigrationItem item : p.items) {
                item.choose(false);
                item.include(MigrationItem.Companion.MAP, false);
            }
            plan.selection().forEach(item -> item.choose(false));
            Path zip = root.resolve("confirmed.zip");
            p.exportTo(src, zip, false, "Example", "", "", plan, m -> {});
            try (DataSource archive = DataSource.openResolved(zip)) {
                check(archive.exists("options.txt") && archive.exists("journeymap/data/sp/Example/tile.png"), "Frozen choices");
            }
            put(src, "options.txt", "mouseSensitivity:0.4\n");
            try {
                p.exportTo(src, zip, true, "Example", "", "", plan, m -> {});
                throw new AssertionError("Clearing UI choices bypassed verification");
            } catch (IOException expected) {
                check(expected.getMessage().equals(L10n.tr("gtnhclienttweaks.migration.err.stale")), expected.toString());
            }
        } finally { deleteTree(root); }
    }

    private static void makeWorld(Path src, String folder, String id) throws IOException {
        Path world = Files.createDirectories(src.resolve("saves/" + folder));
        NbtIo.Compound root = new NbtIo.Compound(), data = new NbtIo.Compound();
        data.putString("LevelName", "Test World");
        data.putLong("LastPlayed", 12345L);
        root.put("Data", data);
        Files.write(world.resolve("level.dat"), NbtIo.writeCompressed(root));
        put(world, "session.lock", "old lock");
        put(world, "DIM1/region/a.mca", "test chunk");
        if (!id.isEmpty()) {
            NbtIo.Compound vp = new NbtIo.Compound(), info = new NbtIo.Compound();
            info.putString("wId", id);
            vp.put("data", info);
            Files.createDirectories(world.resolve("data"));
            Files.write(world.resolve("data/visualprospecting.dat"), NbtIo.writeCompressed(vp));
        }
    }

    private static void testLargeWorld() throws Exception {
        Path tmp = Files.createTempDirectory("large-world");
        try {
            Path src = tmp.resolve("source"), dest = tmp.resolve("target"), zip = tmp.resolve("world.zip");
            makeWorld(src, "Large", "");
            String path = "saves/Large/DIM1/region/large.mca";
            try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(src.resolve(path).toFile(), "rw")) {
                file.seek(1073741824L);
                file.write(42);
            }
            try (DataSource data = DataSource.open(src)) {
                List<MigrationItem> list = MigrationEngine.scanSource(data, src, "");
                list.get(0).choose(true);
                MigrationEngine.executeExport(src, list, zip, "large", null);
            }
            try (DataSource data = DataSource.open(zip)) {
                List<MigrationItem> list = MigrationEngine.scanSource(data, dest, "");
                list.get(0).choose(true);
                int[] ticks = {0};
                MigrationEngine.executeImport(data, list, dest, "", message -> ticks[0]++);
                check(ticks[0] >= 64, "Progress while copying a large region");
            }
            try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(dest.resolve(path).toFile(), "r")) {
                check(file.length() == 1073741825L, "Large world length");
                file.seek(1073741824L);
                check(file.read() == 42, "Large world tail");
            }
            System.out.println("Large world ZIP round trip OK, heap limit " + Runtime.getRuntime().maxMemory());
        } finally { deleteTree(tmp); }
    }

    private static void testWorldPublicationRecovery() throws Exception {
        Path root = Files.createTempDirectory("world-publish-recovery");
        try {
            Path source = root.resolve("source");
            makeWorld(source, "A", "same");
            makeWorld(source, "B", "different");
            String map = "journeymap/data/sp/A/tile.png";
            put(source, map, "tile");
            for (boolean failAfterWorld : new boolean[]{false, true}) {
                Path target = root.resolve(failAfterWorld ? "failed" : "interrupted");
                try (DataSource ds = DataSource.open(source)) {
                    List<MigrationItem> items = MigrationEngine.scanSource(ds, target, "");
                    items.removeIf(it -> it.category != MigrationItem.Category.WORLD);
                    items.sort(java.util.Comparator.comparing(it -> it.sourceRelDir));
                    for (MigrationItem it : items) it.choose(true);
                    String stop = gtnhclienttweaks.common.L10n.tr("gtnhclienttweaks.migration.world.published",
                        target.getFileSystem().getPath(failAfterWorld ? "saves/A" : "journeymap/data/sp/A"));
                    boolean[] reached = {false};
                    try {
                        MigrationEngine.executeImport(ds, items, target, "", message -> {
                            if (!stop.equals(message)) return;
                            reached[0] = true;
                            check(Files.isRegularFile(target.resolve(failAfterWorld ? "saves/A/level.dat" : map)),
                                "The interrupted tree already moved");
                            if (failAfterWorld) throw new IllegalStateException("Simulated publication failure");
                            Thread.currentThread().interrupt();
                        });
                        throw new AssertionError("Interrupted tree publication continued");
                    } catch (IOException expected) {
                        check(reached[0], "Stopped after the intended directory was actually published");
                    } finally {
                        Thread.interrupted();
                    }
                    List<Path> backups = BackupTransaction.list(target);
                    check(backups.size() == 1, "World-only operations preserve a recovery record");
                    Path backup = backups.get(0);
                    check(BackupTransaction.interrupted(backup), "Partial publication is marked incomplete");
                    BackupTransaction.BackupInfo info = BackupTransaction.inspect(backup);
                    check(info.treeNotes.stream().anyMatch(n -> n.contains("journeymap/data/sp/A"))
                        && info.treeNotes.stream().anyMatch(n -> n.contains("saves/B")), "Recovery shows real paths");
                    if (failAfterWorld) put(target, "saves/A/DIM1/region/a.mca", "played");
                    else {
                        put(target, map, "changed");
                        // Model process loss after the rename but before its receipt was persisted.
                        Files.delete(backup.resolve("tree-0.moved"));
                        String uncertain = gtnhclienttweaks.common.L10n.tr(
                            "gtnhclienttweaks.migration.world.tree.uncertain", "journeymap/data/sp/A");
                        check(BackupTransaction.inspect(backup).treeNotes.contains(uncertain),
                            "An unconfirmed move is never mistaken for a pending copy");
                    }
                    BackupTransaction.restore(target, backup);
                    check(!Files.exists(target.resolve("saves/B")), "Recovery does not fabricate a pending world");
                    if (failAfterWorld) check(get(target, "saves/A/DIM1/region/a.mca").equals("played"), "Played world retained");
                    else check(get(target, map).equals("changed") && !Files.exists(target.resolve("saves/A")),
                        "Changed companion data retained");
                }
            }
        } finally { deleteTree(root); }
    }

    private static void testWorldProtection() throws Exception {
        Path root = Files.createTempDirectory("world-protection");
        Path source = root.resolve("source"), target = root.resolve("target");
        String map = "journeymap/data/sp/A/tile.png", vp = "visualprospecting/server/same/data";
        try {
            makeWorld(source, "A", "same");
            makeWorld(target, "A", "same");
            put(source, map, "new");
            put(source, vp, "new");
            put(target, map, "old");
            put(target, vp, "old");
            put(source, "options.txt", "fov:0.7\n");
            put(target, "options.txt", "fov:0.1\n");
            try (DataSource ds = DataSource.open(source)) {
                List<MigrationItem> items = MigrationEngine.scanSource(ds, target, "");
                for (MigrationItem it : items) it.choose(true);
                MigrationReport report = MigrationEngine.executeImport(ds, items, target, "", null);
                Path copy = target.resolve("saves/A-import-1");
                String id = NbtIo.readAuto(Files.readAllBytes(copy.resolve("data/visualprospecting.dat")))
                    .getCompound("data").getString("wId", "");
                check(!id.equals("same") && get(target, "visualprospecting/server/" + id + "/data").equals("new"),
                    "Unique VP identity and cache");
                check(get(target, map).equals("old") && get(target, vp).equals("old")
                    && get(target, "journeymap/data/sp/A-import-1/tile.png").equals("new"), "Isolated maps");
                check(NbtIo.readAuto(Files.readAllBytes(copy.resolve("level.dat"))).getCompound("Data")
                    .getString("LevelName", "").equals("Test World (1)"), "Unique title");
                put(copy, "DIM1/region/a.mca", "played");
                check(report.backupDir != null, "Mixed backup");
                BackupTransaction.restore(target, report.backupDir);
                check(get(copy, "DIM1/region/a.mca").equals("played") && Files.exists(copy.resolve("level.dat"))
                    && get(target, "journeymap/data/sp/A-import-1/tile.png").equals("new"), "Whole save retained");

                Path other = root.resolve("other");
                MigrationItem chosenWorld = items.stream().filter(it -> it.category == MigrationItem.Category.WORLD).findFirst().get();
                String firstCopy = L10n.tr("gtnhclienttweaks.migration.world.copy", "A", 1, chosenWorld.world().payloadSize());
                boolean[] changedTile = {false};
                try {
                    MigrationEngine.executeImport(ds, items, other, "", message -> {
                        if (!message.equals(firstCopy) || changedTile[0]) return;
                        try {
                            put(source, map, "changed while copying");
                            changedTile[0] = true;
                        } catch (Exception e) { throw new AssertionError(e); }
                    });
                    throw new AssertionError("Changed file at actual world opening was accepted");
                } catch (IOException expected) {}
                check(changedTile[0] && !Files.exists(other.resolve("saves/A")) && !Files.exists(other.resolve(map)),
                    "Changed companion file at copy time cannot expose a partial world");
                put(source, map, "new");
                items = MigrationEngine.scanSource(ds, other, "");
                for (MigrationItem it : items) it.choose(true);
                try {
                    MigrationEngine.executeImport(ds, items, other, "", message -> {
                        try { put(source, "saves/A/session.lock", "new session"); }
                        catch (Exception e) { throw new AssertionError(e); }
                    });
                    throw new AssertionError("Changed world accepted");
                } catch (IOException expected) {}
                check(!Files.exists(other.resolve("saves/A")) && !Files.exists(other.resolve(map)), "No partial world");
                try {
                    MigrationEngine.executeExport(source, items, root.resolve("bad.zip"), "test", null);
                    throw new AssertionError("Stale scan exported");
                } catch (IOException expected) {}
                check(!Files.exists(root.resolve("bad.zip")), "No invalid ZIP");
                items = MigrationEngine.scanSource(ds, other, "");
                for (MigrationItem it : items) it.choose(true);
                try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(
                        source.resolve("saves/A/session.lock"), java.nio.file.StandardOpenOption.WRITE);
                     java.nio.channels.FileLock lock = channel.lock()) {
                    try {
                        MigrationEngine.executeImport(ds, items, other, "", null);
                        throw new AssertionError("Locked world accepted");
                    } catch (IOException expected) {}
                }
                try {
                    MigrationEngine.executeImport(ds, items, other, "", message -> Thread.currentThread().interrupt());
                    throw new AssertionError("Interrupted copy succeeded");
                } catch (IOException expected) {
                } finally { Thread.interrupted(); }
                check(!Files.exists(other.resolve("saves/A")), "Interrupted staging invisible");
                MigrationEngine.executeImport(ds, items, other, "", null);
                check(Files.exists(other.resolve("saves/A/level.dat")), "Retry succeeded");
            }
        } finally { deleteTree(root); }
    }

    private static void testCompanions() throws Exception {
        Path root = Files.createTempDirectory("world-data");
        Path src = root.resolve("source"), zip = root.resolve("out.zip"), target = root.resolve("target");
        String map = "journeymap/data/sp/A/tile.png", nodes = "TCNodeTracker/A/nodes.json";
        String server = "visualprospecting/server/unique-id/dim.dat";
        String client = "visualprospecting/client/test-player/unique-id/dim.dat";
        try {
            makeWorld(src, "A", "unique-id");
            for (String path : Arrays.asList(map, nodes, server, client,
                    "TCNodeTracker/sp_world/nodes.json", "TCNodeTracker/A/unrelated.txt",
                    "visualprospecting/server/A_other/dim.dat")) put(src, path, "sample");
            try (DataSource ds = DataSource.open(src)) {
                List<MigrationItem> list = MigrationEngine.scanSource(ds, target, "");
                MigrationItem it = list.stream().filter(i -> i.category == MigrationItem.Category.WORLD).findFirst().get();
                check(!it.files.contains(nodes) && it.files.containsAll(Arrays.asList(map, server, client)), "Linked by ID");
                long total = it.bytes;
                it.include(MigrationItem.Companion.MAP, false);
                check(!it.files.contains(map) && it.bytes < total, "Unlink map");
                it.include(MigrationItem.Companion.MAP, true);
                it.include(MigrationItem.Companion.NODES, true);
                it.choose(true);
                MigrationEngine.executeExport(src, list, zip, "test", null);
            }
            try (DataSource ds = DataSource.open(zip)) {
                check(!ds.exists("TCNodeTracker/sp_world") && !ds.exists("TCNodeTracker/A/unrelated.txt")
                    && !ds.exists("visualprospecting/server/A_other"), "No guessed links");
                List<MigrationItem> list = MigrationEngine.scanSource(ds, target, "");
                check(list.size() == 1, "No duplicate multiplayer items");
                list.get(0).choose(true);
                list.get(0).include(MigrationItem.Companion.NODES, true);
                MigrationEngine.executeImport(ds, list, target, "", null);
                for (String path : Arrays.asList(map, nodes, server, client))
                    check(get(target, path).equals("sample"), "Companion " + path);
            }
        } finally { deleteTree(root); }
    }

    private static void testWorldCopy() throws Exception {
        Path root = Files.createTempDirectory("world-copy");
        Path src = root.resolve("source"), zip = root.resolve("out.zip");
        try {
            makeWorld(src, "A", "");
            makeWorld(src, "B", "");
            byte[] bytes = new byte[1024 * 1024 + 1];
            bytes[bytes.length - 1] = 42;
            Files.write(src.resolve("saves/A/payload.bin"), bytes);
            for (Path input : Arrays.asList(src, zip)) {
                Path target = root.resolve(input.equals(src) ? "direct" : "unpacked");
                try (DataSource ds = DataSource.open(input)) {
                    List<MigrationItem> list = MigrationEngine.scanSource(ds, target, "");
                    for (MigrationItem it : list) it.choose(true);
                    if (input.equals(src)) MigrationEngine.executeExport(src, list, zip, "source", null);
                    else check(!ds.exists("saves/A/session.lock"), "No packaged lock");
                    MigrationEngine.executeImport(ds, list, target, "", null);
                    check(Arrays.equals(bytes, Files.readAllBytes(target.resolve("saves/A/payload.bin"))), "Streamed file");
                    check(get(target, "saves/B/DIM1/region/a.mca").equals("test chunk")
                        && !Files.exists(target.resolve("saves/B/session.lock")), "Multiple complete worlds");
                }
            }
            check(get(src, "saves/A/session.lock").equals("old lock"), "Source preserved");
        } finally { deleteTree(root); }
    }

    private static void testWorldScan() throws Exception {
        Path root = Files.createTempDirectory("scan-world");
        try (DataSource src = DataSource.open(root)) {
            makeWorld(root, "A", "unique-id");
            makeWorld(root, "NEI", "");
            makeWorld(root, "Unsafe", "../bad");
            put(root, "saves/Broken/level.dat", "bad");
            List<MigrationItem> list = MigrationEngine.scanSource(src, root, "");
            check(list.size() == 1, "Only valid saves");
            MigrationItem it = list.get(0);
            check(it.category == MigrationItem.Category.WORLD && !it.selected() && !it.recommended(), "Opt in");
            check(it.detailSummary.equals("Test World") && it.worldId.equals("unique-id")
                && it.lastModified == 12345 && it.bytes > 0 && it.files.size() == 3, "Native metadata");
            check(!it.files.contains("saves/A/session.lock"), "Never copy session lock");
        } finally { deleteTree(root); }
    }

    private static void testCompleteTree() throws Exception {
        Path root = Files.createTempDirectory("world-tree");
        try (DataSource src = DataSource.open(root)) {
            put(root, "saves/A/DIM1/region/a.mca", "payload");
            check(DataSource.hasMigratableMarker(root), "World-only instance");
            List<String> files = src.completeTree("saves/A");
            check(files.equals(Collections.singletonList("saves/A/DIM1/region/a.mca")), "Complete tree");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            src.transfer(files.get(0), out, new byte[2]);
            check("payload".equals(out.toString("UTF-8")), "Streaming copy");
            try {
                src.completeTree("saves/missing");
                throw new AssertionError("Missing tree accepted");
            } catch (IOException expected) {}
        } finally { deleteTree(root); }
    }

    private static void testNbtRoundTrip() throws IOException {
        NbtIo.Compound root = new NbtIo.Compound();
        root.putByte("b", (byte) -42);
        root.putShort("s", (short) 12345);
        root.putInt("i", 0x12345678);
        root.putLong("l", -9876543210123L);
        root.putFloat("f", 3.5f);
        root.putDouble("d", 123.456789);
        root.putByteArray("ba", new byte[]{1, 2, -3, 127});
        root.putString("str", "铁矿脉 \u2603 test");
        root.putIntArray("ia", new int[]{10, -20, 300});

        NbtIo.ListTag list = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        list.add(new NbtIo.StringTag("alpha"));
        list.add(new NbtIo.StringTag("beta"));
        root.put("list", list);

        NbtIo.Compound nested = new NbtIo.Compound();
        nested.putInt("x", 7);
        nested.put("emptyList", new NbtIo.ListTag());
        root.put("nested", nested);

        byte[] gz = NbtIo.writeCompressed(root);
        check(NbtIo.isGzipped(gz), "Expected gzipped NBT header");
        NbtIo.Compound backGz = NbtIo.readAuto(gz);
        check(root.equals(backGz), "Compressed NBT round-trip mismatch");

        byte[] raw = NbtIo.writeUncompressed(root);
        check(!NbtIo.isGzipped(raw), "Expected uncompressed NBT header");
        NbtIo.Compound backRaw = NbtIo.readAuto(raw);
        check(root.equals(backRaw), "Uncompressed NBT round-trip mismatch");
    }

    private static void testMiniJsonRoundTrip() {
        String sample = "{\n"
            + "  \"name\": \"铁\\n\\\"矿\\\"\\u4e2d\",\n"
            + "  \"intVal\": -42,\n"
            + "  \"floatVal\": 3.14159,\n"
            + "  \"flag\": true,\n"
            + "  \"none\": null,\n"
            + "  \"arr\": [1, false, {\"k\": \"v\"}]\n"
            + "}";
        Object parsed = MiniJson.parse(sample);
        String serialized = MiniJson.toJson(parsed, true);
        Object reparsed = MiniJson.parse(serialized);
        check(parsed.equals(reparsed), "MiniJson round-trip mismatch: " + serialized);
        Map<String, Object> obj = MiniJson.asObject(reparsed);
        check("铁\n\"矿\"中".equals(MiniJson.asString(obj.get("name"), "")), "Unicode/escape mismatch");
    }

    private static byte[] buildVpV3(int dim, String[] veins, int[] cx, int[] cz, byte[] dep, byte[] src, String fluidName, int fcx, int fcz, int fval) throws IOException {
        NbtIo.Compound root = new NbtIo.Compound();
        root.putInt("version", 3);
        root.putInt("dim", dim);

        NbtIo.Compound ores = new NbtIo.Compound();
        NbtIo.ListTag palette = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        int[] idx = new int[veins.length];
        for (int i = 0; i < veins.length; i++) {
            palette.add(new NbtIo.StringTag(veins[i]));
            idx[i] = i;
        }
        ores.put("palette", palette);
        ores.putIntArray("chunkX", cx);
        ores.putIntArray("chunkZ", cz);
        ores.putIntArray("veinTypeIndex", idx);
        ores.putByteArray("depleted", dep);
        ores.putByteArray("source", src);
        root.put("ores", ores);

        NbtIo.Compound fluids = new NbtIo.Compound();
        if (fluidName != null) {
            NbtIo.ListTag fp = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
            fp.add(new NbtIo.StringTag(fluidName));
            fluids.put("palette", fp);
            fluids.putIntArray("chunkX", new int[]{fcx});
            fluids.putIntArray("chunkZ", new int[]{fcz});
            fluids.putIntArray("fluidTypeIndex", new int[]{0});
            int[] data = new int[64];
            data[0] = fval;
            fluids.putIntArray("chunkData", data);
            fluids.putInt("chunkDataSize", 64);
        }
        root.put("fluids", fluids);
        return NbtIo.writeCompressed(root);
    }

    private static byte[] buildVpV2(int dim, String[] veins, int[] cx, int[] cz, byte[] dep) throws IOException {
        NbtIo.Compound root = new NbtIo.Compound();
        root.putInt("dim", dim);
        NbtIo.Compound ores = new NbtIo.Compound();
        NbtIo.ListTag names = new NbtIo.ListTag((byte) NbtIo.TAG_STRING);
        for (String v : veins) names.add(new NbtIo.StringTag(v));
        ores.put("veinTypeNames", names);
        ores.putIntArray("chunkX", cx);
        ores.putIntArray("chunkZ", cz);
        ores.putByteArray("depleted", dep);
        root.put("ores", ores);
        return NbtIo.writeCompressed(root);
    }

    private static void testVpMergers() throws IOException {
        // v3 + v3: trust level + depleted OR + fluid merge
        byte[] srcV3 = buildVpV3(0,
            new String[]{"ore.mix.copper", "ore.mix.iron"},
            new int[]{1, 10}, new int[]{1, 10},
            new byte[]{1, 0},
            new byte[]{1, 2}, // GENERATED(trust 3), RESCAN(trust 1)
            "oil", 0, 0, 500
        );
        byte[] dstV3 = buildVpV3(0,
            new String[]{"ore.mix.tin", "ore.mix.gold"},
            new int[]{1, 20}, new int[]{1, 20},
            new byte[]{0, 0},
            new byte[]{2, 1}, // RESCAN(trust 1), GENERATED(trust 3)
            "natural_gas", 8, 8, 300
        );
        MergeResult m1 = Prospecting.mergeVpDim(srcV3, dstV3);
        check(m1.changed && m1.addedCount == 1 && m1.secondaryAddedCount == 1, "Expected 1 added vein and 1 fluid");
        Prospecting.VpDimStats stats = Prospecting.inspectVpDim(m1.data);
        check(stats.version == 3 && stats.oreVeins == 3 && stats.undergroundFluids == 2, "Unexpected merged VP stats");

        NbtIo.Compound mergedRoot = NbtIo.readAuto(m1.data);
        NbtIo.Compound ores = mergedRoot.getCompound("ores");
        int[] mcx = ores.getIntArray("chunkX");
        int[] mvidx = ores.getIntArray("veinTypeIndex");
        byte[] mdep = ores.getByteArray("depleted");
        NbtIo.ListTag mpal = ores.getList("palette");
        boolean verified11 = false;
        for (int i = 0; i < mcx.length; i++) {
            if (mcx[i] == 1) {
                check("ore.mix.copper".equals(mpal.getString(mvidx[i])), "Higher trust source should overwrite veinType");
                check(mdep[i] == 1, "Depleted flag should be OR-merged");
                verified11 = true;
            }
        }
        check(verified11, "Missing chunkX=1 after merge");

        // v2 + v3 merge
        byte[] srcV2 = buildVpV2(-1, new String[]{"ore.mix.sulfur"}, new int[]{-3}, new int[]{5}, new byte[]{1});
        MergeResult passthrough = Prospecting.mergeVpDim(srcV2, null);
        check(Arrays.equals(srcV2, passthrough.data), "Missing dst should passthrough v2 bytes untouched");

        byte[] dstV3Nether = buildVpV3(-1, new String[]{"ore.mix.netherquartz"}, new int[]{4}, new int[]{4}, new byte[]{0}, new byte[]{1}, null, 0, 0, 0);
        MergeResult m2 = Prospecting.mergeVpDim(srcV2, dstV3Nether);
        check(m2.changed && m2.addedCount == 1, "Expected v2 -> v3 merge");
        check(Prospecting.inspectVpDim(m2.data).oreVeins == 2, "Expected 2 veins after v2+v3 merge");

        // Unknown v4 safety
        NbtIo.Compound v4 = new NbtIo.Compound();
        v4.putInt("version", 4);
        byte[] v4Bytes = NbtIo.writeCompressed(v4);
        MergeResult skipV4 = Prospecting.mergeVpDim(v4Bytes, dstV3Nether);
        check(!skipV4.changed && skipV4.warning != null && Arrays.equals(dstV3Nether, skipV4.data), "v4 must be skipped safely");
    }

    private static byte[] makePng(int leftColor, int rightColor) throws IOException {
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) {
            img.setRGB(0, y, leftColor);
            img.setRGB(1, y, leftColor);
            img.setRGB(2, y, rightColor);
            img.setRGB(3, y, rightColor);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }

    private static void testJmHelpers() throws IOException {
        String id = JourneyMap.extractJmWorldId("Example~Old~_22222222~2222~4222~8222~222222222222");
        check("22222222~2222~4222~8222~222222222222".equals(id), "WorldId extraction failed: " + id);
        check(JourneyMap.extractJmWorldId("LOCAL") == null, "Expected null worldId for LOCAL");

        byte[] wp1 = "{\"name\":\"铁\",\"x\":10,\"y\":30,\"z\":-20,\"dimensions\":[0]}".getBytes(StandardCharsets.UTF_8);
        byte[] wp2 = "{\"name\":\"铁\",\"x\":10,\"y\":30,\"z\":-20,\"dimensions\":[0]}".getBytes(StandardCharsets.UTF_8);
        check(JourneyMap.waypointDedupKey(wp1, "a.json").equals(JourneyMap.waypointDedupKey(wp2, "b.json")), "Waypoint dedup key mismatch");

        byte[] srcPng = makePng(0xFFFF0000, 0xFF00FF00);
        byte[] dstPng = makePng(0xFF0000FF, 0x00000000);
        byte[] mergedPng = JourneyMap.mergeJmTilePng(srcPng, dstPng);
        check(mergedPng != null, "Expected merged PNG bytes");
        BufferedImage out = ImageIO.read(new ByteArrayInputStream(mergedPng));
        check(out.getRGB(0, 0) == 0xFF0000FF, "Existing non-transparent dst pixel must be preserved");
        check(out.getRGB(2, 0) == 0xFF00FF00, "Transparent dst pixel must be filled from src");
        check(JourneyMap.mergeJmTilePng(srcPng, mergedPng) == null, "No-op tile merge should return null");
    }

    private static void testTcNodesMerger() {
        byte[] empty = "[]".getBytes(StandardCharsets.UTF_8);
        check(ThaumcraftNodes.countTcNodes(empty) == 0, "Empty TC node list count must be 0");
        byte[] src = "[{\"x\":1,\"y\":64,\"z\":2,\"dimID\":0,\"type\":\"NORMAL\",\"compound\":{\"ignis\":10}},{\"x\":9,\"y\":70,\"z\":8,\"dimID\":-1,\"type\":\"HUNGRY\"}]".getBytes(StandardCharsets.UTF_8);
        byte[] dst = "[{\"x\":1,\"y\":64,\"z\":2,\"dimID\":0,\"type\":\"PURE\"}]".getBytes(StandardCharsets.UTF_8);
        MergeResult res = ThaumcraftNodes.mergeTcNodes(src, dst);
        check(res.changed && res.addedCount == 1 && ThaumcraftNodes.countTcNodes(res.data) == 2, "Expected 2 nodes after dedup merge");
        String outText = new String(res.data, StandardCharsets.UTF_8);
        check(outText.contains("\"PURE\"") && outText.contains("\"HUNGRY\""), "Target node must stay and new node added");
    }

    private static void testNeiMergers() {
        byte[] dstFav = "{\"item\":{\"strId\":\"minecraft:stone\"}}\n".getBytes(StandardCharsets.UTF_8);
        byte[] srcFav = "{\"item\":{\"strId\":\"minecraft:stone\"}}\n{\"item\":{\"strId\":\"minecraft:iron_ingot\"}}\n".getBytes(StandardCharsets.UTF_8);
        MergeResult favRes = NeiBookmarks.mergeNeiFavorites(srcFav, dstFav);
        check(favRes.changed && favRes.addedCount == 1, "Expected 1 new favorite");

        byte[] dstBm = ("; {\"groups\":{\"0\":{\"viewmode\":\"DEFAULT\"},\"3\":{\"viewmode\":\"TODO_LIST\"}}}\n"
            + "{\"item\":{\"strId\":\"a\"},\"groupId\":0}\n"
            + "{\"item\":{\"strId\":\"b\"},\"groupId\":3}\n").getBytes(StandardCharsets.UTF_8);
        byte[] srcBm = ("; {\"groups\":{\"0\":{\"viewmode\":\"DEFAULT\"},\"3\":{\"viewmode\":\"CUSTOM\"}}}\n"
            + "{\"item\":{\"strId\":\"a\"},\"groupId\":0}\n"
            + "{\"item\":{\"strId\":\"c\"},\"groupId\":3}\n").getBytes(StandardCharsets.UTF_8);
        MergeResult bmRes = NeiBookmarks.mergeNeiBookmarks(srcBm, dstBm);
        check(bmRes.changed && bmRes.addedCount == 1, "Expected 1 new bookmark entry");
        String bmText = new String(bmRes.data, StandardCharsets.UTF_8);
        check(bmText.contains("\"4\"") && bmText.contains("\"groupId\":4"), "Conflicting non-zero groupId must be renumbered to 4");
    }

    private static void testServersDatMerger() throws IOException {
        byte[] src = makeServersDat("OldServer", "192.0.2.24:25565", "iconA", (byte) 1,
            "Shared", "play.example.com", "iconB", (byte) 0);
        byte[] dst = makeServersDat("NewServer", "PLAY.EXAMPLE.COM", "iconNew", (byte) 1);
        MergeResult res = ServerList.mergeServersDat(src, dst);
        check(res.changed && res.addedCount == 1, "Expected 1 new server");
        check(ServerList.countServers(res.data) == 2, "Expected 2 servers after IP-dedup merge");
        NbtIo.ListTag servers = NbtIo.readAuto(res.data).getList("servers");
        check("iconNew".equals(servers.getCompound(0).getString("icon", "")), "Target icon must be preserved");
        check("iconA".equals(servers.getCompound(1).getString("icon", "")), "Added server icon must be preserved");
    }

    private static byte[] makeServersDat(Object... quads) throws IOException {
        NbtIo.Compound root = new NbtIo.Compound();
        NbtIo.ListTag list = new NbtIo.ListTag((byte) NbtIo.TAG_COMPOUND);
        for (int i = 0; i < quads.length; i += 4) {
            NbtIo.Compound s = new NbtIo.Compound();
            s.putString("name", (String) quads[i]);
            s.putString("ip", (String) quads[i + 1]);
            s.putString("icon", (String) quads[i + 2]);
            s.putByte("acceptTextures", ((Byte) quads[i + 3]).byteValue());
            list.add(s);
        }
        root.put("servers", list);
        return NbtIo.writeUncompressed(root);
    }

    private static void testStorageDiscovery() throws Exception {
        Path tmp = Files.createTempDirectory("migration-paths");
        String home = System.getProperty("user.home");
        try {
            Path game = Files.createDirectories(tmp.resolve("instances/current/.minecraft"));
            Path other = Files.createDirectories(tmp.resolve("instances/other/.minecraft"));
            System.setProperty("user.home", tmp.toString());
            put(tmp, "Desktop/GTNH-Migration-ignore.zip", "");
            put(tmp, "Downloads/GTNH-Migration-ignore.zip", "");
            put(tmp, "instances/GTNH-Migration-ignore.zip", "");
            check(MigrationEngine.discoverSources(game).isEmpty() && BackupTransaction.list(game).isEmpty()
                && !Files.exists(game.resolve("clienttweaks")), "Discovery must be scoped and read-only");
            for (Path root : Arrays.asList(game, other)) {
                put(root, "clienttweaks/packages/new.zip", "");
            }
            List<DiscoveredSource> packages = MigrationEngine.discoverSources(game);
            check(packages.size() == 2, "Discover current and sibling packs");
            for (DiscoveredSource pack : packages) {
                check(pack.isZip, "Discovered package entries must be ZIP sources");
            }
        } finally {
            if (home == null) System.clearProperty("user.home"); else System.setProperty("user.home", home);
            deleteTree(tmp);
        }
    }

    private static void testLegacyStorage() throws Exception {
        Path tmp = Files.createTempDirectory("legacy-paths");
        try {
            Path game = Files.createDirectories(tmp.resolve("instances/current/.minecraft"));
            Path other = Files.createDirectories(tmp.resolve("instances/other/.minecraft"));
            for (Path root : Arrays.asList(game, other)) {
                put(root, "clienttweaks/packages/new.zip", "");
                put(root, "gtnh-migration-exports/old.zip", "");
            }
            check(MigrationEngine.discoverSources(game).size() == 4, "Discover both layouts in both instances");
            Path legacy = game.resolve("gtnh-migration-backups/20250102-030405");
            put(legacy, "options.txt", "old");
            put(game, "options.txt", "current");
            BackupTransaction.restore(game, legacy);
            check(get(game, "options.txt").equals("old") && get(legacy, "options.txt").equals("old"),
                "Restore legacy backup in place without altering it");
            List<Path> backups = BackupTransaction.list(game);
            check(backups.size() == 2 && backups.get(1).equals(legacy)
                && backups.get(0).getParent().equals(game.resolve("clienttweaks/backups"))
                && get(backups.get(0), "files/options.txt").equals("current"), "Mixed backups sorted by timestamp");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testLegacyJournal() throws Exception {
        Path game = Files.createTempDirectory("legacy-journal");
        try {
            // Format support is independent of scanning the historical directory.
            Path moved = game.resolve("clienttweaks/backups/20250102-030406");
            String hash = java.util.Base64.getEncoder().encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest("added".getBytes(StandardCharsets.UTF_8)));
            String journal = hash + "\tscreenshots/new.png\n" + hash + "\tscreenshots/edited.png\n";
            put(moved, "added.tsv", journal);
            put(game, "screenshots/new.png", "added");
            put(game, "screenshots/edited.png", "changed");
            BackupTransaction.BackupInfo info = BackupTransaction.inspect(moved);
            check(info.legacy && info.readable && info.addedCount == 2 && !info.interrupted,
                "Recognize the old journal in the current backup directory");
            BackupTransaction.restore(game, moved);
            check(!Files.exists(game.resolve("screenshots/new.png")) && get(game, "screenshots/edited.png").equals("changed")
                && get(moved, "added.tsv").equals(journal), "Journal undo preserves edited files and archive");
        } finally {
            deleteTree(game);
        }
    }

    private static void putModIdentity(Path game, String relativeJar, String modId) throws IOException {
        Path jar = game.resolve(relativeJar);
        Files.createDirectories(jar.getParent());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("mcmod.info"));
            String metadata = "[{\"modid\":\"" + modId + "\",\"name\":\"GT: New Horizons\"}]";
            out.write(metadata.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }

    private static void testFlatParentDoesNotHideNestedClient() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-flat-parent");
        try {
            Path current = fixtureClient(tmp.resolve("Current/.minecraft"));
            Path disk = tmp.resolve("Selected");
            Path plain = disk.resolve("Ordinary");
            put(plain, "options.txt", "fixture");
            putModIdentity(plain, "mods/unrelated.jar", "ordinary");
            Path hidden = fixtureClient(plain.resolve("Custom Games/Nested"));
            Path fake = disk.resolve("MenuOnly");
            put(fake, "options.txt", "fixture");
            put(fake, "mods/GTNewHorizonsCoreMod-2.9.108.jar", "");
            put(fake, "config/CustomMainMenu/mainmenu.json",
                "{\"modid\":\"gtnhcredits\",\"text\":\"menu.gtnh.singleplayer\"}");
            InstanceDiscovery.Result found = InstanceDiscovery.scanDisks(
                current, Collections.singletonList(disk), ignored -> {});
            check(hasClient(found.sources, hidden) && !hasClient(found.sources, plain),
                "An unverified flat Minecraft folder must not prune its arbitrary nested GTNH client");
            check(!hasClient(found.sources, fake), "GTNH menu text and an empty same-name JAR cannot verify a client");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testCoreJarIdentityAndPruning() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-identity");
        try {
            Path disk = tmp.resolve("PrismLauncher/instances");
            Path current = fixtureClient(disk.resolve("Current/.minecraft"));
            Path renamed = disk.resolve("Renamed/.minecraft");
            Path corrupt = disk.resolve("Corrupt/.minecraft");
            Path wrong = disk.resolve("Wrong/.minecraft");
            Path noClient = disk.resolve("NoClient/.minecraft");
            for (Path client : Arrays.asList(renamed, corrupt, wrong)) put(client, "options.txt", "fixture");
            putModIdentity(renamed, "mods/custom-core.jar", "dreamcraft");
            put(corrupt, "mods/GTNewHorizonsCoreMod-2.9.108.jar", "not a ZIP");
            putModIdentity(wrong, "mods/GTNewHorizonsCoreMod-2.9.108.jar", "not_dreamcraft");
            putModIdentity(noClient, "mods/custom-core.jar", "dreamcraft");
            put(noClient, "saves/World/level.dat", "fixture");

            Path blockedPrefix = disk.resolve("Blocked");
            Files.write(blockedPrefix, new byte[] { 0 });
            Path blocked = blockedPrefix.resolve(".minecraft");
            Path missing = disk.resolve("Missing/.minecraft");
            putKnownInstances(current, blocked, missing);

            InstanceDiscovery.Result quick = InstanceDiscovery.quick(current);
            InstanceDiscovery.Result full = InstanceDiscovery.scanDisks(
                current, Collections.singletonList(disk), ignored -> {});
            for (InstanceDiscovery.Result scan : Arrays.asList(quick, full)) {
                check(hasClient(scan.sources, renamed), "Renaming a real GTNH core JAR cannot hide a verified client");
                check(!hasClient(scan.sources, corrupt) && !hasClient(scan.sources, wrong)
                        && !hasClient(scan.sources, noClient),
                    "A filename, wrong Forge ID or valid core without client evidence must not authenticate a client");
            }
            Path cache = current.resolve("clienttweaks/cache/known-instances.json");
            Map<String, Object> persisted = MiniJson.asObject(MiniJson.parseMetadata(
                new String(Files.readAllBytes(cache), StandardCharsets.UTF_8)));
            List<Object> paths = MiniJson.asArray(persisted.get("paths"));
            check(paths.contains(blocked.toAbsolutePath().toString())
                && !paths.contains(missing.toAbsolutePath().toString())
                && paths.contains(renamed.toRealPath().toString()),
                "A blocked ancestor must remain remembered, while a missing selected path is pruned");
        } finally {
            deleteTree(tmp);
        }
    }

    private static Path fixtureClient(Path dir) throws IOException {
        put(dir, "options.txt", "fixture");
        putModIdentity(dir, "mods/GTNewHorizonsCoreMod-2.9.108.jar", "dreamcraft");
        return dir;
    }

    private static boolean hasClient(List<DiscoveredSource> clients, Path path) throws IOException {
        Path real = path.toRealPath();
        return clients.stream().anyMatch(s -> s.path.equals(real));
    }

    private static void testInstanceDiscovery() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-discovery");
        try {
            Path launcher = tmp.resolve("PrismLauncher");
            Path current = fixtureClient(launcher.resolve("instances/New/.minecraft"));
            Path neighbor = fixtureClient(launcher.resolve("instances/GTNH 2.9.0/minecraft"));
            Path custom = fixtureClient(tmp.resolve("GTNH 玩家合集/GTNH 2.8.4/.minecraft"));
            Path extra = fixtureClient(tmp.resolve("More clients/GTNH 2.9.1"));
            Path flat = fixtureClient(tmp.resolve("Axolotl/.Axolotl/profiles/GTNH 2.9.2"));
            Path isolated = tmp.resolve("PCL2/.minecraft/versions/隔离实例");
            put(isolated, "options.txt", "fixture");
            putModIdentity(isolated, "mods/1.7.10/GTNewHorizonsCoreMod-2.9.108.jar", "dreamcraft");
            Path menu = tmp.resolve("More clients/Menu");
            put(menu, "options.txt", "fixture");
            put(menu, "config/CustomMainMenu/mainmenu.json", "{\"modid\":\"gtnhcredits\",\"text\":\"menu.gtnh.singleplayer\"}");
            put(launcher, "prismlauncher.cfg", "InstanceDir=../GTNH 玩家合集\nAdditionalInstanceDirs="
                + MiniJson.toJson(Arrays.asList("../More clients", extra.getParent().toString(),
                    "../PrismLauncher/instances"), false) + "\n");
            Path generic = launcher.resolve("instances/GTNH Fake/.minecraft");
            put(generic, "options.txt", "fixture");
            put(generic, "mods/gregtech-1.0.0.jar", "fixture");
            put(generic, "config/GTNH-ClientTweaks.properties", "fixture");
            put(generic.getParent(), "instance.cfg", "name=GTNH 9.9.9\n");
            Path newerGame = tmp.resolve("Axolotl/.Axolotl/profiles/Other 1.21");
            put(newerGame, "options.txt", "fixture");
            put(newerGame, "mods/otherwise-1.0.jar", "fixture");

            InstanceDiscovery.Result found = InstanceDiscovery.find(current, null);
            for (Path expect : Arrays.asList(neighbor, custom, extra, flat, isolated)) {
                check(hasClient(found.sources, expect), "Missed an installed GTNH layout: " + expect.getFileName());
            }
            check(!hasClient(found.sources, generic) && !hasClient(found.sources, current)
                && !hasClient(found.sources, newerGame), "Ordinary clients or the current client cannot be discovered");
            check(!hasClient(found.sources, menu), "GTNH menu text alone does not prove an installed core mod");
            check(found.sources.stream().filter(f -> f.path.equals(extra.toAbsolutePath())).count() == 1,
                "Duplicate launcher roots must not duplicate a game");
            check(found.sources.stream().anyMatch(f -> f.path.equals(flat.toAbsolutePath()) && f.modpackVersion.equals("GTNH 2.9.2")),
                "Flat instance versions must use the actual profile directory");
            check(DataSource.resolveSourcePath(neighbor.getParent()).equals(neighbor)
                && DataSource.resolveSourcePath(newerGame).equals(newerGame), "Manual path selection must remain available");
            check(!Files.exists(current.resolve("clienttweaks")), "Instance discovery must not create directories");

            put(neighbor.getParent(), "instance.cfg", "name=Renamed\n");
            gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkReopenedInstance(current, neighbor);
            Path nested = Files.createDirectories(tmp.resolve("Double/.minecraft/minecraft"));
            put(nested, "options.txt", "music:0.5");
            Path resolved = DataSource.resolveSourcePath(tmp.resolve("Double"));
            gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkExportRoot(resolved);
            try (DataSource opened = DataSource.openResolved(resolved)) {
                check(resolved.equals(nested.getParent()) && !opened.exists("options.txt"),
                    "Opening a checked path must not descend into another game");
            }

            Path selected = tmp.resolve("Extra archive");
            Path saved = fixtureClient(selected.resolve("old/client 1/.minecraft"));
            Path hidden = fixtureClient(selected.resolve("OneDrive - Example/Remote/.minecraft"));
            Path beyond = fixtureClient(selected.resolve("a/b/c/d/e/f/g/h/i/j"));
            InstanceDiscovery.Result deep = InstanceDiscovery.find(current, selected);
            check(hasClient(deep.sources, saved) && !hasClient(deep.sources, hidden) && !hasClient(deep.sources, beyond)
                && !hasClient(deep.sources, extra) && deep.limited, "Expanded search must be bounded and stay inside its chosen folder");
            check(InstanceDiscovery.find(current, selected.resolve("missing")).folderUnavailable, "Missing folder must not be presented as an empty scan");
            Thread.currentThread().interrupt();
            try {
                InstanceDiscovery.find(current, selected);
                throw new AssertionError("Cancelled discovery kept walking");
            } catch (MigrationProgress.CancelledException expected) {
                // The UI cancels asynchronously and discards late results.
            } finally {
                Thread.interrupted();
            }
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testLauncherIdentityFallback() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-launcher-identity");
        try {
            Path instances = tmp.resolve("PrismLauncher/instances");
            Path current = fixtureClient(instances.resolve("Current/.minecraft"));
            String cfg = "InstanceType=OneSix\nname=GTNH Test\n";
            String minecraft = "{\"uid\":\"net.minecraft\",\"version\":\"1.7.10\"}";
            String forge = "{\"uid\":\"net.minecraftforge\",\"version\":\"10.13.4.1614\"}";
            String pack = "{\"components\":[" + minecraft + "," + forge + "]}";
            Path good = instances.resolve("Real/minecraft");
            putModIdentity(good, "mods/GTNewHorizonsCoreMod-2.8.4.jar", "dreamcraft");
            put(good.getParent(), "instance.cfg", cfg);
            put(good.getParent(), "mmc-pack.json", pack);

            Path plain = instances.resolve("Plain/.minecraft");
            put(plain, "saves/World/level.dat", "fixture");
            put(plain.getParent(), "instance.cfg", cfg);
            put(plain.getParent(), "mmc-pack.json", pack);
            java.util.List<Path> negatives = new java.util.ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Path game = instances.resolve("Rejected" + i + "/.minecraft");
                negatives.add(game);
                putModIdentity(game, "mods/GTNewHorizonsCoreMod-2.8.4.jar", "dreamcraft");
                put(game, "saves/World/level.dat", "fixture");
                put(game, "visualprospecting/client/index.dat", "fixture");
                Path folder = game.getParent();
                if (i != 0 && i != 1) put(folder, "instance.cfg", i == 7 ? "InstanceType=OneSix\nname=\n" : cfg);
                if (i != 0 && i != 2) put(folder, "mmc-pack.json", i == 3 ? "{not-json"
                    : i == 4 ? "{}"
                    : i == 5 ? pack.replace("1.7.10", "1.12.2")
                    : i == 6 ? "{\"components\":[" + minecraft + "," + forge + "," + forge + "]}" : pack);
            }
            negatives.add(plain);
            Path dedicated = instances.resolve("Server/.minecraft");
            negatives.add(dedicated);
            putModIdentity(dedicated, "mods/GTNewHorizonsCoreMod-2.8.4.jar", "dreamcraft");
            put(dedicated, "server.properties", "level-name=world");
            put(dedicated, "forge-1.7.10-10.13.4.1614-1.7.10-universal.jar", "fixture");
            put(dedicated.getParent(), "instance.cfg", cfg);
            put(dedicated.getParent(), "mmc-pack.json", pack);

            List<Path> remembered = new java.util.ArrayList<>(negatives);
            remembered.add(good);
            List<DiscoveredSource> automatic = InstanceDiscovery.find(current, null).sources;
            putKnownInstances(current, remembered.toArray(new Path[0]));
            List<List<DiscoveredSource>> results = Arrays.asList(
                automatic, InstanceDiscovery.quick(current).sources,
                InstanceDiscovery.scanDisks(current, Collections.singletonList(instances), ignored -> {}).sources,
                InstanceDiscovery.recall(current).sources);
            for (List<DiscoveredSource> result : results) {
                check(hasClient(result, good), "Trusted launcher metadata should identify a GTNH client without options");
                for (Path negative : negatives) {
                    check(!hasClient(result, negative), "Invalid metadata or non-client must be rejected: " + negative);
                }
            }
            check(DataSource.resolveSourcePath(good.getParent()).equals(good)
                && DataSource.resolveSourcePath(plain).equals(plain), "Manual source selection must stay independent of discovery");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testDiskInstanceDiscovery() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-disk-discovery");
        try {
            Path instances = tmp.resolve("PrismLauncher/instances");
            Path current = fixtureClient(instances.resolve("New/.minecraft"));
            Path clientWithServers = fixtureClient(instances.resolve("Old/.minecraft"));
            put(clientWithServers, "servers.dat", "fixture");
            Path dedicated = instances.resolve("Dedicated/.minecraft");
            putModIdentity(dedicated, "mods/GTNewHorizonsCoreMod-2.8.4.jar", "dreamcraft");
            put(dedicated, "visualprospecting/server/cache.dat", "fixture");
            put(dedicated, "server.properties", "level-name=world");
            put(dedicated, "forge-1.7.10-10.13.4.1614-1.7.10-universal.jar", "fixture");
            InstanceDiscovery.Result auto = InstanceDiscovery.find(current, null);
            check(hasClient(auto.sources, clientWithServers) && !hasClient(auto.sources, dedicated),
                "A dedicated server is not a migration client; servers.dat is valid on a client");

            Path first = tmp.resolve("disk-A");
            Path second = tmp.resolve("disk-B");
            Path distant = fixtureClient(first.resolve("a/b/c/d/e/f/g/h/i/j/Old/.minecraft"));
            Path other = fixtureClient(second.resolve("Portable/Old/.minecraft"));
            Path protectedPath = fixtureClient(first.resolve("$RECYCLE.BIN/NotInstalled/.minecraft"));
            Path cached = fixtureClient(first.resolve("node_modules/NotInstalled/.minecraft"));
            Path deepLimit = first.resolve("z");
            for (int i = 0; i < 48; i++) deepLimit = deepLimit.resolve("z");
            Path farDeeper = fixtureClient(deepLimit.resolve("GTNH"));
            for (int i = 0; i < 100; i++) fixtureClient(first.resolve("c" + i));
            check(!hasClient(auto.sources, distant), "Normal discovery must not crawl disks");
            InstanceDiscovery.Result full = InstanceDiscovery.scanDisks(
                current, Arrays.asList(first, second, instances), ignored -> {});
            check(hasClient(full.sources, distant) && hasClient(full.sources, farDeeper),
                "Explicit disk scan must find clients deeper than 48 levels");
            check(hasClient(full.sources, other) && full.sources.size() == 104,
                "Explicit disk scan must return more than 96 distinct clients and continue to later disks");
            check(hasClient(full.sources, clientWithServers) && !hasClient(full.sources, dedicated),
                "Disk scan must preserve clients with server lists but reject dedicated servers");
            check(!hasClient(full.sources, protectedPath) && !hasClient(full.sources, cached),
                "Disk scan must not inspect protected and cache subtrees");

            try {
                InstanceDiscovery.scanDisks(current, Arrays.asList(first, second), ignored -> {
                    Thread.currentThread().interrupt();
                });
                throw new AssertionError("Cancelled disk scan kept walking");
            } catch (MigrationProgress.CancelledException expected) {
                // Cancellation in the progress callback must stop traversal.
            } finally {
                Thread.interrupted();
            }
        } finally {
            deleteTree(tmp);
        }
    }


    private static void putKnownInstances(Path game, Path... paths) throws IOException {
        java.util.Map<String, Object> cache = new java.util.LinkedHashMap<>();
        cache.put("schemaVersion", 1);
        java.util.List<String> entries = new java.util.ArrayList<>();
        for (Path path : paths) entries.add(path.toAbsolutePath().toString());
        cache.put("paths", entries);
        put(game, "clienttweaks/cache/known-instances.json", MiniJson.toJson(cache, false));
    }

    private static void testKnownInstanceDiscovery() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-recall");
        try {
            Path current = fixtureClient(tmp.resolve("New/.minecraft"));
            Path first = tmp.resolve("disk-A");
            Path second = tmp.resolve("disk-B");
            Path direct = fixtureClient(first.resolve("Old/.minecraft"));
            Path loan = fixtureClient(first.resolve("node_modules/Lent/.minecraft"));
            Path transitive = fixtureClient(first.resolve("node_modules/Transitive/.minecraft"));
            Path unselected = fixtureClient(second.resolve("Preserved/.minecraft"));
            Path notClient = second.resolve("NotGTNH");
            put(notClient, "options.txt", "fixture");
            putKnownInstances(current, unselected, notClient, second.resolve("Missing"));
            putKnownInstances(direct, loan, unselected);
            putKnownInstances(loan, transitive);
            Path directCache = direct.resolve("clienttweaks/cache/known-instances.json");
            Path loanCache = loan.resolve("clienttweaks/cache/known-instances.json");
            byte[] directBefore = Files.readAllBytes(directCache);
            byte[] loanBefore = Files.readAllBytes(loanCache);

            InstanceDiscovery.Result prior = InstanceDiscovery.recall(current);
            check(hasClient(prior.sources, unselected) && !hasClient(prior.sources, notClient)
                && !hasClient(prior.sources, direct), "Recall only verifies the current cache and ignores invalid entries");
            InstanceDiscovery.Result found = InstanceDiscovery.scanDisks(
                current, Collections.singletonList(first), ignored -> {});
            check(!found.saveFailed && hasClient(found.sources, direct) && hasClient(found.sources, loan)
                && !hasClient(found.sources, transitive) && !hasClient(found.sources, unselected),
                "Disk results borrow one hop within selected roots only");
            InstanceDiscovery.Result partial = InstanceDiscovery.scanDisks(
                current, Arrays.asList(first, tmp.resolve("Unavailable")), ignored -> {});
            check(partial.unavailableDisks == 1 && !partial.folderUnavailable && partial.skipped > 0 && hasClient(partial.sources, direct),
                "An inaccessible selected root must be reported as a partial scan, without losing the accessible results");
            InstanceDiscovery.Result recalled = InstanceDiscovery.recall(current);
            check(hasClient(recalled.sources, direct) && hasClient(recalled.sources, loan)
                && hasClient(recalled.sources, unselected) && !hasClient(recalled.sources, transitive),
                "Successful scan must merge results without wiping unselected roots or borrowing again");
            check(Arrays.equals(directBefore, Files.readAllBytes(directCache))
                && Arrays.equals(loanBefore, Files.readAllBytes(loanCache)),
                "Borrowing must never modify other installations");
        } finally {
            deleteTree(tmp);
        }
    }


    private static void testUnusableKnownInstances() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-cache-invalid");
        try {
            Path instances = tmp.resolve("PrismLauncher/instances");
            Path current = fixtureClient(instances.resolve("New/.minecraft"));
            Path direct = fixtureClient(instances.resolve("Old/.minecraft"));
            String cache = "clienttweaks/cache/known-instances.json";
            InstanceDiscovery.Result first = InstanceDiscovery.recall(current);
            check(first.sources.isEmpty() && !first.cacheUnusable && !Files.exists(current.resolve(cache)),
                "First use without a cache must not discover or write anything");

            Path disk = tmp.resolve("disk-A");
            Path borrower = fixtureClient(disk.resolve("Old/.minecraft"));
            Path concealed = fixtureClient(disk.resolve("node_modules/Lent/.minecraft"));
            Path dedicated = disk.resolve("node_modules/Dedicated/.minecraft");
            putModIdentity(dedicated, "mods/GTNewHorizonsCoreMod-2.8.4.jar", "dreamcraft");
            put(dedicated, "visualprospecting/server/cache.dat", "fixture");
            put(dedicated, "server.properties", "level-name=world");
            put(dedicated, "forge-1.7.10-10.13.4.1614-1.7.10-universal.jar", "fixture");
            putKnownInstances(borrower, dedicated);
            put(direct, cache, "{\"schemaVersion\":999,\"paths\":["
                + MiniJson.toJson(concealed.toAbsolutePath().toString(), false) + "]}");
            for (String invalid : Arrays.asList(
                "{not-json",
                "{\"schemaVersion\":999,\"paths\":["
                    + MiniJson.toJson(direct.toAbsolutePath().toString(), false) + "]}")) {
                put(current, cache, invalid);
                byte[] before = Files.readAllBytes(current.resolve(cache));
                InstanceDiscovery.Result unusable = InstanceDiscovery.recall(current);
                check(unusable.sources.isEmpty() && unusable.cacheUnusable,
                    "Malformed or newer cache must not trigger discovery");
                check(hasClient(InstanceDiscovery.quick(current).sources, direct)
                    && Arrays.equals(before, Files.readAllBytes(current.resolve(cache))),
                    "Quick must not overwrite an invalid active cache");
                InstanceDiscovery.Result found = InstanceDiscovery.scanDisks(
                    current, Arrays.asList(disk, instances), ignored -> {});
                check(hasClient(found.sources, borrower) && hasClient(found.sources, direct)
                    && !hasClient(found.sources, concealed) && !hasClient(found.sources, dedicated)
                    && !found.saveFailed && !Arrays.equals(before, Files.readAllBytes(current.resolve(cache))),
                    "Explicit disk scan may rebuild its invalid cache without yielding invalid loans");
            }
        } finally {
            deleteTree(tmp);
        }
    }


    private static void testFreshDiskWalk() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-cache-relocated");
        try {
            Path instances = tmp.resolve("PrismLauncher/instances");
            Path current = fixtureClient(instances.resolve("New/.minecraft"));
            Path quickOnly = fixtureClient(instances.resolve("QuickOnly/.minecraft"));
            Path disk = tmp.resolve("Selected");
            Path direct = fixtureClient(disk.resolve("Known/.minecraft"));
            Path protectedClient = fixtureClient(disk.resolve("node_modules/Existing/.minecraft"));
            Path temporarilyInvalid = disk.resolve("Unverifiable");
            put(temporarilyInvalid, "options.txt", "fixture");
            Path missing = disk.resolve("Missing/.minecraft");
            String newKey = "clienttweaks/cache/known-instances.json";
            putKnownInstances(current, protectedClient, temporarilyInvalid, missing);
            InstanceDiscovery.Result quick = InstanceDiscovery.quick(current);
            check(hasClient(quick.sources, quickOnly) && hasClient(quick.sources, protectedClient)
                && !hasClient(quick.sources, temporarilyInvalid), "Quick search combines reverified records and new hits");
            String afterQuick = new String(Files.readAllBytes(current.resolve(newKey)), StandardCharsets.UTF_8);
            check(afterQuick.contains(MiniJson.toJson(protectedClient.toString(), false))
                && !afterQuick.contains(MiniJson.toJson(quickOnly.toString(), false)),
                "Quick search must not persist unrelated quick-only hits");

            InstanceDiscovery.Result fresh = InstanceDiscovery.scanDisks(
                current, Collections.singletonList(disk), ignored -> {});
            check(hasClient(fresh.sources, direct) && !hasClient(fresh.sources, protectedClient),
                "Full scan must start from the real walk and ignore excluded paths");
            String stored = new String(Files.readAllBytes(current.resolve(newKey)), StandardCharsets.UTF_8);
            check(stored.contains(MiniJson.toJson(protectedClient.toString(), false))
                && stored.contains(MiniJson.toJson(temporarilyInvalid.toString(), false))
                && !stored.contains(MiniJson.toJson(missing.toString(), false)),
                "Save must preserve excluded and unverifiable records, pruning a physically missing selected path");
            Files.delete(current.resolve(newKey));
            check(!hasClient(InstanceDiscovery.quick(current).sources, protectedClient) && !Files.exists(current.resolve(newKey)),
                "Clearing the active cache must not resurrect saved records");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testFullKnownInstanceCacheKeepsScanResults() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-cache-full");
        try {
            Path current = fixtureClient(tmp.resolve("Current/.minecraft"));
            Path disk = tmp.resolve("Selected");
            Path discovered = fixtureClient(disk.resolve("Old/.minecraft"));
            Path unselected = tmp.resolve("Unselected");
            Path[] entries = new Path[4096];
            for (int i = 0; i < entries.length; i++) entries[i] = unselected.resolve("c" + i);
            putKnownInstances(current, entries);
            Path cache = current.resolve("clienttweaks/cache/known-instances.json");
            byte[] original = Files.readAllBytes(cache);
            InstanceDiscovery.Result result = InstanceDiscovery.scanDisks(
                current, Collections.singletonList(disk), ignored -> {});
            check(hasClient(result.sources, discovered) && result.saveFailed
                && Arrays.equals(original, Files.readAllBytes(cache)),
                "A full cache must report a save failure without dropping results or overwriting saved paths");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testQuickAndDiskProgress() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-quick-progress");
        try {
            Path instances = tmp.resolve("PrismLauncher/instances");
            Path current = fixtureClient(instances.resolve("New/.minecraft"));
            Path sibling = fixtureClient(instances.resolve("Old/.minecraft"));
            Path remembered = fixtureClient(tmp.resolve("Archive/deep/other/Remembered/.minecraft"));
            Path obstructed = tmp.resolve("TemporarilyBlocked");
            Files.write(obstructed, new byte[] { 0 });
            Path offline = obstructed.resolve("Previous/.minecraft");
            putKnownInstances(current, remembered, offline);
            Path knownFile = current.resolve("clienttweaks/cache/known-instances.json");
            byte[] beforeQuick = Files.readAllBytes(knownFile);
            InstanceDiscovery.Result quick = InstanceDiscovery.quick(current);
            check(hasClient(quick.sources, sibling) && hasClient(quick.sources, remembered),
                "Quick scan merges nearby clients and verified remembered paths");
            Path newlyAdded = fixtureClient(instances.resolve("Another/.minecraft"));
            InstanceDiscovery.Result next = InstanceDiscovery.quick(current);
            check(hasClient(next.sources, newlyAdded) && hasClient(next.sources, remembered),
                "A new quick scan must discover changes without losing remembered clients");
            check(Arrays.equals(beforeQuick, Files.readAllBytes(knownFile)),
                "Quick scan must retain paths blocked by a temporarily unverifiable ancestor");

            Path firstDisk = tmp.resolve("Disk-One");
            Path secondDisk = tmp.resolve("Disk-Two");
            Path missingDisk = tmp.resolve("Missing-Disk");
            Path firstClient = fixtureClient(firstDisk.resolve("Old/.minecraft"));
            Path secondClient = fixtureClient(secondDisk.resolve("Older/.minecraft"));
            Path excluded = fixtureClient(firstDisk.resolve("node_modules/NotInstalled/.minecraft"));
            java.util.List<InstanceDiscovery.DiskProgress> events = new java.util.ArrayList<>();
            InstanceDiscovery.Result result = InstanceDiscovery.scanSelectedDisks(
                current, Arrays.asList(firstDisk, missingDisk, secondDisk), events::add);
            check(hasClient(result.sources, firstClient) && hasClient(result.sources, secondClient)
                && !hasClient(result.sources, excluded), "Unreadable roots must not stop later disks or enter excluded subtrees");
            check(result.totalDisks == 3 && result.completedDisks == 2 && result.unavailableDisks == 1,
                "An unavailable disk must not count as a completed traversal");
            check(result.skipped == result.excluded + result.links + result.unreadable + result.unavailableDisks,
                "Summary must count exclusions, links, unreadable paths and unavailable drives consistently");
            check(result.excluded > 0,
                "Summary must report excluded folders");
            check(events.stream().anyMatch(p -> p.phase == InstanceDiscovery.ScanPhase.WALK
                    && p.currentDisk != null && p.totalDisks == 3)
                && events.stream().anyMatch(p -> p.phase == InstanceDiscovery.ScanPhase.SAVE
                    && p.checkedDirectories > 0 && p.found >= 2 && p.processedDisks == 3 && p.completedDisks == 2),
                "Progress must report a current disk while walking, and meaningful totals by save");
        } finally {
            deleteTree(tmp);
        }
    }


    private static void testLiveDiscoveryAndStoppedSave() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-live-scan");
        try {
            Path current = fixtureClient(tmp.resolve("Current/.minecraft"));
            Path rootA = tmp.resolve("Disk-A");
            Path rootB = tmp.resolve("Disk-B");
            Path baseline = fixtureClient(rootA.resolve("Baseline/.minecraft")).toRealPath();
            Path fresh = fixtureClient(rootA.resolve("Fresh/.minecraft")).toRealPath();
            Path later = fixtureClient(rootB.resolve("Later/.minecraft")).toRealPath();
            InstanceDiscovery.LiveScan live = new InstanceDiscovery.LiveScan(Collections.singletonList(baseline));
            java.util.List<DiscoveredSource> displayed = new java.util.ArrayList<>();
            java.util.concurrent.atomic.AtomicReference<List<DiscoveredSource>> sealed =
                new java.util.concurrent.atomic.AtomicReference<>();
            InstanceDiscovery.scanSelectedDisks(current, Arrays.asList(rootA, rootB), progress -> {
                if (progress.phase != InstanceDiscovery.ScanPhase.WALK || sealed.get() != null
                    || live.counts().confirmed < 2 || live.counts().added < 1) return;
                check(live.counts().confirmed == 2 && live.counts().added == 1,
                    "Live totals must distinguish confirmed prior entries from a new candidate");
                displayed.addAll(live.take(1));
                check(displayed.size() == 1, "Walk should publish a candidate before the scan returns");
                sealed.set(live.sealAndSnapshot());
            }, live);
            List<DiscoveredSource> stopped = sealed.get();
            check(stopped != null && stopped.size() == 2 && hasClient(stopped, baseline)
                && hasClient(stopped, fresh) && !hasClient(stopped, later),
                "Stopping retains displayed and pending results exactly once, and rejects later disk hits");
            check(live.sealAndSnapshot().size() == 2
                && live.counts().confirmed == 2 && live.counts().added == 1,
                "Sealing is repeatable and late work cannot change confirmed counts");

            // Use an unwritten fixture for the asynchronous part, so the normal worker's
            // saved results cannot make an immediate re-open or stop-save test pass by accident.
            Path stoppedGame = fixtureClient(tmp.resolve("Stopped/.minecraft"));
            Path cache = stoppedGame.resolve("clienttweaks/cache/known-instances.json");
            check(!Files.exists(cache), "Stop-save fixture must not start with a stored result");
            java.util.concurrent.atomic.AtomicBoolean success = new java.util.concurrent.atomic.AtomicBoolean();
            java.util.concurrent.CountDownLatch saved = new java.util.concurrent.CountDownLatch(1);
            InstanceDiscovery.rememberStopped(stoppedGame, stopped, ok -> { success.set(ok); saved.countDown(); });
            check(hasClient(InstanceDiscovery.recall(stoppedGame).sources, fresh),
                "Immediate refresh must see candidates even while the stop save is queued");
            check(saved.await(10, java.util.concurrent.TimeUnit.SECONDS) && success.get(),
                "Stop autosave did not succeed");
            check(Files.isRegularFile(cache) && hasClient(InstanceDiscovery.recall(stoppedGame).sources, baseline),
                "Stopped candidates must remain available after save");

            put(stoppedGame, "clienttweaks/cache/known-instances.json", "{\"schemaVersion\":999,\"paths\":[]}");
            byte[] before = Files.readAllBytes(cache);
            java.util.concurrent.CountDownLatch refused = new java.util.concurrent.CountDownLatch(1);
            InstanceDiscovery.rememberStopped(stoppedGame, stopped, ok -> { success.set(ok); refused.countDown(); });
            check(refused.await(10, java.util.concurrent.TimeUnit.SECONDS) && success.get()
                && !Arrays.equals(before, Files.readAllBytes(cache))
                && hasClient(InstanceDiscovery.recall(stoppedGame).sources, fresh),
                "Explicit stop may rebuild its invalid cache from verified scan results");
        } finally {
            deleteTree(tmp);
        }
    }


    private static void testOverlappingStoppedSaves() throws Exception {
        Path tmp = Files.createTempDirectory("gtclient-overlap-save");
        try {
            Path current = fixtureClient(tmp.resolve("Current/.minecraft"));
            Path one = fixtureClient(tmp.resolve("OldOne/.minecraft")).toRealPath();
            Path two = fixtureClient(tmp.resolve("OldTwo/.minecraft")).toRealPath();
            DiscoveredSource first = new DiscoveredSource(one, false, "Old One", "fixture");
            DiscoveredSource second = new DiscoveredSource(two, false, "Old Two", "fixture");
            java.util.concurrent.CountDownLatch saves = new java.util.concurrent.CountDownLatch(2);
            java.util.concurrent.atomic.AtomicInteger completed = new java.util.concurrent.atomic.AtomicInteger();
            java.util.function.Consumer<Boolean> listener = ok -> {
                if (ok) completed.incrementAndGet();
                saves.countDown();
            };
            Path cache = current.resolve("clienttweaks/cache/known-instances.json");
            synchronized (Class.forName("gtnhclienttweaks.migration.discovery.KnownClients")) {
                InstanceDiscovery.rememberStopped(current, Collections.singletonList(first), listener);
                InstanceDiscovery.rememberStopped(current, Collections.singletonList(second), listener);
                List<DiscoveredSource> pending = InstanceDiscovery.recall(current).sources;
                check(saves.getCount() == 2 && !Files.exists(cache)
                    && hasClient(pending, one) && hasClient(pending, two),
                    "Overlapping stop snapshots should both remain visible while persistence is blocked");
            }
            check(saves.await(10, java.util.concurrent.TimeUnit.SECONDS) && completed.get() == 2,
                "Both queued stop snapshots must report a successful save");
            Map<String, Object> persisted = MiniJson.asObject(MiniJson.parseMetadata(
                new String(Files.readAllBytes(cache), StandardCharsets.UTF_8)));
            List<Object> paths = MiniJson.asArray(persisted.get("paths"));
            check(paths.size() == 2 && paths.contains(one.toString()) && paths.contains(two.toString()),
                "Overlapping stops must merge both snapshots into the on-disk index");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testEndToEndDirectoryImport() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-mig-e2e-dir");
        try {
            Path oldInst = tmp.resolve("instances/GTNH_290");
            Path oldMc = oldInst.resolve(".minecraft");
            Files.createDirectories(oldInst);
            Files.write(oldInst.resolve("instance.cfg"), Collections.singletonList("name=GTNH 2.9.0 Old"), StandardCharsets.UTF_8);

            putModIdentity(oldMc, "mods/GTNewHorizonsCoreMod-2.9.99.jar", "dreamcraft");
            Path newInst = tmp.resolve("instances/GTNH_293");
            Path newMc = newInst.resolve(".minecraft");
            Files.createDirectories(newMc);

            String pUuid = "11111111-1111-4111-8111-111111111111";
            // Old data
            Path oldVp = oldMc.resolve("visualprospecting/client/" + pUuid + "/World_old");
            Files.createDirectories(oldVp);
            Files.write(oldVp.resolve("DIM0.dat"), buildVpV3(0, new String[]{"ore.mix.copper"}, new int[]{1}, new int[]{2}, new byte[]{0}, new byte[]{1}, null, 0, 0, 0));

            String spVpWorld = "World_33333333-3333-4333-8333-333333333333";
            Path oldVpSpClient = oldMc.resolve("visualprospecting/client/" + pUuid + "/" + spVpWorld);
            Path oldVpSpServer = oldMc.resolve("visualprospecting/server/" + spVpWorld);
            Files.createDirectories(oldVpSpClient);
            Files.createDirectories(oldVpSpServer);
            byte[] spVpDat = buildVpV3(0, new String[]{"ore.mix.tin"}, new int[]{2}, new int[]{3}, new byte[]{0}, new byte[]{1}, null, 0, 0, 0);
            Files.write(oldVpSpClient.resolve("DIM0.dat"), spVpDat);
            Files.write(oldVpSpServer.resolve("DIM0.dat"), spVpDat);

            String jmWorldId = "22222222~2222~4222~8222~222222222222";
            Path oldJm = oldMc.resolve("journeymap/data/mp/Example~Old~_" + jmWorldId);
            Files.createDirectories(oldJm.resolve("DIM0/0"));
            Files.createDirectories(oldJm.resolve("waypoints"));
            Files.write(oldJm.resolve("DIM0/0/0,0.png"), makePng(0xFFFF0000, 0xFF00FF00));
            Files.write(oldJm.resolve("waypoints/铁_1,64,2.json"), "{\"name\":\"铁\",\"x\":1,\"y\":64,\"z\":2,\"dimensions\":[0]}".getBytes(StandardCharsets.UTF_8));

            Path oldTcEmpty = oldMc.resolve("TCNodeTracker/empty_srv");
            Files.createDirectories(oldTcEmpty);
            Files.write(oldTcEmpty.resolve("nodes.json"), "[]".getBytes(StandardCharsets.UTF_8));

            Path oldTcData = oldMc.resolve("TCNodeTracker/active_srv");
            Files.createDirectories(oldTcData);
            Files.write(oldTcData.resolve("nodes.json"), "[{\"x\":5,\"y\":60,\"z\":6,\"dimID\":0}]".getBytes(StandardCharsets.UTF_8));

            Files.createDirectories(oldMc.resolve("saves/NEI/global"));
            Files.write(oldMc.resolve("saves/NEI/global/favorites.ini"), "{\"item\":{\"strId\":\"minecraft:diamond\"}}\n".getBytes(StandardCharsets.UTF_8));
            Files.write(oldMc.resolve("servers.dat"), makeServersDat("Old", "192.0.2.1:25565", "ic", (byte) 1));

            // New instance pre-existing data (renamed JM folder with same WorldID!)
            Path newJm = newMc.resolve("journeymap/data/mp/Example~New~_" + jmWorldId);
            Files.createDirectories(newJm.resolve("DIM0/0"));
            Files.write(newJm.resolve("DIM0/0/0,0.png"), makePng(0xFF0000FF, 0x00000000));
            Files.write(newMc.resolve("servers.dat"), makeServersDat("New", "192.0.2.2:25565", "ic2", (byte) 0));

            List<DiscoveredSource> found = MigrationEngine.discoverSources(newMc);
            check(found.size() == 1 && "GTNH 2.9.0 Old".equals(found.get(0).displayName), "Expected auto-discovered old instance");

            try (DataSource src = DataSource.open(oldInst)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, newMc, pUuid);
                MigrationItem jmItem = null;
                MigrationItem emptyTcItem = null;
                MigrationItem vpMpItem = null;
                MigrationItem vpSpClientItem = null;
                for (MigrationItem it : items) {
                    if (it.category == MigrationItem.Category.JM_MP) jmItem = it;
                    if (it.category == MigrationItem.Category.TC_NODES && "empty_srv".equals(it.sourceKey)) emptyTcItem = it;
                    if (it.category == MigrationItem.Category.VP_CLIENT && "World_old".equals(it.sourceKey)) vpMpItem = it;
                    if (it.category == MigrationItem.Category.VP_CLIENT && spVpWorld.equals(it.sourceKey)) vpSpClientItem = it;
                }
                check(jmItem != null && jmItem.selected(), "New map should default to its own directory");
                check(jmWorldId.equals(jmItem.worldId), "Expected JM worldId");
                check(vpMpItem != null && !vpMpItem.files.isEmpty(), "Expected MP VP metadata");
                check(vpSpClientItem == null, "Singleplayer cache must be excluded");
                check(emptyTcItem != null && emptyTcItem.empty && !emptyTcItem.selected(), "Empty TC item must default unselected");

                MigrationReport report = MigrationEngine.executeImport(src, items, newMc, pUuid, null);
                check(report.backupDir != null && Files.isDirectory(report.backupDir), "Backup directory should exist");
                check(Files.isRegularFile(report.backupDir.resolve("files/servers.dat")), "Existing servers.dat must be backed up");
                check(Files.isRegularFile(newMc.resolve("visualprospecting/client/" + pUuid + "/World_old/DIM0.dat")), "VP file missing");
                check(!Files.exists(newJm.resolve("waypoints/铁_1,64,2.json")), "Do not auto-merge renamed map");
                check(Files.isRegularFile(newMc.resolve(jmItem.sourceRelDir).resolve("waypoints/铁_1,64,2.json")), "Keep original map");
                check(!Files.exists(newMc.resolve("TCNodeTracker/active_srv")), "Nodes require consent");
                check(ServerList.countServers(Files.readAllBytes(newMc.resolve("servers.dat"))) == 2, "Merged servers.dat should have 2 entries");
                check(!Files.exists(newMc.resolve("TCNodeTracker/empty_srv")), "Unselected empty TC dir should not be written");
            }
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testEndToEndSelectiveZipExportAndImport() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-mig-e2e-zip");
        try {
            Path srcMc = tmp.resolve("src/.minecraft");
            Path dstMc = tmp.resolve("dst/.minecraft");
            Files.createDirectories(srcMc);
            Files.createDirectories(dstMc);

            String pUuid = "11111111-1111-4111-8111-111111111111";
            Files.createDirectories(srcMc.resolve("visualprospecting/client/" + pUuid + "/W1"));
            Files.write(srcMc.resolve("visualprospecting/client/" + pUuid + "/W1/DIM0.dat"),
                buildVpV3(0, new String[]{"ore.mix.coal"}, new int[]{3}, new int[]{4}, new byte[]{0}, new byte[]{1}, null, 0, 0, 0));
            Files.write(srcMc.resolve("servers.dat"), makeServersDat("Exported", "192.0.2.3:25565", "i", (byte) 1));

            Path outZip = ExportDestination.defaultExportPath(srcMc);
            check(outZip.getParent().equals(srcMc.resolve("clienttweaks/packages"))
                && !Files.exists(outZip.getParent()), "Default export preview is lazy");
            try (DataSource.DirDataSource src = new DataSource.DirDataSource(srcMc, "TestSrc", srcMc.toString())) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, srcMc, pUuid);
                for (MigrationItem it : items) {
                    // Select only VP_CLIENT, unselect servers.dat
                    it.choose(it.category == MigrationItem.Category.VP_CLIENT);
                }
                MigrationReport exportReport = MigrationEngine.executeExport(srcMc, items, outZip, "TestSrc", null);
                check(exportReport.filesWritten == 1, "Expected exactly 1 exported file");
            }

            try (ZipFile zf = new ZipFile(outZip.toFile())) {
                check(zf.getEntry(SourceInfo.MANIFEST_ENTRY) != null, "Manifest missing in zip");
                check(zf.getEntry("visualprospecting/client/" + pUuid + "/W1/DIM0.dat") != null, "VP entry missing in zip");
                check(zf.getEntry("servers.dat") == null, "Unselected servers.dat must not be exported");
            }

            try (DataSource zipSrc = DataSource.open(outZip)) {
                List<MigrationItem> items = MigrationEngine.scanSource(zipSrc, dstMc, pUuid);
                check(items.size() == 1 && items.get(0).category == MigrationItem.Category.VP_CLIENT, "Expected 1 VP item in zip");
                MigrationReport importReport = MigrationEngine.executeImport(zipSrc, items, dstMc, pUuid, null);
                check(importReport.addedVeins == 1 && Files.isRegularFile(dstMc.resolve("visualprospecting/client/" + pUuid + "/W1/DIM0.dat")),
                    "Zip import failed");
                check(!Files.exists(dstMc.resolve(SourceInfo.MANIFEST_ENTRY)), "Manifest must not be copied into .minecraft");
            }
        } finally {
            deleteTree(tmp);
        }
    }

    private static void pack(Path file, String manifest, String... paths) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            if (manifest != null) {
                out.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
                out.write(manifest.getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
            for (String path : paths) {
                out.putNextEntry(new ZipEntry(path));
                out.write("sample".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
    }

    private static void testPackIntegrity() throws Exception {
        Path root = Files.createTempDirectory("pack-integrity");
        try {
            Path file = root.resolve("pack.zip"), game = root.resolve("game");
            String v1 = "{\"formatVersion\":1,\"items\":[{\"category\":\"SHOTS\"}]}";
            String path = "screenshots/example.png";
            for (String invalid : new String[]{null, "{", "{}", v1.replace(":1", ":2"),
                    v1.replace(":1", ":2,\"formatVersion\":1"), v1.replace(":1", ":\"1\"")}) {
                pack(file, invalid, path);
                try (DataSource ignored = DataSource.open(file)) { throw new AssertionError("Invalid manifest"); }
                catch (IOException expected) {}
            }
            for (String alias : new String[]{"screenshots/./example.png", "screenshots", "Screenshots/EXAMPLE.png"}) {
                pack(file, v1, path, alias);
                try (DataSource ignored = DataSource.open(file)) { throw new AssertionError("Ambiguous path"); }
                catch (IOException expected) {}
            }
            String hash = String.join("", Collections.nCopies(64, "0"));
            pack(file, v1.replace(":1", ":1,\"sha256\":{\"" + path + "\":\"" + hash + "\"}"), path);
            try (DataSource src = DataSource.open(file)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, game, "");
                items.get(0).choose(true);
                try {
                    MigrationEngine.executeImport(src, items, game, "", null);
                    throw new AssertionError("Bad hash accepted");
                } catch (IOException expected) { check(!Files.exists(game), "Rejected pack wrote data"); }
            }
            String actual = gtnhclienttweaks.common.Sha256.toHex(
                java.security.MessageDigest.getInstance("SHA-256").digest("sample".getBytes(StandardCharsets.UTF_8)));
            pack(file, v1.replace(":1", ":1,\"sha256\":{\"" + path + "\":\"" + actual + "\"}"), path);
            byte[] bytes = Files.readAllBytes(file);
            for (int i = bytes.length - 46; i >= 0; i--) {
                if (bytes[i] == 80 && bytes[i+1] == 75 && bytes[i+2] == 1 && bytes[i+3] == 2) {
                    bytes[i+16] ^= 1; // Last central directory entry's CRC
                    break;
                }
            }
            Files.write(file, bytes);
            try (DataSource src = DataSource.open(file)) {
                MigrationEngine.executeImport(src, Collections.emptyList(), game, "", null);
                throw new AssertionError("Bad CRC accepted despite a valid file digest");
            } catch (IOException expected) {}
        } finally { deleteTree(root); }
    }

    private static void testLegacyZipReexport() throws Exception {
        Path root = Files.createTempDirectory("legacy-zip");
        try {
            Path old = root.resolve("old.zip"), converted = root.resolve("new.zip");
            Path copy = root.resolve("copy"), target = root.resolve("target");
            String path = "screenshots/example.png";
            pack(old, "{\"formatVersion\":1,\"items\":[{\"category\":\"SHOTS\"}]}", path);
            byte[] original = Files.readAllBytes(old);
            try (DataSource src = DataSource.open(old)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, copy, "");
                items.get(0).choose(true);
                MigrationEngine.executeImport(src, items, copy, "", null);
                check(get(copy, path).equals("sample"), "v1 without SHA-256");
            }
            try (DataSource src = DataSource.open(copy)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, copy, "");
                for (MigrationItem item : items) item.choose(item.category == MigrationItem.Category.SHOTS);
                MigrationEngine.executeExport(copy, items, converted, "copy", null);
            }
            try (ZipFile zip = new ZipFile(converted.toFile())) {
                Map<String, Object> manifest = MiniJson.asObject(MiniJson.parseMetadata(
                    new String(readZipAll(zip, SourceInfo.MANIFEST_ENTRY), StandardCharsets.UTF_8)));
                Map<String, Object> hashes = MiniJson.asObject(manifest.get("sha256"));
                check(hashes != null && hashes.size() == 1 && hashes.containsKey(path), "Re-export must add a digest");
            }
            try (DataSource src = DataSource.open(converted)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                items.get(0).choose(true);
                MigrationEngine.executeImport(src, items, target, "", null);
                check(get(target, path).equals("sample") && Arrays.equals(original, Files.readAllBytes(old)),
                    "Re-export must preserve the selected file and original archive");
            }
        } finally { deleteTree(root); }
    }

    private static void testZipSlipRejected() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-mig-zipslip");
        try {
            Path badZip = tmp.resolve("evil.zip");
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(badZip), StandardCharsets.UTF_8)) {
                zos.putNextEntry(new ZipEntry("../evil.txt"));
                zos.write("nope".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            boolean rejected = false;
            try (DataSource ignored = DataSource.open(badZip)) {
                // should fail
            } catch (IOException expected) {
                rejected = true;
            }
            check(rejected, "Zip Slip path must be rejected");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testReleaseUpgrades() throws Exception {
        Path root = Files.createTempDirectory("release-preferences");
        String config = "config/GTNH-ClientTweaks.properties";
        try {
            String[] versions = {"layout-only", "v2"};
            String[] layouts = {"storageLayout=MIRROR", "configVersion=2\nstorageLayoutEnabled=false"};
            for (int i = 0; i < versions.length; i++) {
                String version = versions[i];
                Path base = root.resolve(version), old = base.resolve("old/.minecraft");
                String raw = "scale=3.5\nfractionalGuiScale=false\n" + layouts[i] + "\n";
                put(old, config, raw);
                Path upgrade = base.resolve("local.properties");
                Files.write(upgrade, raw.getBytes(StandardCharsets.UTF_8));
                Properties p = ConfigStore.load(upgrade);
                boolean enabled = i == 0;
                StorageLayout layout = enabled ? StorageLayout.MIRROR : StorageLayout.ADAPTIVE;
                check(ConfigStore.enabled(p, ConfigStore.STATION_PATCH) == enabled && StorageLayout.read(p) == layout
                    && "3.5".equals(p.getProperty("scale"))
                    && !ConfigStore.enabled(p, ConfigStore.SCALE_PATCH), "Startup upgrade " + version);
                Path zip = base.resolve("preferences.zip");
                for (Path source : Arrays.asList(old, zip)) {
                    Path target = base.resolve(source == old ? "direct" : "archive");
                    String original = "configVersion=2\nstorageLayoutEnabled=" + !enabled
                        + "\nstorageLayout=SYMMETRIC\ncheckUpdates=false\nfractionalGuiScale=true\nscale=3.0\n";
                    put(target, config, original);
                    try (DataSource src = DataSource.open(source)) {
                        List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                        check(items.size() == 1 && items.get(0).category == MigrationItem.Category.TWEAKS,
                            "Recognize preferences " + version);
                        items.get(0).choose(true);
                        if (source == old) MigrationEngine.executeExport(old, items, zip, "preferences", null);
                        else {
                            String exported = new String(src.readFile(config), StandardCharsets.UTF_8);
                            check(!exported.contains("configVersion")
                                && !exported.contains("checkUpdates"), "Sparse export " + version);
                        }
                        MigrationReport report = MigrationEngine.executeImport(src, items, target, "", null);
                        String result = get(target, config);
                        // Keep an explicit target switch when the source only specifies the layout.
                        check(result.contains("storageLayoutEnabled=false") && result.contains("checkUpdates=false")
                            && result.contains("storageLayout=" + (i == 0 ? layout : StorageLayout.SYMMETRIC))
                            && result.contains("scale=3.5") && result.contains("fractionalGuiScale=false"),
                            "Imported preferences " + version + " " + result);
                        BackupTransaction.restore(target, report.backupDir);
                        check(get(target, config).equals(original), "Undo " + version);
                        put(target, config, "configVersion=99\nfuture=true\n");
                        MigrationEngine.executeImport(src, items, target, "", null);
                        check(get(target, config).equals("configVersion=99\nfuture=true\n"), "Protect future target");
                    }
                }
                check(get(old, config).equals(raw), "Unchanged source " + version);
            }
        } finally { deleteTree(root); }
    }

    private static void testConfigBackupLimit() throws Exception {
        Path root = Files.createTempDirectory("config-backups");
        try {
            Path file = root.resolve("settings.properties");
            put(root, "settings.properties.manual.bak", "keep");
            for (int i = 0; i < 5; i++) {
                put(root, "settings.properties", "configVersion=1\nsample=" + i);
                ConfigStore.load(file);
            }
            try (java.util.stream.Stream<Path> files = Files.list(root)) {
                check(files.filter(f -> f.toString().endsWith(".bak")).count() == 4, "Three backups and manual copy");
            }
            check(get(root, "settings.properties.manual.bak").equals("keep"), "Manual copy preserved");
        } finally { deleteTree(root); }
    }

    private static void testConfigStore() throws Exception {
        Path tmp = Files.createTempDirectory("gtnh-configstore");
        try {
            // 1. Fresh creation writes configVersion=2 and default keys
            Path f1 = tmp.resolve("fresh/GTNH-ClientTweaks.properties");
            Properties p1 = ConfigStore.load(f1);
            check("2".equals(p1.getProperty("configVersion")), "Expected configVersion=2 on create");
            check("false".equals(p1.getProperty("fractionalGuiScale")) && ConfigStore.enabled(p1, ConfigStore.STATION_PATCH), "Expected default fractionalGuiScale");
            check("ADAPTIVE".equals(p1.getProperty("storageLayout")), "Expected default storageLayout");
            check("3.0".equals(p1.getProperty("scale")), "Expected default scale");
            check("true".equals(p1.getProperty("checkUpdates")), "Expected default checkUpdates");
            check(Files.isRegularFile(f1), "Config file must be created");

            // 2. Rebuild once, preserving the original in a backup
            Path f2 = tmp.resolve("legacy.properties");
            String before = "fractionalGuiScale=false\nobsolete=false\n";
            Files.write(f2, before.getBytes(StandardCharsets.UTF_8));
            Properties p2 = ConfigStore.load(f2);
            check(p2.equals(p1) && ConfigStore.load(f2).equals(p1), "Discard obsolete settings");
            try (java.util.stream.Stream<Path> files = Files.list(tmp)) {
                List<Path> backups = files.filter(f -> f.toString().endsWith(".bak")).collect(java.util.stream.Collectors.toList());
                check(backups.size() == 1 && before.equals(new String(Files.readAllBytes(backups.get(0)), StandardCharsets.UTF_8)),
                    "Keep one exact backup");
            }

            // 3. 0.1.0 config (no configVersion, scale=3.5) upgrades cleanly preserving user values
            Path f3 = tmp.resolve("v010.properties");
            Files.write(f3, Arrays.asList("fractionalGuiScale=true", "scale=3.5", "storageLayout=ADAPTIVE"), StandardCharsets.UTF_8);
            Properties p3 = ConfigStore.load(f3);
            check("2".equals(p3.getProperty("configVersion")) && ConfigStore.enabled(p3, ConfigStore.SCALE_PATCH), "Existing scale patch preserved");
            check("3.5".equals(p3.getProperty("scale")), "User scale=3.5 must be preserved");
            check("true".equals(p3.getProperty("checkUpdates")), "0.1.0 config should receive default checkUpdates=true");
            check(StorageLayout.read(p3) == StorageLayout.ADAPTIVE, "User storageLayout must be preserved");

            // 4. Per-key fault tolerance: invalid scale resets only scale, keeping MIRROR and false
            Path f4 = tmp.resolve("corrupt-key.properties");
            Files.write(f4, Arrays.asList("configVersion=1", "fractionalGuiScale=false", "storageLayout=MIRROR", "scale=invalid"), StandardCharsets.UTF_8);
            Properties p4 = ConfigStore.load(f4);
            check("3.0".equals(p4.getProperty("scale")), "Invalid scale must fallback to 3.0");
            check("false".equals(p4.getProperty("fractionalGuiScale")), "Valid fractionalGuiScale must survive");
            check(StorageLayout.read(p4) == StorageLayout.MIRROR, "Valid storageLayout must survive");

            // 5. Future version protection: configVersion > 2 must never be overwritten or downgraded
            Path f5 = tmp.resolve("future.properties");
            String futureRaw = "configVersion=99\nfutureKey=keep\nstorageLayout=SYMMETRIC\nfractionalGuiScale=true\nscale=3.5\ncheckUpdates=false\n";
            Files.write(f5, futureRaw.getBytes(StandardCharsets.UTF_8));
            Properties p5 = ConfigStore.load(f5);
            check(StorageLayout.read(p5) == StorageLayout.SYMMETRIC, "Future config should still be readable per key");
            check("keep".equals(p5.getProperty("futureKey")), "Future key should remain readable");
            try {
                ConfigStore.write(f5, p1);
                throw new AssertionError("Future config overwritten");
            } catch (java.io.IOException expected) { }
            check(futureRaw.equals(new String(Files.readAllBytes(f5), StandardCharsets.UTF_8)), "Future config file must not be modified on disk");

            // 6. Clean v2 config is not rewritten on load (custom comment stays intact)
            Path f6 = tmp.resolve("clean-v2.properties");
            String cleanRaw = "# custom-keep\nconfigVersion=2\nstorageLayoutEnabled=true\nfractionalGuiScale=true\nstorageLayout=ADAPTIVE\nscale=3.5\ncheckUpdates=true\n";
            Files.write(f6, cleanRaw.getBytes(StandardCharsets.UTF_8));
            ConfigStore.load(f6);
            check(cleanRaw.equals(new String(Files.readAllBytes(f6), StandardCharsets.UTF_8)), "Clean v2 config must not be rewritten");

            // 7. Deprecated dev-only menu toggle keys are automatically stripped on load
            Path f7 = tmp.resolve("legacy-dev.properties");
            Files.write(f7, Arrays.asList("configVersion=1", "scale=3.5", "showMainSettings=false", "showPauseSettings=true"), StandardCharsets.UTF_8);
            Properties p7 = ConfigStore.load(f7);
            check(!p7.containsKey("showMainSettings") && !p7.containsKey("showPauseSettings"),
                "Deprecated dev menu toggle keys must be removed");
            String disk7 = new String(Files.readAllBytes(f7), StandardCharsets.UTF_8);
            check(!disk7.contains("showMainSettings") && !disk7.contains("showPauseSettings") && disk7.contains("scale=3.5"),
                "Cleaned config must be persisted without deprecated menu keys: " + disk7);
        } finally {
            deleteTree(tmp);
        }
    }

    private static void put(Path dir, String name, String text) throws IOException {
        Path file = dir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String get(Path dir, String name) throws IOException {
        return new String(Files.readAllBytes(dir.resolve(name)), StandardCharsets.UTF_8);
    }

    private static void testFreshPack(String version, Path game) throws Exception {
        Path root = game.getParent();
        Path unnamed = root.resolve("new game");
        String label = "GTNH " + version;
        check(label.equals(SourceInfo.detectModpackVersion(game, null)), "Unlaunched pack " + version);
        Path secondary = root.resolve("secondary/config/DreamCoreMod.properties");
        Files.createDirectories(secondary.getParent());
        Files.copy(game.resolve("config/DreamCoreMod.properties"), secondary);
        check(label.equals(SourceInfo.detectModpackVersion(root.resolve("secondary"), null)), "Secondary pack marker " + version);
        Files.createDirectories(unnamed.resolve("mods"));
        Files.copy(game.resolve("mods/sample.jar"), unnamed.resolve("mods/renamed.jar"));
        put(game, "options.txt", "fullscreen:true\n");
        Path zip = root.resolve("fresh.zip");
        try (DataSource src = DataSource.openResolved(game)) {
            ModCheck known = ModCheck.compare(src, game, unnamed, label);
            check(!known.unknownPack && !known.incomplete && known.differences.isEmpty(), "Filter official sample");
            gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkClearMods(known);
            ModCheck fallback = ModCheck.compare(src, game, unnamed, "");
            check(fallback.unknownPack && fallback.differences.size() == 1
                && fallback.differences.get(0).state == ModCheck.State.SAME, "Direct file fallback");
            MigrationEngine.executeExport(game, MigrationEngine.scanSource(src, game, ""), zip,
                "Example", null, null, false, null, true);
        }
        try (DataSource src = DataSource.openResolved(zip)) {
            ModCheck limited = ModCheck.compare(src, zip, unnamed, "");
            check(limited.unknownPack && limited.incomplete && limited.requiresWorldConfirmation()
                && limited.differences.isEmpty(), "Filtered ZIP cannot infer target-only mods: " + limited.differences.size());
            check(ModCheck.compare(src, zip, unnamed, label).differences.isEmpty(), "Known ZIP baseline");
        }
        System.out.println("Verified fresh pack metadata and official sample: " + version);
    }

    private static void testExtraMods() throws Exception {
        Path root = Files.createTempDirectory("mod-check");
        try {
            Path old = root.resolve("GTNH_2.9.0"), target = root.resolve("target"), zip = root.resolve("check.zip");
            put(old, "options.txt", "fullscreen:true\n");
            put(old, "config/optional.cfg", "unrelated");
            putModIdentity(old, "mods/private-label.jar", "optional");
            putModIdentity(old, "mods/disabled.jar", "disabled");
            putModIdentity(target, "mods/disabled.jar.disabled", "disabled");
            putModIdentity(old, "mods/1.7.10/extra.jar", "same");
            Files.copy(old.resolve("mods/1.7.10/extra.jar"), target.resolve("mods/renamed.jar"));
            putModIdentity(target, "mods/new.jar", "added");
            putModIdentity(old, "mods/tweaks.jar", "gtnhclienttweaks");
            putModIdentity(old, "mods/custom.jar", "dreamcraft");
            putModIdentity(old, "mods/changed.jar", "changed\",\"version\":\"1");
            putModIdentity(target, "mods/changed.jar", "changed\",\"version\":\"2");
            for (Path path : Arrays.asList(old, zip)) {
                try (DataSource data = DataSource.open(path)) {
                    ModCheck result = ModCheck.compare(data, path, target, "GTNH 2.9.3");
                    check(!result.incomplete && !result.unknownPack && result.missing == 3
                        && result.differences.size() == 6, "Local/ZIP mod inventory");
                    check(result.differences.stream().anyMatch(d -> d.replacement && d.id.equals("dreamcraft")),
                        "Replaced official JAR");
                    for (ModCheck.State state : Arrays.asList(ModCheck.State.VERSION, ModCheck.State.SAME,
                            ModCheck.State.DISABLED, ModCheck.State.TARGET_ONLY))
                        check(result.differences.stream().anyMatch(d -> d.state == state), "Mod state " + state);
                    gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkMods(result);
                    if (path.equals(old)) {
                        List<MigrationItem> items = MigrationEngine.scanSource(data, target, "");
                        for (MigrationItem it : items) it.choose(true);
                        MigrationEngine.executeExport(old, items, zip, "test", null, null, false, null, true);
                    } else {
                        ModCheck limited = ModCheck.compare(data, path, target, "");
                        check(limited.manifestOnly && limited.missing == 3 && limited.requiresWorldConfirmation()
                            && limited.differences.stream().noneMatch(d -> d.state == ModCheck.State.TARGET_ONLY),
                            "Limited ZIP comparison must preserve real missing and disabled mods");
                        String metadata = MiniJson.toJson(data.modSnapshot(), false);
                        check(!metadata.contains("private-label") && !data.exists("mods/private-label.jar")
                            && !data.exists("config/optional.cfg"), "Only mod identity metadata crosses instances");
                    }
                }
            }
            try (DataSource data = DataSource.open(old)) {
                List<MigrationItem> items = MigrationEngine.scanSource(data, target, "");
                for (MigrationItem it : items) it.choose(true);
                Path legacy = root.resolve("no-metadata.zip");
                MigrationEngine.executeExport(old, items, legacy, "test", null);
                try (DataSource plain = DataSource.open(legacy)) {
                    check(plain.modSnapshot() == null && ModCheck.compare(plain, legacy, target, "2.9.3").unavailable,
                        "Without consent the ZIP contains no mod list and must not imply a clean scan");
                }
            }
            try (DataSource data = DataSource.open(old)) {
                ModCheck filesOnly = ModCheck.compare(data, old, target, "");
                check(filesOnly.unknownPack && filesOnly.differences.stream().noneMatch(d -> d.replacement)
                    && filesOnly.differences.stream().anyMatch(d -> d.id.equals("same") && d.state == ModCheck.State.SAME)
                    && filesOnly.differences.stream().anyMatch(d -> d.state == ModCheck.State.DISABLED),
                    "One missing baseline must use file comparison on both sides without masking disabled mods");
            }
            putModIdentity(old, "mods/off.jar.disabled", "off");
            Files.copy(old.resolve("mods/off.jar.disabled"), target.resolve("mods/off.jar.disabled"));
            try (DataSource data = DataSource.open(old)) {
                check(ModCheck.compare(data, old, target, "").differences.stream()
                    .anyMatch(d -> d.id.equals("off") && d.state == ModCheck.State.SAME),
                    "Identical disabled files are not differences");
            }
            putModIdentity(target, "mods/duplicate.jar", "same");
            put(target, "mods/broken.jar", "not a jar");
            try (DataSource data = DataSource.open(old)) {
                ModCheck result = ModCheck.compare(data, old, target, "unknown");
                check(result.unknownPack && result.incomplete && result.missing == 1 && result.unconfirmed > 0,
                    "Incomplete target cannot prove missing JARs and must count unconfirmed mods");
                check(result.differences.stream().anyMatch(d -> d.id.equals("same")
                    && d.state == ModCheck.State.UNKNOWN), "Ambiguous identity");
                gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkModsNotices(result);
            }

            // BOM-prefixed metadata display name, hash-only identical JAR, target-side official override/disable, progress.
            Path extraOld = root.resolve("extra/GTNH_2.9.0"), extraTarget = root.resolve("extra-target");
            put(extraOld, "options.txt", "fullscreen:true\n");
            try (ZipOutputStream zos = new ZipOutputStream(
                    Files.newOutputStream(Files.createDirectories(extraOld.resolve("mods")).resolve("bom-mod.jar")))) {
                zos.putNextEntry(new ZipEntry("mcmod.info"));
                zos.write("\uFEFF[{\"modid\":\"bommod\",\"name\":\"BOM Display Name\",\"version\":\"1.2.3\"}]"
                    .getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            try (ZipOutputStream zos = new ZipOutputStream(
                    Files.newOutputStream(extraOld.resolve("mods/no-meta-lib.jar")))) {
                zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
                zos.write("Manifest-Version: 1.0\r\n".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            Files.createDirectories(extraTarget.resolve("mods"));
            Files.copy(extraOld.resolve("mods/no-meta-lib.jar"), extraTarget.resolve("mods/no-meta-lib-renamed.jar"));
            putModIdentity(extraTarget, "mods/gt-override.jar", "dreamcraft");
            putModIdentity(extraTarget, "mods/gt-disabled.jar.disabled", "gregtech");
            int[] progressCalls = {0, 0};
            try (DataSource data = DataSource.open(extraOld)) {
                ModCheck detailed = ModCheck.compare(data, extraOld, extraTarget, "GTNH 2.9.3",
                    new MigrationItem.ProgressListener() {
                        @Override public void onProgress(String message) {}
                        @Override public void onProgress(String message, int current, int total) {
                            check(total > 0 && current >= 0 && current <= total, "Bounded mod scan progress");
                            progressCalls[0]++;
                            progressCalls[1] = total;
                        }
                    });
                check(progressCalls[0] > 0 && progressCalls[1] == 5, "Expected progress reports across all 5 JARs");
                ModCheck.Difference bomDiff = detailed.differences.stream()
                    .filter(d -> d.id.equals("bommod")).findFirst().orElse(null);
                check(bomDiff != null && bomDiff.state == ModCheck.State.MISSING
                    && "BOM Display Name".equals(bomDiff.name) && "BOM Display Name".equals(bomDiff.label()),
                    "BOM mcmod.info display name must parse cleanly");
                check(detailed.differences.stream().anyMatch(d -> d.state == ModCheck.State.SAME
                    && d.sourceFile.equals("no-meta-lib.jar")),
                    "Hash-identical metadata-less JAR must report SAME");
                check(detailed.differences.stream().anyMatch(d -> d.id.equals("dreamcraft")
                    && d.state == ModCheck.State.DIFFERENT && d.replacement),
                    "Target-side official replacement must report DIFFERENT with replacement flag");
                check(detailed.differences.stream().anyMatch(d -> d.id.equals("gregtech")
                    && d.state == ModCheck.State.DISABLED) && detailed.missing == 2,
                    "Target-side disabled official mod must report DISABLED");
            }
            // Unconfirmed-only (missing == 0) must still require world import confirmation.
            Path uncOld = root.resolve("unc-old"), uncTarget = root.resolve("unc-target");
            put(uncOld, "options.txt", "fullscreen:true\n");
            putModIdentity(uncOld, "mods/only-src.jar", "onlysrc");
            put(uncTarget, "mods/broken.jar", "not a jar");
            try (DataSource data = DataSource.open(uncOld)) {
                ModCheck uncOnly = ModCheck.compare(data, uncOld, uncTarget, "GTNH 2.9.3");
                check(uncOnly.missing == 0 && uncOnly.unconfirmed == 1, "Unconfirmed-only mod state");
                gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkUnconfirmedWorldGate(uncOnly);
            }

            // Forge mcmod.info multiline strings vs strict metadata JSON checks.
            String multiline = "[{\"modid\":\"IronChest\",\"name\":\"Iron Chests\",\"description\":\"line1\n\tline2\",\"version\":\"6.1.13\"}]";
            Path multiOld = root.resolve("multi-old"), multiTarget = root.resolve("multi-target");
            put(multiOld, "options.txt", "fullscreen:true\n");
            Files.createDirectories(multiTarget.resolve("mods"));
            try (ZipOutputStream zos = new ZipOutputStream(
                    Files.newOutputStream(Files.createDirectories(multiOld.resolve("mods")).resolve("ironchest.jar")))) {
                zos.putNextEntry(new ZipEntry("mcmod.info"));
                zos.write(multiline.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            try (DataSource data = DataSource.open(multiOld)) {
                ModCheck multiCheck = ModCheck.compare(data, multiOld, multiTarget, "GTNH 2.9.3");
                check(!multiCheck.incomplete && multiCheck.missing == 1
                    && multiCheck.differences.stream().anyMatch(d -> d.id.equals("IronChest")
                        && "Iron Chests".equals(d.name) && "6.1.13".equals(d.before)),
                    "Multiline Forge mcmod.info must parse cleanly");
            }
            for (String badJson : new String[]{
                    "{\"k\":\"a\nb\"}",
                    "{\"k\":\"a\0b\"}",
                    "{\"k\":\"1\",\"k\":\"2\"}"}) {
                boolean rejected = false;
                try {
                    if (badJson.contains("\n")) MiniJson.parseMetadata(badJson);
                    else MiniJson.parseForgeMetadata(badJson);
                } catch (IllegalArgumentException expected) { rejected = true; }
                check(rejected, "Strict/Forge metadata JSON must reject unsafe input");
            }

            Path empty = Files.createDirectories(root.resolve("no-mods"));
            try (DataSource data = DataSource.openResolved(empty)) {
                gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkIncomplete(ModCheck.compare(data, empty, empty, ""));
            }
            Path same = Files.createDirectories(root.resolve("same-stamp/mods")).resolve("mod.jar");
            Object previous = null;
            for (String id : Arrays.asList("Alpha", "Bravo")) {
                try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(same))) {
                    out.setLevel(0);
                    out.putNextEntry(new ZipEntry("mcmod.info"));
                    out.write(("[{\"modid\":\"" + id + "\"}]").getBytes(StandardCharsets.UTF_8));
                }
                Files.setLastModifiedTime(same, java.nio.file.attribute.FileTime.fromMillis(1700000000000L));
                Object snapshot = ModCheck.snapshot(same.getParent().getParent(), "GTNH 2.9.3");
                check(!snapshot.equals(previous) && snapshot.toString().contains(id), "Stale same-size JAR metadata");
                previous = snapshot;
            }

            // Bounded in-memory Inventory session cache: hit, invalidation on overwrite, eviction on corruption.
            Class<?> inv = Class.forName("gtnhclienttweaks.migration.pack.Inventory");
            java.lang.reflect.Method clear = inv.getDeclaredMethod("clearCache");
            java.lang.reflect.Method hits = inv.getDeclaredMethod("cacheHits");
            java.lang.reflect.Method misses = inv.getDeclaredMethod("cacheMisses");
            clear.setAccessible(true);
            hits.setAccessible(true);
            misses.setAccessible(true);
            clear.invoke(null);
            try (DataSource data = DataSource.open(extraOld)) {
                ModCheck.compare(data, extraOld, extraTarget, "GTNH 2.9.3");
                check((Long) misses.invoke(null) == 5L && (Long) hits.invoke(null) == 0L,
                    "First scan must populate cache with 5 misses and 0 hits");
                ModCheck second = ModCheck.compare(data, extraOld, extraTarget, "GTNH 2.9.3");
                check((Long) misses.invoke(null) == 5L && (Long) hits.invoke(null) == 5L && second.missing == 2,
                    "Second scan must hit cache for all 5 unchanged JARs");
                try (ZipOutputStream zos = new ZipOutputStream(
                        Files.newOutputStream(extraOld.resolve("mods/bom-mod.jar")))) {
                    zos.putNextEntry(new ZipEntry("mcmod.info"));
                    zos.write("[{\"modid\":\"bommod\",\"name\":\"BOM Display Name\",\"version\":\"2.0.0\"}]"
                        .getBytes(StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
                ModCheck third = ModCheck.compare(data, extraOld, extraTarget, "GTNH 2.9.3");
                check((Long) misses.invoke(null) == 6L && (Long) hits.invoke(null) == 9L
                    && third.differences.stream().anyMatch(d -> d.id.equals("bommod") && "2.0.0".equals(d.before)),
                    "Overwritten JAR must invalidate its cache entry immediately");
                Files.write(extraOld.resolve("mods/bom-mod.jar"), "not a jar".getBytes(StandardCharsets.UTF_8));
                ModCheck fourth = ModCheck.compare(data, extraOld, extraTarget, "GTNH 2.9.3");
                check(fourth.incomplete && (Long) misses.invoke(null) == 7L,
                    "Corrupt JAR must evict cache entry and mark scan incomplete");
            }
        } finally { deleteTree(root); }
    }

    private static void testPreferencePolicy() throws Exception {
        String forgePath = "config/lwjgl3ify.cfg";
        String valid = "openalcontext {\nB:enableHRTF=false\n}\n";
        byte[] broken = valid.replace("}", "").getBytes(StandardCharsets.UTF_8);
        java.util.Set<MigrationItem.Category> gameOnly = Collections.singleton(MigrationItem.Category.GAME);
        List<String> parseWarnings = new java.util.ArrayList<>();
        check(gtnhclienttweaks.migration.settings.PersonalSettings.filter(forgePath, broken, gameOnly, "GTNH 2.9.3").length == 0,
            "Invalid Forge input must not export partial fields");
        byte[] damaged = valid.replace("false", "true").replace("}", "").getBytes(StandardCharsets.UTF_8);
        check(Arrays.equals(damaged, gtnhclienttweaks.migration.settings.PersonalSettings.merge(forgePath,
            valid.getBytes(StandardCharsets.UTF_8), damaged, gameOnly, null, parseWarnings, "GTNH 2.9.3"))
            && !parseWarnings.isEmpty(), "Invalid target must warn without writing");
        Path root = Files.createTempDirectory("preference-policy");
        try {
            Path old = root.resolve("GTNH_2.9.0"), target = root.resolve("target");
            String map = "journeymap/config/5.2/journeymap.minimap.config";
            String lwjgl = "config/lwjgl3ify.cfg";
            put(old, map, "{\n  \"enabled\":true\n}");
            put(target, map, "{\n  \"enabled\":1\n}");
            put(old, lwjgl, "window {\n B:borderless=false\n B:maximized=true\n}\n");
            put(target, lwjgl, "window {\n B:borderless=true\n B:maximized=false\n}\n");
            try (DataSource src = DataSource.open(old)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                for (MigrationItem item : items) {
                    item.choose(true);
                    if (item.files.contains(map)) {
                        MigrationItem.FilePreview preview = item.filePreviews.get(map);
                        check(preview.skipped() == 1 && preview.changes.isEmpty()
                            && preview.skippedSettings.get("enabled") == MigrationItem.SkipReason.INCOMPATIBLE_TYPE,
                            "Type mismatch preview");
                    }
                }
                MigrationReport report = MigrationEngine.executeImport(src, items, target, "", null);
                check(!report.warnings.isEmpty() && get(target, map).contains(":1"), "Type mismatch warning");
                check(get(target, lwjgl).contains("borderless=true") && get(target, lwjgl).contains("maximized=true"),
                    "Keep destination for pack defaults, import custom values");
            }
        } finally { deleteTree(root); }
    }

    private static void testModPreferences() throws Exception {
        Path root = Files.createTempDirectory("mod-settings");
        try {
            Path old = root.resolve("GTNH_2.9.0"), target = root.resolve("new"), zip = root.resolve("prefs.zip");
            String lwjgl = "config/lwjgl3ify.cfg", keys = "config/bogosorter/keybinds.json";
            String video = "config/angelica-options.json";
            String cfg = "# keep\r\nwindow {\r\n B:borderless=false\r\n B:maximized=false\r\n B:borderlessWindowsCompatibility=true\r\n}\r\n"
                + "openalcontext {\r\n B:enableHRTF=true\r\n}\r\ninput {\r\n S:scrollSpeedMultiplier=1.0\r\n}\r\n";
            put(old, "options.txt", "fullscreen:true\n");
            put(target, "options.txt", "fullscreen:true\n");
            put(old, lwjgl, cfg.replace("=false", "=true").replace("Compatibility=true", "Compatibility=false")
                .replace("HRTF=true", "HRTF=false").replace("1.0", "99"));
            put(target, lwjgl, cfg);
            put(old, keys, "{\"move_all\":[-99,29],\"pin_slot\":[999],\"other\":[1]}");
            put(target, keys, "{\"move_all\":[-100],\"pin_slot\":[2],\"other\":[4]}");
            put(old, video, "{\"quality\":{\"grass_quality\":\"FAST\",\"biome_blend_radius\":3},\"advanced\":{\"unsafe\":true}}");
            put(target, video, "{\"quality\":{\"grass_quality\":\"FANCY\",\"biome_blend_radius\":1},\"future\":999}");
            String[][] mods = {
                {"Waila.cfg", "general", "I:waila.cfg.posx", "400", "10000"},
                {"GregTech/Client.cfg", "client {\n iface", "I:tooltipVerbosity", "1", "2"},
                {"Schematica.cfg", "render", "B:highlightAir", "false", "true"},
                {"gtnhlib-number-formatting.cfg", "number_formatting", "S:formatPattern", "ENGINEERING", "SCIENTIFIC"}
            };
            for (String[] row : mods) {
                String base = row[1] + " {\n " + row[2] + "=";
                String end = "\n}\n" + (row[1].contains("{") ? "}\n" : "");
                put(old, "config/" + row[0], base + row[3] + end);
                put(target, "config/" + row[0], base + row[4] + end);
            }
            for (Path source : Arrays.asList(old, zip)) {
                try (DataSource src = DataSource.open(source)) {
                    List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                    for (MigrationItem item : items) item.choose(item.category == MigrationItem.Category.GAME
                        || item.category == MigrationItem.Category.KEYS);
                    MigrationItem game = items.stream().filter(it -> it.category == MigrationItem.Category.GAME).findFirst().get();
                    check(game.filePreviews.size() == (source.equals(old) ? 7 : 6)
                        && game.filePreviews.get(lwjgl).changes.size() == 2
                        && (source.equals(old) ? game.filePreviews.get("options.txt").changes.isEmpty() : !src.exists("options.txt")),
                        "The original preview retains matching files; a ZIP of that reviewed selection excludes observations and defaults");
                    gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkPreferenceDetails(game);
                    if (source.equals(old)) MigrationEngine.executeExport(old, items, zip, "prefs", null);
                    else {
                        String payload = new String(src.readFile(lwjgl), StandardCharsets.UTF_8);
                        check(!payload.contains("HRTF") && !payload.contains("Compatibility")
                            && !payload.contains("Multiplier"), "Filtered LWJGL export");
                        check(!new String(src.readFile(video), StandardCharsets.UTF_8).contains("unsafe"), "Filtered video export");
                    }
                    MigrationReport report = MigrationEngine.executeImport(src, items, target, "", null);
                    check(get(target, lwjgl).equals(cfg.replace("=false", "=true")), "LWJGL defaults and CRLF");
                    check(get(target, keys).replaceAll("\\s", "").equals("{\"move_all\":[-99,29],\"pin_slot\":[2],\"other\":[4]}"),
                        "BogoSorter action and key range");
                    String result = get(target, video).replaceAll("\\s", "");
                    check(result.contains("FAST") && result.contains("\"biome_blend_radius\":1") && result.contains("\"future\":999"),
                        "Angelica delta and target preservation");
                    for (String[] row : mods) check(get(target, "config/" + row[0]).contains(row[2] + "=" + row[3]), row[0]);
                    check(MigrationEngine.executeImport(src, items, target, "", null).filesWritten == 0, "No repeat writes");
                    BackupTransaction.restore(target, report.backupDir);
                    check(get(target, lwjgl).equals(cfg) && get(target, video).contains("FANCY"), "Restore native preferences");
                }
            }
            for (String version : Arrays.asList("2.9.1", "2.9.2", "2.9.3", "unknown")) {
                Path instance = root.resolve("GTNH_" + version);
                put(instance, "options.txt", "fullscreen:true\n");
                put(instance, lwjgl, cfg.replace("HRTF=true", "HRTF=false").replace("borderless=false", "borderless=true"));
                try (DataSource src = DataSource.open(instance)) {
                    List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                    for (MigrationItem item : items) item.choose(item.category == MigrationItem.Category.GAME);
                    MigrationReport report = MigrationEngine.executeImport(src, items, target, "", null);
                    check(get(target, lwjgl).contains("HRTF=false") == !version.equals("unknown"), "HRTF " + version);
                    if (version.equals("unknown")) {
                        check(report.filesWritten == 0 && get(target, lwjgl).equals(cfg), "Unknown baseline must not write");
                    } else BackupTransaction.restore(target, report.backupDir);
                }
            }
        } finally { deleteTree(root); }
    }

    private static void testCustomConfigs() throws Exception {
        Path root = Files.createTempDirectory("custom-cfgs");
        try {
            // 1. renderPollutionFog migrates under GAME only when changed from default (true)
            Path fogSrc = root.resolve("GTNH_2.9.0"), fogDst = root.resolve("GTNH_2.9.3");
            String gtClient = "config/GregTech/Client.cfg";
            put(fogSrc, gtClient, "client {\n    render {\n        B:renderPollutionFog=false\n    }\n}\n");
            put(fogDst, gtClient, "client {\n    render {\n        B:renderPollutionFog=true\n    }\n}\n");
            try (DataSource src = DataSource.open(fogSrc)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, fogDst, "");
                MigrationItem game = items.stream().filter(i -> i.category == MigrationItem.Category.GAME).findFirst().get();
                check(game.filePreviews.get(gtClient).changes.containsKey("client.render.B:renderPollutionFog"),
                    "renderPollutionFog change must appear in GAME preview");
                for (MigrationItem it : items) it.choose(it.category == MigrationItem.Category.GAME);
                MigrationEngine.executeImport(src, items, fogDst, "", null);
                check(get(fogDst, gtClient).contains("B:renderPollutionFog=false"), "renderPollutionFog migrated");
            }
            put(fogSrc, gtClient, "client {\n    render {\n        B:renderPollutionFog=true\n    }\n}\n");
            try (DataSource src = DataSource.open(fogSrc)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, fogDst, "");
                check(items.stream().noneMatch(i -> i.category == MigrationItem.Category.GAME),
                    "Unchanged default renderPollutionFog must be filtered out");
            }

            // 2. Curated singleplayer gameplay rules allowlist (opt-in, default unchecked)
            Path old = root.resolve("src/GTNH_2.9.0");
            Path target = root.resolve("dst/GTNH_2.9.3");
            Path zip = root.resolve("custom-cfgs.zip");
            String pollutionPath = "config/GregTech/Pollution.cfg";
            String gtPath = "config/GregTech/GregTech.cfg";
            String solPath = "config/SpiceOfLife.cfg";
            String rtPath = "config/RandomThings.cfg";
            String infernalPath = "config/InfernalMobs.cfg";
            String pollutionTarget = "# keep comment\r\npollution {\r\n    B:\"Activate Pollution\"=true\r\n    I:pollutionEBFPerSecond=400\r\n}\r\n";
            String pollutionSource = "# source comment\r\npollution {\r\n    B:\"Activate Pollution\"=false\r\n    I:pollutionEBFPerSecond=999\r\n}\r\n";
            String gtTarget = "gregtech {\n    machines {\n        B:machineExplosions=true\n    }\n    debug {\n        B:D1=false\n    }\n}\n";
            String gtSource = "gregtech {\n    machines {\n        B:machineExplosions=false\n    }\n    debug {\n        B:D1=true\n    }\n}\n";
            String solTarget = "\" main \" {\n    B:food.modifier.enabled=true\n}\n";
            String solSource = "\" main \" {\n    B:food.modifier.enabled=false\n}\n";
            String rtTarget = "settings {\n    D:BloodMoonChance=0.01\n}\n";
            String rtSource = "settings {\n    D:BloodMoonChance=0\n}\n";
            String infernalTarget = "general {\n    I:eliteRarity=20\n    I:ultraRarity=10\n}\n";
            String infernalSource = "general {\n    I:eliteRarity=100\n    I:ultraRarity=0\n}\n";
            put(old, pollutionPath, pollutionSource);
            put(target, pollutionPath, pollutionTarget);
            put(old, gtPath, gtSource);
            put(target, gtPath, gtTarget);
            put(old, solPath, solSource);
            put(target, solPath, solTarget);
            put(old, rtPath, rtSource);
            put(target, rtPath, rtTarget);
            put(old, infernalPath, infernalSource);
            put(target, infernalPath, infernalTarget);
            // Anti-regression: mod-rewritten / non-allowlisted configs must NEVER appear
            put(old, "config/buildcraft/main.cfg", "general {\n    S:version=7.1.65\n}\n");
            put(target, "config/buildcraft/main.cfg", "general {\n    S:version=7.1.66\n}\n");
            put(old, "config/angelica-modules.cfg", "general {\n    B:enableIris=false\n}\n");
            put(old, "config/betterquesting.cfg", "notifications {\n    B:\"Notification Hint Seen\"=true\n}\n");
            put(old, "config/defaultserverlist.cfg", "general {\n    S:servers=example.com:25565\n}\n");
            put(old, "options.txt", "fov:0.5\n");
            put(target, "options.txt", "fov:0.7\n");

            List<String> allCuratedKeys = Arrays.asList(
                "pollution.B:\"Activate Pollution\"", "pollution.B:furnacesPollute",
                "pollution.B:railcraftPollutes", "pollution.B:rocketsPollute",
                "pollution.B:pollutionBlockRecolor",
                "gregtech.machines.B:machineExplosions", "gregtech.machines.B:machineFireExplosions",
                "gregtech.machines.B:machineRainExplosions", "gregtech.machines.B:machineThunderExplosions",
                "gregtech.machines.B:machineNonWrenchExplosions", "gregtech.machines.B:machineFlammable",
                "gregtech.machines.B:machineWireFire", "gregtech.general.B:enableCleanroom",
                "gregtech.general.B:timber", "gregtech.general.B:harderMobSpawner",
                "gregtech.general.B:lowGravProcessing",
                "features.networkfeatures.B:Channels",
                "general.B:wuss_mode", "general.B:biome_taint_from_flux", "general.I:biome_taint_spread",
                "general.B:wussMode", "general.B:addWarpEffects",
                " main .B:food.modifier.enabled",
                "settings.D:BloodMoonChance", "settings.B:BloodMoonNoSleep",
                "general.I:eliteRarity", "general.I:ultraRarity", "general.I:infernoRarity"
            );
            gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkCustomConfigLabels(allCuratedKeys);

            // Check UI tree, default-unchecked, preset exclusion, anti-regression, and REVIEW notice
            try (DataSource src = DataSource.open(old)) {
                List<MigrationItem> scanItems = MigrationEngine.scanSource(src, target, "");
                MigrationItem pol = scanItems.stream()
                    .filter(i -> i.category == MigrationItem.Category.CUSTOM_CFG && pollutionPath.equals(i.sourceRelDir))
                    .findFirst().orElse(null);
                MigrationItem gt = scanItems.stream()
                    .filter(i -> i.category == MigrationItem.Category.CUSTOM_CFG && gtPath.equals(i.sourceRelDir))
                    .findFirst().orElse(null);
                MigrationItem sol = scanItems.stream()
                    .filter(i -> i.category == MigrationItem.Category.CUSTOM_CFG && solPath.equals(i.sourceRelDir))
                    .findFirst().orElse(null);
                MigrationItem rt = scanItems.stream()
                    .filter(i -> i.category == MigrationItem.Category.CUSTOM_CFG && rtPath.equals(i.sourceRelDir))
                    .findFirst().orElse(null);
                MigrationItem inf = scanItems.stream()
                    .filter(i -> i.category == MigrationItem.Category.CUSTOM_CFG && infernalPath.equals(i.sourceRelDir))
                    .findFirst().orElse(null);
                check(pol != null && gt != null && sol != null && rt != null && inf != null,
                    "All allowlisted modified gameplay files detected");
                check(!pol.selected() && !pol.recommended() && !gt.selected() && !sol.selected() && !rt.selected() && !inf.selected(),
                    "CUSTOM_CFG items must be unchecked by default");
                for (String forbidden : Arrays.asList("buildcraft/main.cfg", "angelica-modules.cfg",
                        "betterquesting.cfg", "defaultserverlist.cfg")) {
                    check(scanItems.stream().noneMatch(i -> i.sourceRelDir.contains(forbidden)),
                        "Non-allowlisted config must never appear: " + forbidden);
                }
                MigrationItem.FilePreview polPreview = pol.filePreviews.get(pollutionPath);
                check(polPreview.changes.size() == 1 && polPreview.changes.containsKey("pollution.B:\"Activate Pollution\""),
                    "Unlisted key pollutionEBFPerSecond must be ignored");
                MigrationItem.FilePreview gtPreview = gt.filePreviews.get(gtPath);
                check(gtPreview.changes.size() == 1 && gtPreview.changes.containsKey("gregtech.machines.B:machineExplosions"),
                    "Unlisted key gregtech.debug.B:D1 must be ignored");
                MigrationItem.FilePreview infPreview = inf.filePreviews.get(infernalPath);
                check(infPreview.changes.size() == 1 && infPreview.changes.containsKey("general.I:eliteRarity"),
                    "Out-of-range ultraRarity=0 must be rejected");
                check(sol.filePreviews.get(solPath).changes.containsKey(" main .B:food.modifier.enabled"),
                    "Spaced quoted section ' main ' must appear in preview");
                check(rt.filePreviews.get(rtPath).changes.containsKey("settings.D:BloodMoonChance"),
                    "BloodMoonChance=0 must be accepted");

                // Out-of-range double (2.0) and float-equal default (0.010) must be ignored
                Path badRt = root.resolve("badRt/GTNH_2.9.0");
                put(badRt, rtPath, "settings {\n    D:BloodMoonChance=2.0\n}\n");
                try (DataSource badSrc = DataSource.open(badRt)) {
                    check(MigrationEngine.scanSource(badSrc, target, "").stream()
                        .noneMatch(i -> i.category == MigrationItem.Category.CUSTOM_CFG),
                        "Out-of-range BloodMoonChance=2.0 must be rejected");
                }
                Path sameRt = root.resolve("sameRt/GTNH_2.9.0");
                put(sameRt, rtPath, "settings {\n    D:BloodMoonChance=0.010\n}\n");
                try (DataSource sameSrc = DataSource.open(sameRt)) {
                    check(MigrationEngine.scanSource(sameSrc, target, "").stream()
                        .noneMatch(i -> i.category == MigrationItem.Category.CUSTOM_CFG),
                        "Numerically equal BloodMoonChance (0.010 vs 0.01) must be ignored");
                }

                // UI checks across languages and window sizes
                gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkCustomConfigs(scanItems);
            }

            // Direct import + ZIP export/import round-trip + backup/restore
            for (Path source : Arrays.asList(old, zip)) {
                try (DataSource src = DataSource.open(source)) {
                    List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                    for (MigrationItem it : items) it.choose(it.category == MigrationItem.Category.CUSTOM_CFG);
                    if (source.equals(old)) {
                        MigrationEngine.executeExport(old, items, zip, "custom", null);
                        try (ZipFile zf = new ZipFile(zip.toFile(), StandardCharsets.UTF_8)) {
                            check(zf.getEntry("config/buildcraft/main.cfg") == null
                                && zf.getEntry("config/angelica-modules.cfg") == null
                                && zf.getEntry("config/betterquesting.cfg") == null,
                                "ZIP export must exclude non-allowlisted configs");
                            String exportedPol = new String(readZipAll(zf, pollutionPath), StandardCharsets.UTF_8);
                            check(exportedPol.contains("B:\"Activate Pollution\"=false")
                                && !exportedPol.contains("pollutionEBFPerSecond"),
                                "ZIP export must contain only allowlisted modified keys");
                            String exportedSol = new String(readZipAll(zf, solPath), StandardCharsets.UTF_8);
                            check(exportedSol.contains("\" main \" {")
                                && exportedSol.contains("B:food.modifier.enabled=false"),
                                "ZIP export must quote ' main ' section");
                        }
                    }
                    MigrationReport report = MigrationEngine.executeImport(src, items, target, "", null);
                    String afterPol = get(target, pollutionPath);
                    check(afterPol.equals(pollutionTarget.replace("=true", "=false")),
                        "Pollution.cfg must replace in-place preserving comments, CRLF and unlisted keys");
                    String afterGt = get(target, gtPath);
                    check(afterGt.contains("B:machineExplosions=false") && afterGt.contains("B:D1=false"),
                        "GregTech.cfg must preserve unlisted debug keys");
                    check(get(target, solPath).contains("B:food.modifier.enabled=false"),
                        "SpiceOfLife.cfg must apply food.modifier.enabled=false");
                    check(get(target, rtPath).contains("D:BloodMoonChance=0"),
                        "RandomThings.cfg must apply BloodMoonChance=0");
                    check(get(target, infernalPath).contains("I:eliteRarity=100") && get(target, infernalPath).contains("I:ultraRarity=10"),
                        "InfernalMobs.cfg must apply valid key and ignore out-of-range key");
                    check(get(target, "config/buildcraft/main.cfg").contains("7.1.66"),
                        "buildcraft/main.cfg must remain untouched");
                    BackupTransaction.BackupInfo info = BackupTransaction.inspect(report.backupDir);
                    check(info.scopeTags.contains(L10n.tr("gtnhclienttweaks.migration.cat.customCfg")),
                        "Backup scope must include CUSTOM_CFG");
                    BackupTransaction.restore(target, report.backupDir);
                    check(get(target, pollutionPath).equals(pollutionTarget)
                        && get(target, solPath).equals(solTarget)
                        && get(target, gtPath).equals(gtTarget),
                        "Restore must revert modified gameplay configs");
                }
            }

            // Missing target file & missing target key warnings
            Path emptyTarget = root.resolve("emptyTarget");
            Files.createDirectories(emptyTarget);
            put(emptyTarget, solPath, "\" main \" {\n    B:other=true\n}\n");
            try (DataSource src = DataSource.open(old)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, emptyTarget, "");
                for (MigrationItem it : items) it.choose(it.category == MigrationItem.Category.CUSTOM_CFG);
                MigrationReport report = MigrationEngine.executeImport(src, items, emptyTarget, "", null);
                check(!Files.exists(emptyTarget.resolve(pollutionPath)) && report.warnings.size() >= 2,
                    "Missing target file and missing target key must warn without creating files");
            }

            // Unknown source version yields zero CUSTOM_CFG items
            Path partial = root.resolve("partial/GTNH_2.9.0");
            Path destination = root.resolve("partial/GTNH_2.9.3");
            put(partial, infernalPath, infernalSource.replace("ultraRarity=0", "ultraRarity=100"));
            put(destination, infernalPath, infernalTarget);
            put(partial, pollutionPath, "pollution {\n");
            try (DataSource src = DataSource.open(partial)) {
                gtnhclienttweaks.migration.model.ScanCoverage coverage = new gtnhclienttweaks.migration.model.ScanCoverage();
                List<MigrationItem> choices = MigrationEngine.scanSource(src, destination, "", null, coverage);
                check(coverage.fileErrors(MigrationItem.Category.CUSTOM_CFG).containsKey(pollutionPath), "Broken config must not look unchanged");
                MigrationItem rules = choices.stream().filter(it -> it.category == MigrationItem.Category.CUSTOM_CFG)
                    .findFirst().get();
                check(rules.ruleChanges().size() == 2, "Both changed rules must be offered");
                rules.choose(true);
                rules.toggleRule("general.I:ultraRarity");
                check(rules.selectedRuleCount() == 1, "Partial selection");
                Path filtered = root.resolve("filtered.zip");
                MigrationEngine.executeExport(partial, choices, filtered, "example", null);
                try (ZipFile zf = new ZipFile(filtered.toFile(), StandardCharsets.UTF_8)) {
                    String data = new String(readZipAll(zf, infernalPath), StandardCharsets.UTF_8);
                    check(data.contains("eliteRarity=100") && !data.contains("ultraRarity"), "Partial export");
                }
                MigrationEngine.executeImport(src, choices, destination, "", null);
                check(get(destination, infernalPath).equals(infernalTarget.replace("eliteRarity=20", "eliteRarity=100")),
                    "Partial import preserves unchecked rule");
                put(destination, infernalPath, infernalSource.replace("ultraRarity=0", "ultraRarity=100"));
                gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkMatchingRules(partial, destination);
            }
            Path unknownSrc = root.resolve("GTNH_unknown");
            put(unknownSrc, pollutionPath, pollutionSource);
            try (DataSource src = DataSource.open(unknownSrc)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                check(items.stream().noneMatch(i -> i.category == MigrationItem.Category.CUSTOM_CFG),
                    "Unknown source pack version must yield zero CUSTOM_CFG items");
            }
        } finally { deleteTree(root); }
    }

    private static byte[] readZipAll(ZipFile zf, String name) throws IOException {
        try (java.io.InputStream in = zf.getInputStream(zf.getEntry(name))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void testRecommendations() throws Exception {
        Path root = Files.createTempDirectory("dev7-policy");
        try {
            Path old = root.resolve("old"), target = root.resolve("target");
            String bm = "saves/NEI/global/bookmarks.ini";
            String header = "; {\"groups\":{}}\n";
            String pages = header + "{\"item\":1}\n" + header + "{\"item\":2}\n";
            put(old, bm, pages);
            put(old, "options.txt", "lang:zh_CN\n");
            put(old, "TCNodeTracker/old/nodes.json", "[{\"x\":1,\"y\":2,\"z\":3,\"dimID\":0}]");
            makeWorld(old, "Home", "");
            put(old, "journeymap/data/sp/Home/waypoints/a.json", "{}");
            String waypoint = "journeymap/data/mp/Server/waypoints/a.json";
            put(old, waypoint, "{}");
            long originalDate = 1609459201000L;
            Files.setLastModifiedTime(old.resolve(waypoint), java.nio.file.attribute.FileTime.fromMillis(originalDate));
            put(old, "screenshots/one.png", "photo");
            put(old, "visualprospecting/client/other/World_a/DIM0.dat", "");
            Files.write(old.resolve("visualprospecting/client/other/World_a/DIM0.dat"),
                buildVpV3(0, new String[]{"ore.mix.iron"}, new int[]{1}, new int[]{3},
                    new byte[]{0}, new byte[]{1}, null, 0, 0, 0));
            put(target, bm, header + "{\"item\":3}\n");
            byte[] first = makeServersDat("First", "a.test", "", (byte)0);
            byte[] second = makeServersDat("Server", "b.test", "", (byte)0);
            Files.write(old.resolve("servers.dat"), ServerList.mergeServersDat(first, second).data);
            try (DataSource src = DataSource.open(old)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                MigrationItem bookmarks = null, vp = null;
                for (MigrationItem it : items) {
                    if (it.category == MigrationItem.Category.VP_CLIENT) vp = it;
                    if (it.category == MigrationItem.Category.JM_MP) check(it.serverLabel == null, "No name matching");
                    check(!it.sourceRelDir.contains("/sp/"), "SP maps excluded");
                    if (it.category == MigrationItem.Category.NEI_GLOBAL) bookmarks = it;
                    if (it.category == MigrationItem.Category.SHOTS) check(!it.selected() && it.risk()==null, "Optional files");
                    if (it.category == MigrationItem.Category.TC_NODES) check(!it.selected() && it.risk()!=null, "Nodes risk");
                    if (it.category == MigrationItem.Category.SERVERS_DAT) it.choose(it.sourceKey.equals("a.test"));
                }
                check(vp != null && !vp.selected() && vp.risk()!=null && vp.lastModified > 0L,
                    "Other account must not be remapped and should record lastModified");
                check(bookmarks != null && !bookmarks.selected() && bookmarks.risk()!=null, "Conflicting pages");
                putModIdentity(old, "mods/world-extra.jar", "world_extra");
                Files.createDirectories(target.resolve("mods"));
                gtnhclienttweaks.ui.migration.VerifyMigrationScreen.check(items, ModCheck.compare(src, old, target, "GTNH 2.9.3"));
                for (MigrationItem it : items) {
                    if (it.category == MigrationItem.Category.SERVERS_DAT) it.choose(it.sourceKey.equals("a.test"));
                }
                bookmarks.choose(true);
                check(!bookmarks.selected(), "Bulk select must not consent");
                // Simulate an earlier assessment that did not see the current conflict.
                MigrationItem.Risk warning = bookmarks.riskKind();
                bookmarks.assessRisk(null);
                bookmarks.choose(true);
                check(bookmarks.selected() && !bookmarks.approvedRisk(warning), "No implicit risk consent");
                try {
                    MigrationEngine.executeImport(src, items, target, "", null);
                    throw new AssertionError("Must reject missing risk consent");
                } catch (IOException expected) {
                    check(!Files.exists(target.resolve("options.txt")), "Preflight before first write");
                }
                bookmarks.assessRisk(warning);
                bookmarks.acceptRisk();
                put(target, "journeymap/data/mp/Server/waypoints/a.json", "{\"x\":1}");
                try {
                    MigrationEngine.executeImport(src, items, target, "", null);
                    throw new AssertionError("Late map conflict accepted");
                } catch (IOException expected) {
                    check(!Files.exists(target.resolve("options.txt")), "Late conflict must block before writes");
                }
                Files.delete(target.resolve("journeymap/data/mp/Server/waypoints/a.json"));
                Files.delete(target.resolve("journeymap/data/mp/Server/waypoints"));
                Files.delete(target.resolve("journeymap/data/mp/Server"));
                MigrationEngine.executeImport(src, items, target, "", null);
                check(Files.getLastModifiedTime(target.resolve(waypoint)).toMillis() == originalDate, "Direct map date");
                check(get(target,bm).endsWith(pages), "Second bookmark page lost");
                check(ServerList.countServers(Files.readAllBytes(target.resolve("servers.dat"))) == 1, "Address selection");
                check(!Files.exists(target.resolve("TCNodeTracker")), "Nodes skipped");
                check(!Files.exists(target.resolve("screenshots")), "Extras skipped");
                Path zip = root.resolve("partial.zip");
                MigrationEngine.executeExport(old, items, zip, "test", null);
                try (DataSource archive = DataSource.open(zip)) {
                    check(ServerList.countServers(archive.readFile("servers.dat")) == 1, "Partial ZIP");
                    Path restored = root.resolve("fromZip");
                    List<MigrationItem> packed = MigrationEngine.scanSource(archive, restored, "");
                    MigrationEngine.executeImport(archive, packed, restored, "", null);
                    check(Files.getLastModifiedTime(restored.resolve(waypoint)).toMillis() == originalDate, "ZIP map date");
                    for (MigrationItem zi : packed) {
                        if (zi.category == MigrationItem.Category.JM_MP) {
                            check(zi.lastModified == originalDate, "ZIP must retain original map date");
                        }
                    }
                }
                List<MigrationItem> repeated = MigrationEngine.scanSource(src, target, "");
                for (MigrationItem it : repeated) {
                    if (it.category == MigrationItem.Category.NEI_GLOBAL) it.acceptRisk();
                    if (it.category == MigrationItem.Category.SERVERS_DAT) {
                        check(it.selected(), "Servers recommended on fresh scan");
                        it.choose(it.sourceKey.equals("a.test"));
                    }
                }
                check(MigrationEngine.executeImport(src, repeated, target, "", null).filesWritten == 0, "Repeat import");
            }
        } finally { deleteTree(root); }
    }

    private static void testRecoveryAndRetry() throws Exception {
        Path root = Files.createTempDirectory("recovery");
        try {
            Path source = root.resolve("src/.minecraft"), game = root.resolve("dst/.minecraft");
            String first = "options.txt", second = "screenshots/sample.png";
            put(source, first, "mouseSensitivity:0.9\n");
            put(source, second, "image");
            put(game, first, "mouseSensitivity:0.1\n");
            Path temp = game.resolve("clienttweaks/temp");
            put(temp, "txn-123/.clienttweaks-staging-v1", "");
            put(temp, "txn-123/next/unfinished", "partial");
            put(temp, "txn-124/personal", "preserve");
            Path zip = ExportDestination.defaultExportPath(source);
            try (DataSource src = DataSource.open(source)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, source, "");
                for (MigrationItem item : items) item.choose(true);
                MigrationEngine.executeExport(source, items, zip, "demo", null);
                byte[] original = Files.readAllBytes(zip);
                Files.delete(source.resolve(second));
                try {
                    MigrationEngine.executeExport(source, items, zip, "demo", true, null);
                    throw new AssertionError("Missing export input");
                } catch (IOException expected) {}
                check(Arrays.equals(original, Files.readAllBytes(zip)), "Failed overwrite damaged the pack");
                put(source, second, "image");
                MigrationEngine.executeExport(source, items, zip, "demo", true, null);
            }
            String applying = L10n.tr("gtnhclienttweaks.migration.backup.applying", 2, 2);
            try (DataSource src = DataSource.open(zip)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, game, "");
                for (MigrationItem item : items) item.choose(true);
                boolean[] reached = {false};
                try {
                    MigrationEngine.executeImport(src, items, game, "", msg -> {
                        if (!applying.equals(msg)) return;
                        reached[0] = true;
                        try {
                            check(get(game, first).contains("0.9"), "First write must have occurred");
                            try {
                                MigrationEngine.executeImport(src, items, game, "", null);
                                throw new AssertionError("Concurrent writer accepted");
                            } catch (IOException busy) {
                                check(busy.getMessage().equals(L10n.tr("gtnhclienttweaks.migration.backup.busy")), "Writer lock");
                            }
                        } catch (IOException ex) { throw new AssertionError(ex); }
                        Thread.currentThread().interrupt();
                    });
                    throw new AssertionError("Interrupted commit continued");
                } catch (IOException expected) {
                    check(Thread.interrupted() && reached[0], "Interrupt flag preserved");
                }
                check(get(game, first).contains("0.1") && !Files.exists(game.resolve(second))
                    && BackupTransaction.list(game).isEmpty(), "Partial commit rolled back");
                check(!Files.exists(temp.resolve("txn-123")) && get(temp, "txn-124/personal").equals("preserve"),
                    "Cleanup must only touch owned work");
                MigrationReport result = MigrationEngine.executeImport(src, items, game, "", null);
                check(result.filesWritten == 2 && !BackupTransaction.interrupted(result.backupDir), "Retry completed");
                // Reproduce an interrupted commit on disk: first change present, second never applied.
                Files.delete(result.backupDir.resolve("complete"));
                Files.delete(game.resolve(second));
                check(BackupTransaction.interrupted(result.backupDir), "Interrupted backup marked");
                BackupTransaction.restore(game, result.backupDir);
                check(get(game, first).contains("0.1") && !Files.exists(game.resolve(second))
                    && !BackupTransaction.interrupted(result.backupDir), "Partial backup recovered");
                try (java.util.stream.Stream<Path> dirs = Files.list(temp)) {
                    check(dirs.noneMatch(p -> Files.isDirectory(p) && !p.endsWith("txn-124")), "Staging leaked");
                }
            }
        } finally { deleteTree(root); }
    }

    private static void testProtectedRestore() throws Exception {
        Path root = Files.createTempDirectory("protected-restore");
        try {
            Path source = root.resolve("source"), game = root.resolve("target");
            String settings = "config/GTNH-ClientTweaks.properties";
            put(source, settings, "scale=3.5\n");
            put(source, "options.txt", "mouseSensitivity:0.9\n");
            put(source, "screenshots/demo.png", "sample");
            put(game, settings, "scale=3.0\n");
            put(game, "options.txt", "mouseSensitivity:0.1\n");
            Path backup;
            try (DataSource src = DataSource.open(source)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, game, "");
                for (MigrationItem item : items) item.choose(true);
                backup = MigrationEngine.executeImport(src, items, game, "", null).backupDir;
            }
            check(backup.getFileName().toString().endsWith("-v1") && Files.exists(backup.resolve("complete"))
                && get(backup, "manifest.json").contains("import") && get(game, settings).contains("3.5")
                && get(game, "options.txt").contains("0.9"), "Versioned import backup");
            String meta = get(backup, "manifest.json");
            put(backup, "manifest.json", "{}");
            try { BackupTransaction.restore(game, backup); throw new AssertionError("Bad metadata"); }
            catch (IOException expected) {}
            put(backup, "manifest.json", meta);
            put(backup, "files/options.txt", "damaged");
            try { BackupTransaction.restore(game, backup); throw new AssertionError("Bad payload"); }
            catch (IOException expected) {}
            check(get(game, settings).contains("3.5") && Files.exists(game.resolve("screenshots/demo.png"))
                && BackupTransaction.list(game).size() == 1, "Preflight failure changed files");
            put(backup, "files/options.txt", "mouseSensitivity:0.1\n");
            put(game, "options.txt", "my edits");
            Files.delete(game.resolve(settings));
            BackupTransaction.restore(game, backup);
            check(get(game, "options.txt").equals("my edits") && !Files.exists(game.resolve(settings))
                && !Files.exists(game.resolve("screenshots/demo.png")), "Keep later edits and deletions");
            List<Path> history = BackupTransaction.list(game);
            history.remove(backup);
            check(history.size() == 1 && get(history.get(0), "manifest.json").contains("restore"), "Undo restore recorded");
            BackupTransaction.restore(game, history.get(0));
            check(get(game, "screenshots/demo.png").equals("sample"), "Undo restore recreated addition");
        } finally { deleteTree(root); }
    }

    private static void testPlayerMigration() throws Exception {
        Path root = Files.createTempDirectory("test-migration-settings");
        try {
            Path old = root.resolve("old/.minecraft"), current = root.resolve("new/.minecraft");
            String nei = "config/NEI/client.cfg", tweaks = "config/GTNH-ClientTweaks.properties";
            String map = "journeymap/config/5.2/journeymap.minimap.config";
            String options = "key_key.jump:1\nkey_new:2\nmouseSensitivity:0.1\nlastServer:mine\n";
            put(old, "options.txt", "key_key.jump:-98:CONTROL\nkey_old:3\nmouseSensitivity:0.9\nlastServer:private\n");
            put(current, "options.txt", options);
            put(old, tweaks, "configVersion=1\nscale=3.5\nstorageLayout=MIRROR\nstorageLayoutEnabled=false\nsecret=no\n");
            put(current, tweaks, "configVersion=1\nscale=3.0\nnewSetting=true\n");
            put(old, nei, "inventory\n{\n hidden=true\n bookmarks\n {\n  enabled=true\n }\n cheatmode=2\n}\n");
            put(current, nei, "inventory\n{\n hidden=false\n bookmarks\n {\n  enabled=false\n }\n cheatmode=0\n}\n");
            put(old, map, "// old\n{\n  \"showBiome\": true,\n  \"locationFormat\": \"x, z, y\",\n  \"secret\": 9\n}\n");
            put(current, map, "// new\r\n{\n  \"showBiome\": false,\n  \"locationFormat\": \"xzyv\",\n  \"newKey\": 5\n}\n");
            put(old, "resourcepacks/demo/pack.mcmeta", "{}");
            put(old, "resourcepacks/demo/assets/demo/a.png", "texture");
            put(old, "screenshots/a.png", "old");
            put(old, "screenshots/b.png", "new");
            put(old, "screenshots/c.png", "new");
            put(current, "screenshots/a.png", "keep");
            put(old, "saves/Home/level.dat", "old save");
            put(current, "saves/Home/level.dat", "keep save");
            Path keys = root.resolve("keys.zip"), all = root.resolve("all.zip");
            try (DataSource src = DataSource.open(old.getParent())) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, current, "");
                check(items.stream().filter(i -> i.category == MigrationItem.Category.SHOTS).count() == 3,
                    "Screenshots individually selectable");
                check(items.stream().anyMatch(i -> i.sourceKey.equals("resourcepacks/demo") && i.files.size() == 2),
                    "Unpacked pack stays together");
                Path subset = root.resolve("subset.zip");
                for (MigrationItem it : items) it.choose(it.sourceKey.equals("screenshots/b.png")
                    || it.sourceKey.equals("resourcepacks/demo"));
                MigrationEngine.executeExport(old, items, subset, "subset", null);
                try (DataSource selected = DataSource.open(subset)) {
                    check(selected.exists("screenshots/b.png") && !selected.exists("screenshots/a.png")
                        && !selected.exists("screenshots/c.png") && selected.exists("resourcepacks/demo/pack.mcmeta")
                        && selected.exists("resourcepacks/demo/assets/demo/a.png"), "Only selected extras exported");
                }
                for (MigrationItem it : items) it.choose(it.category == MigrationItem.Category.KEYS);
                MigrationItem keyItem = items.stream().filter(it -> it.category == MigrationItem.Category.KEYS).findFirst().get();
                check(keyItem.importSummary.equals(L10n.tr("gtnhclienttweaks.migration.personal.previewSkip", 1, 0, 1))
                    && keyItem.filePreviews.get("options.txt").skippedSettings.containsKey("key_old"),
                    "Original import preview reports the unsupported key before selection is exported");
                MigrationEngine.executeExport(old, items, keys, "keys", null);
                for (MigrationItem it : items) it.choose(true);
                MigrationEngine.executeExport(old, items, all, "all", null);
            }
            try (DataSource src = DataSource.open(keys)) {
                String text = new String(src.readFile("options.txt"), StandardCharsets.UTF_8);
                check(text.contains("CONTROL") && !text.contains("mouseSensitivity") && !text.contains("private"),
                    "keys-only archive leaked personal settings");
                List<MigrationItem> items = MigrationEngine.scanSource(src, current, "");
                check(items.size() == 1, "keys-only category count");
                check(items.get(0).importSummary.equals(L10n.tr("gtnhclienttweaks.migration.personal.preview", 1, 0))
                    && !text.contains("key_old"), "Exported reviewed scope contains the changed key, not skipped source data");
                MigrationReport report = MigrationEngine.executeImport(src, items, current, "", null);
                check(get(current, "options.txt").equals(options.replace("jump:1", "jump:-98:CONTROL")), "key merge");
                BackupTransaction.restore(current, report.backupDir);
                check(get(current, "options.txt").equals(options), "restore keys");
            }
            try (DataSource src = DataSource.open(all)) {
                for (String f : new String[]{"options.txt", tweaks, nei, map}) {
                    String data = new String(src.readFile(f), StandardCharsets.UTF_8);
                    check(!data.contains("private") && !data.contains("secret") && !data.contains("cheatmode"), "filter "+f);
                }
                List<MigrationItem> items = MigrationEngine.scanSource(src, current, "");
                for (MigrationItem it : items) it.choose(it.category != MigrationItem.Category.KEYS);
                MigrationReport report = MigrationEngine.executeImport(src, items, current, "", null);
                check(get(current, "options.txt").equals(options.replace("0.1","0.9")), "settings only import");
                check(get(current, tweaks).contains("scale=3.5") && get(current, tweaks).contains("newSetting=true")
                    && get(current, tweaks).contains("storageLayoutEnabled=false") && get(current, tweaks).contains("storageLayout=MIRROR"), "client tweaks merge");
                check(get(current, nei).contains("enabled=true") && get(current, nei).contains("cheatmode=0"), "NEI nested preferences");
                check(get(current, map).contains("\"showBiome\": true")
                    && get(current, map).contains("\"locationFormat\": \"x, z, y\"")
                    && get(current, map).startsWith("// new\r\n{\n"), "JM preferences");
                check(get(current, "saves/Home/level.dat").equals("keep save")
                    && !Files.exists(current.resolve("saves/Home-import-1")), "No world imports");
                check(get(current, "screenshots/a.png").equals("keep"), "preserve local files");
                put(current, "screenshots/b.png", "changed");
                BackupTransaction.restore(current, report.backupDir);
                check(get(current, "options.txt").equals(options) && get(current, "screenshots/b.png").equals("changed")
                    && !Files.exists(current.resolve("screenshots/c.png")), "undo additions");
                check(!src.exists("saves/Home/level.dat"), "No world exports");
            }
        } finally { deleteTree(root); }
    }

    private static void testResourcePackOrder() throws Exception {
        Path root = Files.createTempDirectory("test-pack-order");
        try {
            Path old = root.resolve("old/.minecraft");
            Path target = root.resolve("new/.minecraft");
            put(old, "options.txt", "mouseSensitivity:0.9\nkey_key.jump:-98\nlastServer:private\n"
                + "resourcePacks:[\"builtin.zip\",\"hotbar-ui.zip\",\"demo\",\"极简 UI.zip\",\"../evil.zip\",\"missing.zip\"]\n");
            put(old, "resourcepacks/hotbar-ui.zip", "hotbar");
            put(old, "resourcepacks/demo/pack.mcmeta", "{}");
            put(old, "resourcepacks/极简 UI.zip", "minimal");
            put(old, "resourcepacks/unused.zip", "unused");

            put(target, "options.txt", "mouseSensitivity:0.1\nkey_key.jump:1\nresourcePacks:[\"old.zip\"]\n");
            put(target, "resourcepacks/builtin.zip", "builtin");
            put(target, "resourcepacks/old.zip", "old");

            // 1. Scan source & verify PACK_ORDER, packOrder ranks, sorting, and empty/missing cases.
            try (DataSource src = DataSource.open(old)) {
                List<MigrationItem> items = MigrationEngine.scanSource(src, target, "");
                MigrationItem order = items.stream()
                    .filter(i -> i.category == MigrationItem.Category.PACK_ORDER).findFirst().orElse(null);
                check(order != null && !order.selected() && !order.recommended(), "PACK_ORDER must exist and be opt-in");
                check(Arrays.asList("builtin.zip", "hotbar-ui.zip", "demo", "极简 UI.zip", "missing.zip").equals(order.activePacks),
                    "PACK_ORDER must strip invalid names and preserve order: " + order.activePacks);

                List<MigrationItem> packs = new java.util.ArrayList<>();
                for (MigrationItem it : items) if (it.category == MigrationItem.Category.PACKS) packs.add(it);
                check(packs.size() == 4, "Expected 4 packs");
                check(packs.get(0).sourceKey.equals("resourcepacks/极简 UI.zip") && packs.get(0).packOrder == 2, "Top active existing pack");
                check(packs.get(1).sourceKey.equals("resourcepacks/demo") && packs.get(1).packOrder == 3, "Second active pack");
                check(packs.get(2).sourceKey.equals("resourcepacks/hotbar-ui.zip") && packs.get(2).packOrder == 4, "Third active pack");
                check(packs.get(3).sourceKey.equals("resourcepacks/unused.zip") && packs.get(3).packOrder == -1, "Unused pack last");

                gtnhclienttweaks.ui.migration.VerifyMigrationScreen.checkPackOrder(MigrationEngine.scanSource(src, target, ""));

                // 2. Direct import (PACK_ORDER + hotbar-ui.zip + demo; builtin.zip already on target).
                for (MigrationItem it : items) {
                    it.choose(it.category == MigrationItem.Category.PACK_ORDER
                        || it.sourceKey.equals("resourcepacks/hotbar-ui.zip")
                        || it.sourceKey.equals("resourcepacks/demo"));
                }
                MigrationReport report = MigrationEngine.executeImport(src, items, target, "", null);
                String opts = get(target, "options.txt");
                check(opts.contains("mouseSensitivity:0.1") && opts.contains("key_key.jump:1"),
                    "Unselected settings must remain unchanged");
                check(opts.contains("resourcePacks:[\"builtin.zip\",\"hotbar-ui.zip\",\"demo\"]"),
                    "Target resourcePacks must override old.zip in source order: " + opts);
                check(report.warnings.stream().anyMatch(w -> w.equals(
                    L10n.tr("gtnhclienttweaks.migration.packOrder.warnPartial", 3, 2))),
                    "Expected warnPartial for 2 missing packs");

                // Re-import with spaces in target resourcePacks -> 0 files written.
                put(target, "options.txt", opts.replace("[\"builtin.zip\",\"hotbar-ui.zip\",\"demo\"]",
                    "[\"builtin.zip\", \"hotbar-ui.zip\", \"demo\"]"));
                List<MigrationItem> repeated = MigrationEngine.scanSource(src, target, "");
                for (MigrationItem it : repeated) it.choose(it.category == MigrationItem.Category.PACK_ORDER);
                check(MigrationEngine.executeImport(src, repeated, target, "", null).filesWritten == 0,
                    "Equivalent resourcePacks formatting must not rewrite options.txt");

                // Restore backup -> options.txt restored and copied packs removed.
                put(target, "options.txt", opts);
                BackupTransaction.restore(target, report.backupDir);
                check(get(target, "options.txt").contains("resourcePacks:[\"old.zip\"]"), "Backup restore options.txt");
                check(!Files.exists(target.resolve("resourcepacks/hotbar-ui.zip"))
                    && !Files.exists(target.resolve("resourcepacks/demo/pack.mcmeta")), "Backup restore removed copied packs");

                // 3. Combined import: GAME + KEYS + PACK_ORDER + packs in one transaction.
                List<MigrationItem> combined = MigrationEngine.scanSource(src, target, "");
                for (MigrationItem it : combined) {
                    it.choose(it.category == MigrationItem.Category.GAME
                        || it.category == MigrationItem.Category.KEYS
                        || it.category == MigrationItem.Category.PACK_ORDER
                        || it.sourceKey.equals("resourcepacks/hotbar-ui.zip"));
                }
                MigrationReport combReport = MigrationEngine.executeImport(src, combined, target, "", null);
                String combOpts = get(target, "options.txt");
                check(combOpts.contains("mouseSensitivity:0.9") && combOpts.contains("key_key.jump:-98")
                    && combOpts.contains("resourcePacks:[\"builtin.zip\",\"hotbar-ui.zip\"]"),
                    "Combined import must merge GAME, KEYS, and PACK_ORDER atomically: " + combOpts);
                BackupTransaction.restore(target, combReport.backupDir);
            }

            // 1b. Empty or missing resourcePacks must not produce PACK_ORDER.
            Path emptySrc = root.resolve("empty-src");
            put(emptySrc, "options.txt", "mouseSensitivity:0.5\nresourcePacks:[]\n");
            try (DataSource src = DataSource.open(emptySrc)) {
                check(MigrationEngine.scanSource(src, target, "").stream()
                    .noneMatch(i -> i.category == MigrationItem.Category.PACK_ORDER),
                    "Empty resourcePacks must not produce PACK_ORDER");
            }
            Path noKeySrc = root.resolve("nokey-src");
            put(noKeySrc, "options.txt", "mouseSensitivity:0.5\n");
            try (DataSource src = DataSource.open(noKeySrc)) {
                check(MigrationEngine.scanSource(src, target, "").stream()
                    .noneMatch(i -> i.category == MigrationItem.Category.PACK_ORDER),
                    "Missing resourcePacks must not produce PACK_ORDER");
            }

            // 4. Target without options.txt, and target with options.txt lacking resourcePacks:.
            try (DataSource src = DataSource.open(old)) {
                Path freshTarget = root.resolve("fresh");
                List<MigrationItem> items = MigrationEngine.scanSource(src, freshTarget, "");
                for (MigrationItem it : items) {
                    it.choose(it.category == MigrationItem.Category.PACK_ORDER
                        || it.sourceKey.equals("resourcepacks/hotbar-ui.zip"));
                }
                MigrationEngine.executeImport(src, items, freshTarget, "", null);
                String freshOpts = get(freshTarget, "options.txt");
                check(freshOpts.equals("resourcePacks:[\"hotbar-ui.zip\"]\n"),
                    "Fresh target must only receive filtered available packs: " + freshOpts);

                Path noLineTarget = root.resolve("noline");
                put(noLineTarget, "options.txt", "mouseSensitivity:0.2\n");
                items = MigrationEngine.scanSource(src, noLineTarget, "");
                for (MigrationItem it : items) {
                    it.choose(it.category == MigrationItem.Category.PACK_ORDER
                        || it.sourceKey.equals("resourcepacks/demo"));
                }
                MigrationReport noLineReport = MigrationEngine.executeImport(src, items, noLineTarget, "", null);
                String noLineOpts = get(noLineTarget, "options.txt");
                check(noLineOpts.equals("mouseSensitivity:0.2\nresourcePacks:[\"demo\"]\n"),
                    "Missing resourcePacks line must append cleanly: " + noLineOpts);
                check(noLineReport.warnings.stream().noneMatch(w -> w.contains("不存在") || w.contains("absent")),
                    "Must not emit warnSkippedKeys for resourcePacks");

                // 5. 0 active packs exist on target -> preserve existing resourcePacks and emit warnNone.
                Path noneTarget = root.resolve("none-avail");
                put(noneTarget, "options.txt", "resourcePacks:[\"keep-me.zip\"]\n");
                items = MigrationEngine.scanSource(src, noneTarget, "");
                for (MigrationItem it : items) it.choose(it.category == MigrationItem.Category.PACK_ORDER);
                MigrationReport noneReport = MigrationEngine.executeImport(src, items, noneTarget, "", null);
                check(get(noneTarget, "options.txt").equals("resourcePacks:[\"keep-me.zip\"]\n"),
                    "Target resourcePacks must be preserved when 0 source packs exist");
                check(noneReport.warnings.contains(L10n.tr("gtnhclienttweaks.migration.packOrder.warnNone", 5)),
                    "Expected warnNone");

                // 6. ZIP export & import round-trip.
                Path packZip = root.resolve("packs.zip");
                items = MigrationEngine.scanSource(src, old, "");
                for (MigrationItem it : items) {
                    it.choose(it.category == MigrationItem.Category.PACK_ORDER
                        || it.sourceKey.equals("resourcepacks/hotbar-ui.zip"));
                }
                MigrationEngine.executeExport(old, items, packZip, "packs", null);
                try (DataSource zipSrc = DataSource.open(packZip)) {
                    String zipOpts = new String(zipSrc.readFile("options.txt"), StandardCharsets.UTF_8);
                    check(zipOpts.equals("resourcePacks:[\"builtin.zip\",\"hotbar-ui.zip\",\"demo\",\"极简 UI.zip\",\"missing.zip\"]\n"),
                        "ZIP options.txt must only contain sanitized resourcePacks: " + zipOpts);
                    check(!zipOpts.contains("private") && !zipOpts.contains("mouseSensitivity"),
                        "ZIP leaked unselected options");

                    Path zipTarget = root.resolve("zip-target");
                    put(zipTarget, "options.txt", "resourcePacks:[\"old.zip\"]\n");
                    put(zipTarget, "resourcepacks/builtin.zip", "builtin");
                    List<MigrationItem> zipItems = MigrationEngine.scanSource(zipSrc, zipTarget, "");
                    for (MigrationItem it : zipItems) {
                        it.choose(it.category == MigrationItem.Category.PACK_ORDER
                            || it.sourceKey.equals("resourcepacks/hotbar-ui.zip"));
                    }
                    MigrationEngine.executeImport(zipSrc, zipItems, zipTarget, "", null);
                    check(get(zipTarget, "options.txt").equals("resourcePacks:[\"builtin.zip\",\"hotbar-ui.zip\"]\n"),
                        "ZIP import must enable builtin + imported pack in source order");
                }

                // Export GAME only -> ZIP options.txt must NOT contain resourcePacks.
                Path gameOnlyZip = root.resolve("game-only.zip");
                items = MigrationEngine.scanSource(src, old, "");
                for (MigrationItem it : items) it.choose(it.category == MigrationItem.Category.GAME);
                MigrationEngine.executeExport(old, items, gameOnlyZip, "game", null);
                try (DataSource zipSrc = DataSource.open(gameOnlyZip)) {
                    String zipOpts = new String(zipSrc.readFile("options.txt"), StandardCharsets.UTF_8);
                    check(!zipOpts.contains("resourcePacks"), "GAME-only export must not include resourcePacks");
                }
            }
        } finally { deleteTree(root); }
    }

    private static void testPackMetadataAndCustomName() throws Exception {
        Path root = Files.createTempDirectory("pack-meta");
        try {
            Path inst = root.resolve("instances/GT_New_Horizons_2.9.3_Java_17-26");
            Path mc = Files.createDirectories(inst.resolve(".minecraft"));
            put(mc, "config/CustomMainMenu/mainmenu.json", "{\"text\":\"GT: New Horizons 2.9.3\"}");
            check("GTNH 2.9.3".equals(SourceInfo.detectModpackVersion(mc, "Ignored")),
                "Config modpack version detection");

            Path titleOnlyMc = Files.createDirectories(root.resolve("instances/CustomInst/.minecraft"));
            check("GTNH 2.9.0".equals(SourceInfo.detectModpackVersion(titleOnlyMc, "GT: New Horizons 2.9.0")),
                "Window title modpack version detection");
            check("GTNH 2.9.1".equals(SourceInfo.detectModpackVersion(
                Files.createDirectories(root.resolve("instances/GT_New_Horizons_2.9.1/.minecraft")), "")),
                "Folder fallback modpack version detection");
            check("".equals(SourceInfo.detectModpackVersion(titleOnlyMc, "Minecraft 1.7.10")),
                "Unrelated title must return empty modpack version");

            Path renamed = Files.createDirectories(root.resolve("instances/GTNH293example/.minecraft"));
            put(renamed, "config/DreamCoreMod.properties", "# displayedModpackVersion=2.9.0\nsavedVersion=2.9.105\n");
            put(renamed, "config/GTNewHorizons/dreamcraft.cfg", "    S:ModPackVersion=2.9.x\n");
            check(SourceInfo.detectModpackVersion(renamed, "").isEmpty(), "Never infer a baseline from nicknames or core versions");
            put(renamed, "config/DreamCoreMod.properties", "\uFEFFdisplayedModpackVersion=2.9.2\r\nsavedVersion=2.9.106\r\n");
            check("GTNH 2.9.2".equals(SourceInfo.detectModpackVersion(renamed, "")), "Displayed pack version fallback");
            put(renamed, "config/GTNewHorizons/dreamcraft.cfg", "general {\r\n    S:ModPackVersion=2.9.3\r\n}\r\n");
            check("GTNH 2.9.3".equals(SourceInfo.detectModpackVersion(renamed, null)),
                "Explicit pack version beats stale generated metadata without a window title");

            check("GTNH290 (GTNH 2.9.0)".equals(SourceInfo.formatPackOrigin("GTNH 2.9.0", "GTNH290")),
                "Distinct pack and instance format");
            check("GTNH 2.9.0".equals(SourceInfo.formatPackOrigin("GTNH 2.9.0", "GTNH 2.9.0")),
                "Equal pack and instance must deduplicate");
            check("GTNH 2.9.0".equals(SourceInfo.formatPackOrigin("GTNH 2.9.0", "  GTNH   2.9.0  ")),
                "Whitespace-normalized equal pack and instance must deduplicate");
            check("GTNH 2.9.0".equals(SourceInfo.formatPackOrigin("GTNH 2.9.0", ".minecraft")),
                "Generic .minecraft folder must hide instance name");
            check("GTNH 2.9.0".equals(SourceInfo.formatPackOrigin("GTNH 2.9.0", "minecraft")),
                "Generic minecraft folder must hide instance name");
            check("GTNH 2.9.0".equals(SourceInfo.formatPackOrigin("GTNH 2.9.0", "")),
                "Only modpack version");
            check("MyPack".equals(SourceInfo.formatPackOrigin("", "MyPack")),
                "Fallback to instance name");
            check("".equals(SourceInfo.formatPackOrigin("", "")),
                "Empty inputs must return empty");

            check(ExportDestination.exportFileNameError("my-backup") == null, "Valid export name");
            check(ExportDestination.exportFileNameError("my-backup.ZIP") == null, "Valid export name with suffix");
            check("my-backup.zip".equals(ExportDestination.normalizeExportFileName("my-backup.ZIP")),
                "Normalize export suffix");
            check(ExportDestination.exportFileNameError("") != null, "Empty export name rejected");
            check(ExportDestination.exportFileNameError(".zip") != null, "Empty stem rejected");
            check(ExportDestination.exportFileNameError("bad/name") != null, "Slash rejected");
            check(ExportDestination.exportFileNameError("bad:name") != null, "Colon rejected");
            check(ExportDestination.exportFileNameError("CON") != null, "Windows reserved name rejected");
            check(ExportDestination.exportFileNameError("trail.") != null, "Trailing dot rejected");
            String longName = String.join("", Collections.nCopies(180, "a"));
            check(ExportDestination.exportFileNameError(longName) != null, "Overlong name rejected");

            put(mc, "options.txt", "fov:0.5\n");
            makeWorld(mc, "AlphaWorld", "");
            Path packZip = mc.resolve("clienttweaks/packages/custom-name.zip");
            try (DataSource src = DataSource.open(mc)) {
                check("GTNH 2.9.3".equals(src.modpackVersion()) && !src.sourceInstance().isEmpty(),
                    "DirDataSource must expose modpackVersion and sourceInstance");
                List<MigrationItem> items = MigrationEngine.scanSource(src, mc, "");
                for (MigrationItem it : items) {
                    it.choose(it.category == MigrationItem.Category.GAME || it.category == MigrationItem.Category.WORLD);
                }
                MigrationEngine.executeExport(mc, items, packZip, "GTNH293", "GTNH 2.9.3",
                    "line1\nline2\tbefore update", false, null);
            }

            DiscoveredSource meta = DataSource.peekZipMeta(packZip);
            check(meta != null && "GTNH293".equals(meta.sourceInstance)
                && "GTNH 2.9.3".equals(meta.modpackVersion)
                && !meta.exportedAt.isEmpty()
                && !meta.modVersion.isEmpty()
                && "line1 line2 before update".equals(meta.note)
                && meta.path.equals(packZip.toAbsolutePath().normalize()) && meta.isZip
                && meta.personalCount >= 1 && meta.worldCount == 1
                && meta.fileCount >= 2 && meta.worldNames.contains("Test World"),
                "peekZipMeta must expose pack version, modVersion, normalized note and item breakdown");

            List<DiscoveredSource> discovered = MigrationEngine.discoverSources(
                Files.createDirectories(root.resolve("instances/Current/.minecraft")));
            DiscoveredSource zipSource = discovered.stream()
                .filter(s -> s.isZip && s.path.equals(packZip)).findFirst().get();
            check("custom-name.zip".equals(zipSource.displayName)
                && "GTNH 2.9.3".equals(zipSource.modpackVersion)
                && "GTNH293".equals(zipSource.sourceInstance)
                && !zipSource.modVersion.isEmpty()
                && "line1 line2 before update".equals(zipSource.note)
                && zipSource.personalCount >= 1 && zipSource.worldCount == 1
                && zipSource.fileCount >= 2 && zipSource.worldNames.contains("Test World")
                && zipSource.fileSize > 0L && zipSource.lastModified > 0L,
                "DiscoveredSource must carry zip metadata and item breakdown");

            try (DataSource opened = DataSource.open(packZip)) {
                check("GTNH 2.9.3".equals(opened.modpackVersion())
                    && "GTNH293".equals(opened.sourceInstance())
                    && !opened.sourceModVersion().isEmpty()
                    && "line1 line2 before update".equals(opened.sourceNote())
                    && opened.displayName().contains("GTNH293 (GTNH 2.9.3)"),
                    "ZipDataSource must expose origin, modVersion and note");
            }

            // Old-client DirDataSource import must record unified Instance (Modpack) in backup manifest.
            Path dirBackupTarget = Files.createDirectories(root.resolve("instances/TargetInst/.minecraft"));
            Files.write(dirBackupTarget.resolve("options.txt"), "fov:0.7\n".getBytes(StandardCharsets.UTF_8));
            Files.createDirectories(inst.resolve("instance.cfg"));
            Files.deleteIfExists(inst.resolve("instance.cfg"));
            Files.write(inst.resolve("instance.cfg"), Collections.singletonList("name=OldBox"), StandardCharsets.UTF_8);
            try (DataSource dirSrc = DataSource.open(mc)) {
                List<MigrationItem> dirItems = MigrationEngine.scanSource(dirSrc, dirBackupTarget, "");
                for (MigrationItem it : dirItems) it.choose(it.category == MigrationItem.Category.GAME);
                MigrationReport dirReport = MigrationEngine.executeImport(dirSrc, dirItems, dirBackupTarget, "", null);
                BackupTransaction.BackupInfo bInfo = BackupTransaction.inspect(dirReport.backupDir);
                check("OldBox (GTNH 2.9.3)".equals(bInfo.sourceLabel),
                    "DirDataSource import backup must record unified sourceLabel, got: " + bInfo.sourceLabel);
            }

            check(SourceInfo.isNewerModVersion("2.9-9.9.9", "2.9-0.3.0-dev9"),
                "Newer stable version must be detected");
            check(!SourceInfo.isNewerModVersion("2.9-0.3.0-dev9", "2.9-0.3.0-dev9"),
                "Same version must not trigger newer warning");
            check(!SourceInfo.isNewerModVersion("2.9-0.2.0", "2.9-0.3.0-dev9"),
                "Older version must not trigger newer warning");
            check(!SourceInfo.isNewerModVersion("", "2.9-0.3.0-dev9"),
                "Empty modVersion must not trigger newer warning");

            // Backward compatibility: legacy v1 manifest without modpackVersion or note.
            Path legacyZip = root.resolve("legacy-v1.zip");
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(legacyZip), StandardCharsets.UTF_8)) {
                zos.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
                zos.write("{\"formatVersion\":1,\"sourceInstance\":\"OldInst\",\"exportedAt\":\"2026-01-01 00:00:00\",\"items\":[]}"
                    .getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            DiscoveredSource legacyMeta = DataSource.peekZipMeta(legacyZip);
            check(legacyMeta != null && "OldInst".equals(legacyMeta.sourceInstance)
                && legacyMeta.modpackVersion.isEmpty() && legacyMeta.note.isEmpty(),
                "Legacy manifest without optional fields must parse cleanly");
        } finally { deleteTree(root); }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        Files.walk(root).sorted((a, b) -> b.compareTo(a)).forEach(p -> {
            try { Files.deleteIfExists(p); } catch (IOException ignored) {}
        });
    }
}
