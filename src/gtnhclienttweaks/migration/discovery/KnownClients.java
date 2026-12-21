package gtnhclienttweaks.migration.discovery;

import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.codec.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** A bounded, local, path-only index. Loading never creates or writes files. */
final class KnownClients {
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_ITEMS = 4096;

    static final class Snapshot {
        final List<Path> paths;
        final boolean absent;
        // Usable by automatic discovery. A readable invalid file can still be reset by an explicit scan.
        final boolean writable;
        private final BasicFileAttributes attributes;
        private final byte[] bytes;

        private Snapshot(List<Path> paths, boolean absent, boolean writable,
                         BasicFileAttributes attributes, byte[] bytes) {
            this.paths = Collections.unmodifiableList(paths);
            this.absent = absent;
            this.writable = writable;
            this.attributes = attributes;
            this.bytes = bytes;
        }

        private boolean sameFile(Snapshot other) {
            if (attributes == null || other.attributes == null) return absent && other.absent;
            return Objects.equals(attributes.fileKey(), other.attributes.fileKey())
                && attributes.size() == other.attributes.size()
                && attributes.creationTime().equals(other.attributes.creationTime())
                && attributes.lastModifiedTime().equals(other.attributes.lastModifiedTime())
                && Arrays.equals(bytes, other.bytes);
        }
    }

    private KnownClients() {}

    static Snapshot load(Path game) {
        try {
            return loadChecked(game);
        } catch (MigrationProgress.CancelledException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return new Snapshot(Collections.emptyList(), false, false, null, null);
        }
    }

    /** Consume one valid old file in place; never replace an existing active cache. */
    static synchronized void migrateLegacy(Path game) throws IOException {
        game = game.toAbsolutePath().normalize();
        if (!dataDirectory(game, false)) return;
        Path legacy = ClientTweaksPaths.legacyKnownClients(game);
        Snapshot original = read(legacy);
        if (original.absent || !original.writable) return;
        Path target = ClientTweaksPaths.knownClients(game);
        cacheDirectory(game, true);
        Snapshot active = read(target);
        if (!original.sameFile(read(legacy))) throw new IOException("Legacy known clients cache changed");
        MigrationProgress.checkCancelled();
        if (active.absent) {
            try {
                // Same-volume move without REPLACE_EXISTING; an independently created active file wins.
                Files.move(legacy, target);
                return;
            } catch (FileAlreadyExistsException raced) {
                read(target); // Refuse a newly inserted link or inaccessible object.
            }
        }

        // Match an existing active cache rather than reviving stale legacy entries after a cache clear.
        Path archive = ClientTweaksPaths.archivedKnownClients(game);
        try {
            Files.move(legacy, archive);
        } catch (FileAlreadyExistsException exists) {
            Files.move(legacy, archive.resolveSibling("known-instances.legacy-" + UUID.randomUUID() + ".json"));
        }
    }

    /** Merge explicit scan results; a readable invalid cache may be rebuilt atomically. */
    static synchronized void merge(Path game, Collection<Path> confirmed, Collection<Path> invalid) throws IOException {
        game = game.toAbsolutePath().normalize();
        Snapshot existing = loadChecked(game);
        Set<Path> paths = new LinkedHashSet<>(existing.paths);
        paths.removeAll(invalid);
        paths.addAll(confirmed);
        List<Path> updated = new ArrayList<>(paths);
        if (!existing.writable || !existing.paths.equals(updated)) write(game, existing, updated);
    }

    /** Automatic quick checks only prune an already valid cache; they never rebuild one. */
    static synchronized void prune(Path game, Collection<Path> invalid) throws IOException {
        game = game.toAbsolutePath().normalize();
        if (invalid.isEmpty()) return;
        Snapshot existing = loadChecked(game);
        if (existing.absent || !existing.writable) return;
        List<Path> updated = new ArrayList<>(existing.paths);
        if (updated.removeAll(invalid)) write(game, existing, updated);
    }

    private static Snapshot loadChecked(Path game) throws IOException {
        game = game.toAbsolutePath().normalize();
        MigrationProgress.checkCancelled();
        return cacheDirectory(game, false) ? read(ClientTweaksPaths.knownClients(game)) : absent();
    }

    private static void write(Path game, Snapshot before, List<Path> paths) throws IOException {
        MigrationProgress.checkCancelled();
        if (paths.size() > MAX_ITEMS) throw new IOException("Invalid known clients count");
        Set<Path> unique = new LinkedHashSet<>();
        for (Path path : paths) unique.add(normalizedLocal(path));
        List<String> strings = new ArrayList<>();
        for (Path path : unique) strings.add(path.toString());
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("schemaVersion", 1);
        document.put("paths", strings);
        byte[] bytes = (MiniJson.toJson(document, false) + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Known clients cache is too large");

        cacheDirectory(game, true);
        Path file = ClientTweaksPaths.knownClients(game);
        Path temporary = Files.createTempFile(file.getParent(), "known-clients-", ".tmp");
        try {
            Files.write(temporary, bytes, LinkOption.NOFOLLOW_LINKS);
            if (!before.sameFile(loadChecked(game))) throw new IOException("Known clients cache changed while saving");
            MigrationProgress.checkCancelled();
            if (before.absent) {
                Files.move(temporary, file);
            } else {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            if (cacheDirectory(game, false)) Files.deleteIfExists(temporary);
        }
    }

    private static Snapshot read(Path file) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = attrs(file);
        } catch (NoSuchFileException e) {
            return absent();
        }
        if (!attributes.isRegularFile() || attributes.isOther() || attributes.isSymbolicLink()) {
            throw new IOException("Known clients cache is not a regular local file");
        }
        byte[] bytes = null;
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            if (attributes.size() <= MAX_BYTES) {
                try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        MigrationProgress.checkCancelled();
                        if (count > MAX_BYTES - output.size()) break;
                        output.write(buffer, 0, count);
                    }
                    if (count < 0) bytes = output.toByteArray();
                }
            }
        }
        BasicFileAttributes rechecked = attrs(file);
        if (!rechecked.isRegularFile() || rechecked.isSymbolicLink() || rechecked.isOther()
            || !Objects.equals(attributes.fileKey(), rechecked.fileKey())
            || attributes.size() != rechecked.size()
            || !attributes.creationTime().equals(rechecked.creationTime())
            || !attributes.lastModifiedTime().equals(rechecked.lastModifiedTime())) {
            throw new IOException("Known clients cache changed while reading");
        }
        if (bytes != null) {
            try {
                return new Snapshot(parse(bytes), false, true, attributes, bytes);
            } catch (CharacterCodingException | InvalidCache | IllegalArgumentException e) {
                // Readable regular file with bad content. Only an explicit scan may replace it.
            }
        }
        return new Snapshot(Collections.emptyList(), false, false, attributes, bytes);
    }

    private static List<Path> parse(byte[] bytes) throws CharacterCodingException, InvalidCache {
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        Map<String, Object> document = MiniJson.asObject(MiniJson.parseMetadata(json));
        if (document == null || document.size() != 2
            || !(document.get("schemaVersion") instanceof MiniJson.JsonNumber)
            || !"1".equals(document.get("schemaVersion").toString())) {
            throw new InvalidCache();
        }
        List<Object> paths = MiniJson.asArray(document.get("paths"));
        if (paths == null || paths.size() > MAX_ITEMS) throw new InvalidCache();
        Set<Path> unique = new LinkedHashSet<>();
        for (Object value : paths) {
            MigrationProgress.checkCancelled();
            if (!(value instanceof String)) throw new InvalidCache();
            Path normalized;
            try {
                normalized = normalizedLocal(Paths.get((String) value));
            } catch (IOException e) {
                throw new InvalidCache();
            }
            if (!normalized.toString().equals(value) || !unique.add(normalized)) throw new InvalidCache();
        }
        return new ArrayList<>(unique);
    }

    private static final class InvalidCache extends Exception {}

    private static Snapshot absent() {
        return new Snapshot(Collections.emptyList(), true, true, null, null);
    }

    private static boolean dataDirectory(Path game, boolean create) throws IOException {
        Path local = normalizedLocal(game.toAbsolutePath());
        Path section = local.getRoot();
        if (!checkDirectory(section, false)) return false;
        for (Path part : local) {
            MigrationProgress.checkCancelled();
            section = section.resolve(part);
            if (!checkDirectory(section, false)) {
                if (create) throw new IOException("Game directory is unavailable");
                return false;
            }
        }
        return checkDirectory(ClientTweaksPaths.data(local), create);
    }

    private static boolean cacheDirectory(Path game, boolean create) throws IOException {
        return dataDirectory(game, create) && checkDirectory(ClientTweaksPaths.cache(game), create);
    }

    private static boolean checkDirectory(Path dir, boolean create) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = attrs(dir);
        } catch (NoSuchFileException e) {
            if (!create) return false;
            try {
                Files.createDirectory(dir);
            } catch (FileAlreadyExistsException raced) {
                // Validate the independently created directory without following links.
            }
            attributes = attrs(dir);
        }
        if (!attributes.isDirectory() || attributes.isOther() || attributes.isSymbolicLink()) {
            throw new IOException("Known clients cache directory is not a regular directory");
        }
        return true;
    }

    private static BasicFileAttributes attrs(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static Path normalizedLocal(Path path) throws IOException {
        if (path == null || !path.isAbsolute()) throw new IOException("Known client path must be absolute");
        Path normalized = path.normalize();
        String name = normalized.toString();
        if (name.startsWith("\\\\") || name.startsWith("//") || normalized.getNameCount() == 0) {
            throw new IOException("Known client path must be a local directory path");
        }
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) throw new IOException("Invalid known client path character");
        }
        return normalized;
    }
}
