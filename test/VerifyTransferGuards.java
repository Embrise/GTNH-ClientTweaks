import gtnhclienttweaks.migration.model.*;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Exercise actual reviewed execution boundaries, using only temporary synthetic instances. */
public final class VerifyTransferGuards {
    public static void run() throws Exception {
        Path root = Files.createTempDirectory("transfer-guards");
        try {
            Path source = Files.createDirectory(root.resolve("source"));
            Path target = Files.createDirectory(root.resolve("target"));
            Path photo = source.resolve("screenshots/example.png");
            put(photo, "old");
            for (boolean export : new boolean[]{false, true}) {
                put(photo, "old");
                MigrationPreview preview = MigrationPreview.read(export ? MigrationPreview.Mode.EXPORT :
                    MigrationPreview.Mode.INSTANCE, source, export ? source : target, "", "", m -> {});
                MigrationPlan.apply(preview.items, MigrationPlan.Preset.ALL);
                MigrationPlan plan = new MigrationPlan(preview.items, false);
                AtomicBoolean changed = new AtomicBoolean();
                MigrationItem.ProgressListener progress = m -> {
                    if (changed.compareAndSet(false, true)) try { put(photo, "changed after preview"); }
                    catch (IOException e) { throw new RuntimeException(e); }
                };
                try {
                    if (export) preview.exportTo(source, root.resolve("out.zip"), false, "", "", "", plan, progress);
                    else preview.importInto(target, "", "", plan, progress);
                    throw new AssertionError("Source stamp drift accepted");
                } catch (IOException expected) { }
                if (!changed.get() || Files.exists(target.resolve("screenshots/example.png")) ||
                        Files.exists(root.resolve("out.zip"))) throw new AssertionError("Drift published");
            }
            Path nei = source.resolve("saves/NEI/global/favorites.ini"), dst = target.resolve("saves/NEI/global/favorites.ini");
            put(nei, "{\"item\":{\"strId\":\"minecraft:diamond\"}}\n");
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
            MigrationItem item = preview.items.stream().filter(i -> i.category == MigrationItem.Category.NEI_GLOBAL).findFirst().get();
            item.choose(true);
            MigrationPlan plan = new MigrationPlan(preview.items, false);
            AtomicBoolean changed = new AtomicBoolean();
            String other = "{\"item\":{\"strId\":\"minecraft:iron_ingot\"}}\n";
            try {
                preview.importInto(target, "", "", plan, m -> {
                    if (changed.compareAndSet(false, true)) try { put(dst, other); }
                    catch (IOException e) { throw new RuntimeException(e); }
                });
                throw new AssertionError("New risk accepted");
            } catch (IOException expected) { }
            if (!changed.get() || !new String(Files.readAllBytes(dst), java.nio.charset.StandardCharsets.UTF_8).equals(other))
                throw new AssertionError("Concurrent conflict overwritten");
            MigrationPreview approved = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
            MigrationItem approvedItem = approved.items.stream().filter(i -> i.category == MigrationItem.Category.NEI_GLOBAL).findFirst().get();
            approvedItem.acceptRisk();
            approved.importInto(target, "", "", new MigrationPlan(approved.items, false), m -> {});
            if (!new String(Files.readAllBytes(dst), java.nio.charset.StandardCharsets.UTF_8).contains("minecraft:diamond"))
                throw new AssertionError("Authorized merge not applied");
            Path external = Files.createDirectory(root.resolve("outside"));
            put(external.resolve("options.txt"), "external");
            Path alias = source.resolve("linked");
            try { Files.createSymbolicLink(alias, external); }
            catch (IOException | UnsupportedOperationException | SecurityException unavailable) { return; }
            try (DataSource src = new DataSource.DirDataSource(source, "source", "")) {
                List<String> errors = new ArrayList<>();
                if (!src.listFilesRecursive("linked", errors::add).isEmpty() || errors.isEmpty())
                    throw new AssertionError("Linked directory was traversed");
                try { src.readFile("linked/options.txt"); throw new AssertionError("External file read"); }
                catch (IOException expected) { }
            }
            try (DataSource src = new DataSource.DirDataSource(alias, "alias", "")) {
                if (!src.exists("options.txt")) throw new AssertionError("Selected root alias rejected");
            }
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
            }
        }
    }
    private static void put(Path path, String value) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
