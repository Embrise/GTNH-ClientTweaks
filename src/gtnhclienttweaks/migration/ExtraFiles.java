package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.MigrationItem.Category;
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

    static int copy(Category category, List<String> files, DataSource src, Path root, MigrationBackup backup,
                    List<String> warnings, MigrationItem.ProgressListener progress) throws IOException {
        int count = 0, skipped = 0;
        for (String path : files) {
            Path dest = root.resolve(path);
            if (Files.exists(dest)) { skipped++; continue; }
            if (progress != null && (count + skipped) % 32 == 0)
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.progress.copyExtra",
                    category.tag(), count + skipped + 1, files.size()));
            try (InputStream in = src.stream(path)) { backup.write(dest, in); }
            count++;
        }
        if (skipped > 0) warnings.add(L10n.tr("gtnhclienttweaks.migration.warn.extraSkipped", category.tag(), skipped));
        return count;
    }
}
