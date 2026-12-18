package gtnhclienttweaks.migration;

import gtnhclienttweaks.codec.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/** Read-only discovery; selecting a result is a separate migration step. */
public final class InstanceDiscovery {
    private static final String[][] LAUNCHERS = {
        {"PrismLauncher", "prismlauncher.cfg"}, {"MultiMC", "multimc.cfg"}, {"PolyMC", "polymc.cfg"}
    };
    private static final String[] CONFIGS = {"prismlauncher.cfg", "polymc.cfg", "multimc.cfg"};
    private static final Pattern CORE_JAR = Pattern.compile("(?i)(?:gt)?newhorizonscoremod[-_].+\\.jar");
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
    private static final int MAX_CONFIRMED = 96;
    private static final int FULL_DEPTH = 48;
    private static final int FULL_DIRS_PER_DISK = 80_000;
    private static final int FULL_ENTRIES_PER_DISK = 400_000;
    private static final long FULL_OVERALL_NANOS = TimeUnit.MINUTES.toNanos(8);
    private static final long FULL_PER_DISK_NANOS = TimeUnit.MINUTES.toNanos(2);
    private static final Comparator<MigrationItem.DiscoveredSource> ORDER =
        Comparator.comparing((MigrationItem.DiscoveredSource s) -> s.modpackVersion.isEmpty())
            .thenComparing(s -> s.displayName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(s -> s.path.toString(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(s -> s.path.toString());
    private static final int MAX_METADATA = 512 * 1024;

    private InstanceDiscovery() {}

    public static final class Result {
        public final List<MigrationItem.DiscoveredSource> sources;
        public final boolean limited;
        public final boolean folderUnavailable;
        public final int checkedDirectories, skipped;

        private Result(List<MigrationItem.DiscoveredSource> sources, boolean limited, boolean folderUnavailable,
                       int checkedDirectories, int skipped) {
            sources.sort(ORDER);
            this.sources = Collections.unmodifiableList(sources);
            this.limited = limited;
            this.folderUnavailable = folderUnavailable;
            this.checkedDirectories = checkedDirectories;
            this.skipped = skipped;
        }
    }

    /** With an explicit folder, only that tree is searched (never launcher pointers outside it). */
    public static Result find(Path currentGame, Path folder) {
        return new Search(currentGame, folder != null).find(folder);
    }

    /** Enumerate only available local fixed drives. Never fall back to probing every drive letter. */
    public static Result scanDisks(Path currentGame, IntConsumer progress) throws IOException {
        return scanDisks(currentGame, LocalScanVolumes.fixedRoots(), progress);
    }

    /** Separate volume enumeration from walking to make limits, exclusions, and cancellation testable. */
    public static Result scanDisks(Path currentGame, List<Path> roots, IntConsumer progress) {
        long began = System.nanoTime();
        Map<Path, MigrationItem.DiscoveredSource> combined = new LinkedHashMap<>();
        int checked = 0, skipped = 0;
        boolean unavailable = true, limited = false;
        if (progress != null) progress.accept(0);
        for (Path root : new LinkedHashSet<>(roots)) {
            MigrationProgress.checkCancelled();
            if (System.nanoTime() - began >= FULL_OVERALL_NANOS) { limited = true; break; }
            final int prior = checked;
            Search scan = new Search(currentGame, true, true, began,
                progress == null ? null : count -> progress.accept(prior + count));
            Result single = scan.find(root);
            checked += single.checkedDirectories;
            skipped += single.skipped + (single.folderUnavailable ? 1 : 0);
            unavailable &= single.folderUnavailable;
            limited |= single.limited;
            for (MigrationItem.DiscoveredSource candidate : single.sources) combined.putIfAbsent(candidate.path, candidate);
            if (progress != null) progress.accept(checked);
        }
        MigrationProgress.checkCancelled();
        return new Result(new ArrayList<>(combined.values()), limited, unavailable, checked, skipped);
    }

    static boolean isWrappedGame(Path game) {
        String name = name(game);
        return name.equalsIgnoreCase(".minecraft") || name.equalsIgnoreCase("minecraft");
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

    private static boolean directory(Path path) {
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

    /** Small launcher/pack metadata only. Refuse linked directories/files and growing oversized files. */
    static String metadata(Path root, int maxBytes, String... parts) {
        Path path = root;
        for (int n = 0; n < parts.length - 1; n++) {
            path = path.resolve(parts[n]);
            if (!directory(path)) return "";
        }
        path = path.resolve(parts[parts.length - 1]);
        BasicFileAttributes a = attributes(path);
        if (a == null || !a.isRegularFile() || a.size() > maxBytes) return "";
        try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1;) {
                MigrationProgress.checkCancelled();
                if (n > maxBytes - out.size()) return "";
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException | SecurityException e) {
            return "";
        }
    }

    private static final class Node {
        final Path path;
        final int depth;

        Node(Path path, int depth) { this.path = path; this.depth = depth; }
    }

    private static final class Search {
        final Path current;
        final long started = System.nanoTime();
        final boolean broad, full;
        final long overallStart;
        final IntConsumer progress;
        final Set<Path> scannedRoots = new LinkedHashSet<>();
        final Set<Path> launcherRoots = new HashSet<>();
        final Set<Path> inspected = new HashSet<>();
        final Set<Path> gameDirectories = new HashSet<>();
        final Set<Path> canonical = new HashSet<>();
        final List<MigrationItem.DiscoveredSource> found = new ArrayList<>();
        int entries, probes, skippedCount;
        boolean limited, depthLimited;

        Search(Path current, boolean broad) {
            this(current, broad, false, 0L, null);
        }

        Search(Path current, boolean broad, boolean full, long overallStart, IntConsumer progress) {
            this.current = current.toAbsolutePath().normalize();
            this.broad = broad;
            this.full = full;
            this.overallStart = overallStart;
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
            long now = System.nanoTime();
            if (found.size() >= MAX_CONFIRMED || entries >= (full ? FULL_ENTRIES_PER_DISK : broad ? 24000 : 8000)
                || probes >= (full ? FULL_DIRS_PER_DISK : broad ? 2200 : 640)
                || now - started >= (full ? FULL_PER_DISK_NANOS : TimeUnit.SECONDS.toNanos(broad ? 12 : 3))
                || (full && now - overallStart >= FULL_OVERALL_NANOS)) limited = true;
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
            return new Result(found, limited || depthLimited, unavailable, probes, skippedCount);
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
            Deque<Node> pending = new ArrayDeque<>();
            pending.push(new Node(root, 0));
            while (!pending.isEmpty() && active()) {
                Node node = pending.pop();
                Path dir = node.path;
                // Directory labels are checked on enqueue; recheck in case it was moved or replaced.
                if (!directory(dir)) { skippedCount++; continue; }
                probes++;
                if (progress != null && (probes == 1 || probes % 128 == 0)) progress.accept(probes);
                MigrationProgress.checkCancelled();
                boolean game = candidate(dir);
                if (game) {
                    // Enumerate only known game layouts without walking saves, caches or mod files.
                    for (String child : Arrays.asList("versions", ".minecraft", "minecraft")) {
                        Path nested = dir.resolve(child);
                        if (directory(nested)) {
                            if (node.depth == FULL_DEPTH) depthLimited = true;
                            else pending.push(new Node(nested, node.depth + 1));
                        }
                    }
                    continue;
                }
                queueDirectories(node, pending);
            }
        }

        void queueDirectories(Node node, Deque<Node> pending) {
            try (DirectoryStream<Path> dirs = Files.newDirectoryStream(node.path)) {
                for (Path child : dirs) {
                    if (!active()) break;
                    entries++;
                    BasicFileAttributes a;
                    try {
                        a = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    } catch (IOException | SecurityException ex) {
                        skippedCount++;
                        continue;
                    }
                    if (a.isSymbolicLink() || a.isOther()) { skippedCount++; continue; }
                    if (!a.isDirectory()) continue;
                    if (skipFull(child)) { skippedCount++; continue; }
                    if (node.depth == FULL_DEPTH) { depthLimited = true; break; }
                    pending.push(new Node(child, node.depth + 1));
                }
            } catch (IOException | DirectoryIteratorException | SecurityException ignored) {
                skippedCount++;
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

        boolean candidate(Path game) {
            boolean mods = directory(game.resolve("mods"));
            boolean config = directory(game.resolve("config"));
            if (!mods && !config) return false;
            boolean options = regular(game.resolve("options.txt"));
            // GTNH's core JAR and map/prospecting data are shared by dedicated servers and clients.
            // servers.dat, unlike server.properties, is the client's saved multiplayer list.
            boolean client = options || regular(game.resolve("servers.dat"))
                || (config && regular(game.resolve("config/GTNH-ClientTweaks.properties")))
                || (directory(game.resolve("saves")) && directory(game.resolve("saves/NEI"))
                    && directory(game.resolve("saves/NEI/global"))
                    && (regular(game.resolve("saves/NEI/global/bookmarks.ini"))
                        || regular(game.resolve("saves/NEI/global/favorites.ini"))));
            boolean dedicated = regular(game.resolve("server.properties"))
                && (regular(game.resolve("eula.txt")) || regular(game.resolve("minecraft_server.1.7.10.jar")));
            if (game.equals(current) || !client || dedicated) return options && mods || dedicated;
            boolean gtnh = mods && hasCoreJar(game.resolve("mods"));
            if (!gtnh && config) {
                String menu = metadata(game, MAX_METADATA, "config", "CustomMainMenu", "mainmenu.json");
                gtnh = menu.contains("\"gtnhcredits\"") && menu.contains("\"menu.gtnh.singleplayer\"");
            }
            if (!gtnh) return options && mods;
            Path real;
            try {
                real = game.toRealPath();
                if (!canonical.add(real)) return true;
            } catch (IOException | SecurityException ignored) {
                return true;
            }
            Path owner = isWrappedGame(game) && game.getParent() != null ? game.getParent() : game;
            String label = SourceInfo.readInstanceName(owner, name(owner));
            found.add(new MigrationItem.DiscoveredSource(real, false, label, game.toString(), label,
                SourceInfo.detectModpackVersion(game, null), "", "", "", 0L, lastModified(game)));
            return true;
        }

        boolean hasCoreJar(Path mods) {
            if (children(mods, p -> CORE_JAR.matcher(name(p)).matches() && regular(p))) return true;
            Path legacy = mods.resolve("1.7.10");
            return directory(legacy) && children(legacy, p -> CORE_JAR.matcher(name(p)).matches() && regular(p));
        }

        boolean children(Path dir, java.util.function.Predicate<Path> visitor) {
            try (DirectoryStream<Path> children = Files.newDirectoryStream(dir)) {
                for (Path child : children) {
                    if (!active()) break;
                    entries++;
                    if (visitor.test(child)) return true;
                }
            } catch (IOException | DirectoryIteratorException | SecurityException ignored) {}
            return false;
        }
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
