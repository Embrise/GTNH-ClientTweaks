import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Import-only estimate follows completed records, not legacy per-file/byte sub-progress. */
public final class VerifyImportEstimate {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void run() throws Exception {
        Path temp = Files.createTempDirectory("import-estimate");
        try {
            Path source = Files.createDirectories(temp.resolve("source"));
            Path world = Files.createDirectories(source.resolve("saves/A"));
            NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
            data.putString("LevelName", "Synthetic World");
            level.put("Data", data);
            Files.write(world.resolve("level.dat"), NbtIo.writeCompressed(level));
            Files.write(world.resolve("session.lock"), new byte[]{1});
            try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(world.resolve("large.mca").toFile(), "rw")) {
                file.setLength(17L << 20);
            }
            String mapDir = "journeymap/data/mp/test";
            put(source, mapDir + "/tile.png");
            put(source, "screenshots/same.png");
            put(source, "screenshots/new.png");
            Path first = Files.createDirectories(temp.resolve("first"));
            Path second = Files.createDirectories(temp.resolve("second"));
            List<String> ordinary = execute(source, first, false, false);
            check(ordinary.equals(execute(source, second, true, false)), "Optional observer cannot change legacy callback ordering");
            execute(source, Files.createDirectories(temp.resolve("failed")), false, true);
            try (DataSource src = DataSource.open(source)) {
                List<Integer> values = new ArrayList<>();
                MigrationEngine.executeImport(src, Collections.emptyList(), Files.createDirectories(temp.resolve("empty")), "", new MigrationItem.ProgressListener() {
                    public void onProgress(String message) {}
                    public void onImportProgress(String message, int percent) { values.add(percent); }
                });
                check(values.equals(Arrays.asList(0, 10, 75, 78, 80, 82, 85)), "Empty plan only reports real phase boundaries: " + values);
            }
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
            }
        }
    }

    private static void put(Path root, String name) throws IOException {
        Path path = root.resolve(name);
        Files.createDirectories(path.getParent());
        Files.write(path, new byte[]{12, 34});
    }

    private static List<String> execute(Path source, Path dest, boolean throwingObserver, boolean fail) throws Exception {
        String mapDir = "journeymap/data/mp/test";
        put(dest, mapDir + "/tile.png");
        put(dest, "screenshots/same.png");
        List<Integer> values = new ArrayList<>();
        List<String> legacy = new ArrayList<>();
        List<Integer> byteProgress = new ArrayList<>();
        try (DataSource src = DataSource.open(source)) {
            List<MigrationItem> items = new ArrayList<>();
            for (MigrationItem item : MigrationEngine.scanSource(src, dest, "")) if (item.world() != null) {
                item.choose(true);
                items.add(item);
            }
            check(items.size() == 1 && items.get(0).selected(), "Synthetic world selected");
            MigrationItem map = MigrationItem.simple(MigrationItem.Category.JM_MP, mapDir, "tile");
            map.files.add(mapDir + "/tile.png");
            map.choose(true);
            items.add(map);
            MigrationItem shots = MigrationItem.simple(MigrationItem.Category.SHOTS, "screenshots", "shots");
            shots.files.add("screenshots/same.png");
            shots.files.add("screenshots/new.png");
            shots.choose(true);
            items.add(shots);
            try {
                MigrationEngine.executeImport(src, items, dest, "", new MigrationItem.ProgressListener() {
                    public void onProgress(String message) { legacy.add(message); }
                    public void onProgress(String message, int current, int total) {
                        // A 17MiB region emits one byte-progress event before its file is done.
                        if (total > 16000) {
                            byteProgress.add(values.get(values.size() - 1));
                            if (fail) throw new IllegalStateException("stop during large file");
                        }
                        // Commit world paths vary between fixture roots; retain callback counts instead of paths.
                        legacy.add(current + "/" + total);
                    }
                    public void onImportProgress(String message, int percent) {
                        check(values.isEmpty() || percent > values.get(values.size()-1), "Strictly increasing estimates");
                        check(percent <= 85, "Backend never claims import finished");
                        values.add(percent);
                        if (throwingObserver) throw new IllegalStateException("optional feedback failed");
                    }
                });
                check(!fail, "Expected injected failure");
            } catch (IOException | IllegalStateException expected) {
                if (!fail) throw expected;
            }
        }
        check(!byteProgress.isEmpty(), "Actual large-file subcallback");
        if (fail) {
            check(values.get(values.size()-1) < 75, "Failed preparation has no final milestone");
            check(!Files.exists(dest.resolve("saves/A")) && !Files.exists(dest.resolve("screenshots/new.png")), "No staged output published");
        } else {
            check(values.equals(Arrays.asList(0, 10, 23, 36, 49, 62, 74, 75, 78, 80, 82, 85)),
                "Two world files, same tile and skipped/new extras counted once each: " + values);
            check(Files.size(dest.resolve("saves/A/large.mca")) == (17L << 20), "World really copied");
            check(Files.exists(dest.resolve("screenshots/new.png")), "Deferred extra really copied");
        }
        return legacy;
    }
}
