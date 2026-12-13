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
        for (String name : src.listChildren("saves")) {
            if (!name.equalsIgnoreCase("NEI") && src.exists("saves/"+name+"/level.dat"))
                add(src, items, Category.WORLD, "saves/"+name);
        }
    }

    private static void add(DataSource src, List<MigrationItem> items, Category type, String... dirs) {
        MigrationItem item = MigrationItem.simple(type, dirs[0],
            type == Category.WORLD ? "导入为独立副本，恢复备份时保留" : "仅复制缺少的文件，跳过同名文件");
        item.selected = false;
        for (String dir : dirs) {
            for (String path : src.listFilesRecursive(dir)) {
                String lower = path.toLowerCase(Locale.ROOT);
                if (type == Category.SHOTS && !lower.matches(".*\\.(png|jpe?g)")) continue;
                if (type == Category.PLANS && !lower.matches(".*\\.(schematic|schem|blueprint|nbt|json|bpt|dat)")) continue;
                if (type == Category.WORLD && lower.endsWith("/session.lock")) continue;
                if (lower.matches(".*\\.(exe|lnk|cmd|bat|ps1|jar|dll|com|scr|sh|url)")) continue;
                item.files.add(path);
            }
        }
        if (!item.files.isEmpty()) items.add(item);
    }

    static int copy(MigrationItem item, DataSource src, Path root, MigrationBackup backup,
                    List<String> warnings, MigrationItem.ProgressListener progress) throws IOException {
        int count = 0, skipped = 0;
        Path world = null;
        if (item.category == Category.WORLD) {
            String base = item.sourceKey.substring("saves/".length());
            Path saves = root.resolve("saves");
            world = saves.resolve(base);
            for (int n = 1; Files.exists(world); n++) world = saves.resolve(base+"-import-"+n);
        }
        for (String path : item.files) {
            Path dest = world == null ? root.resolve(path) : world.resolve(path.substring(item.sourceKey.length()+1));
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
