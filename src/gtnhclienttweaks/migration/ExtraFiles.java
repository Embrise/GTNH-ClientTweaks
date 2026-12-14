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
        MigrationItem item = MigrationItem.simple(type, dirs[0],
            "仅复制缺少的文件，跳过同名文件");
        item.selected = false;
        for (String dir : dirs) {
            for (String path : src.listFilesRecursive(dir)) {
                String lower = path.toLowerCase(Locale.ROOT);
                if (type == Category.SHOTS && !lower.matches(".*\\.(png|jpe?g)")) continue;
                if (type == Category.PLANS && !lower.matches(".*\\.(schematic|schem|blueprint|nbt|json|bpt|dat)")) continue;
                if (lower.matches(".*\\.(exe|lnk|cmd|bat|ps1|jar|dll|com|scr|sh|url)")) continue;
                item.files.add(path);
            }
        }
        if (!item.files.isEmpty()) items.add(item);
    }

    static int copy(MigrationItem item, DataSource src, Path root, MigrationBackup backup,
                    List<String> warnings, MigrationItem.ProgressListener progress) throws IOException {
        int count = 0, skipped = 0;
        for (String path : item.files) {
            Path dest = root.resolve(path);
            if (Files.exists(dest)) { skipped++; continue; }
            if (progress != null && count % 32 == 0)
                progress.onProgress("正在复制" + item.category.tag + " " + (count+1) + "/" + item.files.size());
            try (InputStream in = src.stream(path)) { backup.write(dest, in); }
            count++;
        }
        if (skipped > 0) warnings.add(item.category.tag + "已跳过 " + skipped + " 个同名文件");
        return count;
    }
}
