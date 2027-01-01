package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.WindowsVolume;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.LocalPaths;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static gtnhclienttweaks.migration.transfer.BackupCatalog.*;

/** Stage a whole operation, then publish its recovery data before touching the game. */
final class BackupTransaction implements AutoCloseable {
    private final Path root;
    private final LocalPaths.RootBoundary boundary;
    private final boolean plainTargets;
    private final String operation;
    private final String sourceLabel;
    private record Prepared(Change change, String priorIdentity, Path removalOwner) {}
    private final Map<Path, Prepared> changes = new LinkedHashMap<>();

    // A copied world is a new, independent save. File-level restore must never prune it.
    private final Map<Path, Path> trees = new LinkedHashMap<>();
    private StagingArea session;
    private Path work;
    private boolean stagingInvalid;
    Path dir;

    BackupTransaction(Path root, String operation) {
        this(root, operation, "");
    }

    BackupTransaction(Path root, String operation, String sourceLabel) { this(root, operation, sourceLabel, true); }

    BackupTransaction(Path root, String operation, String sourceLabel, boolean plainTargets) {
        this.root = root.toAbsolutePath().normalize();
        this.boundary = new LocalPaths.RootBoundary(this.root);
        this.plainTargets = plainTargets;
        this.operation = operation;
        this.sourceLabel = sourceLabel == null ? "" : sourceLabel.trim();
    }

    Path checkTarget(Path path) throws IOException {
        // Imported ZIP paths are externally supplied; keep strict real-path name resolution.
        return plainTargets ? boundary.check(path) : boundary.strictCheck(path);
    }

    private Path relative(Path file) throws IOException {
        Path rel = relativeName(file);
        checkTarget(root.resolve(rel));
        return rel;
    }

    // Pure mapping only; never substitutes for a fresh boundary check before IO.
    private Path relativeName(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        if (!path.startsWith(root) || path.equals(root)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidTarget"));
        Path rel = root.relativize(path);
        String name = slash(rel);
        if (!validNativeName(name, File.separatorChar == (char) 92))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidPath", name));
        return rel;
    }

    static String digest(Path p) throws IOException {
        return Base64.getEncoder().encodeToString(Sha256.digestFile(p));
    }

    private static String state(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return ABSENT;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw invalid();
        return digest(file);
    }

    private static String identity(Path file) throws IOException {
        BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!a.isRegularFile()) throw changed();
        // Supplement content comparison even on providers which omit the native file key.
        String stamp = a.creationTime() + "|" + a.lastModifiedTime() + "|" + a.size() + "|" + a.fileKey();
        return Sha256.toHex(Sha256.sha256Digest().digest(stamp.getBytes(StandardCharsets.UTF_8)));
    }

    void begin() throws IOException {
        if (work != null) return;
        boundary.check(root);
        session = new StagingArea(root);
        work = session.dir;
        Files.createDirectory(work.resolve("backup"));
        Files.createDirectory(work.resolve("backup/proof"));
    }

    Path newTree(String name) throws IOException {
        begin();
        Path target = root.resolve(name);
        relative(target);
        if (trees.containsKey(target) || reserved(target) || !Files.notExists(target, LinkOption.NOFOLLOW_LINKS))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.conflict", name));
        Path staging = Files.createTempDirectory(work, "tree-");
        trees.put(target, staging);
        return staging;
    }

    private boolean worldPublicationStarted;

    private void treeMarker(String phase, int index) throws IOException {
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(
                boundary.check(dir.resolve("tree-" + index + "." + phase)), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private void publishTrees() throws IOException {
        for (Path target : trees.keySet()) {
            checkTarget(target);
            Path parent = root;
            Path base = boundary.realRoot();
            for (Path segment : root.relativize(target.getParent())) {
                parent = parent.resolve(segment);
                if (Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(parent);
                if (!parent.toRealPath().equals(base.resolve(root.relativize(parent)))) throw invalid();
            }
            for (Path changed : changes.keySet()) if (root.resolve(changed).startsWith(target)) throw invalid();
            boolean sameVolume;
            try {
                sameVolume = WindowsVolume.same(work, parent);
            } catch (IOException | RuntimeException unavailable) {
                sameVolume = false;
            }
            if (!sameVolume) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.volume"));
            if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)
                    || !target.getParent().toRealPath().equals(boundary.realRoot().resolve(root.relativize(target.getParent()))))
                throw invalid();
        }
        // Cancellation is permitted only before the first irreversible publication.
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        int index = 0;
        for (Map.Entry<Path, Path> entry : trees.entrySet()) {
            checkTarget(entry.getKey());
            if (!Files.notExists(entry.getKey(), LinkOption.NOFOLLOW_LINKS)) throw invalid();
            treeMarker("starting", index);
            publishDirectory(entry.getValue(), entry.getKey(), true);
            treeMarker("moved", index++);
        }
    }

    // Report only after the complete marker. An optional observer cannot turn a completed
    // operation into a failed one or interrupt the remaining directory publications.
    private void reportPublishedTrees(MigrationProgress.Listener progress, String stage, int total) {
        if (progress == null || trees.isEmpty()) return;
        observeCommit(progress, stage, 1 + changes.size() + trees.size(), total);
        try {
            for (Path target : trees.keySet()) {
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.published",
                    relativeName(target)), trees.size(), trees.size());
            }
        } catch (IOException | RuntimeException feedbackFailure) {
            System.err.println("[GTNH-ClientTweaks] Published world progress: " + feedbackFailure);
        }
    }

    boolean reserved(Path file) { return changes.containsKey(root.relativize(file)); }

    void preserveAdditionDate(Path file, long modified, List<String> warnings) throws IOException {
        if (modified <= 0) return;
        Path rel = relativeName(file);
        Prepared prepared = changes.get(rel);
        if (prepared == null || !prepared.change.addition()) throw invalid();
        Change change = prepared.change;
        preserveStagedDate(change.proof(work.resolve("backup")), modified, change.after(), -1, warnings);
    }

    // Only an optional metadata failure is recoverable. Real data/path failures remain
    // transaction failures; the steady-state path does not re-read file contents.
    void preserveStagedDate(Path staged, long modified, String expectedSha, long expectedSize,
                            List<String> warnings) throws IOException {
        if (modified <= 0) return;
        if (work == null || !staged.normalize().startsWith(work)) throw invalid();
        Path path = boundary.check(staged);
        BasicFileAttributes before = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!before.isRegularFile() || expectedSize >= 0 && before.size() != expectedSize) throw changed();
        MigrationProgress.checkCancelled();
        try {
            BasicFileAttributeView view = Files.getFileAttributeView(path, BasicFileAttributeView.class,
                LinkOption.NOFOLLOW_LINKS);
            if (view == null) throw new UnsupportedOperationException("No file timestamp view");
            view.setTimes(FileTime.fromMillis(modified), null, null);
        } catch (IOException | UnsupportedOperationException failure) {
            try {
                if (failure instanceof InterruptedIOException) throw (InterruptedIOException) failure;
                MigrationProgress.checkCancelled();
                Path fresh = boundary.check(staged);
                BasicFileAttributes after = Files.readAttributes(fresh, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!sameStagedIdentity(before, after) || !digest(fresh).equals(expectedSha)) throw changed();
                MigrationProgress.checkCancelled();
                BasicFileAttributes verified = Files.readAttributes(boundary.check(staged), BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
                if (!sameStagedIdentity(after, verified) || !after.lastModifiedTime().equals(verified.lastModifiedTime()))
                    throw changed();
            } catch (IOException | RuntimeException invalidData) {
                stagingInvalid = true;
                if (failure != invalidData) invalidData.addSuppressed(failure);
                throw invalidData;
            }
            String note = L10n.tr("gtnhclienttweaks.migration.warn.preserveDate");
            if (!warnings.contains(note)) warnings.add(note);
        }
    }

    private static boolean sameStagedIdentity(BasicFileAttributes before, BasicFileAttributes after) {
        return after.isRegularFile() && before.size() == after.size()
            && Objects.equals(before.fileKey(), after.fileKey())
            && before.creationTime().equals(after.creationTime());
    }

    private Path next(int number) { return work.resolve("next-" + number); }
    private Path retained(Change change) { return work.resolve("previous-" + change.number()); }

    private Path available(Path target) throws IOException {
        Path path = relative(target);
        if (changes.containsKey(path) || trees.containsKey(root.resolve(path)) || dir != null) throw invalid();
        return path;
    }

    void writeMerged(Path file, byte[] input, byte[] output) throws IOException {
        if (input == null) {
            writeNew(file, new ByteArrayInputStream(output));
            return;
        }
        Change change = replaceExisting(file, new ByteArrayInputStream(output), null);
        String expected = Base64.getEncoder().encodeToString(Sha256.sha256Digest().digest(input));
        if (!change.before().equals(expected)) {
            stagingInvalid = true;
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
        }
    }

    void write(Path file, byte[] bytes) throws IOException {
        replaceExisting(file, new ByteArrayInputStream(bytes), null);
    }

    // Originals are independent byte copies. Only a proven removal may omit its replacement.
    Change replaceExisting(Path target, InputStream replacement, Path removalOwner) throws IOException {
        Path rel = available(target);
        Path file = checkTarget(root.resolve(rel));
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw changed();
        begin();
        int number = changes.size();
        String prior = identity(file);
        Path original = boundary.check(work.resolve("backup/files").resolve(rel));
        Files.createDirectories(original.getParent());
        try (InputStream in = Files.newInputStream(checkTarget(file), LinkOption.NOFOLLOW_LINKS)) {
            Files.copy(in, boundary.check(original));
        }
        String before = digest(original);
        String after = ABSENT, stamp = ABSENT;
        if (removalOwner == null) {
            Path next = boundary.check(next(number));
            Files.copy(replacement, next);
            after = digest(next);
            stamp = identity(next);
        }
        Change change = new Change(number, rel, before, after, stamp, Files.size(original));
        changes.put(rel, new Prepared(change, prior, removalOwner));
        return change;
    }

    void writeNew(Path file, InputStream input) throws IOException {
        if (!writeNewIfAbsent(file, input)) throw changed();
    }

    boolean writeNewIfAbsent(Path file, InputStream input) throws IOException {
        return add(file, out -> {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = input.read(buffer)) != -1) out.write(buffer, 0, count);
        });
    }

    boolean copyNewIfAbsent(Path file, DataSource source, String path) throws IOException {
        return add(file, out -> source.transfer(path, out, new byte[65536]));
    }

    @FunctionalInterface
    private interface AdditionWriter { void write(OutputStream out) throws IOException; }

    private boolean add(Path target, AdditionWriter writer) throws IOException {
        Path rel = available(target);
        if (!Files.notExists(root.resolve(rel), LinkOption.NOFOLLOW_LINKS)) return false;
        begin();
        int number = changes.size();
        // An addition uses a private, numbered link. It is never an original file backup.
        Path proof = boundary.check(work.resolve("backup/proof").resolve(Integer.toString(number)));
        MessageDigest md = Sha256.sha256Digest();
        try (OutputStream out = new DigestOutputStream(Files.newOutputStream(proof, StandardOpenOption.CREATE_NEW), md)) {
            writer.write(out);
        } catch (IOException | RuntimeException failed) {
            stagingInvalid = true;
            throw failed;
        }
        Change change = new Change(number, rel, ABSENT, Base64.getEncoder().encodeToString(md.digest()), ABSENT, 0);
        changes.put(rel, new Prepared(change, ABSENT, null));
        return true;
    }

    private static IOException changed() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.changed"));
    }

    private static void linkNew(Path link, Path existing) throws IOException {
        // createLink is an indivisible create-if-absent. ATOMIC_MOVE has provider-dependent overwrite semantics.
        try {
            Files.createLink(link, existing);
        } catch (FileAlreadyExistsException conflict) {
            throw changed();
        } catch (IOException | UnsupportedOperationException failure) {
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.addLink"), failure);
        }
    }

    /** Ownership is a live observation of both paths, not permission cached before a digest/read. */
    private boolean sameOwner(Path anchor, Path file) {
        anchor = anchor.toAbsolutePath().normalize();
        file = file.toAbsolutePath().normalize();
        if (!anchor.startsWith(root) || !file.startsWith(root)) return false;
        try {
            boundary.check(anchor);
            checkTarget(file);
            return Files.isRegularFile(anchor, LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(anchor, file);
        } catch (IOException failure) { return false; }
    }

    private void publishPlan() throws IOException {
        Path folder = boundary.check(work.resolve("backup"));
        Path parent = ClientTweaksPaths.backups(root);
        StagingArea.managed(root, parent);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Path point = parent.resolve(stamp + "-" + work.getFileName().toString().substring(4) + ".point");
        List<Change> rows = new ArrayList<>();
        for (Prepared prepared : changes.values()) rows.add(prepared.change);
        // A volume without hard links must reject the entire batch before the first overwrite.
        for (Change row : rows) {
            if (!row.addition()) continue;
            Path probe = boundary.check(work.resolve("link-check"));
            linkNew(probe, boundary.check(row.proof(folder)));
            Files.delete(probe);
            break;
        }
        List<Path> worlds = new ArrayList<>();
        for (Path target : trees.keySet()) worlds.add(relativeName(target));
        new Journal(operation, sourceLabel, BuildVersion.VALUE, rows, worlds).save(folder, point);
        publishDirectory(folder, point, false);
        dir = point;
    }

    // The typed observer is only UI feedback. Unlike the established stage callback it
    // cannot interrupt publication or rollback, even when the observer itself fails.
    private static void observeCommit(MigrationProgress.Listener progress, String message, int current, int total) {
        if (progress == null) return;
        try { progress.onCommitProgress(message, current, total); }
        catch (RuntimeException ignored) { }
    }

    @FunctionalInterface
    interface BeforeTrees {
        void verify() throws IOException;
    }

    void commit(MigrationProgress.Listener progress) throws IOException {
        commit(progress, null);
    }

    private void publishChange(Prepared prepared) throws IOException {
        Change change = prepared.change;
        Path file = root.resolve(change.path());
        if (change.addition()) {
            Path proof = boundary.check(change.proof(dir));
            if (!state(proof).equals(change.after())) throw changed();
            if (!Files.isDirectory(file.getParent(), LinkOption.NOFOLLOW_LINKS))
                Files.createDirectories(checkTarget(file.getParent()));
            linkNew(checkTarget(file), boundary.check(proof));
            return;
        }

        verifyOriginal(dir, change);
        if (!change.deletion()) {
            Path next = boundary.check(next(change.number()));
            if (!state(next).equals(change.after()) || !identity(next).equals(change.identity())) throw changed();
            preserveForRollback(file, change);
        }
        if (!state(checkTarget(file)).equals(change.before())
                || !identity(checkTarget(file)).equals(prepared.priorIdentity)) throw changed();
        if (change.deletion()) {
            if (!sameOwner(prepared.removalOwner, file)) throw changed();
            Files.delete(checkTarget(file));
        } else {
            Path candidate = boundary.check(next(change.number()));
            if (Files.isRegularFile(retained(change), LinkOption.NOFOLLOW_LINKS)) {
                // Keep the staged file as temporary proof for rollback only.
                Path link = boundary.check(work.resolve("replacement"));
                linkNew(link, candidate);
                candidate = link;
            }
            replace(boundary.check(candidate), checkTarget(file));
        }
    }

    // Keep earlier addition proofs valid if an overwrite must be rolled back. Volumes
    // without hard links can still restore the independent byte copy.
    private void preserveForRollback(Path file, Change change) throws IOException {
        Path previous = boundary.check(retained(change));
        try {
            Files.createLink(previous, checkTarget(file));
        } catch (IOException | UnsupportedOperationException unavailable) {
            if (Files.notExists(boundary.check(previous), LinkOption.NOFOLLOW_LINKS)
                    && noEarlierOwner(checkTarget(file))) return;
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.retainLink"), unavailable);
        }
        if (!sameOwner(previous, file)) throw changed();
    }

    void commit(MigrationProgress.Listener progress, BeforeTrees beforeTrees) throws IOException {
        if (stagingInvalid) throw changed();
        if (changes.isEmpty() && trees.isEmpty()) return;
        // One backup publication, one per planned file/tree, and one completion step.
        // The enclosing worker reports the last step only on actual overall success.
        int total = changes.size() + trees.size() + 2;
        String commitStage = L10n.tr("gtnhclienttweaks.migration.worker.commitStage");
        String rollbackStage = L10n.tr("gtnhclienttweaks.migration.worker.rollingBack");
        observeCommit(progress, commitStage, 0, total);
        publishPlan();
        observeCommit(progress, commitStage, 1, total);
        List<Prepared> applied = new ArrayList<>();
        try {
            for (Prepared c : changes.values()) {
                if (progress != null) progress.onProgress(L10n.tr("gtnhclienttweaks.migration.backup.applying",
                    applied.size() + 1, changes.size()), applied.size(), changes.size());
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                publishChange(c);
                applied.add(c);
                // An absent target alone cannot prove a delete in an interrupted restore.
                if (c.change.deletion()) Files.createFile(boundary.check(dir.resolve(c.change.removedMarker())));
                observeCommit(progress, commitStage, 1 + applied.size(), total);
            }
            if (progress != null && !applied.isEmpty())
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.backup.applying",
                    applied.size(), changes.size()), applied.size(), changes.size());
            if (beforeTrees != null) {
                boundary.check(root);
                beforeTrees.verify();
            }
            publishTrees();
            Files.createFile(boundary.check(dir.resolve("complete")));
        } catch (IOException | RuntimeException failure) {
            // A started move may already have published a directory. Retain all applied files
            // and the incomplete backup; restoring files is now an explicit recovery decision.
            if (worldPublicationStarted)
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.partial"), failure);
            observeCommit(progress, rollbackStage, -1, 0);
            boolean interrupted = Thread.interrupted();
            try {
                rollback(applied);
            } catch (IOException | RuntimeException problem) {
                failure.addSuppressed(problem);
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.recovery"), failure);
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.rolledBack",
                failure.getMessage() == null ? "" : failure.getMessage()), failure);
        }
        reportPublishedTrees(progress, commitStage, total);
    }

    private void publishDirectory(Path folder, Path published, boolean world) throws IOException {
        BasicFileAttributes expected = null;
        for (int attempt = 0; ; attempt++) {
            if (!worldPublicationStarted && Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            Path from = boundary.check(folder);
            Path to = world ? checkTarget(published) : boundary.check(published);
            BasicFileAttributes actual = Files.readAttributes(from, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!actual.isDirectory() || (expected != null && !LocalPaths.sameDirectoryIdentity(expected, actual)))
                throw changed();
            if (!Files.notExists(to, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(to.toString());
            expected = actual;
            try {
                if (world) worldPublicationStarted = true;
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (AccessDeniedException denied) {
                // Windows may briefly deny renaming a directory while a child is open.
                // Keep the atomic publish and fail closed on persistent denial.
                if (!LocalPaths.nativeWindows(root, from) || attempt == 4) throw denied;
                try { Thread.sleep(250L); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    InterruptedIOException failure = new InterruptedIOException();
                    failure.initCause(interrupted);
                    throw failure;
                }
            }
        }
    }

    private static boolean knownNoHardLinks(String store) {
        String kind = store.toLowerCase(Locale.ROOT);
        return kind.equals("fat") || kind.equals("fat32") || kind.equals("exfat");
    }

    // Called only when link creation failed. A filesystem without links, or a
    // verified single-link inode, cannot have an earlier owned-add anchor.
    private static boolean noEarlierOwner(Path file) {
        try {
            if (knownNoHardLinks(Files.getFileStore(file).type())) return true;
        } catch (IOException | RuntimeException unavailable) { }
        try {
            Object links = Files.getAttribute(file, "unix:nlink", LinkOption.NOFOLLOW_LINKS);
            return links instanceof Number && ((Number) links).longValue() == 1;
        } catch (IOException | RuntimeException unavailable) { return false; }
    }

    private static void replace(Path from, Path to) throws IOException {
        // Fail closed if the destination cannot be replaced atomically on this filesystem.
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private boolean matches(Path point, Change row, boolean rollingBack) throws IOException {
        Path target = checkTarget(root.resolve(row.path()));
        if (row.deletion()) return Files.notExists(target, LinkOption.NOFOLLOW_LINKS)
            && (rollingBack || marker(point, row.removedMarker()) == Marker.PRESENT);
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) || !digest(target).equals(row.after())) return false;
        if (row.addition()) return sameOwner(row.proof(point), target);
        if (rollingBack && Files.isRegularFile(retained(row), LinkOption.NOFOLLOW_LINKS)
                && !sameOwner(next(row.number()), target)) return false;
        return identity(checkTarget(target)).equals(row.identity());
    }

    private void rollback(List<Prepared> applied) throws IOException {
        Collections.reverse(applied);
        boolean conflict = false;
        for (Prepared prepared : applied) {
            Change row = prepared.change;
            Path file = root.resolve(row.path());
            if (!matches(dir, row, true)) {
                conflict = true;
                continue;
            }
            if (row.addition()) {
                Files.delete(checkTarget(file));
                continue;
            }
            if (row.deletion()) {
                Path proof = boundary.check(prepared.removalOwner);
                if (!state(proof).equals(row.before())) throw changed();
                linkNew(checkTarget(file), boundary.check(proof));
                continue;
            }
            Path original = boundary.check(retained(row));
            if (Files.notExists(original, LinkOption.NOFOLLOW_LINKS))
                Files.copy(boundary.check(row.original(dir)), original);
            if (!state(original).equals(row.before()) || !matches(dir, row, true)) throw changed();
            replace(boundary.check(original), checkTarget(file));
        }
        if (conflict) throw changed();
        Files.createFile(boundary.check(dir.resolve("rolled-back")));
    }

    @Override public void close() throws IOException {
        if (session != null) session.close();
    }

    void verifyOriginal(Path point, Change row) throws IOException {
        if (row.addition()) return;
        Path original = boundary.check(row.original(point));
        if (!state(original).equals(row.before()) || Files.size(original) != row.bytes()) throw invalid();
    }

    boolean stageInverse(Path point, Change row) throws IOException {
        if (!matches(point, row, false)) return false;
        Path file = root.resolve(row.path());
        if (row.addition()) {
            replaceExisting(file, null, row.proof(point));
        } else {
            Path original = boundary.check(row.original(point));
            if (!Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS) || Files.size(original) != row.bytes())
                throw invalid();
            try (InputStream in = Files.newInputStream(original, LinkOption.NOFOLLOW_LINKS)) {
                if (row.deletion()) writeNew(file, in);
                else replaceExisting(file, in, null);
            }
        }
        Prepared inverse = changes.get(row.path());
        if (!inverse.change.before().equals(row.after()) || !inverse.change.after().equals(row.before())) throw invalid();
        if (!row.addition() && !row.deletion() && !row.identity().equals(inverse.priorIdentity)) throw changed();
        return true;
    }
}
