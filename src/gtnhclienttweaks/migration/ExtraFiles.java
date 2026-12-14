package gtnhclienttweaks.migration;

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
                    "仅补充缺失文件，不覆盖已有文件")).files.add(path);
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
                progress.onProgress("正在复制" + category.tag + " " + (count + skipped + 1) + "/" + files.size());
            try (InputStream in = src.stream(path)) { backup.write(dest, in); }
            count++;
        }
        if (skipped > 0) warnings.add(category.tag + "已跳过 " + skipped + " 个已有文件");
        return count;
    }
}
