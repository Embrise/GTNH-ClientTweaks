package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.merge.JourneyMap;
import gtnhclienttweaks.migration.merge.Prospecting;
import gtnhclienttweaks.migration.merge.ThaumcraftNodes;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.settings.ResourcePackOrder;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Collect source records, compute previews and apply conflict policies before sorting. */
final class SourceScanner {
    private SourceScanner() {}

    static List<MigrationItem> scan(DataSource src, Path targetGameDir, String currentPlayerUuid,
            MigrationItem.ProgressListener progress, ScanCoverage coverage, SettingsSnapshot snapshot) {
        return scan(src, targetGameDir, currentPlayerUuid, progress, coverage, snapshot, null);
    }

    static List<MigrationItem> scan(DataSource src, Path targetGameDir, String currentPlayerUuid,
            MigrationItem.ProgressListener progress, ScanCoverage coverage, SettingsSnapshot snapshot, String targetVersion) {
        List<MigrationItem> items = new ArrayList<>();
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanWorlds"));
        Set<String> vpServerDirs = new HashSet<>(children(src, "visualprospecting/server", Category.VP_CLIENT, coverage));
        Set<String> saveNames = new HashSet<>();
        for (String name : children(src, "saves", Category.WORLD, coverage)) {
            MigrationProgress.checkCancelled();
            if (!name.equalsIgnoreCase("NEI") && src.exists("saves/" + name + "/level.dat", p -> {
                saveNames.add(name);
                coverage.fileError(Category.WORLD, p, Status.WORLD_READ);
            })) {
                saveNames.add(name);
                WorldSave.scan(src, name, items, vpServerDirs, coverage);
            }
        }

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanMp"));
        List<String> vpPlayers = children(src, "visualprospecting/client", Category.VP_CLIENT, coverage);
        for (String pUuid : vpPlayers) {
            MigrationProgress.checkCancelled();
            for (String worldDir : children(src, "visualprospecting/client/" + pUuid, Category.VP_CLIENT, coverage)) {
                MigrationProgress.checkCancelled();
                if (vpServerDirs.contains(worldDir) || matchesAnySave(worldDir, saveNames)) continue;
                MigrationItem item = buildVpItem(
                    Category.VP_CLIENT, src,
                    "visualprospecting/client/" + pUuid + "/" + worldDir, worldDir, pUuid, coverage
                );
                if (item != null) items.add(item);
            }
        }

        for (String folder : children(src, "journeymap/data/mp", Category.JM_MP, coverage)) {
            MigrationProgress.checkCancelled();
            MigrationItem item = buildJmItem(Category.JM_MP, src, "journeymap/data/mp/" + folder, folder, coverage);
            if (item != null) items.add(item);
        }

        for (String folder : children(src, "TCNodeTracker", Category.TC_NODES, coverage)) {
            MigrationProgress.checkCancelled();
            if (saveNames.contains(folder) || folder.equals("sp_world")) continue;
            String jsonRel = "TCNodeTracker/" + folder + "/nodes.json";
            if (!src.exists(jsonRel, p -> coverage.fileError(Category.TC_NODES, p, Status.READ))) continue;
            byte[] bytes = read(src, jsonRel, Category.TC_NODES, coverage);
            if (bytes == null) continue;
            int count = ThaumcraftNodes.countTcNodes(bytes);
            if (count < 0) {
                coverage.fileError(Category.TC_NODES, jsonRel, Status.INVALID);
                continue;
            }
            MigrationItem tcItem = new MigrationItem(Category.TC_NODES,
                "TCNodeTracker/" + folder, folder, null, L10n.tr("gtnhclienttweaks.migration.item.tcNodes", count), count == 0);
            items.add(tcItem);
        }

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanSettings"));
        for (String name : new String[]{"bookmarks.ini", "favorites.ini"}) {
            MigrationProgress.checkCancelled();
            String file = "saves/NEI/global/" + name;
            if (!src.exists(file, p -> coverage.fileError(Category.NEI_GLOBAL, p, Status.READ))) continue;
            int count = countNonCommentLines(src, file, coverage);
            if (count == 0) continue;
            MigrationItem item = MigrationItem.simple(Category.NEI_GLOBAL, file,
                L10n.tr(name.equals("bookmarks.ini")
                    ? "gtnhclienttweaks.migration.item.neiBookmarks"
                    : "gtnhclienttweaks.migration.item.neiFavorites", count));
            item.files.add(file);
            items.add(item);
        }
        ConflictPolicy.addServers(src, items, snapshot, coverage);
        boolean exporting = src.isSameRoot(targetGameDir);
        if (targetVersion == null) targetVersion = exporting ? src.modpackVersion() : SourceInfo.detectModpackVersion(targetGameDir, null);
        PersonalSettings.scan(src, items, coverage, snapshot, exporting ? null : targetVersion);
        CustomConfigs.scan(src, items, coverage, snapshot);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanExtras"));
        ExtraFiles.scan(src, items, coverage);
        if (src.exists(PersonalSettings.OPTIONS, p -> coverage.fileError(Category.PACKS, p, Status.READ)))
            ExtraFiles.scanPackOrder(src, items, targetGameDir, snapshot, coverage);
        if (!exporting && items.stream().anyMatch(item -> item.category == Category.PACK_ORDER)
                && !ResourcePackOrder.previewPackOrder(targetGameDir, snapshot, coverage))
            items.removeIf(item -> item.category == Category.PACK_ORDER);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanStats"));
        for (MigrationItem item : items) {
            MigrationProgress.checkCancelled();
            if (item.category == Category.TC_NODES) item.files.add(item.sourceRelDir + "/nodes.json");
            if (item.category.personal()) item.importSummary = PersonalSettings.preview(src, item, targetGameDir, snapshot, exporting, coverage, targetVersion);
            if (item.category == Category.CUSTOM_CFG) {
                item.importSummary = CustomConfigs.preview(src, item, targetGameDir, targetVersion, exporting, snapshot, coverage);
            }
        }
        // Finalize observation conflicts before measuring files or assessing execution risks.
        coverage.summarize(items, exporting);
        for (MigrationItem item : items) {
            MigrationProgress.checkCancelled();
            for (String path : item.files) {
                MigrationProgress.checkCancelled();
                try {
                    List<Long> stamp = src.observedFileStamp(path);
                    long size = stamp.get(0);
                    item.bytes += size;
                    if (PersonalSettings.OPTIONS.equals(path)) item.optionsBytes = size;
                    item.lastModified = Math.max(item.lastModified, stamp.get(1));
                } catch (IOException failure) {
                    coverage.fileError(item.category, path, Status.READ);
                }
            }
            if (item.world() != null) item.lastModified = item.world().played;
        }
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanConflicts"));
        ConflictPolicy.prepare(src, items, targetGameDir, currentPlayerUuid);
        MigrationProgress.checkCancelled();
        items.sort(SourceScanner::compare);
        return items;
    }

    private static List<String> children(DataSource src, String dir, Category cat, ScanCoverage coverage) {
        return src.listDirectories(dir, path -> coverage.fileError(cat, path, Status.READ));
    }

    private static byte[] read(DataSource src, String path, Category cat, ScanCoverage coverage) {
        try {
            return src.readFile(path);
        } catch (IOException failure) {
            coverage.fileError(cat, path, Status.READ);
            return null;
        }
    }

    private static int compare(MigrationItem a, MigrationItem b) {
        if (a.empty != b.empty) return a.empty ? 1 : -1;
        int catCmp = Integer.compare(a.category.ordinal(), b.category.ordinal());
        if (catCmp != 0) return catCmp;
        if (a.category == Category.PACKS) {
            boolean aActive = a.packOrder > 0, bActive = b.packOrder > 0;
            if (aActive != bActive) return aActive ? -1 : 1;
            if (aActive) {
                int rankCmp = Integer.compare(a.packOrder, b.packOrder);
                if (rankCmp != 0) return rankCmp;
            }
        }
        return a.displayName.compareToIgnoreCase(b.displayName);
    }

    private static MigrationItem buildVpItem(
        MigrationItem.Category cat, DataSource src, String relDir, String worldDir,
        String playerUuid, ScanCoverage coverage
    ) {
        int dimCount = 0, veins = 0, fluids = 0;
        List<String> files = new ArrayList<>();
        for (String fn : src.listChildren(relDir, path -> coverage.fileError(cat, path, Status.READ))) {
            if (fn.matches("DIM-?[0-9]+[.]dat")) {
                String path = relDir + "/" + fn;
                byte[] bytes = read(src, path, cat, coverage);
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
        MigrationItem item = new MigrationItem(cat, relDir, worldDir, playerUuid,
            L10n.tr("gtnhclienttweaks.migration.item.vp", dimCount, veins, fluids), veins == 0 && fluids == 0);
        item.files.addAll(files);
        return item;
    }

    private static boolean matchesAnySave(String worldDir, Set<String> saveNames) {
        if (worldDir == null || saveNames.isEmpty()) return false;
        for (String save : saveNames) {
            if (worldDir.equals(save) || worldDir.startsWith(save + "_")) return true;
        }
        return false;
    }

    private static MigrationItem buildJmItem(
        MigrationItem.Category cat, DataSource src, String relDir, String folder, ScanCoverage coverage
    ) {
        List<String> files = src.listFilesRecursive(relDir, path -> coverage.fileError(cat, path, Status.READ));
        if (files.isEmpty() && children(src, relDir, cat, coverage).isEmpty()) return null;
        List<String> valid = new ArrayList<>();
        Set<String> dims = new HashSet<>();
        int tiles = 0, waypoints = 0;
        String prefix = relDir + "/";
        for (String f : files) {
            MigrationProgress.checkCancelled();
            if (!f.startsWith(prefix)) continue;
            String sub = f.substring(prefix.length());
            if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                byte[] bytes = read(src, f, cat, coverage);
                if (bytes == null) continue;
                try {
                    if (MiniJson.parse(new String(bytes, StandardCharsets.UTF_8)) instanceof java.util.Map) {
                        valid.add(f);
                        waypoints++;
                        continue;
                    }
                } catch (IllegalArgumentException invalid) {
                    // Report malformed JSON and non-object roots alike.
                }
                coverage.fileError(cat, f, Status.INVALID);
            } else if (sub.startsWith("DIM")) {
                int slash = sub.indexOf('/');
                if (slash > 0) dims.add(sub.substring(0, slash));
                if (sub.endsWith(".png")) {
                    valid.add(f);
                    tiles++;
                }
            }
        }
        if (valid.isEmpty() && files.stream().anyMatch(coverage.fileErrors(cat)::containsKey)) return null;
        MigrationItem item = new MigrationItem(cat, relDir, folder, null,
            L10n.tr("gtnhclienttweaks.migration.item.jm", dims.size(), waypoints, tiles), tiles == 0 && waypoints == 0);
        item.files.addAll(valid);
        item.worldId = JourneyMap.extractJmWorldId(folder);
        return item;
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
