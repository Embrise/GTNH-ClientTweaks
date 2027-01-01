package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.LocalPaths;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Reads backup metadata and recovery markers without opening a write transaction. */
public final class BackupCatalog {
    private BackupCatalog() {}

    static final String ABSENT = "-";
    private static final String JOURNAL = "changes.json";
    private static final String CHECKSUM = "changes.sha256";

    record Change(int number, Path path, String before, String after, String identity, long bytes) {
        boolean addition() { return ABSENT.equals(before); }
        boolean deletion() { return ABSENT.equals(after); }
        Path original(Path point) { return point.resolve("files").resolve(path); }
        Path proof(Path point) { return point.resolve("proof").resolve(Integer.toString(number)); }
        String removedMarker() { return "removed-" + number; }
    }

    static IOException invalid() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalid"));
    }

    // Managed backups remain on the native instance filesystem, not a portable ZIP.
    // The manifest uses canonical slash-separated relative paths on every platform.
    static boolean validNativeName(String name, boolean windows) {
        if (name == null || name.isEmpty()) return false;
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)
                    || part.indexOf((char) 92) >= 0 || part.indexOf(':') >= 0
                    || part.chars().anyMatch(c -> c < 32)) return false;
            if (windows && !DataSource.portablePathSegment(part)) return false;
        }
        return name.equals("servers.dat") || PersonalSettings.supports(name) || CustomConfigs.supports(name)
            || name.matches("(visualprospecting|journeymap/data|TCNodeTracker|saves|screenshots|resourcepacks|shaderpacks|blueprints|schematics)/.+");
    }

    static Path manifestPath(String name) throws IOException {
        if (!validNativeName(name, File.separatorChar == (char) 92)) throw invalid();
        try {
            Path rel = Paths.get(name);
            if (rel.isAbsolute() || rel.getRoot() != null || !rel.equals(rel.normalize())) throw invalid();
            return rel;
        } catch (InvalidPathException badPath) { throw invalid(); }
    }

    static String slash(Path path) { return path.toString().replace(File.separatorChar, '/'); }

    private static String checksum(byte[] data) {
        return Sha256.toHex(Sha256.sha256Digest().digest(data));
    }

    private static String field(Map<String, Object> fields, String key) throws IOException {
        if (!(fields.get(key) instanceof String value)) throw invalid();
        return value;
    }

    /** Every point is self-contained. Row positions identify the proof links for additions. */
    record Journal(String operation, String source, String modVersion, List<Change> changes, List<Path> worlds) {
        void save(Path stage, Path point) throws IOException {
            // Six header fields, the root, one array and five scalars per row.
            if (7L + 6L * changes.size() + worlds.size() > MiniJson.MAX_VALUES) throw invalid();
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("point", point.getFileName().toString());
            data.put("operation", operation);
            data.put("source", source);
            data.put("modVersion", modVersion);
            List<Object> rows = new ArrayList<>();
            for (Change row : changes) {
                rows.add(List.of(slash(row.path), row.before, row.after, row.identity, row.bytes));
            }
            data.put("changes", rows);
            List<String> paths = new ArrayList<>();
            for (Path world : worlds) paths.add(slash(world));
            data.put("worlds", paths);
            String text = MiniJson.toJson(data, false);
            if (text.length() > MiniJson.MAX_CHARS) throw invalid();
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > BoundedInput.MAX_BYTES) throw invalid();
            Files.write(stage.resolve(JOURNAL), bytes, StandardOpenOption.CREATE_NEW);
            Files.write(stage.resolve(CHECKSUM), checksum(bytes).getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
        }

        static Journal decode(Path point, byte[] bytes, byte[] hash) throws IOException {
            if (bytes == null || hash == null || !checksum(bytes).equals(new String(hash, StandardCharsets.US_ASCII)))
                throw invalid();
            try {
                String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                Map<String, Object> data = MiniJson.asObject(MiniJson.parseMetadata(json));
                if (data == null || data.size() != 6 || !field(data, "point").equals(point.getFileName().toString()))
                    throw invalid();
                String operation = field(data, "operation");
                if (!"import".equals(operation) && !"restore".equals(operation)) throw invalid();
                List<Object> rows = MiniJson.asArray(data.get("changes"));
                List<Object> trees = MiniJson.asArray(data.get("worlds"));
                if (rows == null || trees == null || rows.isEmpty() && trees.isEmpty()) throw invalid();
                Set<Path> seen = new HashSet<>();
                List<Path> worlds = new ArrayList<>();
                for (Object tree : trees) {
                    Path path = manifestPath(MiniJson.asString(tree, ""));
                    if (!seen.add(path)) throw invalid();
                    worlds.add(path);
                }
                List<Change> changes = new ArrayList<>();
                long bytesLeft = Long.MAX_VALUE;
                for (Object row : rows) {
                    List<Object> values = MiniJson.asArray(row);
                    if (values == null || values.size() != 5 || !(values.get(4) instanceof Number size)) throw invalid();
                    Path path = manifestPath(MiniJson.asString(values.get(0), ""));
                    String before = MiniJson.asString(values.get(1), "");
                    String after = MiniJson.asString(values.get(2), "");
                    String identity = MiniJson.asString(values.get(3), "");
                    long length = Long.parseLong(size.toString());
                    if (!seen.add(path) || length < 0 || length > bytesLeft || !before.matches("-|[A-Za-z0-9+/]{43}=")
                            || !after.matches("-|[A-Za-z0-9+/]{43}=")) throw invalid();
                    Change change = new Change(changes.size(), path, before, after, identity, length);
                    if (change.addition() && (change.deletion() || length != 0)
                            || change.deletion() && !"restore".equals(operation)
                            || !identity.matches(change.addition() || change.deletion() ? "-" : "[0-9a-f]{64}"))
                        throw invalid();
                    bytesLeft -= length;
                    changes.add(change);
                }
                return new Journal(operation, field(data, "source"), field(data, "modVersion"), changes, worlds);
            } catch (IllegalArgumentException malformed) { throw invalid(); }
        }
    }

    enum Marker { MISSING, PRESENT, INVALID }

    static Marker marker(Path point, String name) {
        try {
            Path path = LocalPaths.checkedPath(point.getParent(), point.resolve(name));
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attrs.isRegularFile() && attrs.size() == 0 ? Marker.PRESENT : Marker.INVALID;
        } catch (NoSuchFileException absent) { return Marker.MISSING; }
        catch (IOException | SecurityException unsafe) { return Marker.INVALID; }
    }

    static byte[] read(Path point, String name, int max) throws IOException {
        Path path = LocalPaths.checkedPath(point.getParent(), point.resolve(name));
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.size() > max) throw invalid();
            try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                return BoundedInput.read(in, attrs.size());
            }
        } catch (NoSuchFileException absent) { return null; }
    }

    static Journal load(Path game, Path point) throws IOException {
        if (!contains(game, point)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.missing"));
        if (marker(point, "complete") == Marker.INVALID || marker(point, "rolled-back") != Marker.MISSING)
            throw invalid();
        return Journal.decode(point, read(point, JOURNAL, BoundedInput.MAX_BYTES), read(point, CHECKSUM, 64));
    }

    public enum InterruptedRecord { NONE, INCOMPLETE, DAMAGED }

    public static final class NoticeSnapshot {
        public final InterruptedRecord kind;
        public final String fingerprint;
        NoticeSnapshot(InterruptedRecord kind, String fingerprint) {
            this.kind = kind;
            this.fingerprint = fingerprint;
        }
    }

    private static final NoticeSnapshot NO_NOTICE = new NoticeSnapshot(InterruptedRecord.NONE, null);

    /** The menu check skips completed points and never opens backed-up player files. */
    public static NoticeSnapshot noticeSnapshot(Path point) {
        if (LegacyBackups.recognizes(point)) return NO_NOTICE;
        return observe(point.toAbsolutePath().normalize(), false).notice;
    }

    record Observation(Journal journal, boolean interrupted, NoticeSnapshot notice, List<String> treeNotes) {}

    static Observation observe(Path point, boolean details) {
        Marker done = marker(point, "complete"), rollback = marker(point, "rolled-back");
        boolean terminal = done == Marker.PRESENT && rollback == Marker.MISSING;
        if (rollback == Marker.PRESENT || terminal && !details)
            return new Observation(null, false, NO_NOTICE, List.of());
        try {
            BasicFileAttributes folder = Files.readAttributes(LocalPaths.checkedPath(point.getParent(), point),
                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!folder.isDirectory()) throw invalid();
            byte[] bytes = read(point, JOURNAL, BoundedInput.MAX_BYTES), hash = read(point, CHECKSUM, 64);
            Journal journal = null;
            if (done != Marker.INVALID && rollback == Marker.MISSING) {
                try { journal = Journal.decode(point, bytes, hash); }
                catch (IOException damaged) { /* A damaged point can still be acknowledged. */ }
            }
            StringBuilder state = new StringBuilder().append(point.getFileName()).append('|')
                .append(folder.creationTime()).append('|').append(folder.fileKey())
                .append('|').append(done).append('|').append(rollback)
                .append('|').append(bytes == null ? "-" : checksum(bytes)).append('|').append(hash == null ? "-" : checksum(hash));
            List<String> notes = new ArrayList<>();
            boolean reliable = folder.creationTime().toMillis() > 0;
            if (journal != null && journal.worlds.size() > 4096) reliable = false;
            if (journal != null && (details || reliable)) {
                for (int i = 0; i < journal.worlds.size(); i++) {
                    Marker start = marker(point, "tree-" + i + ".starting"), end = marker(point, "tree-" + i + ".moved");
                    reliable &= start != Marker.INVALID && end != Marker.INVALID;
                    state.append('|').append(start).append(':').append(end);
                    String status = end == Marker.PRESENT ? "moved"
                        : start == Marker.MISSING && end == Marker.MISSING ? "pending" : "uncertain";
                    if (details) notes.add(L10n.tr("gtnhclienttweaks.migration.world.tree." + status,
                        slash(journal.worlds.get(i))));
                }
            }
            InterruptedRecord kind = journal == null ? InterruptedRecord.DAMAGED : InterruptedRecord.INCOMPLETE;
            NoticeSnapshot notice = terminal ? NO_NOTICE : new NoticeSnapshot(kind,
                reliable ? checksum(state.toString().getBytes(StandardCharsets.UTF_8)) : null);
            return new Observation(journal, !terminal, notice, notes);
        } catch (IOException | SecurityException unavailable) {
            return new Observation(null, !terminal,
                terminal ? NO_NOTICE : new NoticeSnapshot(InterruptedRecord.DAMAGED, null), List.of());
        }
    }

    public static List<Path> list(Path game) throws IOException {
        game = game.toAbsolutePath().normalize();
        Path root = ClientTweaksPaths.backups(game);
        List<Path> results = new ArrayList<>();
        if (Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(LocalPaths.checkedPath(game, root), "*.point")) {
                for (Path point : files) if (contains(game, point)) results.add(point);
            }
        }
        LegacyBackups.collect(game, results);
        results.sort(Comparator.comparing(Path::getFileName).reversed());
        return results;
    }

    static boolean contains(Path game, Path point) {
        if (!ClientTweaksPaths.backups(game).equals(point.getParent())
                || !point.getFileName().toString().matches("\\d{8}-\\d{6}-\\d{3}-\\d+\\.point")) return false;
        try {
            return Files.isDirectory(LocalPaths.checkedPath(game, point), LinkOption.NOFOLLOW_LINKS)
                && marker(point, "rolled-back") != Marker.PRESENT;
        } catch (IOException | SecurityException unsafe) { return false; }
    }

    /** Metadata and content summary extracted from a published backup folder. */
    public static final class BackupInfo {
        public final Path path;
        public final boolean interrupted, readable, invalid;
        public final String operation, modVersion, sourceLabel;
        public final int overwrittenCount, addedCount;
        public final long backupBytes;
        public final List<String> scopeTags;
        public final List<String> treeNotes;
        public final NoticeSnapshot notice;

        BackupInfo(Path path, boolean interrupted, boolean readable, boolean invalid,
                String operation, String modVersion, String sourceLabel,
                int overwrittenCount, int addedCount, long backupBytes, List<String> scopeTags, List<String> treeNotes, NoticeSnapshot notice) {
            this.path = path;
            this.interrupted = interrupted;
            this.readable = readable;
            this.invalid = invalid;
            this.operation = operation;
            this.modVersion = modVersion;
            this.sourceLabel = sourceLabel;
            this.overwrittenCount = overwrittenCount;
            this.addedCount = addedCount;
            this.backupBytes = backupBytes;
            this.scopeTags = Collections.unmodifiableList(scopeTags);
            this.treeNotes = Collections.unmodifiableList(treeNotes);
            this.notice = notice;
        }

        public int totalFiles() {
            return overwrittenCount + addedCount;
        }
    }

    public static BackupInfo inspect(Path backup) {
        Path point = backup.toAbsolutePath().normalize();
        return LegacyBackups.recognizes(point) ? LegacyBackups.inspect(point) : BackupInspection.inspect(point);
    }
}
