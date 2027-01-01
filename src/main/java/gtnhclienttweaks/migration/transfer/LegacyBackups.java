package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.LegacyPreferences;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.LocalPaths;
import gtnhclienttweaks.migration.source.DirDataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.util.*;
import static gtnhclienttweaks.migration.transfer.BackupCatalog.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Read old evidence in place. Only the current transaction writes files or creates undo points. */
final class LegacyBackups {
    private static final String EARLY = "gtnh-migration-backups", MANAGED = "clienttweaks/backups";
    private static final String STAMP = "\\d{8}-\\d{6}(-\\d+-\\d+)?";
    private static final String HASH = "[A-Za-z0-9+/]{43}=";

    private LegacyBackups() {}

    static boolean recognizes(Path point) {
        Path parent = point.getParent();
        if (parent == null) return false;
        String name = point.getFileName().toString();
        return parent.endsWith(EARLY) && name.matches(STAMP)
            || parent.endsWith(MANAGED) && name.matches(STAMP + "-v1");
    }

    static void collect(Path game, List<Path> results) {
        for (String name : List.of(EARLY, MANAGED)) {
            try (var dirs = Files.newDirectoryStream(LocalPaths.checkedPath(game, game.resolve(name)))) {
                for (Path point : dirs) {
                    MigrationProgress.checkCancelled();
                    if (recognizes(point) && Files.isDirectory(point, NOFOLLOW_LINKS)
                            && marker(point, "rolled-back") == Marker.MISSING) results.add(point);
                }
            } catch (IOException absent) { /* A missing or inaccessible old root cannot hide current points. */ }
        }
    }

    private record Row(String name, String before, String after, boolean owned) {
        boolean addition() { return ABSENT.equals(before); }
        boolean settings() { return name.equals(LegacyPreferences.FILE); }
        Path target() { return Paths.get(settings() ? ConfigStore.FILE : name); }
    }

    private record Point(String operation, String version, String source, boolean interrupted,
                         List<Row> rows, List<String> notes) {}

    private static void validateName(String name) throws IOException {
        if (name.equalsIgnoreCase(ConfigStore.FILE)) throw invalid();
        if (!LegacyPreferences.FILE.equals(name)) manifestPath(name);
    }

    private static Point load(Path game, Path point) throws IOException {
        boolean early = point.getParent().equals(game.resolve(EARLY));
        if (!recognizes(point) || !early && !point.getParent().equals(game.resolve(MANAGED))
                || !Files.isDirectory(LocalPaths.checkedPath(game, point), NOFOLLOW_LINKS)
                || marker(point, "rolled-back") != Marker.MISSING || marker(point, "complete") == Marker.INVALID)
            throw invalid();
        if (early) return early(point);
        byte[] raw = read(point, "manifest.json", BoundedInput.MAX_BYTES), hash = read(point, "manifest.sha256", 64);
        if (raw == null || hash == null || !Arrays.equals(hash, Base64.getEncoder().encode(Sha256.sha256Digest().digest(raw))))
            throw invalid();
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
            Map<String,Object> meta = MiniJson.asObject(MiniJson.parseMetadata(text));
            if (meta == null || !(meta.get("formatVersion") instanceof Number format)
                    || !format.toString().matches("[12]") || !(meta.get("operation") instanceof String op)
                    || !op.matches("import|restore")) throw invalid();
            Set<String> owned = new HashSet<>();
            if (meta.containsKey("ownedAdds")) {
                var names = MiniJson.asArray(meta.get("ownedAdds"));
                if (names == null || !"2".equals(format.toString())) throw invalid();
                for (Object item : names) if (!(item instanceof String name) || !owned.add(name)) throw invalid();
            }
            if ("2".equals(format.toString()) && owned.isEmpty()) throw invalid();
            Set<Path> seen = new HashSet<>();
            List<Row> rows = new ArrayList<>();
            var changes = MiniJson.asArray(meta.get("changes"));
            if (changes == null) throw invalid();
            for (Object change : changes) {
                MigrationProgress.checkCancelled();
                var fields = MiniJson.asArray(change);
                if (fields == null || fields.size() != 3 || !(fields.get(0) instanceof String name)
                        || !(fields.get(1) instanceof String before) || !(fields.get(2) instanceof String after)) throw invalid();
                validateName(name);
                Row row = new Row(name, before, after, owned.remove(name));
                if (!seen.add(row.target()) || !before.matches("-|" + HASH) || !after.matches("-|" + HASH)
                        || row.owned && !row.addition() || ABSENT.equals(after) && (row.addition() || !"restore".equals(op)))
                    throw invalid();
                rows.add(row);
            }
            List<String> notes = new ArrayList<>();
            if (meta.containsKey("worldTrees")) {
                var trees = MiniJson.asArray(meta.get("worldTrees"));
                if (trees == null || trees.size() > 4096) throw invalid();
                for (int i = 0; i < trees.size(); i++) {
                    if (!(trees.get(i) instanceof String name) || !seen.add(manifestPath(name))) throw invalid();
                    Marker start = marker(point, "tree-" + i + ".starting"), end = marker(point, "tree-" + i + ".moved");
                    String status = end == Marker.PRESENT ? "moved"
                        : start == Marker.MISSING && end == Marker.MISSING ? "pending" : "uncertain";
                    notes.add(L10n.tr("gtnhclienttweaks.migration.world.tree." + status, name));
                }
            }
            if (!owned.isEmpty() || rows.isEmpty() && notes.isEmpty()) throw invalid();
            return new Point(op, MiniJson.asString(meta.get("modVersion"), ""), MiniJson.asString(meta.get("source"), ""),
                marker(point, "complete") != Marker.PRESENT, rows, notes);
        } catch (IllegalArgumentException malformed) { throw invalid(); }
    }

    // 0.2.x stored the originals directly. No post-import digest or ownership proof survives.
    private static Point early(Path point) throws IOException {
        List<Row> rows = new ArrayList<>();
        Set<Path> seen = new HashSet<>();
        try (var source = new DirDataSource(point, "", "")) {
            for (String path : source.completeTreeStamps("").keySet()) {
                if ("added.tsv".equals(path)) continue;
                validateName(path);
                Row row = new Row(path, null, ABSENT, false);
                if (!seen.add(row.target())) throw invalid();
                rows.add(row);
            }
        }
        byte[] added = read(point, "added.tsv", BoundedInput.MAX_BYTES);
        if (added != null) {
            String table = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(added)).toString();
            for (String line : table.split("\\r?\\n")) {
                if (line.isEmpty()) continue;
                int tab = line.indexOf('\t');
                if (tab < 1 || !line.substring(0, tab).matches(HASH)) throw invalid();
                String name = line.substring(tab + 1);
                validateName(name);
                Row row = new Row(name, ABSENT, line.substring(0, tab), false);
                if (!seen.add(row.target())) throw invalid();
                rows.add(row);
            }
        }
        if (rows.isEmpty()) throw invalid();
        return new Point("", "", "", false, rows, List.of(L10n.tr("gtnhclienttweaks.migration.backup.early")));
    }

    static BackupInfo inspect(Path point) {
        Path parent = point.getParent();
        Path game = parent.endsWith(EARLY) ? parent.getParent() : parent.getParent().getParent();
        try {
            if (game == null) throw invalid();
            Point parsed = load(game, point);
            int added = (int) parsed.rows.stream().filter(Row::addition).count();
            return new BackupInfo(point, parsed.interrupted, true, false, parsed.operation, parsed.version,
                parsed.source, parsed.rows.size() - added, added, 0, List.of(L10n.tr("gtnhclienttweaks.migration.backup.legacy")),
                parsed.notes, null);
        } catch (IOException | SecurityException failure) {
            return new BackupInfo(point, false, false, true, "", "", "", 0, 0, 0, List.of(), List.of(), null);
        }
    }

    static BackupRestore.Result restore(Path game, Path point, MigrationProgress.Listener progress) throws IOException {
        Point parsed = load(game, point);
        int restored = 0, kept = 0, removed = 0;
        try (BackupTransaction undo = new BackupTransaction(game, "restore", "", false)) {
            for (Row row : parsed.rows) {
                MigrationProgress.checkCancelled();
                int count = restored + kept + removed;
                if (progress != null && count % 32 == 0)
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.worker.restoring"), count, parsed.rows.size());
                if (BackupRestore.protectedSave(row.target()) || !stage(game, point, row, parsed.interrupted, undo)) kept++;
                else if (row.addition()) removed++;
                else restored++;
            }
            if (!parsed.equals(load(game, point))) throw invalid();
            undo.commit(progress);
            return new BackupRestore.Result(restored, removed, kept, parsed.notes, undo.dir);
        }
    }

    private static boolean stage(Path game, Path point, Row row, boolean interrupted, BackupTransaction undo) throws IOException {
        Path file = undo.checkTarget(game.resolve(row.target()));
        if (row.addition()) {
            if (!row.owned || row.settings() || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return false;
            Path proof = undo.checkTarget(point.resolve("added").resolve(row.name));
            if (!Files.isRegularFile(proof, NOFOLLOW_LINKS) || !Files.isSameFile(proof, file)
                    || !row.after.equals(BackupTransaction.digest(file))) return false;
            if (!row.after.equals(undo.replaceExisting(file, null, proof).before())) throw invalid();
            return true;
        }
        Path original = undo.checkTarget((row.before == null ? point : point.resolve("files")).resolve(row.name));
        if (!Files.isRegularFile(original, NOFOLLOW_LINKS)
                || row.before != null && !row.before.equals(BackupTransaction.digest(original))) throw invalid();
        if (interrupted && ABSENT.equals(row.after)) return false;
        if (row.settings()) return settings(game, file, original, row, undo);
        if (ABSENT.equals(row.after)) {
            if (!Files.notExists(file, NOFOLLOW_LINKS)) return false;
            try (var input = new DigestInputStream(Files.newInputStream(original, NOFOLLOW_LINKS), Sha256.sha256Digest())) {
                undo.writeNew(file, input);
                if (row.before != null && !row.before.equals(Base64.getEncoder().encodeToString(input.getMessageDigest().digest())))
                    throw invalid();
            }
        } else {
            if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || !row.after.equals(BackupTransaction.digest(file))) return false;
            try (InputStream input = Files.newInputStream(original, NOFOLLOW_LINKS)) {
                Change inverse = undo.replaceExisting(file, input, null);
                if (!row.after.equals(inverse.before()) || !row.before.equals(inverse.after())) throw invalid();
            }
        }
        return true;
    }

    private static byte[] verified(Path path, String expected) throws IOException {
        byte[] raw = BoundedInput.read(path);
        if (expected != null && !expected.equals(Base64.getEncoder().encodeToString(Sha256.sha256Digest().digest(raw))))
            throw invalid();
        return raw;
    }

    private static boolean settings(Path game, Path current, Path original, Row row, BackupTransaction undo) throws IOException {
        Path prior = undo.checkTarget(game.resolve(row.name));
        byte[] before = null;
        if (ABSENT.equals(row.after)) {
            if (!Files.notExists(prior, NOFOLLOW_LINKS) || !Files.notExists(current, NOFOLLOW_LINKS)) return false;
        } else {
            if (!Files.isRegularFile(prior, NOFOLLOW_LINKS) || !row.after.equals(BackupTransaction.digest(prior))
                    || !Files.isRegularFile(current, NOFOLLOW_LINKS)) return false;
            before = BoundedInput.read(current);
            if (!Arrays.equals(before, LegacyPreferences.convert(verified(prior, row.after)))) return false;
        }
        byte[] converted = LegacyPreferences.convert(verified(original, row.before));
        if (converted.length == 0) return false;
        undo.writeMerged(current, before, converted);
        return true;
    }
}
