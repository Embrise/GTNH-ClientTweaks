package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.WindowsVolume;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.security.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Stage a whole operation, then publish its recovery data before touching the game. */
public final class BackupTransaction implements AutoCloseable {
    static final String JOURNAL = "added.tsv";
    static final String ABSENT = "-";
    static final String MANIFEST = "manifest.json";
    private final Path root;
    private final DataSource.RootBoundary boundary;
    private final boolean plainTargets;
    private final String operation;
    private final String sourceLabel;
    private final Map<Path, Change> changes = new LinkedHashMap<>();
    private final Map<Path, Path> removalOwners = new HashMap<>();
    // Only live transaction rollback uses these private inode links; persisted files/ stays independent.
    private final Map<Path, BasicFileAttributes> retainedOriginals = new HashMap<>();
    // For a provider that demonstrably cannot retain an earlier owner, use a real file key
    // if available. An equal digest alone cannot prove a later ordinary replacement is ours.
    private final Map<Path, BasicFileAttributes> replacementKeys = new HashMap<>();
    // A copied world is a new, independent save. File-level restore must never prune it.
    private final Map<Path, Path> trees = new LinkedHashMap<>();
    private StagingArea session;
    private Path work;
    private boolean stagingInvalid;
    Path dir;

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

    private static IOException invalid() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalid"));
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

    // Managed backups remain on the native instance filesystem, not a portable ZIP.
    // The manifest uses canonical slash-separated relative paths on every platform.
    private static boolean validNativeName(String name, boolean windows) {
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

    private static Path manifestPath(String name) throws IOException {
        if (!validNativeName(name, File.separatorChar == (char) 92)) throw invalid();
        try {
            Path rel = Paths.get(name);
            if (rel.isAbsolute() || rel.getRoot() != null || !rel.equals(rel.normalize())) throw invalid();
            return rel;
        } catch (InvalidPathException badPath) { throw invalid(); }
    }

    private static String digest(Path p) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(p)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) md.update(buffer, 0, n);
            }
            return Base64.getEncoder().encodeToString(md.digest());
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    private static String state(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return ABSENT;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw invalid();
        return digest(file);
    }

    private Path prepare(Path file) throws IOException {
        Path rel = relative(file);
        if (changes.containsKey(rel)) throw invalid();
        begin();
        return rel;
    }

    private void begin() throws IOException {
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

    private boolean publishedTrees, treePublicationStarted;

    private void treeMarker(String phase, int index) throws IOException {
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(
                dir.resolve("tree-" + index + "." + phase), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private void publishTrees(MigrationItem.ProgressListener progress, String commitStage, int total) throws IOException {
        for (Path target : trees.keySet()) {
            relative(target);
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
        // After the last cancellation point finish each bundle, external folders before the world.
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        int moved = 0;
        try {
            for (Map.Entry<Path, Path> entry : trees.entrySet()) {
                checkTarget(entry.getKey());
                if (!Files.notExists(entry.getKey(), LinkOption.NOFOLLOW_LINKS)) throw invalid();
                int index = moved++;
                treePublicationStarted = true;
                treeMarker("starting", index);
                Files.move(boundary.check(entry.getValue()),
                    checkTarget(entry.getKey()), StandardCopyOption.ATOMIC_MOVE);
                publishedTrees = true;
                treeMarker("moved", index);
                observeCommit(progress, commitStage, 1 + changes.size() + moved, total);
                if (progress != null) progress.onProgress(
                    L10n.tr("gtnhclienttweaks.migration.world.published", relativeName(entry.getKey())), moved, trees.size());
                MigrationProgress.checkCancelled();
            }
        } catch (IOException failure) {
            if (!publishedTrees) throw failure;
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.partial"), failure);
        }
    }

    boolean reserved(Path file) { return changes.containsKey(root.relativize(file)); }

    void preserveAdditionDate(Path file, long modified, List<String> warnings) throws IOException {
        if (modified <= 0) return;
        Path rel = relativeName(file);
        Change change = changes.get(rel);
        if (change == null || !change.ownedAdd) throw invalid();
        // The same private anchor, not a second copy. Its content SHA is already recorded.
        preserveStagedDate(stagedAnchor(rel), modified, change.after, -1, warnings);
    }

    @FunctionalInterface
    interface DateSetter {
        void set(Path path, FileTime date) throws IOException;
    }

    void preserveStagedDate(Path staged, long modified, String expectedSha, long expectedSize,
                            List<String> warnings) throws IOException {
        preserveStagedDate(staged, modified, expectedSha, expectedSize, warnings, (path, date) -> {
            BasicFileAttributeView view = Files.getFileAttributeView(path, BasicFileAttributeView.class,
                LinkOption.NOFOLLOW_LINKS);
            if (view == null) throw new UnsupportedOperationException("No file timestamp view");
            view.setTimes(date, null, null);
        });
    }

    // Only an optional metadata failure is recoverable. Real data/path failures remain
    // transaction failures; the steady-state path does not re-read file contents.
    void preserveStagedDate(Path staged, long modified, String expectedSha, long expectedSize,
                            List<String> warnings, DateSetter setter) throws IOException {
        if (modified <= 0) return;
        if (work == null || !staged.normalize().startsWith(work)) throw invalid();
        Path path = boundary.check(staged);
        BasicFileAttributes before = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!before.isRegularFile() || expectedSize >= 0 && before.size() != expectedSize) throw changed();
        MigrationProgress.checkCancelled();
        try {
            setter.set(path, FileTime.fromMillis(modified));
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
        String expected = input == null ? ABSENT : Base64.getEncoder().encodeToString(
            gtnhclienttweaks.common.Sha256.sha256Digest().digest(input));
        if (!changes.get(relativeName(file)).before.equals(expected))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
    }

    void write(Path file, byte[] bytes) throws IOException {
        write(file, new ByteArrayInputStream(bytes));
    }

    void write(Path file, InputStream in) throws IOException {
        Path rel = prepare(file);
        Path next = stagedRelative(rel);
        Files.createDirectories(next.getParent());
        Files.copy(in, next);
        record(rel, digest(next));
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
        // CREATE_NEW in the writer-owned staging area creates the one private anchor inode.
        // Publication links the final target to it, so the on-disk format and restore proof
        // remain unchanged without a second private hardlink or a second deep directory tree.
        Path anchor = stagedAnchor(rel);
        Path parent = anchor.getParent();
        if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS))
            Files.createDirectories(boundary.check(parent));
        String after = copyNewDigest(writer, boundary.check(anchor));
        changes.put(rel, new Change(rel, ABSENT, after, true));
    }

    private String copyNewDigest(AdditionWriter writer, Path anchor) throws IOException {
        MessageDigest md = gtnhclienttweaks.common.Sha256.sha256Digest();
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
        return Base64.getEncoder().encodeToString(md.digest());
    }

    private void remove(Path file) throws IOException {
        record(prepare(file), ABSENT);
    }

    private boolean stageRestoreRemoval(Path file, Path owner) throws IOException {
        Path rel = relativeName(file);
        if (changes.containsKey(rel)) throw invalid();
        // The caller checked actual content. Observe ownership once, then record() performs
        // its own fresh file check and captures actual bytes. Commit checks again before deletion.
        if (owner != null && !sameOwner(owner, file)) return false;
        begin();
        record(rel, ABSENT);
        if (owner != null) removalOwners.put(rel, owner);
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

    private void record(Path rel, String after) throws IOException {
        Path file = checkTarget(root.resolve(rel));
        String before = ABSENT;
        if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            Path copy = work.resolve("backup/files").resolve(rel);
            Files.createDirectories(copy.getParent());
            Files.copy(file, copy);
            before = digest(copy);
        }
        changes.put(rel, new Change(rel, before, after));
    }

    private void saveManifest(Path folder) throws IOException {
        Map<String,Object> meta = new LinkedHashMap<>();
        // A reader that ignores ownership evidence could delete a different file with identical bytes.
        // Mark new owned additions as a format it must reject; the directory suffix still names the managed layout.
        meta.put("formatVersion", changes.values().stream().anyMatch(c -> c.ownedAdd) ? 2 : 1);
        meta.put("modVersion", BuildVersion.VALUE);
        meta.put("operation", operation);
        if (!sourceLabel.isEmpty()) meta.put("source", sourceLabel);
        meta.put("createdAt", java.time.Instant.now().toString());
        List<Object> rows = new ArrayList<>();
        for (Change c : changes.values())
            rows.add(Arrays.asList(c.rel.toString().replace('\\','/'), c.before, c.after));
        meta.put("changes", rows);
        List<String> ownedAdds = new ArrayList<>();
        for (Change c : changes.values()) if (c.ownedAdd)
            ownedAdds.add(c.rel.toString().replace('\\', '/'));
        if (!ownedAdds.isEmpty()) meta.put("ownedAdds", ownedAdds);
        if (!trees.isEmpty()) {
            List<String> planned = new ArrayList<>();
            for (Path target : trees.keySet()) planned.add(relativeName(target).toString().replace((char) 92, (char) 47));
            meta.put("worldTrees", planned);
        }
        Path manifest = folder.resolve(MANIFEST);
        Files.write(manifest, MiniJson.toJson(meta, false).getBytes(StandardCharsets.UTF_8));
        Files.write(folder.resolve("manifest.sha256"), digest(manifest).getBytes(StandardCharsets.US_ASCII));
    }

    // The typed observer is only UI feedback. Unlike the established stage callback it
    // cannot interrupt publication or rollback, even when the observer itself fails.
    private static void observeCommit(MigrationItem.ProgressListener progress, String message, int current, int total) {
        if (progress == null) return;
        try { progress.onCommitProgress(message, current, total); }
        catch (RuntimeException ignored) { }
    }

    @FunctionalInterface
    interface BeforeTrees {
        void verify() throws IOException;
    }

    void commit(MigrationItem.ProgressListener progress) throws IOException {
        commit(progress, null);
    }

    void commit(MigrationItem.ProgressListener progress, BeforeTrees beforeTrees) throws IOException {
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
        Path published = parent.resolve(stamp + "-" + work.getFileName().toString().substring(4) + "-v1");
        publishBackup(folder, published);
        dir = published;
        observeCommit(progress, commitStage, 1, total);
        List<Change> applied = new ArrayList<>();
        try {
            for (Change c : changes.values()) {
                if (progress != null) progress.onProgress(L10n.tr("gtnhclienttweaks.migration.backup.applying",
                    applied.size() + 1, changes.size()), applied.size(), changes.size());
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                Path file = root.resolve(c.rel);
                if (c.ownedAdd) publishOwnedAddition(c, file);
                else {
                    Path owner = removalOwners.get(c.rel);
                    if (owner == null && !ABSENT.equals(c.before)) {
                        if (!retainOriginal(c, file) && !state(checkTarget(file)).equals(c.before)) throw changed();
                    } else {
                        relative(file);
                        if (!state(file).equals(c.before)) throw changed();
                        if (owner != null && !sameOwner(owner, file)) throw changed();
                    }
                    if (ABSENT.equals(c.after)) {
                        Files.delete(checkTarget(file));
                    } else {
                        Files.createDirectories(file.getParent());
                        publishReplacement(c, file);
                    }
                }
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
            publishTrees(progress, commitStage, total);
            Files.createFile(dir.resolve("complete"));
        } catch (IOException | RuntimeException failure) {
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
            if (publishedTrees) throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.partial"), failure);
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.rolledBack",
                failure.getMessage() == null ? "" : failure.getMessage()), failure);
        }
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

    private void publishOwnedAddition(Change c, Path file) throws IOException {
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

    private boolean retainOriginal(Change c, Path file) throws IOException {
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
        retainedOriginals.put(c.rel, attrs);
        // Hash the preserved inode instead of the destination (one content check);
        // after the potentially slow read, revalidate the actual destination's ownership.
        if (!digest(saved).equals(c.before) || !sameOwner(link, file)) throw changed();
        return true;
    }

    private Path checkedRetained(Change c) throws IOException {
        Path link = boundary.check(retainedPath(c.rel));
        BasicFileAttributes expected = retainedOriginals.get(c.rel);
        BasicFileAttributes now = Files.readAttributes(link, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!now.isRegularFile() || !Objects.equals(expected.fileKey(), now.fileKey())
                || !expected.creationTime().equals(now.creationTime())
                || !expected.lastModifiedTime().equals(now.lastModifiedTime()) || expected.size() != now.size())
            throw changed();
        return link;
    }

    private void publishReplacement(Change c, Path file) throws IOException {
        Path next = boundary.check(stagedRelative(c.rel));
        if (ABSENT.equals(c.before)) {
            replace(next, checkTarget(file));
            return;
        }
        if (retainedOriginals.containsKey(c.rel)) {
            // Keep the already-staged inode as evidence until this live operation finishes.
            // A single private scratch name is moved away on each successful replacement.
            Path scratch = boundary.check(work.resolve("replacement"));
            linkNew(scratch, next);
            replace(boundary.check(scratch), checkTarget(file));
        } else {
            BasicFileAttributes attrs = Files.readAttributes(next, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.fileKey() != null) replacementKeys.put(c.rel, attrs);
            replace(next, checkTarget(file));
        }
    }

    private boolean stillOwnReplacement(Change c, Path file) throws IOException {
        if (ABSENT.equals(c.after)) return true;
        if (retainedOriginals.containsKey(c.rel)) return sameOwner(stagedRelative(c.rel), file);
        BasicFileAttributes expected = replacementKeys.get(c.rel);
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

    private void rollback(List<Change> applied) throws IOException {
        Collections.reverse(applied);
        boolean conflict = false;
        for (Change c : applied) {
            Path file = root.resolve(c.rel);
            relative(file);
            if (!state(file).equals(c.after)
                    || (c.ownedAdd && !sameOwner(dir.resolve("added").resolve(c.rel), file))) {
                conflict = true;
                continue;
            }
            if (ABSENT.equals(c.before)) Files.delete(checkTarget(file));
            else if (removalOwners.containsKey(c.rel)) {
                // Restore a previously removed owned addition to its original inode. A byte copy
                // would break the existing backup's ownership proof and prevent a retry.
                Path anchor = boundary.check(removalOwners.get(c.rel));
                if (!state(anchor).equals(c.before)) throw changed();
                linkNew(checkTarget(file), boundary.check(anchor));
            } else if (retainedOriginals.containsKey(c.rel)) {
                // The ordinary operation replaced a live inode. Restore that inode, not
                // another byte-identical copy, so any earlier backup keeps its proof.
                if (!state(checkedRetained(c)).equals(c.before)) throw changed();
                if (!state(checkTarget(file)).equals(c.after) || !stillOwnReplacement(c, file)) {
                    conflict = true;
                    continue;
                }
                if (ABSENT.equals(c.after)) linkNew(checkTarget(file), checkedRetained(c));
                else replace(checkedRetained(c), checkTarget(file));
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
                if (ABSENT.equals(c.after)) Files.move(boundary.check(copy), checkTarget(file));
                else replace(boundary.check(copy), checkTarget(file));
            }
        }
        if (conflict) throw invalid();
        if (!treePublicationStarted) Files.createFile(dir.resolve("rolled-back"));
    }

    @Override public void close() throws IOException {
        if (session != null) session.close();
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

    private static void verifyTerminalMarkers(Path backup) throws IOException {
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
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
                    || !parent.toRealPath().equals(game.toRealPath().resolve(game.relativize(parent)))) continue;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(parent)) {
                for (Path p : ds) {
                    try {
                        DataSource.checkedPath(game, p);
                        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                            && p.getFileName().toString().matches("\\d{8}-\\d{6}(-\\d+-\\d+)?(-v1)?")
                            && (isLegacy(p)
                                ? !Files.exists(DataSource.checkedPath(game, p.resolve("rolled-back")), LinkOption.NOFOLLOW_LINKS)
                                : terminalMarker(p, "rolled-back") != TerminalMarker.PRESENT)) result.add(p);
                    } catch (IOException unsafe) { /* Not a managed, directly owned backup directory. */ }
                }
            }
        }
        result.sort(Comparator.comparing(Path::getFileName).reversed());
        return result;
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

    private List<Change> readChanges(Path backup) throws IOException {
        Path manifest = boundary.check(backup.resolve(MANIFEST));
        Path hash = boundary.check(backup.resolve("manifest.sha256"));
        List<Change> changes = readManifestMetadata(manifest, hash).changes;
        for (Change c : changes) {
            // Validate all original payloads before staging any restore. Each target receives
            // its fresh path/content check in the actual restore loop after its callback.
            if (!ABSENT.equals(c.before)) {
                Path copy = backup.resolve("files").resolve(c.rel);
                boundary.check(copy);
                if (!state(copy).equals(c.before)) throw invalid();
            }
        }
        return changes;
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

    public static String restore(Path game, Path backup) throws IOException {
        return restore(game, backup, null);
    }

    public static String restore(Path game, Path backup, MigrationItem.ProgressListener progress) throws IOException {
        return restoreResult(game, backup, progress).summary;
    }

    /** A completion describes the actual transaction, not the historic selected backup. */
    public static final class RestoreResult {
        public final String summary;
        public final Path undoBackup;

        private RestoreResult(String summary, Path undoBackup) {
            this.summary = summary;
            this.undoBackup = undoBackup;
        }
    }

    public static RestoreResult restoreResult(Path game, Path backup, MigrationItem.ProgressListener progress) throws IOException {
        game = game.toAbsolutePath().normalize();
        backup = backup.toAbsolutePath().normalize();
        if (!list(game).contains(backup)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.missing"));
        verifyTerminalMarkers(backup);
        try (BackupTransaction undo = new BackupTransaction(game, "restore")) {
            undo.begin();
            if (!list(game).contains(backup)) throw invalid();
            verifyTerminalMarkers(backup);
            if (isLegacy(backup)) {
                String summary = restoreLegacy(game, backup, undo, progress);
                return new RestoreResult(summary, undo.dir);
            }
            int restored = 0, removed = 0, kept = 0;
            List<Change> original = undo.readChanges(backup);
            for (Change c : original) {
                int done = kept + restored + removed;
                if (progress != null && done % 32 == 0)
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.worker.restoring"), done, original.size());
                Path file = undo.root.resolve(c.rel);
                undo.relative(file);
                if (!state(file).equals(c.after) || (c.rel.startsWith("saves")
                        && !c.rel.startsWith(Paths.get("saves/NEI/global")))) {
                    kept++;
                    continue;
                }
                if (ABSENT.equals(c.before)) {
                    Path owner = c.ownedAdd ? backup.resolve("added").resolve(c.rel) : null;
                    if (!undo.stageRestoreRemoval(file, owner)) {
                        kept++;
                        continue;
                    }
                    removed++;
                } else {
                    Path originalFile = undo.boundary.check(backup.resolve("files").resolve(c.rel));
                    try (InputStream in = Files.newInputStream(originalFile)) {
                        if (ABSENT.equals(c.after)) undo.writeNew(file, in);
                        else undo.write(file, in);
                    }
                    restored++;
                }
                Change inverse = undo.changes.get(c.rel);
                if (!inverse.before.equals(c.after) || !inverse.after.equals(c.before)) throw invalid();
            }
            boolean recovery = interrupted(backup);
            undo.commit(progress);
            if (recovery) Files.createFile(undo.boundary.check(backup.resolve("complete")));
            String result = L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
            List<String> treeNotes = inspect(backup).treeNotes;
            return new RestoreResult(treeNotes.isEmpty() ? result : result + " " + String.join(" ", treeNotes), undo.dir);
        }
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

    private static String restoreLegacy(Path game, Path backup, BackupTransaction undo,
            MigrationItem.ProgressListener progress) throws IOException {
        int restored = 0, removed = 0, kept = 0;
        Path journal = backup.resolve(JOURNAL);
        for (Path from : ownedFiles(undo.root, backup, Integer.MAX_VALUE)) {
            if (from.equals(journal)) continue;
            Path dest = game.resolve(backup.relativize(from));
            undo.relative(dest);
            try (InputStream in = Files.newInputStream(undo.boundary.check(from))) {
                if (Files.notExists(dest, LinkOption.NOFOLLOW_LINKS)) undo.writeNew(dest, in);
                else undo.write(dest, in);
            }
            restored++;
        }
        undo.boundary.check(journal);
        if (Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
            try (BufferedReader reader = Files.newBufferedReader(journal, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int sep = line.indexOf('\t');
                    if (sep < 1) continue;
                    String name = line.substring(sep+1).replace((char) 92, '/');
                    Path path = game.resolve(manifestPath(name));
                    undo.relative(path);
                    if (!Files.isRegularFile(path)) continue;
                    // A played save can have both changed and unchanged regions. Never split it on undo.
                    Path rel = game.relativize(path);
                    if (rel.startsWith("saves") && !rel.startsWith(Paths.get("saves/NEI/global"))) {
                        kept++;
                        continue;
                    }
                    if (!digest(path).equals(line.substring(0, sep))) { kept++; continue; }
                    undo.remove(path);
                    removed++;
                }
            }
        }
        undo.commit(progress);
        return L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
    }
}
