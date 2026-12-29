package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;

/** Reads backup metadata and recovery markers without opening a write transaction. */
public final class BackupCatalog {
    private BackupCatalog() {}

    static final String JOURNAL = "added.tsv";
    static final String ABSENT = "-";
    static final String MANIFEST = "manifest.json";

    static final class Change {
        final Path rel;
        final String before, after;
        final boolean ownedAdd;

        Change(Path rel, String before, String after) {
            this(rel, before, after, false);
        }

        Change(Path rel, String before, String after, boolean ownedAdd) {
            this.rel = rel;
            this.before = before;
            this.after = after;
            this.ownedAdd = ownedAdd;
        }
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

    enum TerminalMarker {
        MISSING, PRESENT, DAMAGED, UNKNOWN;

        boolean invalid() { return this == DAMAGED || this == UNKNOWN; }
    }

    private static final class MarkerObservation {
        final TerminalMarker status;
        final boolean reliable;

        MarkerObservation(TerminalMarker status, boolean reliable) {
            this.status = status;
            this.reliable = reliable;
        }
    }

    /** No marker bytes are read. Missing is accepted only under a checked path. */
    static TerminalMarker terminalMarker(Path backup, String name) {
        return observeMarker(backup, name).status;
    }

    private static MarkerObservation observeMarker(Path backup, String name) {
        Path marker = backup.resolve(name);
        boolean observed = false;
        try {
            java.nio.file.attribute.BasicFileAttributes attrs;
            try {
                attrs = Files.readAttributes(marker, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                observed = true;
            } catch (NoSuchFileException absent) {
                DataSource.checkedPath(backup.getParent(), marker);
                return new MarkerObservation(TerminalMarker.MISSING, true);
            }
            DataSource.checkedPath(backup.getParent(), marker);
            if (attrs.isRegularFile()) return new MarkerObservation(TerminalMarker.PRESENT, true);
            return new MarkerObservation(TerminalMarker.DAMAGED, attrs.isDirectory());
        } catch (IOException | SecurityException unsafe) {
            return new MarkerObservation(observed ? TerminalMarker.DAMAGED : TerminalMarker.UNKNOWN, false);
        }
    }

    static void verifyTerminalMarkers(Path backup) throws IOException {
        if (!isLegacy(backup) && (terminalMarker(backup, "complete").invalid()
                || terminalMarker(backup, "rolled-back") != TerminalMarker.MISSING)) throw invalid();
    }

    public static boolean interrupted(Path backup) {
        return !isLegacy(backup) && terminalMarker(backup.toAbsolutePath().normalize(), "complete") != TerminalMarker.PRESENT;
    }

    /** Only classifies directly published modern candidates; never validates or opens payload. */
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

    public static NoticeSnapshot noticeSnapshot(Path backup) {
        return observeNotice(backup, false).notice;
    }

    static final class NoticeObservation {
        final NoticeSnapshot notice;
        final ManifestMetadata metadata;
        final TerminalMarker complete, rolledBack;

        NoticeObservation(NoticeSnapshot notice, ManifestMetadata metadata) {
            this(notice, metadata, TerminalMarker.UNKNOWN, TerminalMarker.UNKNOWN);
        }

        NoticeObservation(NoticeSnapshot notice, ManifestMetadata metadata,
                TerminalMarker complete, TerminalMarker rolledBack) {
            this.notice = notice;
            this.metadata = metadata;
            this.complete = complete;
            this.rolledBack = rolledBack;
        }
    }

    private static final class Evidence {
        final String token;
        final byte[] bytes, digest;
        Evidence(String token, byte[] bytes) {
            this(token, bytes, null);
        }
        Evidence(String token, byte[] bytes, byte[] digest) {
            this.token = token;
            this.bytes = bytes;
            this.digest = digest;
        }
    }

    private static String hashBytes(byte[] bytes) {
        return gtnhclienttweaks.common.Sha256.toHex(gtnhclienttweaks.common.Sha256.sha256Digest().digest(bytes));
    }

    /** A bounded, fresh direct observation: never reads payloads or follows redirects. */
    private static Evidence evidence(Path parent, Path path, boolean content) throws IOException {
        DataSource.checkedPath(parent, path);
        java.nio.file.attribute.BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return new Evidence("missing", null);
        }
        if (attrs.isDirectory()) return new Evidence("directory", null);
        if (!attrs.isRegularFile()) throw invalid();
        if (!content) return new Evidence("file", null);
        if ("manifest.sha256".equals(path.getFileName().toString()) && attrs.size() > 4096) throw invalid();
        byte[] bytes;
        try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = gtnhclienttweaks.codec.BoundedInput.read(in, attrs.size());
        }
        byte[] digest = gtnhclienttweaks.common.Sha256.sha256Digest().digest(bytes);
        return new Evidence("file:" + gtnhclienttweaks.common.Sha256.toHex(digest), bytes, digest);
    }

    static NoticeObservation observeNotice(Path backup, boolean inspect) {
        Path absolute = backup.toAbsolutePath().normalize();
        if (absolute.getParent() == null || isLegacy(absolute))
            return new NoticeObservation(NO_NOTICE, null);
        boolean candidate = absolute.getFileName().toString().matches("\\d{8}-\\d{6}(-\\d+-\\d+)?-v1");
        if (!candidate && !inspect) return new NoticeObservation(NO_NOTICE, null);
        Path parent = absolute.getParent();
        java.nio.file.attribute.BasicFileAttributes folder;
        try {
            DataSource.checkedPath(parent, absolute);
            folder = Files.readAttributes(absolute, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!folder.isDirectory())
                return new NoticeObservation(NO_NOTICE, null);
        } catch (IOException | SecurityException unsafe) {
            return new NoticeObservation(NO_NOTICE, null);
        }
        MarkerObservation completed = observeMarker(absolute, "complete");
        MarkerObservation rolled = observeMarker(absolute, "rolled-back");
        TerminalMarker complete = completed.status;
        TerminalMarker rolledBack = rolled.status;
        boolean badMarker = complete.invalid() || rolledBack.invalid();
        boolean terminal = !candidate || rolledBack == TerminalMarker.PRESENT
            || (complete == TerminalMarker.PRESENT && !badMarker);
        if (terminal && !inspect) return new NoticeObservation(NO_NOTICE, null, complete, rolledBack);

        ManifestMetadata metadata = null;
        boolean published = complete == TerminalMarker.PRESENT || complete == TerminalMarker.DAMAGED
            || rolledBack == TerminalMarker.DAMAGED;
        boolean reliable = completed.reliable && rolled.reliable && folder.creationTime() != null
            && folder.creationTime().toMillis() > 0;
        StringBuilder tokens = new StringBuilder(complete.name()).append(':').append(rolledBack.name())
            .append('|').append(folder.creationTime()).append('|').append(folder.fileKey());
        Evidence manifest = null, hash = null;
        // Only the six direct transaction-owned names count as evidence. In inspection
        // mode a complete transaction needs its metadata but does not need a fingerprint.
        String[] names = {MANIFEST, "manifest.sha256", "files", "added", "tree-0.starting", "tree-0.moved"};
        for (int i = 0; i < (terminal ? 2 : names.length); i++) {
            Path path = absolute.resolve(names[i]);
            try {
                Evidence entry = evidence(parent, path, i < 2);
                published |= !"missing".equals(entry.token);
                tokens.append('|').append(names[i]).append(':').append(entry.token);
                if (i == 0) manifest = entry;
                if (i == 1) hash = entry;
            } catch (IOException | SecurityException unavailable) {
                reliable = false;
                // Preserve the prior classifier: a directly observed unsafe entry is
                // still publication evidence, but never acknowledgement evidence.
                try {
                    Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    published = true;
                } catch (IOException | SecurityException ignored) {}
            }
        }
        try {
            if (manifest != null && hash != null)
                metadata = decodeManifest(manifest, hash);
        } catch (IOException malformed) { /* Exact bytes still identify the damaged record. */ }
        if (terminal || !published) return new NoticeObservation(NO_NOTICE, metadata, complete, rolledBack);
        if (metadata != null) {
            List<Object> planned = MiniJson.asArray(metadata.fields.get("worldTrees"));
            if (planned != null) {
                if (planned.size() > 4096) reliable = false;
                else for (int i = 1; i < planned.size(); i++) {
                    for (String suffix : Arrays.asList(".starting", ".moved")) {
                        String name = "tree-" + i + suffix;
                        try {
                            Evidence entry = evidence(parent, absolute.resolve(name), false);
                            tokens.append('|').append(name).append(':').append(entry.token);
                        } catch (IOException | SecurityException unavailable) { reliable = false; }
                    }
                }
            }
        }
        InterruptedRecord kind = badMarker || metadata == null ? InterruptedRecord.DAMAGED : InterruptedRecord.INCOMPLETE;
        String fingerprint = reliable ? hashBytes((kind.name() + "|" + tokens).getBytes(StandardCharsets.UTF_8)) : null;
        return new NoticeObservation(new NoticeSnapshot(kind, fingerprint), metadata, complete, rolledBack);
    }

    public static List<Path> list(Path game) throws IOException {
        game = game.toAbsolutePath().normalize();
        List<Path> result = new ArrayList<>();
        for (Path parent : ClientTweaksPaths.backupRoots(game)) {
            if (!ownedBackupRoot(game, parent)) continue;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(parent)) {
                for (Path p : ds) if (listedCandidate(game, p)) result.add(p);
            }
        }
        result.sort(Comparator.comparing(Path::getFileName).reversed());
        return result;
    }

    /** Validate the selected direct child without enumerating or sorting unrelated backups. */
    static boolean contains(Path game, Path backup) throws IOException {
        Path parent = backup.getParent();
        return ClientTweaksPaths.backupRoots(game).contains(parent)
            && ownedBackupRoot(game, parent) && listedCandidate(game, backup);
    }

    private static boolean ownedBackupRoot(Path game, Path parent) throws IOException {
        return Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
            && parent.toRealPath().equals(game.toRealPath().resolve(game.relativize(parent)));
    }

    private static boolean listedCandidate(Path game, Path backup) {
        try {
            DataSource.checkedPath(game, backup);
            return Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)
                && backup.getFileName().toString().matches("\\d{8}-\\d{6}(-\\d+-\\d+)?(-v1)?")
                && (isLegacy(backup)
                    ? !Files.exists(DataSource.checkedPath(game, backup.resolve("rolled-back")), LinkOption.NOFOLLOW_LINKS)
                    : terminalMarker(backup, "rolled-back") != TerminalMarker.PRESENT);
        } catch (IOException unsafe) { return false; }
    }

    // A 0.2.x backup can survive in either root. Review its reader separately from directory discovery.
    // Older public backups have a different journal format.
    public static boolean isLegacy(Path backup) {
        return !backup.getFileName().toString().endsWith("-v1");
    }

    /** Metadata and content summary extracted from a published backup folder. */
    public static final class BackupInfo {
        public final Path path;
        public final boolean legacy, interrupted, readable, invalid;
        public final String operation, modVersion, sourceLabel;
        public final int overwrittenCount, addedCount;
        public final long backupBytes;
        public final List<String> scopeTags;
        public final List<String> treeNotes;
        public final NoticeSnapshot notice;

        BackupInfo(Path path, boolean legacy, boolean interrupted, boolean readable, boolean invalid,
                String operation, String modVersion, String sourceLabel,
                int overwrittenCount, int addedCount, long backupBytes, List<String> scopeTags, List<String> treeNotes, NoticeSnapshot notice) {
            this.path = path;
            this.legacy = legacy;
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
        return new BackupInspection(backup).inspect();
    }

    /** Common authenticated metadata; reads only the two paths already checked by the caller. */
    static final class ManifestMetadata {
        final Map<String, Object> fields;
        final List<Change> changes;

        ManifestMetadata(Map<String, Object> fields, List<Change> changes) {
            this.fields = fields;
            this.changes = changes;
        }
    }

    static ManifestMetadata readManifestMetadata(Path manifest, Path hash) throws IOException {
        Evidence m = evidence(manifest.getParent(), manifest, true);
        Evidence h = evidence(hash.getParent(), hash, true);
        return decodeManifest(m, h);
    }

    private static ManifestMetadata decodeManifest(Evidence manifest, Evidence hash) throws IOException {
        byte[] bytes = manifest.bytes;
        if (bytes == null || manifest.digest == null || hash.bytes == null || hash.bytes.length != 44) throw invalid();
        String actual = Base64.getEncoder().encodeToString(manifest.digest);
        if (!actual.equals(new String(hash.bytes, StandardCharsets.US_ASCII))) throw invalid();
        try {
            Map<String,Object> meta = MiniJson.asObject(MiniJson.parseMetadata(new String(bytes, StandardCharsets.UTF_8)));
            return new ManifestMetadata(meta, parseManifestChanges(meta));
        } catch (IllegalArgumentException e) { throw invalid(); }
    }

    /** The authenticated manifest's structural contract, shared by inspection and restore.
     * No target instance, payload reads or recovery actions occur here. */
    static List<Change> parseManifestChanges(Map<String,Object> meta) throws IOException {
        if (meta == null || !(meta.get("formatVersion") instanceof Number)) throw invalid();
        String version = meta.get("formatVersion").toString();
        if (!"1".equals(version) && !"2".equals(version)) throw invalid();
        List<Object> rows = MiniJson.asArray(meta.get("changes"));
        List<Object> planned = MiniJson.asArray(meta.get("worldTrees"));
        if (rows == null || (rows.isEmpty() && (planned == null || planned.isEmpty()))) throw invalid();
        Set<String> ownedAdds = new HashSet<>();
        if (meta.containsKey("ownedAdds")) {
            if (!"2".equals(version)) throw invalid();
            List<Object> owned = MiniJson.asArray(meta.get("ownedAdds"));
            if (owned == null) throw invalid();
            for (Object path : owned)
                if (!(path instanceof String) || !ownedAdds.add((String) path)) throw invalid();
        }
        if ("2".equals(version) && ownedAdds.isEmpty()) throw invalid();
        List<Change> changes = new ArrayList<>();
        Set<Path> seen = new HashSet<>();
        for (Object row : rows) {
            List<Object> fields = MiniJson.asArray(row);
            if (fields == null || fields.size() != 3) throw invalid();
            String path = MiniJson.asString(fields.get(0), "");
            String before = MiniJson.asString(fields.get(1), "");
            String after = MiniJson.asString(fields.get(2), "");
            if (!before.matches("-|[A-Za-z0-9+/]{43}=") || !after.matches("-|[A-Za-z0-9+/]{43}=")) throw invalid();
            Path rel = manifestPath(path);
            if (!seen.add(rel) || (ABSENT.equals(before) && ABSENT.equals(after))) throw invalid();
            boolean ownedAdd = ownedAdds.remove(path);
            if (ownedAdd && (!ABSENT.equals(before) || ABSENT.equals(after))) throw invalid();
            changes.add(new Change(rel, before, after, ownedAdd));
        }
        if (!ownedAdds.isEmpty()) throw invalid();
        return changes;
    }

    static List<Path> ownedFiles(Path root, Path directory, int depth) throws IOException {
        List<Path> result = new ArrayList<>();
        walkOwnedFiles(root, directory, depth, (path, attrs) -> result.add(path));
        return result;
    }

    static void walkOwnedFiles(Path root, Path directory, int depth,
            java.util.function.BiConsumer<Path, java.nio.file.attribute.BasicFileAttributes> visitor) throws IOException {
        Path lexicalRoot = root.toAbsolutePath().normalize();
        Path start = DataSource.checkedPath(lexicalRoot, directory);
        Path realRoot = lexicalRoot.toRealPath();
        Files.walkFileTree(start, EnumSet.noneOf(FileVisitOption.class), depth, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path path, java.nio.file.attribute.BasicFileAttributes attrs)
                    throws IOException {
                DataSource.checkWalkEntry(lexicalRoot, realRoot, path, attrs);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path, java.nio.file.attribute.BasicFileAttributes attrs)
                    throws IOException {
                DataSource.checkWalkEntry(lexicalRoot, realRoot, path, attrs);
                if (attrs.isRegularFile()) visitor.accept(path, attrs);
                return FileVisitResult.CONTINUE;
            }
        });
    }

}
