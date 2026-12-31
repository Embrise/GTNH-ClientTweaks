package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.WindowsVolume;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.source.DataSource;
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

import static gtnhclienttweaks.migration.transfer.BackupManifest.*;

/** Stage a whole operation, then publish its recovery data before touching the game. */
final class BackupTransaction implements AutoCloseable {
    private final Path root;
    private final DataSource.RootBoundary boundary;
    private final boolean plainTargets;
    private final String operation;
    private final String sourceLabel;
    private final Map<Path, StagedChange> changes = new LinkedHashMap<>();

    // Keep live file identity evidence out of the persisted change record.
    private static final class StagedChange extends Change {
        Path removalOwner;
        BasicFileAttributes retainedOriginal, replacementKey;

        StagedChange(Path rel, String before, String after) {
            super(rel, before, after);
        }
    }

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
        this.boundary = new DataSource.RootBoundary(this.root);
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
        String name = rel.toString().replace(File.separatorChar, '/');
        if (!validNativeName(name, File.separatorChar == (char) 92))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidPath", name));
        return rel;
    }

    static String digest(Path p) throws IOException {
        return Sha256.computeSha256(p);
    }

    private static String state(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return ABSENT;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw invalid();
        return digest(file);
    }

    private Path prepare(Path file) throws IOException {
        // Staging only prepares transaction-owned output. recordExisting checks the
        // actual target afresh when capturing original bytes.
        Path rel = relativeName(file);
        if (changes.containsKey(rel)) throw invalid();
        begin();
        return rel;
    }

    void begin() throws IOException {
        if (work != null) return;
        boundary.check(root);
        session = new StagingArea(root);
        work = session.dir;
        Files.createDirectory(work.resolve("backup"));
    }

    boolean taken(String name) {
        Path target = root.resolve(name);
        return trees.containsKey(target) || !Files.notExists(target, LinkOption.NOFOLLOW_LINKS);
    }

    Path newTree(String name) throws IOException {
        begin();
        Path target = root.resolve(name);
        relative(target);
        if (taken(name)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.conflict", name));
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
            worldPublicationStarted = true;
            treeMarker("starting", index);
            Files.move(boundary.check(entry.getValue()),
                checkTarget(entry.getKey()), StandardCopyOption.ATOMIC_MOVE);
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
        StagedChange change = changes.get(rel);
        if (change == null || !change.added()) throw invalid();
        // The same private anchor, not a second copy. Its content SHA is already recorded.
        preserveStagedDate(stagedAnchor(rel), modified, change.after, -1, warnings);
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

    private Path stagedAnchor(Path rel) {
        return work.resolve("backup/added").resolve(rel);
    }

    private Path stagedRelative(Path rel) {
        return work.resolve("next").resolve(rel);
    }

    void writeMerged(Path file, byte[] input, byte[] output) throws IOException {
        if (input == null) { writeNew(file, new ByteArrayInputStream(output)); return; }
        write(file, output);
        String expected = Sha256.toHex(Sha256.sha256Digest().digest(input));
        if (!changes.get(relativeName(file)).before.equals(expected))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
    }

    void write(Path file, byte[] bytes) throws IOException {
        write(file, new ByteArrayInputStream(bytes));
    }

    void write(Path file, InputStream in) throws IOException {
        Path rel = prepare(file);
        Path next = stagedRelative(rel);
        Files.createDirectories(boundary.check(next.getParent()));
        Files.copy(in, boundary.check(next));
        recordExisting(rel, digest(next));
    }

    // Extra files are additions only. Never capture a file that appeared during staging as an original.
    void writeNew(Path file, InputStream in) throws IOException {
        if (!writeNewIfAbsent(file, in)) throw changed();
    }

    /** Test for an addition and stage it at the same boundary; an existing file is never written here. */
    boolean writeNewIfAbsent(Path file, InputStream in) throws IOException {
        Path rel = newRelativeIfAbsent(file);
        if (rel == null) return false;
        stageOwnedAddition(rel, out -> {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        });
        return true;
    }

    /** Extra-file copies avoid opening their source if the target already exists. */
    boolean copyNewIfAbsent(Path file, DataSource source, String path) throws IOException {
        Path rel = newRelativeIfAbsent(file);
        if (rel == null) return false;
        // Use the newly observed source opening: its actual length and ZIP CRC must
        // still be checked while copying the one private anchor, not just at preflight.
        stageOwnedAddition(rel, out -> source.transfer(path, out, new byte[65536]));
        return true;
    }

    private Path newRelativeIfAbsent(Path file) throws IOException {
        Path rel = relative(file);
        if (changes.containsKey(rel)) throw invalid();
        return Files.notExists(root.resolve(rel), LinkOption.NOFOLLOW_LINKS) ? rel : null;
    }

    @FunctionalInterface
    private interface AdditionWriter { void write(OutputStream out) throws IOException; }

    private void stageOwnedAddition(Path rel, AdditionWriter writer) throws IOException {
        begin();
        // The target will be a hard link to this private file. No second copy is needed.
        Path anchor = stagedAnchor(rel);
        Path parent = anchor.getParent();
        if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS))
            Files.createDirectories(boundary.check(parent));
        String after = copyNewDigest(writer, boundary.check(anchor));
        changes.put(rel, new StagedChange(rel, ABSENT, after));
    }

    private String copyNewDigest(AdditionWriter writer, Path anchor) throws IOException {
        MessageDigest md = Sha256.sha256Digest();
        OutputStream created = Files.newOutputStream(anchor, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try (OutputStream out = new DigestOutputStream(created, md)) {
            writer.write(out);
        } catch (IOException | RuntimeException failure) {
            // Never put a partially copied anchor into a published backup. If the owned
            // directory changed, leave it alone and refuse to publish this transaction.
            try { Files.delete(boundary.check(anchor)); }
            catch (IOException | RuntimeException cleanup) {
                stagingInvalid = true;
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        // The published anchor is independently hashed at commit after callbacks.
        return Sha256.toHex(md.digest());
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

    /** Ordinary changes always have an original. New files must use the owned-addition path. */
    private StagedChange recordExisting(Path rel, String after) throws IOException {
        Path file = checkTarget(root.resolve(rel));
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw changed();
        Path copy = work.resolve("backup/files").resolve(rel);
        Files.createDirectories(boundary.check(copy.getParent()));
        Files.copy(checkTarget(file), boundary.check(copy));
        StagedChange change = new StagedChange(rel, digest(copy), after);
        changes.put(rel, change);
        return change;
    }

    private void saveManifest(Path folder) throws IOException {
        List<String> planned = new ArrayList<>(trees.size());
        for (Path target : trees.keySet()) planned.add(relativeName(target).toString().replace(File.separatorChar, '/'));
        byte[] metadata = BackupManifest.encode(operation, sourceLabel, changes.values(), planned);
        Path manifest = boundary.check(folder.resolve(MANIFEST));
        Files.write(manifest, metadata, StandardOpenOption.CREATE_NEW);
        byte[] hash = Sha256.toHex(Sha256.sha256Digest().digest(metadata)).getBytes(StandardCharsets.US_ASCII);
        Files.write(boundary.check(folder.resolve(CHECKSUM)), hash, StandardOpenOption.CREATE_NEW);
        // Fail before replacing any files if this filesystem cannot publish additions.
        for (StagedChange c : changes.values()) if (c.added()) {
            Path probe = boundary.check(work.resolve("link-check"));
            linkNew(probe, boundary.check(stagedAnchor(c.rel)));
            Files.delete(boundary.check(probe));
            break;
        }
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

    private void publishChange(StagedChange c) throws IOException {
        Path file = root.resolve(c.rel);
        // The recovery copy and staged replacement must both match the published metadata.
        verifyOriginal(dir, c);
        if (c.added()) {
            publishOwnedAddition(c, file);
        } else if (c.removalOwner != null) {
            if (!state(checkTarget(file)).equals(c.before) || !sameOwner(c.removalOwner, file)) throw changed();
            Files.delete(checkTarget(file));
        } else {
            if (!state(boundary.check(stagedRelative(c.rel))).equals(c.after)) throw changed();
            if (!retainOriginal(c, file) && !state(checkTarget(file)).equals(c.before)) throw changed();
            publishReplacement(c, file);
        }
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
        Path folder = boundary.check(work.resolve("backup"));
        saveManifest(folder);
        Path parent = ClientTweaksPaths.backups(root);
        StagingArea.managed(root, parent);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Path published = parent.resolve(stamp + "-" + work.getFileName().toString().substring(4));
        publishBackup(folder, published);
        dir = published;
        observeCommit(progress, commitStage, 1, total);
        List<StagedChange> applied = new ArrayList<>();
        try {
            for (StagedChange c : changes.values()) {
                if (progress != null) progress.onProgress(L10n.tr("gtnhclienttweaks.migration.backup.applying",
                    applied.size() + 1, changes.size()), applied.size(), changes.size());
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                publishChange(c);
                applied.add(c);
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

    private void publishBackup(Path folder, Path published) throws IOException {
        BasicFileAttributes expected = null;
        for (int attempt = 0; ; attempt++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            Path from = boundary.check(folder), to = boundary.check(published);
            BasicFileAttributes actual = Files.readAttributes(from, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!actual.isDirectory() || (expected != null && !DataSource.sameDirectoryIdentity(expected, actual)))
                throw changed();
            if (!Files.notExists(to, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(to.toString());
            expected = actual;
            try {
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (AccessDeniedException denied) {
                // Windows may briefly deny renaming a directory while a child is open.
                // Keep the atomic publish and fail closed on persistent denial.
                if (!DataSource.nativeWindows(root, from) || attempt == 4) throw denied;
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

    private void publishOwnedAddition(StagedChange c, Path file) throws IOException {
        Path anchor = boundary.check(dir.resolve("added").resolve(c.rel));
        if (!state(anchor).equals(c.after)) throw changed();

        // Do no target-directory IO before the potentially slow digest. Existing folders need
        // no creation, but this is NOT proof of ownership (junctions can also be directories).
        Path parent = file.getParent();
        if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS))
            Files.createDirectories(checkTarget(parent));
        // After the content read, recheck the actual anchor and target. Atomic create-if-absent
        // refuses a competing target even when its bytes are identical to our staged content.
        linkNew(checkTarget(file), boundary.check(anchor));
    }

    private Path retainedPath(Path rel) {
        return work.resolve("retained-originals").resolve(rel);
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

    private static IOException retainFailure(Throwable failure) {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.retainLink"), failure);
    }

    private boolean retainOriginal(StagedChange c, Path file) throws IOException {
        Path retained = retainedPath(c.rel);
        if (!Files.isDirectory(retained.getParent(), LinkOption.NOFOLLOW_LINKS))
            Files.createDirectories(boundary.check(retained.getParent()));
        Path destination = checkTarget(file), link = boundary.check(retained);
        if (!Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(link, LinkOption.NOFOLLOW_LINKS)) throw changed();
        try {
            Files.createLink(link, destination);
        } catch (FileAlreadyExistsException conflict) {
            throw changed();
        } catch (UnsupportedOperationException | IOException unavailable) {
            if (Files.notExists(boundary.check(link), LinkOption.NOFOLLOW_LINKS)
                    && noEarlierOwner(checkTarget(file))) return false;
            throw retainFailure(unavailable);
        } catch (SecurityException unavailable) {
            throw retainFailure(unavailable);
        }
        Path saved = boundary.check(link);
        BasicFileAttributes attrs = Files.readAttributes(saved, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile()) throw changed();
        c.retainedOriginal = attrs;
        // Hash the preserved inode instead of the destination (one content check);
        // after the potentially slow read, revalidate the actual destination's ownership.
        if (!digest(saved).equals(c.before) || !sameOwner(link, file)) throw changed();
        return true;
    }

    private Path checkedRetained(StagedChange c) throws IOException {
        Path link = boundary.check(retainedPath(c.rel));
        BasicFileAttributes expected = c.retainedOriginal;
        BasicFileAttributes now = Files.readAttributes(link, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!now.isRegularFile() || !Objects.equals(expected.fileKey(), now.fileKey())
                || !expected.creationTime().equals(now.creationTime())
                || !expected.lastModifiedTime().equals(now.lastModifiedTime()) || expected.size() != now.size())
            throw changed();
        return link;
    }

    private void publishReplacement(StagedChange c, Path file) throws IOException {
        Path next = boundary.check(stagedRelative(c.rel));
        if (c.retainedOriginal != null) {
            // Keep the already-staged inode as evidence until this live operation finishes.
            // A single private scratch name is moved away on each successful replacement.
            Path scratch = boundary.check(work.resolve("replacement"));
            linkNew(scratch, next);
            replace(boundary.check(scratch), checkTarget(file));
        } else {
            BasicFileAttributes attrs = Files.readAttributes(next, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.fileKey() != null) c.replacementKey = attrs;
            replace(next, checkTarget(file));
        }
    }

    private boolean stillOwnReplacement(StagedChange c, Path file) throws IOException {
        if (c.retainedOriginal != null) return sameOwner(stagedRelative(c.rel), file);
        BasicFileAttributes expected = c.replacementKey;
        if (expected == null) return false;
        BasicFileAttributes now = Files.readAttributes(checkTarget(file), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        return now.isRegularFile() && expected.fileKey().equals(now.fileKey())
            && expected.creationTime().equals(now.creationTime()) && expected.lastModifiedTime().equals(now.lastModifiedTime())
            && expected.size() == now.size();
    }

    private static void replace(Path from, Path to) throws IOException {
        // Fail closed if the destination cannot be replaced atomically on this filesystem.
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private void rollback(List<StagedChange> applied) throws IOException {
        Collections.reverse(applied);
        boolean conflict = false;
        for (StagedChange c : applied) {
            Path file = root.resolve(c.rel);
            if (!state(checkTarget(file)).equals(c.after)
                    || (c.added() && !sameOwner(dir.resolve("added").resolve(c.rel), file))) {
                conflict = true;
                continue;
            }
            if (c.added()) Files.delete(checkTarget(file));
            else if (c.removalOwner != null) {
                // Restore a previously removed owned addition to its original inode. A byte copy
                // would break the existing backup's ownership proof and prevent a retry.
                Path anchor = boundary.check(c.removalOwner);
                if (!state(anchor).equals(c.before)) throw changed();
                linkNew(checkTarget(file), boundary.check(anchor));
            } else if (c.retainedOriginal != null) {
                // The ordinary operation replaced a live inode. Restore that inode, not
                // another byte-identical copy, so any earlier backup keeps its proof.
                if (!state(checkedRetained(c)).equals(c.before)) throw changed();
                if (!state(checkTarget(file)).equals(c.after) || !stillOwnReplacement(c, file)) {
                    conflict = true;
                    continue;
                }
                replace(checkedRetained(c), checkTarget(file));
            } else {
                Path copy = work.resolve("rollback");
                Path original = boundary.check(dir.resolve("files").resolve(c.rel));
                Files.copy(original, copy);
                if (!digest(copy).equals(c.before)) throw invalid();
                if (!state(checkTarget(file)).equals(c.after) || !stillOwnReplacement(c, file)) {
                    conflict = true;
                    Files.delete(boundary.check(copy));
                    continue;
                }
                replace(boundary.check(copy), checkTarget(file));
            }
        }
        if (conflict) throw invalid();
        Files.createFile(boundary.check(dir.resolve("rolled-back")));
    }

    @Override public void close() throws IOException {
        if (session != null) session.close();
    }

    BackupManifest readManifest(Path backup) throws IOException {
        Path manifest = boundary.check(backup.resolve(MANIFEST));
        Path hash = boundary.check(backup.resolve(CHECKSUM));
        return BackupCatalog.readBackupManifest(manifest, hash);
    }

    void verifyOriginal(Path backup, Change c) throws IOException {
        if (!c.added() && !state(boundary.check(backup.resolve("files").resolve(c.rel))).equals(c.before))
            throw invalid();
    }

    boolean stageInverse(Path backup, Change c) throws IOException {
        Path file = checkTarget(root.resolve(c.rel));
        if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS) || !state(file).equals(c.after)) return false;
        if (c.added()) {
            // An identical replacement is still a different file. Require the live anchor.
            Path owner = backup.resolve("added").resolve(c.rel);
            if (!sameOwner(owner, file)) return false;
            recordExisting(prepare(file), ABSENT).removalOwner = owner;
        } else {
            Path original = boundary.check(backup.resolve("files").resolve(c.rel));
            if (!Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS)) throw invalid();
            try (InputStream in = Files.newInputStream(original, LinkOption.NOFOLLOW_LINKS)) {
                if (ABSENT.equals(c.after)) writeNew(file, in);
                else write(file, in);
            }
        }
        StagedChange inverse = changes.get(c.rel);
        if (!inverse.before.equals(c.after) || !inverse.after.equals(c.before)) throw invalid();
        return true;
    }
}
