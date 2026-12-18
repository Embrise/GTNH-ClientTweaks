package gtnhclienttweaks.migration;

import gtnhclienttweaks.codec.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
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
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A bounded, local, path-only index. Loading never creates or writes files. */
final class KnownClients {
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_ITEMS = 4096;

    static final class Snapshot {
        final List<Path> paths;
        final boolean absent;
        final boolean writable;

        private Snapshot(List<Path> paths, boolean absent, boolean writable) {
            this.paths = Collections.unmodifiableList(paths);
            this.absent = absent;
            this.writable = writable;
        }
    }

    private KnownClients() {}

    static Snapshot load(Path game) {
        try {
            MigrationProgress.checkCancelled();
            if (!checkParent(game)) return absent();
            return read(ClientTweaksPaths.knownClients(game));
        } catch (MigrationProgress.CancelledException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return new Snapshot(Collections.<Path>emptyList(), false, false);
        }
    }

    /** Merge and replace under the same lock, including after a stopped walk. */
    static synchronized void merge(Path game, Collection<Path> confirmed, Collection<Path> invalid) throws IOException {
        Snapshot existing = load(game);
        if (!existing.writable) throw new IOException("Existing known clients cache is not writable");
        Set<Path> paths = new LinkedHashSet<>(existing.paths);
        paths.removeAll(invalid);
        paths.addAll(confirmed);
        save(game, new ArrayList<>(paths));
    }

    static synchronized void save(Path game, List<Path> paths) throws IOException {
        MigrationProgress.checkCancelled();
        if (paths == null || paths.size() > MAX_ITEMS) throw new IOException("Invalid known clients count");
        Path file = ClientTweaksPaths.knownClients(game);
        Path parent = file.getParent();
        Set<Path> unique = new LinkedHashSet<>();
        for (Path path : paths) unique.add(normalizedLocal(path));
        List<String> strings = new ArrayList<>();
        for (Path path : unique) strings.add(path.toString());
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("schemaVersion", 1);
        document.put("paths", strings);
        byte[] bytes = (MiniJson.toJson(document, false) + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Known clients cache is too large");

        Snapshot before = load(game);
        if (!before.writable) throw new IOException("Existing known clients cache is not writable");
        if (before.paths.equals(new ArrayList<>(unique))) return;
        try {
            if (!checkParent(game)) throw new IOException("Game directory is unavailable");
            Files.createDirectory(parent);
        } catch (FileAlreadyExistsException e) {
            // Check the existing directory without following links.
        }
        if (!checkParent(parent)) throw new IOException("Known clients cache directory disappeared");
        MigrationProgress.checkCancelled();
        Path temporary = Files.createTempFile(parent, "known-clients-", ".tmp");
        try {
            Files.write(temporary, bytes, LinkOption.NOFOLLOW_LINKS);
            Snapshot current = load(game);
            if (!current.writable || before.absent != current.absent || !before.paths.equals(current.paths)) {
                throw new IOException("Known clients cache changed while saving");
            }
            MigrationProgress.checkCancelled();
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Snapshot read(Path file) throws IOException {
        if (!checkParent(file.getParent())) return absent();
        BasicFileAttributes attributes;
        try {
            attributes = attrs(file);
        } catch (NoSuchFileException e) {
            return absent();
        }
        if (!attributes.isRegularFile() || attributes.isOther() || attributes.isSymbolicLink()
            || attributes.size() > MAX_BYTES) {
            throw new IOException("Invalid known clients cache file");
        }
        byte[] bytes;
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
            ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                MigrationProgress.checkCancelled();
                if (count > MAX_BYTES - output.size()) throw new IOException("Known clients cache is too large");
                output.write(buffer, 0, count);
            }
            bytes = output.toByteArray();
        }
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        Map<String, Object> document = MiniJson.asObject(MiniJson.parseMetadata(json));
        if (document == null || document.size() != 2
            || !(document.get("schemaVersion") instanceof MiniJson.JsonNumber)
            || !"1".equals(document.get("schemaVersion").toString())) {
            throw new IOException("Unknown known clients cache schema");
        }
        List<Object> paths = MiniJson.asArray(document.get("paths"));
        MigrationProgress.checkCancelled();
        if (paths == null || paths.size() > MAX_ITEMS) throw new IOException("Invalid known clients path list");
        Set<Path> unique = new LinkedHashSet<>();
        for (Object value : paths) {
            if (!(value instanceof String)) throw new IOException("Invalid known client path");
            Path normalized = normalizedLocal(Paths.get((String) value));
            if (!normalized.toString().equals(value) || !unique.add(normalized)) {
                throw new IOException("Unnormalized or duplicate known client path");
            }
        }
        return new Snapshot(new ArrayList<>(unique), false, true);
    }

    private static Snapshot absent() {
        return new Snapshot(Collections.<Path>emptyList(), true, true);
    }

    private static boolean checkParent(Path parent) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = attrs(parent);
        } catch (NoSuchFileException e) {
            return false;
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
