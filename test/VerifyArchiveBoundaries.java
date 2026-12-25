import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.zip.*;

/** Native archive and directory boundaries, wholly synthetic. */
public final class VerifyArchiveBoundaries {
    private interface IoAction { void run() throws IOException; }
    private static void reject(IoAction action, String message) throws IOException {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError(message);
    }
    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static void put(Path file, byte[] data) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, data);
    }
    private static byte[] text(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static void writeZip(Path path, Map<String, byte[]> payload) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(SourceInfo.MANIFEST_ENTRY, text("{\"formatVersion\":1,\"items\":[{\"category\":\"WORLD\"},{\"category\":\"SHOTS\"}]}"));
        entries.putAll(payload);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> row : entries.entrySet()) {
                byte[] bytes = row.getValue();
                ZipEntry entry = new ZipEntry(row.getKey());
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(bytes.length);
                entry.setCompressedSize(bytes.length);
                CRC32 crc = new CRC32(); crc.update(bytes);
                entry.setCrc(crc.getValue());
                entry.setTime(1609459200000L);
                zip.putNextEntry(entry); zip.write(bytes); zip.closeEntry();
            }
        }
    }
    private static MigrationPlan plan(MigrationPreview preview, MigrationItem.Category category) {
        for (MigrationItem item : preview.items) item.choose(item.category == category);
        MigrationPlan plan = new MigrationPlan(preview.items, false).withConfirmations(true, true);
        require(preview.items.stream().anyMatch(i -> i.category == category), "Missing expected preview item");
        return plan;
    }
    private static void zipPaths(Path root) throws Exception {
        Path zip = root.resolve("paths.zip");
        for (String path : Arrays.asList("screenshots/CON.txt", "screenshots/Aux .png", "screenshots/LPT2.png",
                "screenshots/COM¹.png", "screenshots/x?.png", "screenshots/a|b", "../escape.png", "/absolute.png")) {
            writeZip(zip, Collections.singletonMap(path, text("x")));
            reject(() -> { try (DataSource ignored = DataSource.openResolved(zip)) {} }, "Unsafe ZIP path: " + path);
        }
        writeZip(zip, Collections.singletonMap("screenshots\\合法照片.png", text("x")));
        try (DataSource src = DataSource.openResolved(zip)) {
            require(Arrays.equals(src.readFile("screenshots/合法照片.png"), text("x")), "Legal Unicode/old slash compatibility");
        }
        Thread.currentThread().interrupt();
        try {
            DataSource.peekZipMeta(zip);
            throw new AssertionError("Cancelled ZIP enumeration must not look like malformed input");
        } catch (MigrationProgress.CancelledException expected) {
        } finally { Thread.interrupted(); }
    }
    private static void openedEntryCrc(Path root) throws Exception {
        Path zip = root.resolve("opened-crc.zip");
        String path = "screenshots/a.png";
        byte[] marker = text("unique CRC validation payload");
        writeZip(zip, Collections.singletonMap(path, marker));
        try (DataSource src = DataSource.openResolved(zip); DataSource.OpenedFile file = src.openObserved(path)) {
            require(Arrays.equals(file.read(), marker), "Same opened ZIP entry read and attributes");
        }
        byte[] bytes = Files.readAllBytes(zip);
        int offset = -1;
        outer: for (int i = 0; i + marker.length <= bytes.length; i++) {
            for (int j = 0; j < marker.length; j++) if (bytes[i + j] != marker[j]) continue outer;
            offset = i;
            break;
        }
        require(offset >= 0, "Stored payload marker found");
        bytes[offset] ^= 1; // Keep the stored size and archive metadata unchanged.
        Files.write(zip, bytes);
        try (DataSource src = DataSource.openResolved(zip)) {
            reject(() -> { try (DataSource.OpenedFile file = src.openObserved(path)) { file.read(); } },
                "Combined native read must still verify ZIP payload CRC");
            reject(() -> { try (DataSource.OpenedFile file = src.openObserved(path)) {
                file.transfer(path, new java.io.ByteArrayOutputStream(), new byte[32], null);
            } }, "Combined streaming read rejects bad CRC");
        }
    }

    private static byte[] worldLevel() throws IOException {
        NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
        data.putString("LevelName", "Healthy"); level.put("Data", data);
        return NbtIo.writeCompressed(level);
    }
    private static byte[] vpId() throws IOException {
        NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
        data.putString("wId", "worldid"); level.put("data", data);
        return NbtIo.writeCompressed(level);
    }
    private static void staleZip(Path root) throws Exception {
        Path zip = root.resolve("stale.zip"), target = Files.createDirectories(root.resolve("target"));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        String shot = "screenshots/a.png", world = "saves/Healthy/region/r.0.0.mca";
        entries.put(shot, text("aaaa")); entries.put(world, text("bbbb"));
        entries.put("saves/Healthy/level.dat", worldLevel());
        for (MigrationItem.Category category : Arrays.asList(MigrationItem.Category.SHOTS, MigrationItem.Category.WORLD)) {
            writeZip(zip, entries);
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.ZIP, zip, target, "", "", m -> {});
            MigrationPlan plan = plan(preview, category);
            FileTime modified = Files.getLastModifiedTime(zip); long size = Files.size(zip);
            entries.put(category == MigrationItem.Category.SHOTS ? shot : world, text("cccc"));
            writeZip(zip, entries); Files.setLastModifiedTime(zip, modified);
            require(size == Files.size(zip), "Fixture must keep byte length");
            reject(() -> preview.importInto(target, "", "", plan, m -> {}), "Changed ZIP payload accepted with same time and size");
            require(!Files.exists(target.resolve(shot)) && !Files.exists(target.resolve("saves/Healthy")), "Stale ZIP published");
        }
    }
    private static boolean link(Path alias, Path target) throws Exception {
        try { Files.createSymbolicLink(alias, target); return true; }
        catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            if (Files.isDirectory(target) && System.getProperty("os.name", "").startsWith("Windows")) {
                Process child = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J", alias.toString(), target.toString())
                    .redirectErrorStream(true).start();
                try (java.io.InputStream in = child.getInputStream()) { byte[] buffer = new byte[1024]; while (in.read(buffer) != -1) {} }
                if (child.waitFor() == 0) return true;
            }
            System.out.println("VerifyArchiveBoundaries: fixture link unavailable (" + alias.getFileName() + ")");
            return false;
        }
    }
    private static void directoriesAndExport(Path root) throws Exception {
        Path source = root.resolve("source"), target = Files.createDirectories(root.resolve("existing"));
        put(source.resolve("saves/Healthy/level.dat"), worldLevel());
        put(source.resolve("saves/Healthy/data/visualprospecting.dat"), vpId());
        put(source.resolve("saves/README.txt"), text("native readme"));
        put(source.resolve("visualprospecting/client/README.txt"), text("native readme"));
        put(source.resolve("visualprospecting/client/player/worldid/DIM0.dat"), text("native data"));
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
        require(preview.items.stream().anyMatch(i -> i.world() != null && i.world().folder.equals("Healthy")), "README must not invalidate healthy world");
        require(!preview.coverage.fileErrors(MigrationItem.Category.WORLD).containsKey("saves/README.txt/level.dat"), "README is not failed world");
        Path alias = root.resolve("source-link");
        if (link(alias, source)) try {
            require(DataSource.checkedPath(alias, alias).equals(alias), "Explicit selected link root must be allowed");
            Class<?> cache = Class.forName("gtnhclienttweaks.migration.discovery.KnownClients");
            java.lang.reflect.Method merge = cache.getDeclaredMethod("merge", Path.class, Collection.class, Collection.class);
            merge.setAccessible(true);
            merge.invoke(null, alias, Collections.singletonList(target), Collections.emptyList());
            require(Files.isRegularFile(source.resolve("clienttweaks/cache/known-instances.json")), "Cache may be written below selected alias root");
            System.out.println("VerifyArchiveBoundaries: selected linked root and cache accepted");
        } finally { Files.delete(alias); }
        MigrationPreview export = MigrationPreview.read(MigrationPreview.Mode.EXPORT, source, source, "", "", m -> {});
        MigrationPlan plan = plan(export, MigrationItem.Category.WORLD);
        require(ExportDestination.validatePicked(root.getRoot(), null) != null, "Filesystem root not an export name");
        reject(() -> export.exportTo(source, root.getRoot(), true, "", "", "", plan, m -> {}), "Filesystem root accepted as export");
        Path savesLink = root.resolve("saves-link");
        if (link(savesLink, source.resolve("saves"))) try {
            Path out = savesLink.resolve("embedded.zip");
            reject(() -> export.exportTo(source, out, false, "", "", "", plan, m -> {}), "Alias into save tree accepted");
            require(!Files.exists(source.resolve("saves/embedded.zip")), "Save tree mutated");
        } finally { Files.delete(savesLink); }
        Path outDir = Files.createDirectory(root.resolve("outside")), outAlias = root.resolve("outside-link");
        if (link(outAlias, outDir)) try {
            Path output = outAlias.resolve("valid.zip");
            export.exportTo(source, output, false, "", "", "", plan, m -> {});
            require(Files.isRegularFile(outDir.resolve("valid.zip")), "Explicit external linked parent rejected");
            Path victim = outDir.resolve("victim.zip"), finalLink = outDir.resolve("final.zip");
            put(victim, text("victim"));
            if (link(finalLink, victim)) try {
                require(ExportDestination.approvedReplacement(finalLink, finalLink) == null, "Final symlink approved");
                reject(() -> export.exportTo(source, finalLink, true, "", "", "", plan, m -> {}), "Final symlink accepted");
                require(Arrays.equals(Files.readAllBytes(victim), text("victim")) && Files.isSymbolicLink(finalLink), "External original affected");
            } finally { Files.delete(finalLink); }
        } finally { Files.delete(outAlias); }
    }
    public static void run() throws Exception {
        Path root = Files.createTempDirectory("ct-archive-boundaries");
        try { zipPaths(root);
            openedEntryCrc(root); staleZip(root); directoriesAndExport(root); }
        finally {
            try (java.util.stream.Stream<Path> files = Files.walk(root)) {
                for (Path p : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
}
