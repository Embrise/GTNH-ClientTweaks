package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.merge.*;
import gtnhclienttweaks.migration.merge.JourneyMap;
import gtnhclienttweaks.migration.merge.Prospecting;
import gtnhclienttweaks.migration.merge.ThaumcraftNodes;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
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
        List<MigrationItem> items = new ArrayList<>();
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanWorlds"));
        Set<String> vpServerDirs = new HashSet<>(src.listChildren("visualprospecting/server"));
        Set<String> saveNames = new HashSet<>();
        for (String name : src.listChildren("saves")) {
            MigrationProgress.checkCancelled();
            if (!name.equalsIgnoreCase("NEI") && src.exists("saves/" + name + "/level.dat")) {
                saveNames.add(name);
                WorldSave.scan(src, name, items, vpServerDirs);
            }
        }

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanMp"));
        List<String> vpPlayers = src.listChildren("visualprospecting/client");
        for (String pUuid : vpPlayers) {
            MigrationProgress.checkCancelled();
            for (String worldDir : src.listChildren("visualprospecting/client/" + pUuid)) {
                MigrationProgress.checkCancelled();
                if (vpServerDirs.contains(worldDir) || matchesAnySave(worldDir, saveNames)) continue;
                MigrationItem item = buildVpItem(
                    MigrationItem.Category.VP_CLIENT, src,
                    "visualprospecting/client/" + pUuid + "/" + worldDir, worldDir, pUuid
                );
                if (item != null) items.add(item);
            }
        }

        for (String folder : src.listChildren("journeymap/data/mp")) {
            MigrationProgress.checkCancelled();
            MigrationItem item = buildJmItem(MigrationItem.Category.JM_MP, src, "journeymap/data/mp/" + folder, folder);
            if (item != null) items.add(item);
        }

        for (String folder : src.listChildren("TCNodeTracker")) {
            MigrationProgress.checkCancelled();
            if (saveNames.contains(folder) || folder.equals("sp_world")) continue;
            String jsonRel = "TCNodeTracker/" + folder + "/nodes.json";
            if (!src.exists(jsonRel)) continue;
            int count = 0;
            try { count = ThaumcraftNodes.countTcNodes(src.readFile(jsonRel)); } catch (IOException ignored) {}
            MigrationItem tcItem = new MigrationItem(MigrationItem.Category.TC_NODES,
                "TCNodeTracker/" + folder, folder, null, L10n.tr("gtnhclienttweaks.migration.item.tcNodes", count), count == 0);
            items.add(tcItem);
        }

        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanSettings"));
        for (String name : new String[]{"bookmarks.ini", "favorites.ini"}) {
            MigrationProgress.checkCancelled();
            String file = "saves/NEI/global/" + name;
            if (!src.exists(file)) continue;
            int count = countNonCommentLines(src, file);
            if (count == 0) continue;
            MigrationItem item = MigrationItem.simple(MigrationItem.Category.NEI_GLOBAL, file,
                L10n.tr(name.equals("bookmarks.ini")
                    ? "gtnhclienttweaks.migration.item.neiBookmarks"
                    : "gtnhclienttweaks.migration.item.neiFavorites", count));
            item.files.add(file);
            items.add(item);
        }
        ConflictPolicy.addServers(src, items, snapshot);
        PersonalSettings.scan(src, items, coverage, snapshot);
        CustomConfigs.scan(src, items, coverage, snapshot);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanExtras"));
        ExtraFiles.scan(src, items);
        ExtraFiles.scanPackOrder(src, items, targetGameDir, snapshot);
        boolean hasCustomCfg = items.stream().anyMatch(item -> item.category == MigrationItem.Category.CUSTOM_CFG);
        boolean exporting = src.isSameRoot(targetGameDir);
        String targetVersion = !hasCustomCfg ? ""
            : exporting ? src.modpackVersion() : SourceInfo.detectModpackVersion(targetGameDir, null);
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanStats"));
        for (MigrationItem item : items) {
            MigrationProgress.checkCancelled();
            if (item.category == MigrationItem.Category.TC_NODES) item.files.add(item.sourceRelDir + "/nodes.json");
            if (item.category.personal()) item.importSummary = PersonalSettings.preview(src, item, targetGameDir, snapshot);
            if (item.category == MigrationItem.Category.CUSTOM_CFG) {
                item.importSummary = CustomConfigs.preview(src, item, targetGameDir, targetVersion, exporting, snapshot);
            }
            for (String path : item.files) {
                MigrationProgress.checkCancelled();
                long size = src.size(path);
                item.bytes += size;
                if (PersonalSettings.OPTIONS.equals(path)) item.optionsBytes = size;
                long mtime = src.lastModified(path);
                if (mtime > item.lastModified) item.lastModified = mtime;
            }
            if (item.world() != null) item.lastModified = item.world().played;
        }
        MigrationProgress.checkCancelled();
        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.scanConflicts"));
        ConflictPolicy.prepare(src, items, targetGameDir, currentPlayerUuid);
        coverage.summarize(items, exporting);
        MigrationProgress.checkCancelled();
        items.sort(SourceScanner::compare);
        return items;
    }

    private static int compare(MigrationItem a, MigrationItem b) {
        if (a.empty != b.empty) return a.empty ? 1 : -1;
        int catCmp = Integer.compare(a.category.ordinal(), b.category.ordinal());
        if (catCmp != 0) return catCmp;
        if (a.category == MigrationItem.Category.PACKS) {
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
        String playerUuid
    ) {
        int dimCount = 0, veins = 0, fluids = 0;
        List<String> files = new ArrayList<>();
        for (String fn : src.listChildren(relDir)) {
            if (fn.matches("DIM-?[0-9]+[.]dat")) {
                try {
                    Prospecting.VpDimStats stats = Prospecting.inspectVpDim(src.readFile(relDir + "/" + fn));
                    if (stats.version < 2 || stats.version > 3 || !fn.equals("DIM"+stats.dimId+".dat")) continue;
                    files.add(relDir + "/" + fn);
                    dimCount++;
                    veins += stats.oreVeins;
                    fluids += stats.undergroundFluids;
                } catch (IOException ignored) {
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
        MigrationItem.Category cat, DataSource src, String relDir, String folder
    ) {
        List<String> files = src.listFilesRecursive(relDir);
        if (files.isEmpty() && src.listChildren(relDir).isEmpty()) return null;
        Set<String> dims = new HashSet<>();
        int tiles = 0, waypoints = 0;
        String prefix = relDir + "/";
        for (String f : files) {
            if (!f.startsWith(prefix)) continue;
            String sub = f.substring(prefix.length());
            if (sub.startsWith("waypoints/") && sub.endsWith(".json")) {
                waypoints++;
            } else if (sub.startsWith("DIM")) {
                int slash = sub.indexOf('/');
                if (slash > 0) dims.add(sub.substring(0, slash));
                if (sub.endsWith(".png")) tiles++;
            }
        }
        MigrationItem item = new MigrationItem(cat, relDir, folder, null,
            L10n.tr("gtnhclienttweaks.migration.item.jm", dims.size(), waypoints, tiles), tiles == 0 && waypoints == 0);
        for (String file : files) {
            if (!file.startsWith(prefix)) continue;
            String part = file.substring(prefix.length());
            if ((part.startsWith("waypoints/") && part.endsWith(".json"))
                || (part.startsWith("DIM") && part.endsWith(".png"))) item.files.add(file);
        }
        item.worldId = JourneyMap.extractJmWorldId(folder);
        return item;
    }

    private static int countNonCommentLines(DataSource src, String relPath) {
        try {
            String text = new String(src.readFile(relPath), StandardCharsets.UTF_8);
            int c = 0;
            for (String line : text.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith(";")) c++;
            }
            return c;
        } catch (IOException e) {
            return 0;
        }
    }
}
