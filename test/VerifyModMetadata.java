import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.pack.JarMetadata;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.ui.DesktopActions;
import gtnhclienttweaks.ui.migration.VerifyModMetadataRows;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Declared metadata stays local, per physical file, per Mod ID, and outside compatibility decisions. */
public final class VerifyModMetadata {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Map<String, Object> fields(Object... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) result.put((String) values[i], values[i + 1]);
        return result;
    }

    private static String repeat(char c, int count) {
        char[] value = new char[count];
        Arrays.fill(value, c);
        return new String(value);
    }

    private static void writeZip(Path path, String entry, Object content) throws IOException {
        Files.createDirectories(path.getParent());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            out.setLevel(0);
            ZipEntry zipped = new ZipEntry(entry);
            zipped.setTime(1700000000000L);
            out.putNextEntry(zipped);
            out.write(MiniJson.toJson(content, false).getBytes(StandardCharsets.UTF_8));
        }
        Files.setLastModifiedTime(path, FileTime.fromMillis(1700000000000L));
    }

    private static void jar(Path path, Object content) throws IOException {
        writeZip(path, "mcmod.info", content);
    }

    private static ModCheck compare(Path source, Path target) throws IOException {
        try (DataSource data = DataSource.openResolved(source)) {
            return ModCheck.compare(data, source, target, "");
        }
    }

    private static ModCheck.Difference difference(ModCheck check, String id) {
        return check.differences.stream().filter(d -> d.id.equals(id)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing mod row " + id));
    }

    private static JarMetadata.Declaration metadata(List<JarMetadata.Declaration> values, String id) {
        return values.stream().filter(m -> m.id.equals(id)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing declaration " + id));
    }

    private static void urls() {
        for (String value : Arrays.asList("https://example.com/", "http://example.org:8080/path?q=a%20b#anchor",
                "HTTPS://example.com/path"))
            check(DesktopActions.safeHttpUri(value) != null, "Valid HTTP URI " + value);
        for (String value : Arrays.asList(null, "", " https://example.com/", "https://example.com/ ",
                "javascript:alert(1)", "file:///example.txt", "custom://example.com/", "//example.com/",
                "https:example.com/", "https:///example.com/", "https://" + "example.com@example.org/",
                "https://" + "example.com%40example.org/", "http://example.com:0/", "https://example.com:65536/",
                "https://example.com:/", "https://" + "example.com\\@example.org/", "https://example.com/%0aX",
                "https://example.com/%5cX", "https://example.com/\nX", "https://example.com/\u00a7aX",
                "https://example.com/\u202eX", "https://example.com/" + repeat('x', 2048)))
            check(DesktopActions.safeHttpUri(value) == null, "Unsafe or ambiguous URL accepted: " + value);
    }

    private static boolean directoryLink(Path link, Path target) throws Exception {
        try { Files.createSymbolicLink(link, target); return true; }
        catch (IOException | UnsupportedOperationException | SecurityException unavailable) {
            if (!System.getProperty("os.name").startsWith("Windows")) return false;
            // Windows junctions do not require the symlink privilege. Only synthetic directories.
            Process child = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                link.toString(), target.toString()).redirectErrorStream(true).start();
            try (java.io.InputStream in = child.getInputStream()) {
                byte[] buffer = new byte[1024];
                while (in.read(buffer) >= 0) { }
            }
            return child.waitFor() == 0;
        }
    }

    private static void inventoryLinks() throws Exception {
        Path root = Files.createTempDirectory("mod-link-guard");
        Path source = root.resolve("source"), outside = root.resolve("outside");
        Path nested = source.resolve("mods/1.7.10"), alias = root.resolve("selected-root");
        try {
            jar(source.resolve("mods/healthy.jar"), Collections.singletonList(fields("modid", "healthy", "version", "1")));
            jar(outside.resolve("mods/external.jar"), Collections.singletonList(fields("modid", "external", "version", "1")));
            if (!directoryLink(nested, outside.resolve("mods"))) {
                System.out.println("VerifyModMetadata: directory link unavailable; skipped link fixture");
                return;
            }
            Map<String,Object> snapshot = ModCheck.snapshot(source, "");
            List<Object> entries = MiniJson.asArray(snapshot.get("entries"));
            check(Boolean.FALSE.equals(snapshot.get("complete")) && entries.size() == 1
                && MiniJson.asObject(MiniJson.asObject(entries.get(0)).get("ids")).containsKey("healthy"),
                "Nested link cannot read external JAR; healthy sibling remains");
            Files.delete(nested);
            check(directoryLink(alias, outside), "Selected root link fixture");
            snapshot = ModCheck.snapshot(alias, "");
            entries = MiniJson.asArray(snapshot.get("entries"));
            check(Boolean.TRUE.equals(snapshot.get("complete")) && entries.size() == 1
                && MiniJson.asObject(MiniJson.asObject(entries.get(0)).get("ids")).containsKey("external"),
                "Explicitly selected linked root remains valid");
            System.out.println("VerifyModMetadata: linked mods directory rejected; explicit linked root accepted");
        } finally {
            // Unlink the test aliases before walking the temporary fixture.
            Files.deleteIfExists(nested);
            Files.deleteIfExists(alias);
            try (Stream<Path> files = Files.walk(root)) {
                for (Path path : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }

    public static void run() throws Exception {
        urls();
        inventoryLinks();
        Path root = Files.createTempDirectory("mod-declarations");
        try {
            Path source = root.resolve("source"), target = root.resolve("target");
            Path oldJar = source.resolve("mods/multi.jar"), newJar = target.resolve("mods/multi.jar");
            Map<String, Object> oldA = fields("modid", "example-a", "name", "Source A", "version", "1",
                "authorList", Arrays.asList("Author A", "Author B"), "credits", "Source credits",
                "description", "Source \u00a7cA description\nsecond line", "url", "https://example.com/source-a");
            Map<String, Object> oldB = fields("modid", "example-b", "name", "Source B", "version", "1",
                "authors", Arrays.asList("Author C", 2), "description", "Source B description",
                "url", "https://example.com/\u202epath");
            Map<String, Object> newA = fields("modid", "example-a", "name", "Target A", "version", "2",
                "authorList", Collections.singletonList("Author D"), "credits", "Target credits",
                "description", "Target A description", "url", "http://example.org:8080/target-a");
            Map<String, Object> newB = fields("modid", "example-b", "name", "Target B", "version", "2",
                "url", "file:///example.txt");
            Object old = fields("modListVersion", 2, "modList", Arrays.asList(oldB, oldA));
            jar(oldJar, old);
            jar(newJar, Arrays.asList(newA, newB));
            jar(source.resolve("mods/long.jar"), Collections.singletonList(fields("modid", "long-only",
                "version", "${version}", "description", repeat('d', 4300),
                "url", "https://example.com/" + repeat('x', 2100))));
            jar(target.resolve("mods/target-only.jar"), Collections.singletonList(fields("modid", "target-only",
                "name", "Target Only", "url", "https://example.org/target-only")));
            jar(source.resolve("mods/one.jar"), Collections.singletonList(fields("modid", "single-example",
                "name", "One Example", "version", "1.4.3", "authorList", Collections.singletonList("Example Author"),
                "url", "https://example.com/one", "description", "Single source description")));
            jar(source.resolve("mods/paired-old.jar"), Collections.singletonList(fields("modid", "paired-example",
                "name", "Paired Example", "version", "1", "authors", "Shared Author",
                "url", "https://example.org/paired", "description", "Old declaration")));
            jar(target.resolve("mods/paired-new.jar"), Collections.singletonList(fields("modid", "paired-example",
                "name", "Paired Example", "version", "2", "authors", "Shared Author",
                "url", "https://example.org/paired", "description", "New declaration")));
            jar(source.resolve("mods/common-old.jar"), Collections.singletonList(fields("modid", "common-example",
                "name", "Common Example", "version", "1", "authors", "Common Author",
                "url", "https://example.org/common", "description", "Exactly the same description")));
            jar(target.resolve("mods/common-new.jar"), Collections.singletonList(fields("modid", "common-example",
                "name", "Common Example", "version", "2", "authors", "Common Author",
                "url", "https://example.org/common", "description", "Exactly the same description")));
            jar(source.resolve("mods/renamed-old.jar"), Collections.singletonList(fields("modid", "renamed-example",
                "name", "Original Name", "version", "1")));
            jar(target.resolve("mods/renamed-new.jar"), Collections.singletonList(fields("modid", "renamed-example",
                "name", "renamed-example", "version", "2")));

            ModCheck local = compare(source, target);
            ModCheck.Difference multi = difference(local, "example-a, example-b");
            check(multi.state == ModCheck.State.VERSION && multi.before.equals("1") && multi.after.equals("2")
                && local.missing == 2 && local.unconfirmed == 0, "Existing comparison and risk semantics");
            check(multi.sourceMetadata.size() == 2 && multi.targetMetadata.size() == 2, "Every Mod ID has its own declaration");
            JarMetadata.Declaration a = metadata(multi.sourceMetadata, "example-a");
            JarMetadata.Declaration b = metadata(multi.sourceMetadata, "example-b");
            check(a.name.equals("Source A") && a.version.equals("1") && a.authors.equals("Author A, Author B")
                && a.credits.equals("Source credits") && a.description.equals("Source \u00a7cA description\nsecond line")
                && a.url.equals("https://example.com/source-a") && b.name.equals("Source B")
                && b.authors.equals("Author C"), "Raw source declaration and author order");
            check(metadata(multi.targetMetadata, "example-a").name.equals("Target A")
                && metadata(multi.targetMetadata, "example-a").credits.equals("Target credits")
                && metadata(multi.targetMetadata, "example-b").name.equals("Target B"), "Independent target declaration");
            check(difference(local, "long-only").before.equals("?")
                && difference(local, "long-only").sourceMetadata.get(0).version.equals("${version}")
                && difference(local, "long-only").targetMetadata.isEmpty(), "Placeholder remains declared, not comparison version");
            check(difference(local, "target-only").sourceMetadata.isEmpty()
                && difference(local, "target-only").targetMetadata.get(0).name.equals("Target Only"), "Target-only metadata does not leak to source");
            ModCheck repeated = compare(source, target);
            check(local.sameInventory(repeated) && a == metadata(difference(repeated, multi.id).sourceMetadata, "example-a"),
                "Parsed declarations are reused on a hash-validated cache hit");
            try { multi.sourceMetadata.clear(); throw new AssertionError("Mutable declarations"); }
            catch (UnsupportedOperationException expected) {}

            Map<String, Object> snapshot = ModCheck.snapshot(source, "");
            check(snapshot.keySet().equals(new HashSet<>(Arrays.asList("complete", "entries"))), "Manifest unchanged");
            for (Object raw : MiniJson.asArray(snapshot.get("entries"))) {
                Map<String, Object> entry = MiniJson.asObject(raw);
                check(entry.keySet().equals(new HashSet<>(Arrays.asList("ids", "sha256", "enabled"))),
                    "No extended metadata exported into ZIP");
            }
            // A ZIP cannot claim declarations even if an extra field is supplied by another producer.
            Map<String, Object> first = MiniJson.asObject(MiniJson.asArray(snapshot.get("entries")).get(0));
            first.put("name", "Forged ZIP name");
            first.put("url", "https://example.org/forged");
            Path zip = root.resolve("declared.zip");
            writeZip(zip, SourceInfo.MANIFEST_ENTRY, fields("formatVersion", 1, "items", Collections.emptyList(),
                "extraMods", snapshot));
            ModCheck archived = compare(zip, target);
            ModCheck.Difference fromZip = difference(archived, multi.id);
            check(fromZip.state == ModCheck.State.VERSION && fromZip.sourceMetadata.isEmpty()
                && metadata(fromZip.targetMetadata, "example-a").name.equals("Target A"), "ZIP-only source is not inferred from target or extra fields");
            VerifyModMetadataRows.run(local, archived);

            long size = Files.size(oldJar);
            FileTime time = Files.getLastModifiedTime(oldJar);
            oldA.put("name", "Source Z");
            jar(oldJar, old);
            check(Files.size(oldJar) == size && Files.getLastModifiedTime(oldJar).equals(time), "Synthetic same-size same-time replacement");
            ModCheck changed = compare(source, target);
            check(!changed.sameInventory(local) && difference(changed, multi.id).state == ModCheck.State.VERSION
                && metadata(difference(changed, multi.id).sourceMetadata, "example-a").name.equals("Source Z"),
                "A hash change must invalidate raw cached metadata without changing classification");

            jar(oldJar, Arrays.asList(oldA, oldA));
            ModCheck duplicate = compare(source, target);
            ModCheck.Difference invalid = difference(duplicate, "multi.jar");
            check(duplicate.incomplete && invalid.state == ModCheck.State.UNKNOWN && invalid.sourceMetadata.isEmpty(),
                "Ambiguous repeated Mod ID cannot retain a partial declaration");
            Path enormous = source.resolve("mods/oversized.jar");
            jar(enormous, Collections.singletonList(fields("modid", "oversized", "description", repeat('x', 65536))));
            try { JarMetadata.read(enormous); throw new AssertionError("Oversized metadata read"); }
            catch (IOException expected) {}
            check(difference(compare(source, target), "oversized.jar").sourceMetadata.isEmpty(), "Bounded metadata is not exposed on failure");
        } finally {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path path : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) Files.delete(path);
            }
        }
    }
}
