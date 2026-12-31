package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;

import static gtnhclienttweaks.migration.transfer.BackupManifest.*;

/** Reads backup metadata and recovery markers without opening a write transaction. */
public final class BackupCatalog {
    private BackupCatalog() {}

    private static final Pattern NAME = Pattern.compile("\\d{8}-\\d{6}-\\d{3}-\\d+");

    private static boolean candidate(Path backup) {
        return backup.getFileName() != null && NAME.matcher(backup.getFileName().toString()).matches();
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
            BasicFileAttributes attrs;
            try {
                attrs = Files.readAttributes(marker, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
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

    static boolean needsRecovery(Path backup) throws IOException {
        TerminalMarker complete = terminalMarker(backup, "complete");
        if (complete.invalid() || terminalMarker(backup, "rolled-back") != TerminalMarker.MISSING) throw invalid();
        return complete == TerminalMarker.MISSING;
    }

    /** Only classifies directly published candidates; never validates or opens payload. */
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
        final BackupManifest metadata;
        final TerminalMarker complete, rolledBack;

        NoticeObservation(NoticeSnapshot notice, BackupManifest metadata) {
            this(notice, metadata, TerminalMarker.UNKNOWN, TerminalMarker.UNKNOWN);
        }

        NoticeObservation(NoticeSnapshot notice, BackupManifest metadata,
                TerminalMarker complete, TerminalMarker rolledBack) {
            this.notice = notice;
            this.metadata = metadata;
            this.complete = complete;
            this.rolledBack = rolledBack;
        }
    }

    private static final class Evidence {
        final String token;
        final byte[] bytes;
        final String digest;
        Evidence(String token, byte[] bytes) {
            this(token, bytes, null);
        }
        Evidence(String token, byte[] bytes, String digest) {
            this.token = token;
            this.bytes = bytes;
            this.digest = digest;
        }
    }

    private static String hashBytes(byte[] bytes) {
        return Sha256.toHex(Sha256.sha256Digest().digest(bytes));
    }

    /** A bounded, fresh direct observation: never reads payloads or follows redirects. */
    private static Evidence evidence(Path parent, Path path, boolean content) throws IOException {
        DataSource.checkedPath(parent, path);
        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return new Evidence("missing", null);
        }
        if (attrs.isDirectory()) return new Evidence("directory", null);
        if (!attrs.isRegularFile()) throw invalid();
        if (!content) return new Evidence("file", null);
        if (CHECKSUM.equals(path.getFileName().toString()) && attrs.size() > 4096) throw invalid();
        byte[] bytes;
        try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = BoundedInput.read(in, attrs.size());
        }
        String digest = hashBytes(bytes);
        return new Evidence("file:" + digest, bytes, digest);
    }

    static NoticeObservation observeNotice(Path backup, boolean inspect) {
        Path absolute = backup.toAbsolutePath().normalize();
        if (absolute.getParent() == null || !candidate(absolute)) return new NoticeObservation(NO_NOTICE, null);
        Path parent = absolute.getParent();
        BasicFileAttributes folder;
        try {
            DataSource.checkedPath(parent, absolute);
            folder = Files.readAttributes(absolute, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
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
        boolean terminal = rolledBack == TerminalMarker.PRESENT
            || (complete == TerminalMarker.PRESENT && !badMarker);
        if (terminal && !inspect) return new NoticeObservation(NO_NOTICE, null, complete, rolledBack);

        BackupManifest metadata = null;
        boolean published = complete == TerminalMarker.PRESENT || complete == TerminalMarker.DAMAGED
            || rolledBack == TerminalMarker.DAMAGED;
        boolean reliable = completed.reliable && rolled.reliable && folder.creationTime() != null
            && folder.creationTime().toMillis() > 0;
        StringBuilder tokens = new StringBuilder(complete.name()).append(':').append(rolledBack.name())
            .append('|').append(folder.creationTime()).append('|').append(folder.fileKey());
        Evidence manifest = null, hash = null;
        // Only the six direct transaction-owned names count as evidence. In inspection
        // mode a complete transaction needs its metadata but does not need a fingerprint.
        String[] names = {MANIFEST, CHECKSUM, "files", "added", "tree-0.starting", "tree-0.moved"};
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
                // An unsafe entry is publication evidence but cannot be acknowledged.
                try {
                    Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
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
            if (metadata.worldTrees.size() > 4096) reliable = false;
            else for (int i = 1; i < metadata.worldTrees.size(); i++) {
                for (String suffix : Arrays.asList(".starting", ".moved")) {
                    String name = "tree-" + i + suffix;
                    try {
                        Evidence entry = evidence(parent, absolute.resolve(name), false);
                        tokens.append('|').append(name).append(':').append(entry.token);
                    } catch (IOException | SecurityException unavailable) { reliable = false; }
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
        Path parent = ClientTweaksPaths.backups(game);
        if (!ownedBackupRoot(game, parent)) return result;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(parent)) {
            for (Path p : ds) if (listedCandidate(game, p)) result.add(p);
        }
        result.sort(Comparator.comparing(Path::getFileName).reversed());
        return result;
    }

    /** Validate the selected direct child without enumerating or sorting unrelated backups. */
    static boolean contains(Path game, Path backup) throws IOException {
        Path parent = backup.getParent();
        return ClientTweaksPaths.backups(game).equals(parent)
            && ownedBackupRoot(game, parent) && listedCandidate(game, backup);
    }

    private static boolean ownedBackupRoot(Path game, Path parent) throws IOException {
        return Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
            && parent.toRealPath().equals(game.toRealPath().resolve(game.relativize(parent)));
    }

    private static boolean listedCandidate(Path game, Path backup) {
        if (!candidate(backup)) return false;
        try {
            DataSource.checkedPath(game, backup);
            return Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)
                && terminalMarker(backup, "rolled-back") != TerminalMarker.PRESENT;
        } catch (IOException unsafe) { return false; }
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
                int overwrittenCount, int addedCount, long backupBytes,
                List<String> scopeTags, List<String> treeNotes, NoticeSnapshot notice) {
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
        return BackupInspection.inspect(backup);
    }

    static BackupManifest readBackupManifest(Path manifest, Path hash) throws IOException {
        Evidence m = evidence(manifest.getParent(), manifest, true);
        Evidence h = evidence(hash.getParent(), hash, true);
        return decodeManifest(m, h);
    }

    private static BackupManifest decodeManifest(Evidence manifest, Evidence hash) throws IOException {
        byte[] bytes = manifest.bytes;
        if (bytes == null || manifest.digest == null || hash.bytes == null || hash.bytes.length != 64) throw invalid();
        if (!manifest.digest.equals(new String(hash.bytes, StandardCharsets.US_ASCII))) throw invalid();
        return BackupManifest.decode(bytes);
    }
}
