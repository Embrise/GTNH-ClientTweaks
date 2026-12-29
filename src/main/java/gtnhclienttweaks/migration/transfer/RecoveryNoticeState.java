package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Local acknowledgement only; never changes the transaction or its recovery eligibility. */
public final class RecoveryNoticeState {
    private static final int MAX_BYTES = 64 * 1024;
    private static final String NAME = "recovery-notice-acknowledged.properties";
    private final Path game;
    private final Map<String,String> acknowledgements;

    private RecoveryNoticeState(Path game, Map<String,String> acknowledgements) {
        this.game = game.toAbsolutePath().normalize();
        this.acknowledgements = Collections.unmodifiableMap(new TreeMap<>(acknowledgements));
    }

    public static RecoveryNoticeState read(Path game) {
        try {
            return new RecoveryNoticeState(game, readEntries(game));
        } catch (IOException | SecurityException unavailable) {
            return new RecoveryNoticeState(game, Collections.emptyMap());
        }
    }

    private static Path file(Path game) {
        return ClientTweaksPaths.cache(game.toAbsolutePath().normalize()).resolve(NAME);
    }

    private static Map<String,String> readEntries(Path game) throws IOException {
        Path path = DataSource.checkedPath(game, file(game));
        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return Collections.emptyMap();
        }
        if (!attrs.isRegularFile() || attrs.size() > MAX_BYTES) throw new IOException("Invalid local recovery notice cache");
        byte[] bytes;
        try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            bytes = gtnhclienttweaks.codec.BoundedInput.read(in, attrs.size());
        }
        Map<String,String> result = new TreeMap<>();
        for (String line : new String(bytes, StandardCharsets.US_ASCII).split("\\r?\\n", -1)) {
            if (line.isEmpty()) continue;
            if (!line.matches("[0-9a-f]{64}=[0-9a-f]{64}")) return Collections.emptyMap();
            if (result.put(line.substring(0,64), line.substring(65)) != null) return Collections.emptyMap();
        }
        return result;
    }

    private static String key(Path game, Path backup) throws IOException {
        Path absolute = backup.toAbsolutePath().normalize();
        List<Path> roots = ClientTweaksPaths.backupRoots(game.toAbsolutePath().normalize());
        for (int i = 0; i < roots.size(); i++) {
            if (roots.get(i).equals(absolute.getParent())) {
                return Sha256.toHex(Sha256.sha256Digest().digest(
                    (i + ":" + absolute.getFileName()).getBytes(StandardCharsets.UTF_8)));
            }
        }
        throw new IOException("Invalid recovery notice identity");
    }

    public boolean acknowledged(Path backup, BackupTransaction.NoticeSnapshot snapshot) {
        if (snapshot == null || snapshot.kind == BackupTransaction.InterruptedRecord.NONE || snapshot.fingerprint == null)
            return false;
        try {
            return snapshot.fingerprint.equals(acknowledgements.get(key(game, backup)));
        } catch (IOException | SecurityException unsafe) {
            return false;
        }
    }

    private static IOException changed() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.recoveryNotice.ackChanged"));
    }

    private static Path check(Path game, Path expectedRoot, DataSource.RootBoundary boundary, Path path) throws IOException {
        if (!game.toRealPath().equals(expectedRoot)) throw changed();
        return boundary.check(path);
    }

    public static synchronized RecoveryNoticeState acknowledge(Path game, Path backup,
            BackupTransaction.NoticeSnapshot expected) throws IOException {
        game = game.toAbsolutePath().normalize();
        Path expectedRoot = game.toRealPath();
        DataSource.RootBoundary boundary = new DataSource.RootBoundary(game);
        String id = key(game, backup);
        check(game, expectedRoot, boundary, backup);
        if (expected == null || expected.kind == BackupTransaction.InterruptedRecord.NONE || expected.fingerprint == null)
            throw changed();
        check(game, expectedRoot, boundary, file(game));
        Map<String,String> entries = new TreeMap<>(readEntries(game));
        entries.put(id, expected.fingerprint);
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String,String> entry : entries.entrySet())
            body.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        byte[] bytes = body.toString().getBytes(StandardCharsets.US_ASCII);
        if (bytes.length > MAX_BYTES) throw new IOException("Local recovery notice cache is full");

        Path destination = check(game, expectedRoot, boundary, file(game));
        Path directory = check(game, expectedRoot, boundary, destination.getParent());
        Files.createDirectories(directory);
        check(game, expectedRoot, boundary, directory);
        Path staged = Files.createTempFile(directory, "recovery-notice-", ".tmp");
        boolean published = false;
        try {
            check(game, expectedRoot, boundary, staged);
            Files.write(staged, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            // Never persist acknowledgement of a record that changed while being reviewed.
            if (!id.equals(key(game, backup))) throw changed();
            check(game, expectedRoot, boundary, backup);
            BackupTransaction.NoticeSnapshot fresh = BackupTransaction.noticeSnapshot(backup);
            if (fresh.kind != expected.kind || !expected.fingerprint.equals(fresh.fingerprint)) throw changed();
            check(game, expectedRoot, boundary, staged);
            check(game, expectedRoot, boundary, destination);
            Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            published = true;
        } finally {
            // Do not follow a redirected cache directory during temporary cleanup.
            try { if (!published) Files.deleteIfExists(check(game, expectedRoot, boundary, staged)); }
            catch (IOException | SecurityException ignored) {}
        }
        return new RecoveryNoticeState(game, entries);
    }
}
