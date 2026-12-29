package gtnhclienttweaks.migration.discovery;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.discovery.ClientIdentity.ClientProbe;
import gtnhclienttweaks.migration.discovery.ClientIdentity.ClientVerdict;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import static gtnhclienttweaks.migration.source.LauncherMetadata.isWrappedGame;
import static gtnhclienttweaks.migration.source.LauncherMetadata.metadata;

import gtnhclienttweaks.migration.discovery.InstanceDiscovery.Result;

/** Per-scan traversal, candidate identification and progress counters. */
final class InstanceSearch {
    private static final String[][] LAUNCHERS = {
        {"PrismLauncher", "prismlauncher.cfg"}, {"MultiMC", "multimc.cfg"}, {"PolyMC", "polymc.cfg"}
    };
    private static final String[] CONFIGS = {"prismlauncher.cfg", "polymc.cfg", "multimc.cfg"};
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
        "$recycle.bin", "system volume information", "windows", "program files", "program files (x86)",
        "programdata", "appdata", "library", ".git", ".svn", ".cache", ".gradle", "node_modules",
        "mods", "libraries", "assets", "saves", "world", "world_nether", "world_the_end", "resourcepacks",
        "shaderpacks", "logs", "journeymap", "visualprospecting", "screenshots", "natives", "runtime",
        "clienttweaks", "backups", "gtnh-migration-backups", "gtnh-migration-exports"));
    private static final Set<String> FULL_SKIP = new HashSet<>(Arrays.asList(
        "recovery", "boot", "windowsapps", "windows.old", "msocache", "packages",
        "temp", "tmp", "cache", "caches", "dropbox", "google drive", "icloud drive",
        "nextcloud", "owncloud", ".npm", ".m2", ".cargo", "__pycache__"));
    private static final int QUICK_MAX_CONFIRMED = 96;
    private static final long DISK_PROGRESS_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    private static final List<String> GAME_CHILDREN = Arrays.asList("versions", ".minecraft", "minecraft");

    final Path current;
    final long started = System.nanoTime();
    final boolean broad, full;
    final Consumer<InstanceSearch> progress;
    Consumer<DiscoveredSource> onCandidate;
    final Set<Path> scannedRoots = new LinkedHashSet<>();
    final Set<Path> launcherRoots = new HashSet<>();
    final Set<Path> inspected = new HashSet<>();
    final Set<Path> gameDirectories = new HashSet<>();
    final Set<Path> canonical = new HashSet<>();
    final List<DiscoveredSource> found = new ArrayList<>();
    long entries, probes, excludedCount, linkCount, unreadableCount;
    long lastProgress;
    boolean limited, depthLimited;

    InstanceSearch(Path current, boolean broad) {
        this(current, broad, false, null);
    }

    InstanceSearch(Path current, boolean broad, boolean full, Consumer<InstanceSearch> progress) {
        this.current = current.toAbsolutePath().normalize();
        this.broad = broad;
        this.full = full;
        this.progress = progress;
        canonical.add(this.current);
        // Do not let canonicalization contact an untrusted share.
        if (readableTree(this.current)) {
            try { canonical.add(this.current.toRealPath()); }
            catch (IOException | SecurityException ignored) {}
        }
    }

    boolean active() {
        MigrationProgress.checkCancelled();
        if (full) return true;
        long now = System.nanoTime();
        if (found.size() >= QUICK_MAX_CONFIRMED || entries >= (broad ? 24000 : 8000)
            || probes >= (broad ? 2200 : 640)
            || now - started >= TimeUnit.SECONDS.toNanos(broad ? 12 : 3)) limited = true;
        return !limited;
    }

    Result find(Path folder) {
        boolean unavailable = false;
        if (broad) {
            Path realScope = folder.toAbsolutePath().normalize();
            unavailable = !readableTree(realScope) || !directory(realScope) || !Files.isReadable(realScope);
            if (!unavailable) {
                if (full) entireDisk(realScope);
                else deep(realScope);
            }
        } else {
            automatic();
        }
        return new Result(found, limited || depthLimited, unavailable, probes,
            excludedCount + linkCount + unreadableCount, false, false);
    }

    void automatic() {
        Path home = inputPath(System.getProperty("user.home"));
        Path appData = environment("APPDATA");
        Path parent = current.getParent();
        Path siblings = isWrappedGame(current) && parent != null ? parent.getParent() : parent;
        boolean standalone = parent != null && (parent.equals(home) || parent.equals(appData));
        if (!standalone && siblings != null && siblings.getParent() != null) scanRoot(siblings);
        if (parent != null) scanVersions(parent.resolve("versions"));
        scanVersions(current.resolve("versions"));

        // An anchored search finds a neighboring portable installation without guessing drive names.
        for (Path anchor = current, previous = null;
             anchor != null && anchor.getParent() != null && active();
             previous = anchor, anchor = anchor.getParent()) {
            if (home != null && anchor.equals(home.toAbsolutePath().normalize())) break;
            launcher(anchor, "");
            scanAxolotl(anchor);
            if (previous == null || !name(previous).equalsIgnoreCase("instances")) {
                scanRoot(anchor.resolve("instances"));
            }
            knownLauncherChildren(anchor);
            for (String other : Arrays.asList("PCL", "PCL2", "HMCL")) {
                scanVersions(anchor.resolve(other).resolve(".minecraft/versions"));
            }
            // Only a small number of ancestors are relevant to launcher data.
            if (current.getNameCount() - anchor.getNameCount() >= 5) break;
        }

        Path prismData = environment("PRISMLAUNCHER_DATA_DIR");
        if (prismData != null && prismData.isAbsolute()) launcher(prismData, "prismlauncher.cfg");
        Path multiData = environment("MULTIMC_DATA_DIR");
        if (multiData != null && multiData.isAbsolute()) launcher(multiData, "multimc.cfg");
        if (home != null) {
            knownLauncherChildren(home);
            knownLauncherChildren(home.resolve(".local/share"));
            knownLauncherChildren(home.resolve("Library/Application Support"));
            scanAxolotl(home);
            scanVersions(home.resolve(".minecraft/versions"));
        }
        if (appData != null) {
            knownLauncherChildren(appData);
            scanAxolotl(appData);
            scanVersions(appData.resolve(".minecraft/versions"));
        }
        Path xdg = environment("XDG_DATA_HOME");
        if (xdg != null && xdg.isAbsolute()) knownLauncherChildren(xdg);
    }

    void knownLauncherChildren(Path anchor) {
        for (String[] pair : LAUNCHERS) {
            if (!active()) return;
            Path root = anchor.resolve(pair[0]);
            launcher(root, pair[1]);
            launcher(root.resolve("UserData"), pair[1]);
            // Linux launches use lowercase data names.
            if (!anchor.getFileSystem().getSeparator().equals("\\")) {
                Path lower = anchor.resolve(pair[0].toLowerCase(Locale.ROOT));
                launcher(lower, pair[1]);
            }
        }
        scanAxolotl(anchor.resolve("Axolotl"));
    }

    void scanAxolotl(Path anchor) {
        scanRoot(anchor.resolve(".Axolotl/profiles"));
        if (name(anchor).equalsIgnoreCase(".Axolotl")) scanRoot(anchor.resolve("profiles"));
    }

    void launcher(Path dir, String typicalConfig) {
        if (!active() || !launcherRoots.add(dir) || !readableTree(dir) || !directory(dir)) return;
        for (String file : CONFIGS) {
            if (!regular(dir.resolve(file))) continue;
            String raw = metadata(dir, 256 * 1024, file);
            String primary = value(raw, "InstanceDir");
            configured(dir, primary.isEmpty() ? "instances" : primary);
            // Prism stores a JSON list. MultiMC's plain INI uses the same InstanceDir field.
            String extra = value(raw, "AdditionalInstanceDirs");
            if (!extra.isEmpty()) {
                try {
                    List<?> dirs = MiniJson.asArray(MiniJson.parseMetadata(extra));
                    if (dirs != null) {
                        int limit = Math.min(dirs.size(), 32);
                        for (int i = 0; i < limit && active(); i++) {
                            if (dirs.get(i) instanceof String) configured(dir, (String) dirs.get(i));
                        }
                    }
                } catch (IllegalArgumentException ignored) {}
            }
            return;
        }
        if (!typicalConfig.isEmpty()) scanRoot(dir.resolve("instances"));
    }

    void configured(Path base, String raw) {
        Path p = inputPath(raw);
        if (p != null) scanRoot(base.resolve(p).normalize());
    }

    void scanVersions(Path dir) { scanRoot(dir); }

    void scanRoot(Path dir) {
        if (!active() || dir == null || !scannedRoots.add(dir) || !readableTree(dir) || !directory(dir)) return;
        children(dir, p -> {
            if (!skipped(p) && directory(p)) inspect(p);
            return false;
        });
    }

    void deep(Path root) {
        Deque<Node> pending = new ArrayDeque<>();
        pending.add(new Node(root, 0));
        while (!pending.isEmpty() && active()) {
            Node node = pending.removeFirst();
            Path dir = node.path;
            if (inspect(dir)) {
                // A game directory is a leaf, except the well-known version isolation directory.
                Path versions = dir.resolve("versions");
                if (node.depth < 8 && directory(versions)) pending.addLast(new Node(versions, node.depth + 1));
                continue;
            }
            if (node.depth == 8) { depthLimited = true; continue; }
            children(dir, p -> {
                if (!skipped(p) && directory(p)) pending.addLast(new Node(p, node.depth + 1));
                return false;
            });
        }
    }

    void entireDisk(Path root) {
        // Stream children depth-first. Only the current chain of directory iterators is
        // open; neither a wide tree nor a large directory becomes an in-memory work queue.
        Deque<DiskFrame> stack = new ArrayDeque<>();
        try {
            enterDiskDirectory(root, stack);
            while (!stack.isEmpty()) {
                MigrationProgress.checkCancelled();
                DiskFrame frame = stack.peek();
                Path child = frame.next();
                if (child == null) {
                    closeFrame(stack.pop());
                    continue;
                }
                BasicFileAttributes a;
                try {
                    a = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (NoSuchFileException missing) {
                    // Fixed game layout probes also test optional children that may not exist.
                    if (frame.stream != null) unreadableCount++;
                    continue;
                } catch (IOException | SecurityException failure) {
                    unreadableCount++;
                    continue;
                }
                if (a.isSymbolicLink() || a.isOther()) { linkCount++; continue; }
                if (!a.isDirectory()) continue;
                if (skipFull(child)) { excludedCount++; continue; }
                enterDiskDirectory(child, stack);
            }
        } finally {
            while (!stack.isEmpty()) closeFrame(stack.pop());
        }
    }

    private void enterDiskDirectory(Path dir, Deque<DiskFrame> stack) {
        MigrationProgress.checkCancelled();
        // Recheck without following links just before reading a newly reached directory.
        if (!directory(dir)) { unreadableCount++; return; }
        probes++;
        int matchesBefore = found.size();
        boolean game = candidate(dir);
        long now = System.nanoTime();
        if (progress != null && (probes == 1 || found.size() != matchesBefore || probes % 128 == 0
                || now - lastProgress >= DISK_PROGRESS_NANOS)) {
            lastProgress = now;
            progress.accept(this);
        }
        MigrationProgress.checkCancelled();
        if (game) {
            // Do not list a game's unrelated files; only its well-known nested layouts.
            stack.push(new DiskFrame(dir, null, null));
        } else {
            try {
                DirectoryStream<Path> stream = Files.newDirectoryStream(dir);
                try {
                    stack.push(new DiskFrame(dir, stream, stream.iterator()));
                } catch (RuntimeException failure) {
                    try { stream.close(); } catch (IOException closeFailure) { failure.addSuppressed(closeFailure); }
                    throw failure;
                }
            } catch (IOException | SecurityException failure) {
                unreadableCount++;
            }
        }
    }

    private void closeFrame(DiskFrame frame) {
        if (frame.stream != null) {
            try { frame.stream.close(); }
            catch (IOException | SecurityException failure) { unreadableCount++; }
        }
    }

    private final class DiskFrame {
        final Path directory;
        final DirectoryStream<Path> stream;
        final Iterator<Path> children;
        int layoutChild;

        DiskFrame(Path directory, DirectoryStream<Path> stream, Iterator<Path> children) {
            this.directory = directory;
            this.stream = stream;
            this.children = children;
        }

        Path next() {
            if (children == null) {
                return layoutChild < GAME_CHILDREN.size() ? directory.resolve(GAME_CHILDREN.get(layoutChild++)) : null;
            }
            try { return children.hasNext() ? children.next() : null; }
            catch (DirectoryIteratorException | SecurityException failure) {
                unreadableCount++;
                return null;
            }
        }
    }

    boolean inspect(Path base) {
        if (!active()) return false;
        if (!inspected.add(base)) return gameDirectories.contains(base);
        probes++;
        boolean game = candidate(base);
        if (game) gameDirectories.add(base);
        for (String child : Arrays.asList(".minecraft", "minecraft")) {
            Path nested = base.resolve(child);
            if (active() && directory(nested) && inspected.add(nested)) {
                probes++;
                // Do not make a launcher folder a leaf when its nested game has version-isolated siblings.
                if (candidate(nested)) gameDirectories.add(nested);
            }
        }
        return game;
    }

    private final ClientIdentity identity = new ClientIdentity(cost -> {
        if (!active()) return false;
        entries += cost;
        return true;
    });

    boolean candidate(Path game) {
        ClientProbe probe = identity.classify(game, game.equals(current));
        if (probe.verdict != ClientVerdict.CONFIRMED_CLIENT) {
            if (full && probe.verdict == ClientVerdict.UNVERIFIED) unreadableCount++;
            return probe.restrictGameContents;
        }
        Path real;
        try {
            real = game.toRealPath();
            if (!canonical.add(real)) return probe.restrictGameContents;
        } catch (IOException | SecurityException ignored) {
            if (full) unreadableCount++;
            return probe.restrictGameContents;
        }
        Path owner = isWrappedGame(game) && game.getParent() != null ? game.getParent() : game;
        String label = SourceInfo.readInstanceName(owner, name(owner));
        DiscoveredSource source = new DiscoveredSource(real, false, label, game.toString(), label,
            SourceInfo.detectModpackVersion(game, null), "", "", "", 0L, lastModified(game));
        MigrationProgress.checkCancelled();
        found.add(source);
        if (onCandidate != null) onCandidate.accept(source);
        return probe.restrictGameContents;
    }

    boolean children(Path dir, java.util.function.Predicate<Path> visitor) {
        try (DirectoryStream<Path> children = Files.newDirectoryStream(dir)) {
            for (Path child : children) {
                if (!active()) break;
                entries++;
                if (visitor.test(child)) return true;
            }
        } catch (IOException | DirectoryIteratorException | SecurityException ignored) {
            if (full) unreadableCount++;
        }
        return false;
    }

    private static String name(Path path) {
        return path == null || path.getFileName() == null ? "" : path.getFileName().toString();
    }

    private static boolean skipped(Path path) {
        String n = name(path).toLowerCase(Locale.ROOT);
        return SKIP.contains(n) || n.startsWith("onedrive") || n.startsWith("backup_");
    }

    private static boolean skipFull(Path path) {
        String n = name(path).toLowerCase(Locale.ROOT);
        // AppData can contain launcher/game data; skip its cache subtrees rather than the entire folder.
        return FULL_SKIP.contains(n) || (!n.equals("appdata") && skipped(path));
    }

    private static BasicFileAttributes attributes(Path path) {
        if (path == null) return null;
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attrs.isSymbolicLink() || attrs.isOther() ? null : attrs;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    static boolean directory(Path path) {
        BasicFileAttributes a = attributes(path);
        return a != null && a.isDirectory();
    }

    private static boolean regular(Path path) {
        BasicFileAttributes a = attributes(path);
        return a != null && a.isRegularFile();
    }

    private static Path inputPath(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        try { return Paths.get(text); }
        catch (RuntimeException e) { return null; }
    }

    private static Path environment(String key) {
        try { return inputPath(System.getenv(key)); }
        catch (SecurityException e) { return null; }
    }

    private static boolean readableTree(Path path) {
        if (path == null || !path.isAbsolute()) return false;
        Path root = path.getRoot();
        // Do not contact UNC shares even to probe whether they exist.
        if (root == null || root.toString().startsWith("\\\\")) return false;
        Path current = root;
        for (Path part : path) {
            MigrationProgress.checkCancelled();
            current = current.resolve(part);
            if (name(current).toLowerCase(Locale.ROOT).startsWith("onedrive") || !directory(current)) return false;
        }
        return true;
    }

    private static final class Node {
        final Path path;
        final int depth;

        Node(Path path, int depth) { this.path = path; this.depth = depth; }
    }

    private static String value(String config, String key) {
        for (String line : config.split("\\r?\\n")) {
            String raw = line.startsWith("\ufeff") ? line.substring(1) : line;
            int eq = raw.indexOf('=');
            if (eq > 0 && raw.substring(0, eq).trim().equals(key)) {
                return raw.substring(eq + 1).trim();
            }
        }
        return "";
    }

    private static long lastModified(Path game) {
        BasicFileAttributes attrs = attributes(game);
        return attrs == null ? 0L : attrs.lastModifiedTime().toMillis();
    }
}
