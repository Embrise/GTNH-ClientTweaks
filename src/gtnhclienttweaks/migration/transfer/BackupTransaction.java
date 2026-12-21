package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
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
import java.security.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Stream;

/** Stage a whole operation, then publish its recovery data before touching the game. */
public final class BackupTransaction implements AutoCloseable {
    private static final String JOURNAL = "added.tsv";
    private static final String ABSENT = "-";
    private static final String MANIFEST = "manifest.json";
    private final Path root;
    private final String operation;
    private final String sourceLabel;
    private final Map<Path, Change> changes = new LinkedHashMap<>();
    // A copied world is a new, independent save. File-level restore must never prune it.
    private final Map<Path, Path> trees = new LinkedHashMap<>();
    private StagingArea session;
    private Path work;
    Path dir;

    private static final class Change {
        final Path rel;
        final String before, after;

        Change(Path rel, String before, String after) {
            this.rel = rel;
            this.before = before;
            this.after = after;
        }
    }

    BackupTransaction(Path root, String operation) {
        this(root, operation, "");
    }

    BackupTransaction(Path root, String operation, String sourceLabel) {
        this.root = root.toAbsolutePath().normalize();
        this.operation = operation;
        this.sourceLabel = sourceLabel == null ? "" : sourceLabel.trim();
    }

    private static IOException invalid() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalid"));
    }

    private Path relative(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        if (!path.startsWith(root) || path.equals(root)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidTarget"));
        for (Path p = path; !p.equals(root); p = p.getParent()) {
            if (Files.isSymbolicLink(p)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.symlink", p));
        }
        Path rel = root.relativize(path);
        String name = rel.toString().replace('\\','/');
        if (!(name.equals("servers.dat") || PersonalSettings.supports(name) || CustomConfigs.supports(name)
            || name.matches("(visualprospecting|journeymap/data|TCNodeTracker|saves|screenshots|resourcepacks|shaderpacks|blueprints|schematics)/.+"))
            || name.contains(":") || name.contains("\n") || name.contains("\r") || name.contains("\t")) {
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidPath", name));
        }
        return rel;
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

    private boolean publishedTrees;

    private void treeMarker(String phase, int index) throws IOException {
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(
                dir.resolve("tree-" + index + "." + phase), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private void publishTrees(MigrationItem.ProgressListener progress) throws IOException {
        for (Path target : trees.keySet()) {
            relative(target);
            Path parent = root;
            Path base = root.toRealPath();
            for (Path segment : root.relativize(target.getParent())) {
                parent = parent.resolve(segment);
                if (Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(parent);
                if (!parent.toRealPath().equals(base.resolve(root.relativize(parent)))) throw invalid();
            }
            for (Path changed : changes.keySet()) if (root.resolve(changed).startsWith(target)) throw invalid();
            if (!Files.getFileStore(parent).equals(Files.getFileStore(work))) throw invalid();
            if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)
                    || !target.getParent().toRealPath().equals(root.toRealPath().resolve(root.relativize(target.getParent()))))
                throw invalid();
        }
        // After the last cancellation point finish each bundle, external folders before the world.
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        int moved = 0;
        try {
            for (Map.Entry<Path, Path> entry : trees.entrySet()) {
                if (!Files.notExists(entry.getKey(), LinkOption.NOFOLLOW_LINKS)) throw invalid();
                int index = moved++;
                treeMarker("starting", index);
                Files.move(entry.getValue(), entry.getKey(), StandardCopyOption.ATOMIC_MOVE);
                publishedTrees = true;
                treeMarker("moved", index);
                if (progress != null) progress.onProgress(
                    L10n.tr("gtnhclienttweaks.migration.world.published", relative(entry.getKey())), moved, trees.size());
                MigrationProgress.checkCancelled();
            }
        } catch (IOException failure) {
            if (!publishedTrees) throw failure;
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.partial"), failure);
        }
    }

    boolean reserved(Path file) { return changes.containsKey(root.relativize(file)); }

    Path staged(Path file) throws IOException {
        return work.resolve("next").resolve(relative(file));
    }

    void writeMerged(Path file, byte[] input, byte[] output) throws IOException {
        write(file, output);
        String expected = input == null ? ABSENT : Base64.getEncoder().encodeToString(
            gtnhclienttweaks.common.Sha256.sha256Digest().digest(input));
        if (!changes.get(relative(file)).before.equals(expected))
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.stale"));
    }

    void write(Path file, byte[] bytes) throws IOException {
        write(file, new ByteArrayInputStream(bytes));
    }

    void write(Path file, InputStream in) throws IOException {
        Path rel = prepare(file);
        Path next = staged(file);
        Files.createDirectories(next.getParent());
        Files.copy(in, next);
        record(rel, digest(next));
    }

    private void remove(Path file) throws IOException {
        record(prepare(file), ABSENT);
    }

    private void record(Path rel, String after) throws IOException {
        Path file = root.resolve(rel);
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
        meta.put("formatVersion", 1);
        meta.put("modVersion", BuildVersion.VALUE);
        meta.put("operation", operation);
        if (!sourceLabel.isEmpty()) meta.put("source", sourceLabel);
        meta.put("createdAt", java.time.Instant.now().toString());
        List<Object> rows = new ArrayList<>();
        for (Change c : changes.values())
            rows.add(Arrays.asList(c.rel.toString().replace('\\','/'), c.before, c.after));
        meta.put("changes", rows);
        if (!trees.isEmpty()) {
            List<String> planned = new ArrayList<>();
            for (Path target : trees.keySet()) planned.add(relative(target).toString().replace((char) 92, (char) 47));
            meta.put("worldTrees", planned);
        }
        Path manifest = folder.resolve(MANIFEST);
        Files.write(manifest, MiniJson.toJson(meta, false).getBytes(StandardCharsets.UTF_8));
        Files.write(folder.resolve("manifest.sha256"), digest(manifest).getBytes(StandardCharsets.US_ASCII));
    }

    void commit(MigrationItem.ProgressListener progress) throws IOException {
        if (changes.isEmpty() && trees.isEmpty()) return;
        Path folder = work.resolve("backup");
        saveManifest(folder);
        Path parent = ClientTweaksPaths.backups(root);
        StagingArea.managed(root, parent);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        Path published = parent.resolve(stamp + "-" + work.getFileName().toString().substring(4) + "-v1");
        Files.move(folder, published, StandardCopyOption.ATOMIC_MOVE);
        dir = published;
        List<Change> applied = new ArrayList<>();
        try {
            for (Change c : changes.values()) {
                if (progress != null) progress.onProgress(L10n.tr("gtnhclienttweaks.migration.backup.applying",
                    applied.size() + 1, changes.size()), applied.size(), changes.size());
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                Path file = root.resolve(c.rel);
                relative(file);
                if (!state(file).equals(c.before))
                    throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.changed"));
                if (ABSENT.equals(c.after)) Files.delete(file);
                else {
                    Files.createDirectories(file.getParent());
                    replace(staged(file), file);
                }
                applied.add(c);
            }
            if (progress != null && !applied.isEmpty())
                progress.onProgress(L10n.tr("gtnhclienttweaks.migration.backup.applying",
                    applied.size(), changes.size()), applied.size(), changes.size());
            publishTrees(progress);
            Files.createFile(dir.resolve("complete"));
        } catch (IOException | RuntimeException failure) {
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
            if (!state(file).equals(c.after)) { conflict = true; continue; }
            if (ABSENT.equals(c.before)) Files.delete(file);
            else {
                Path copy = work.resolve("rollback");
                Files.copy(dir.resolve("files").resolve(c.rel), copy);
                if (!digest(copy).equals(c.before)) throw invalid();
                replace(copy, file);
            }
        }
        if (conflict) throw invalid();
        if (trees.isEmpty()) Files.createFile(dir.resolve("rolled-back"));
    }

    @Override public void close() throws IOException {
        if (session != null) session.close();
    }

    public static boolean interrupted(Path backup) {
        return !isLegacy(backup) && !Files.isRegularFile(backup.resolve("complete"), LinkOption.NOFOLLOW_LINKS);
    }

    public static List<Path> list(Path game) throws IOException {
        List<Path> result = new ArrayList<>();
        for (Path parent : ClientTweaksPaths.backupRoots(game)) {
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
                    || !parent.toRealPath().equals(game.toRealPath().resolve(game.relativize(parent)))) continue;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(parent)) {
                for (Path p : ds) if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                    && !Files.exists(p.resolve("rolled-back"), LinkOption.NOFOLLOW_LINKS)
                    && p.getFileName().toString().matches("\\d{8}-\\d{6}(-\\d+-\\d+)?(-v1)?")) result.add(p);
            }
        }
        result.sort(Comparator.comparing(Path::getFileName).reversed());
        return result;
    }

    public static boolean isLegacy(Path backup) {
        return !backup.getFileName().toString().endsWith("-v1");
    }

    /** Metadata and content summary extracted from a published backup folder. */
    public static final class BackupInfo {
        public final Path path;
        public final boolean legacy, interrupted, readable;
        public final String operation, modVersion, sourceLabel;
        public final int overwrittenCount, addedCount;
        public final long backupBytes;
        public final List<String> scopeTags;
        public final List<String> treeNotes;

        BackupInfo(Path path, boolean legacy, boolean interrupted, boolean readable,
                String operation, String modVersion, String sourceLabel,
                int overwrittenCount, int addedCount, long backupBytes, List<String> scopeTags, List<String> treeNotes) {
            this.path = path;
            this.legacy = legacy;
            this.interrupted = interrupted;
            this.readable = readable;
            this.operation = operation;
            this.modVersion = modVersion;
            this.sourceLabel = sourceLabel;
            this.overwrittenCount = overwrittenCount;
            this.addedCount = addedCount;
            this.backupBytes = backupBytes;
            this.scopeTags = Collections.unmodifiableList(scopeTags);
            this.treeNotes = Collections.unmodifiableList(treeNotes);
        }

        public int totalFiles() {
            return overwrittenCount + addedCount;
        }
    }

    private enum ScopeBucket {
        PERSONAL("gtnhclienttweaks.migration.backup.scope.personal"),
        CUSTOM_CFG("gtnhclienttweaks.migration.cat.customCfg"),
        SERVERS("gtnhclienttweaks.migration.cat.serversDat"),
        MAPS("gtnhclienttweaks.migration.cat.jmMp"),
        VP("gtnhclienttweaks.migration.cat.vpClient"),
        NODES("gtnhclienttweaks.migration.cat.tcNodes"),
        PACKS("gtnhclienttweaks.migration.cat.packs"),
        SHADERS("gtnhclienttweaks.migration.cat.shaders"),
        PLANS("gtnhclienttweaks.migration.cat.plans"),
        SHOTS("gtnhclienttweaks.migration.cat.shots");

        final String key;
        ScopeBucket(String key) { this.key = key; }
    }

    /** Never throws; returns a best-effort summary even for incomplete or mock paths. */
    public static BackupInfo inspect(Path backup) {
        boolean legacy = isLegacy(backup);
        boolean interrupted = interrupted(backup);
        boolean readable = false;
        String operation = "";
        String modVersion = "";
        String sourceLabel = "";
        int overwritten = 0;
        int added = 0;
        long bytes = 0L;
        List<String> treeNotes = new ArrayList<>();
        EnumSet<ScopeBucket> buckets = EnumSet.noneOf(ScopeBucket.class);

        if (!legacy) {
            Path manifest = backup.resolve(MANIFEST);
            if (Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Map<String, Object> meta = MiniJson.asObject(MiniJson.parseMetadata(
                        new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8)));
                    if (meta != null) {
                        operation = MiniJson.asString(meta.get("operation"), "");
                        modVersion = MiniJson.asString(meta.get("modVersion"), "");
                        sourceLabel = MiniJson.asString(meta.get("source"), "");
                        List<Object> planned = MiniJson.asArray(meta.get("worldTrees"));
                        if (planned != null) {
                            for (int i = 0; i < planned.size(); i++) {
                                String path = MiniJson.asString(planned.get(i), "");
                                if (path.isEmpty()) continue;
                                String status = Files.isRegularFile(backup.resolve("tree-" + i + ".moved"), LinkOption.NOFOLLOW_LINKS)
                                    ? "moved" : Files.isRegularFile(backup.resolve("tree-" + i + ".starting"), LinkOption.NOFOLLOW_LINKS)
                                    ? "uncertain" : "pending";
                                treeNotes.add(L10n.tr("gtnhclienttweaks.migration.world.tree." + status, path));
                            }
                        }
                        List<Object> rows = MiniJson.asArray(meta.get("changes"));
                        if (rows != null) {
                            readable = true;
                            for (Object row : rows) {
                                List<Object> fields = MiniJson.asArray(row);
                                if (fields == null || fields.isEmpty()) continue;
                                String relPath = MiniJson.asString(fields.get(0), "");
                                String before = fields.size() > 1 ? MiniJson.asString(fields.get(1), "") : "";
                                if (ABSENT.equals(before)) added++;
                                else overwritten++;
                                classifyScope(relPath, buckets);
                            }
                        }
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                }
            }
            Path filesDir = backup.resolve("files");
            if (Files.isDirectory(filesDir, LinkOption.NOFOLLOW_LINKS)) {
                bytes = directoryBytes(filesDir);
            }
        } else if (Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)) {
            readable = true;
            Path journal = backup.resolve(JOURNAL);
            try (Stream<Path> files = Files.walk(backup, 16)) {
                Iterator<Path> it = files.iterator();
                while (it.hasNext()) {
                    Path p = it.next();
                    if (Files.isSymbolicLink(p) || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) || p.equals(journal)) {
                        continue;
                    }
                    overwritten++;
                    bytes += Files.size(p);
                    classifyScope(backup.relativize(p).toString().replace('\\', '/'), buckets);
                }
            } catch (IOException ignored) {
            }
            if (Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
                try (BufferedReader reader = Files.newBufferedReader(journal, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        int sep = line.indexOf('\t');
                        if (sep < 1) continue;
                        added++;
                        classifyScope(line.substring(sep + 1).replace('\\', '/'), buckets);
                    }
                } catch (IOException ignored) {
                }
            }
        }

        List<String> tags = new ArrayList<>();
        for (ScopeBucket bucket : ScopeBucket.values()) {
            if (buckets.contains(bucket)) tags.add(L10n.tr(bucket.key));
        }
        return new BackupInfo(backup, legacy, interrupted, readable, operation, modVersion, sourceLabel,
            overwritten, added, bytes, tags, treeNotes);
    }

    private static long directoryBytes(Path dir) {
        long total = 0L;
        try (Stream<Path> files = Files.walk(dir, 16)) {
            Iterator<Path> it = files.iterator();
            while (it.hasNext()) {
                Path p = it.next();
                if (!Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    total += Files.size(p);
                }
            }
        } catch (IOException ignored) {
        }
        return total;
    }

    private static void classifyScope(String rawPath, EnumSet<ScopeBucket> buckets) {
        if (rawPath == null || rawPath.isEmpty()) return;
        String path = rawPath.replace('\\', '/');
        if (PersonalSettings.supports(path) || path.startsWith("saves/NEI/global/")) {
            buckets.add(ScopeBucket.PERSONAL);
        } else if (CustomConfigs.supports(path)) {
            buckets.add(ScopeBucket.CUSTOM_CFG);
        } else if (path.equals("servers.dat")) {
            buckets.add(ScopeBucket.SERVERS);
        } else if (path.startsWith("journeymap/data/")) {
            buckets.add(ScopeBucket.MAPS);
        } else if (path.startsWith("visualprospecting/")) {
            buckets.add(ScopeBucket.VP);
        } else if (path.startsWith("TCNodeTracker/")) {
            buckets.add(ScopeBucket.NODES);
        } else if (path.startsWith("resourcepacks/")) {
            buckets.add(ScopeBucket.PACKS);
        } else if (path.startsWith("shaderpacks/")) {
            buckets.add(ScopeBucket.SHADERS);
        } else if (path.startsWith("blueprints/") || path.startsWith("schematics/")) {
            buckets.add(ScopeBucket.PLANS);
        } else if (path.startsWith("screenshots/")) {
            buckets.add(ScopeBucket.SHOTS);
        }
    }

    private List<Change> readChanges(Path backup) throws IOException {
        Path manifest = backup.resolve(MANIFEST);
        Path hash = backup.resolve("manifest.sha256");
        if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(hash, LinkOption.NOFOLLOW_LINKS) || Files.size(hash) != 44
                || !digest(manifest).equals(new String(Files.readAllBytes(hash), StandardCharsets.US_ASCII))) throw invalid();
        List<Change> result = new ArrayList<>();
        Set<Path> seen = new HashSet<>();
        try {
            Map<String,Object> meta = MiniJson.asObject(MiniJson.parseMetadata(
                new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8)));
            if (meta == null || !(meta.get("formatVersion") instanceof Number)
                    || !"1".equals(meta.get("formatVersion").toString())) throw invalid();
            List<Object> rows = MiniJson.asArray(meta.get("changes"));
            List<Object> planned = MiniJson.asArray(meta.get("worldTrees"));
            if (rows == null || (rows.isEmpty() && (planned == null || planned.isEmpty()))) throw invalid();
            for (Object row : rows) {
                List<Object> fields = MiniJson.asArray(row);
                if (fields == null || fields.size() != 3) throw invalid();
                String path = MiniJson.asString(fields.get(0), "");
                String before = MiniJson.asString(fields.get(1), "");
                String after = MiniJson.asString(fields.get(2), "");
                if (path.isEmpty() || !path.equals(DataSource.validateZipPath(path))
                        || !before.matches("-|[A-Za-z0-9+/]{43}=") || !after.matches("-|[A-Za-z0-9+/]{43}=")) throw invalid();
                Path rel = relative(root.resolve(path));
                if (!seen.add(rel)) throw invalid();
                if (!ABSENT.equals(before)) {
                    Path copy = backup.resolve("files").resolve(rel);
                    for (Path p = copy; !p.equals(backup); p = p.getParent())
                        if (Files.isSymbolicLink(p)) throw invalid();
                    if (!state(copy).equals(before)) throw invalid();
                }
                result.add(new Change(rel, before, after));
            }
        } catch (IllegalArgumentException e) { throw invalid(); }
        return result;
    }

    public static String restore(Path game, Path backup) throws IOException {
        return restore(game, backup, null);
    }

    public static String restore(Path game, Path backup, MigrationItem.ProgressListener progress) throws IOException {
        if (!list(game).contains(backup)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.missing"));
        try (BackupTransaction undo = new BackupTransaction(game, "restore")) {
            undo.begin();
            if (!list(game).contains(backup)) throw invalid();
            if (isLegacy(backup)) return restoreLegacy(game, backup, undo, progress);
            int restored = 0, removed = 0, kept = 0;
            List<Change> original = undo.readChanges(backup);
            for (Change c : original) {
                int done = kept + restored + removed;
                if (progress != null && done % 32 == 0)
                    progress.onProgress(L10n.tr("gtnhclienttweaks.migration.worker.restoring"), done, original.size());
                Path file = undo.root.resolve(c.rel);
                if (!state(file).equals(c.after) || (c.rel.startsWith("saves")
                        && !c.rel.startsWith(Paths.get("saves/NEI/global")))) {
                    kept++;
                    continue;
                }
                if (ABSENT.equals(c.before)) {
                    undo.remove(file);
                    removed++;
                } else {
                    try (InputStream in = Files.newInputStream(backup.resolve("files").resolve(c.rel))) {
                        undo.write(file, in);
                    }
                    restored++;
                }
                Change inverse = undo.changes.get(c.rel);
                if (!inverse.before.equals(c.after) || !inverse.after.equals(c.before)) throw invalid();
            }
            boolean recovery = interrupted(backup);
            undo.commit(progress);
            if (recovery) Files.createFile(backup.resolve("complete"));
            String result = L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
            List<String> treeNotes = inspect(backup).treeNotes;
            return treeNotes.isEmpty() ? result : result + " " + String.join(" ", treeNotes);
        }
    }

    private static String restoreLegacy(Path game, Path backup, BackupTransaction undo,
            MigrationItem.ProgressListener progress) throws IOException {
        int restored = 0, removed = 0, kept = 0;
        Path journal = backup.resolve(JOURNAL);
        try (Stream<Path> files = Files.walk(backup)) {
            Iterator<Path> it = files.iterator();
            while (it.hasNext()) {
                Path from = it.next();
                if (!Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS) || from.equals(journal)) continue;
                try (InputStream in = Files.newInputStream(from)) {
                    undo.write(game.resolve(backup.relativize(from)), in);
                }
                restored++;
            }
        }
        if (Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
            try (BufferedReader reader = Files.newBufferedReader(journal, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int sep = line.indexOf('\t');
                    if (sep < 1) continue;
                    Path path = game.resolve(line.substring(sep+1)).normalize();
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
