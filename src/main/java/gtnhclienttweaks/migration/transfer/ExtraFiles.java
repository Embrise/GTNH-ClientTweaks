package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.model.ScanCoverage.Status;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.settings.ResourcePackOrder;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class ExtraFiles {
    static void scan(DataSource src, List<MigrationItem> items, ScanCoverage coverage) {
        add(src, items, coverage, Category.PLANS, "schematics", "blueprints");
        add(src, items, coverage, Category.SHOTS, "screenshots");
        add(src, items, coverage, Category.PACKS, "resourcepacks");
        add(src, items, coverage, Category.SHADERS, "shaderpacks");
    }

    static Set<String> listPackNames(Path gameDir) {
        return listPackNames(gameDir, path -> {});
    }

    private static Set<String> listPackNames(Path gameDir, java.util.function.Consumer<String> unreadable) {
        if (gameDir == null) return Collections.emptySet();
        Path dir = gameDir.resolve("resourcepacks");
        Set<String> names = new HashSet<>();
        try {
            DataSource.checkedPath(gameDir, dir);
            if (Files.notExists(dir)) return names;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path child : ds) {
                    try {
                        DataSource.checkedPath(gameDir, child);
                        if (Files.isDirectory(child)) {
                            try (DirectoryStream<Path> sub = Files.newDirectoryStream(child)) {
                                if (!sub.iterator().hasNext()) continue;
                            }
                        } else if (!Files.isRegularFile(child)) {
                            continue;
                        }
                        String name = child.getFileName().toString();
                        if (ResourcePackOrder.isValidPackName(name)) names.add(name);
                    } catch (IOException | java.nio.file.DirectoryIteratorException | SecurityException failure) {
                        unreadable.accept("resourcepacks/" + child.getFileName());
                    }
                }
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException | SecurityException failure) {
            unreadable.accept("resourcepacks");
        }
        return names;
    }

    static Set<String> availablePacks(Set<String> existing, List<MigrationItem> items) {
        Set<String> available = new HashSet<>(existing);
        for (MigrationItem it : items) {
            if (it.selected() && it.category == Category.PACKS) available.add(MigrationItem.packName(it.sourceKey));
        }
        return available;
    }

    static void verifyPackOrder(List<MigrationItem> items, Path game) throws IOException {
        for (MigrationItem order : items) if (order.selected() && order.category == Category.PACK_ORDER) {
            Set<String> available = listPackNames(game);
            for (String name : order.activePacks) {
                if (order.targetExistingPacks.contains(name) != available.contains(name))
                    throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
            }
        }
    }

    static void scanPackOrder(DataSource src, List<MigrationItem> items, Path targetGameDir, SettingsSnapshot snapshot) {
        scanPackOrder(src, items, targetGameDir, snapshot, new ScanCoverage());
    }

    static void scanPackOrder(DataSource src, List<MigrationItem> items, Path targetGameDir, SettingsSnapshot snapshot,
            ScanCoverage coverage) {
        List<String> active = ResourcePackOrder.readResourcePacks(src, snapshot);
        if (active.isEmpty()) return;
        Map<String, Integer> priority = new HashMap<>();
        for (int i = 0; i < active.size(); i++) {
            priority.put(active.get(i), active.size() - i);
        }
        for (MigrationItem it : items) {
            if (it.category != Category.PACKS) continue;
            Integer rank = priority.get(MigrationItem.packName(it.sourceKey));
            if (rank != null) it.packOrder = rank;
        }
        MigrationItem order = MigrationItem.simple(Category.PACK_ORDER, PersonalSettings.OPTIONS,
            L10n.tr("gtnhclienttweaks.migration.packOrder.detail", active.size()));
        order.files.add(PersonalSettings.OPTIONS);
        order.activePacks.addAll(active);
        order.targetExistingPacks.addAll(listPackNames(targetGameDir, path -> coverage.fileError(Category.PACKS, path, Status.READ)));
        order.targetActivePacks.addAll(ResourcePackOrder.readResourcePacks(targetGameDir, snapshot));
        items.add(order);
    }

    private static String packKey(String dir, String path) {
        int slash = path.indexOf('/', dir.length() + 1);
        return slash >= 0 ? path.substring(0, slash) : path;
    }

    private static void add(DataSource src, List<MigrationItem> items, ScanCoverage coverage,
            Category type, String... dirs) {
        boolean packs = type == Category.PACKS || type == Category.SHADERS;
        for (String dir : dirs) {
            Map<String, MigrationItem> entries = new LinkedHashMap<>();
            Set<String> failed = new LinkedHashSet<>();
            List<String> files = src.listFilesRecursive(dir, path -> {
                coverage.fileError(type, path, Status.READ);
                failed.add(path);
            });
            // Never offer a known-incomplete unpacked pack. A failure at the
            // collection root cannot identify the affected pack, so skip that collection.
            if (packs && failed.stream().anyMatch(path -> !path.startsWith(dir + "/"))) continue;
            Set<String> incomplete = new HashSet<>();
            if (packs) for (String path : failed) incomplete.add(packKey(dir, path));
            for (String path : files) {
                String lower = path.toLowerCase(Locale.ROOT);
                if (type == Category.SHOTS && !lower.matches(".*\\.(png|jpe?g)")) continue;
                if (type == Category.PLANS && !lower.matches(".*\\.(schematic|schem|blueprint|nbt|json|bpt|dat)")) continue;
                if (lower.matches(".*\\.(exe|lnk|cmd|bat|ps1|jar|dll|com|scr|sh|url)")) continue;
                // Keep unpacked packs intact, even when they contain many nested files.
                String key = packs ? packKey(dir, path) : path;
                if (incomplete.contains(key) || failed.contains(path)) continue;
                entries.computeIfAbsent(key, k -> MigrationItem.simple(type, k,
                    L10n.tr("gtnhclienttweaks.migration.item.extra"))).files.add(path);
            }
            items.addAll(entries.values());
        }
    }

    static int copy(Category category, List<String> files, DataSource src, Path root, BackupTransaction backup,
                    List<String> warnings, MigrationItem.ProgressListener progress,
                    MigrationProgress.ImportEstimate estimate) throws IOException {
        int count = 0, skipped = 0;
        for (String path : files) {
            if (progress != null && (count + skipped) % 32 == 0)
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.progress.copyExtra",
                    category.tag(), count + skipped + 1, files.size()), count + skipped, files.size());
            if (backup.copyNewIfAbsent(root.resolve(path), src, path)) count++;
            else skipped++;
            estimate.advance();
        }
        if (skipped > 0) warnings.add(L10n.tr("gtnhclienttweaks.migration.warn.extraSkipped", category.tag(), skipped));
        return count;
    }
}
