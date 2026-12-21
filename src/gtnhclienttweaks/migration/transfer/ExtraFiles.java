package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.*;

final class ExtraFiles {
    static void scan(DataSource src, List<MigrationItem> items) {
        add(src, items, Category.PLANS, "schematics", "blueprints");
        add(src, items, Category.SHOTS, "screenshots");
        add(src, items, Category.PACKS, "resourcepacks");
        add(src, items, Category.SHADERS, "shaderpacks");
    }

    static Set<String> listPackNames(Path gameDir) {
        if (gameDir == null) return Collections.emptySet();
        Path dir = gameDir.resolve("resourcepacks");
        if (!Files.isDirectory(dir)) return Collections.emptySet();
        Set<String> names = new HashSet<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path child : ds) {
                if (Files.isDirectory(child)) {
                    try (DirectoryStream<Path> sub = Files.newDirectoryStream(child)) {
                        if (!sub.iterator().hasNext()) continue;
                    }
                } else if (!Files.isRegularFile(child)) {
                    continue;
                }
                String name = child.getFileName().toString();
                if (PersonalSettings.isValidPackName(name)) names.add(name);
            }
        } catch (IOException ignored) { }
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
        List<String> active = PersonalSettings.readResourcePacks(src, snapshot);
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
        order.targetExistingPacks.addAll(listPackNames(targetGameDir));
        order.targetActivePacks.addAll(PersonalSettings.readResourcePacks(targetGameDir, snapshot));
        items.add(order);
    }

    private static void add(DataSource src, List<MigrationItem> items, Category type, String... dirs) {
        Map<String, MigrationItem> entries = new LinkedHashMap<>();
        for (String dir : dirs) {
            for (String path : src.listFilesRecursive(dir)) {
                String lower = path.toLowerCase(Locale.ROOT);
                if (type == Category.SHOTS && !lower.matches(".*\\.(png|jpe?g)")) continue;
                if (type == Category.PLANS && !lower.matches(".*\\.(schematic|schem|blueprint|nbt|json|bpt|dat)")) continue;
                if (lower.matches(".*\\.(exe|lnk|cmd|bat|ps1|jar|dll|com|scr|sh|url)")) continue;
                // Keep unpacked packs intact, even when they contain many nested files.
                int slash = path.indexOf('/', dir.length() + 1);
                String key = (type == Category.PACKS || type == Category.SHADERS) && slash >= 0
                    ? path.substring(0, slash) : path;
                entries.computeIfAbsent(key, k -> MigrationItem.simple(type, k,
                    L10n.tr("gtnhclienttweaks.migration.item.extra"))).files.add(path);
            }
        }
        items.addAll(entries.values());
    }

    static int copy(Category category, List<String> files, DataSource src, Path root, BackupTransaction backup,
                    List<String> warnings, MigrationItem.ProgressListener progress) throws IOException {
        int count = 0, skipped = 0;
        for (String path : files) {
            Path dest = root.resolve(path);
            if (Files.exists(dest)) { skipped++; continue; }
            if (progress != null && (count + skipped) % 32 == 0)
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.progress.copyExtra",
                    category.tag(), count + skipped + 1, files.size()), count + skipped, files.size());
            try (InputStream in = src.stream(path)) { backup.write(dest, in); }
            count++;
        }
        if (skipped > 0) warnings.add(L10n.tr("gtnhclienttweaks.migration.warn.extraSkipped", category.tag(), skipped));
        return count;
    }
}
