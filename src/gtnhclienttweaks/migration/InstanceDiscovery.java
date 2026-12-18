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
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.regex.Pattern;

/** Discover or recheck local clients without opening worlds; only explicit scans save verified paths. */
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
    private static final int QUICK_MAX_CONFIRMED = 96;
    private static final long RECHECK_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final long DISK_PROGRESS_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    private static final int BORROW_RECENT_PATHS = 4096;
    private static final List<String> GAME_CHILDREN = Arrays.asList("versions", ".minecraft", "minecraft");
    private static final Comparator<MigrationItem.DiscoveredSource> ORDER =
        Comparator.comparing((MigrationItem.DiscoveredSource s) -> s.modpackVersion.isEmpty())
            .thenComparing(s -> s.displayName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(s -> s.path.toString(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(s -> s.path.toString());
    private static final int MAX_METADATA = 512 * 1024;
    private static final int MAX_INSTANCE_CONFIG = 128 * 1024;
    private static final int NAMED_ARCHIVES = 8;
    private static final int RENAMED_ARCHIVES = 24;
    private static final int RENAMED_ENTRIES = 512;
    private static final Pattern FORGE_1_7_10 = Pattern.compile("10\\.13\\.4\\.[0-9]+");
    private static final Pattern DEDICATED_FORGE = Pattern.compile("(?i)forge-1\\.7\\.10-10\\.13\\.4\\.[0-9]+-1\\.7\\.10-universal\\.jar");

    private InstanceDiscovery() {}

    /** A separate handoff for every UI scan. Publications and stopping use one short lock, no I/O. */
    public static final class LiveScan {
        public static final class Counts {
            public final int confirmed, added;

            private Counts(int confirmed, int added) {
                this.confirmed = confirmed;
                this.added = added;
            }
        }

        private final Set<Path> initial;
        private final Map<Path, MigrationItem.DiscoveredSource> confirmed = new LinkedHashMap<>();
        private final Deque<MigrationItem.DiscoveredSource> pending = new ArrayDeque<>();
        private boolean sealed;
        private int added;

        public LiveScan(Collection<Path> initial) { this.initial = new HashSet<>(initial); }

        public synchronized boolean record(MigrationItem.DiscoveredSource candidate) {
            if (sealed || candidate == null || candidate.isZip || confirmed.containsKey(candidate.path)) return false;
            confirmed.put(candidate.path, candidate);
            if (!initial.contains(candidate.path)) added++;
            pending.addLast(candidate);
            return true;
        }

        public synchronized List<MigrationItem.DiscoveredSource> take(int max) {
            int n = Math.max(0, Math.min(max, pending.size()));
            List<MigrationItem.DiscoveredSource> batch = new ArrayList<>(n);
            for (int i = 0; i < n; i++) batch.add(pending.removeFirst());
            return batch;
        }

        public synchronized List<MigrationItem.DiscoveredSource> sealAndSnapshot() {
            sealed = true;
            pending.clear();
            return new ArrayList<>(confirmed.values());
        }

        public synchronized Counts counts() { return new Counts(confirmed.size(), added); }
    }

    /** Publish the sealed list immediately; save only the confirmed paths on a different worker. */
    public static void rememberStopped(Path currentGame, List<MigrationItem.DiscoveredSource> verified,
                                       Consumer<Boolean> completedSuccessfully) {
        Path game = currentGame.toAbsolutePath().normalize();
        Set<Path> paths = new LinkedHashSet<>();
        for (MigrationItem.DiscoveredSource source : verified) {
            if (!source.isZip && !source.path.equals(game)) paths.add(source.path);
        }
        if (!paths.isEmpty()) StoppedScanSaves.submit(game, paths, completedSuccessfully);
    }

    public static final class Result {
        public final List<MigrationItem.DiscoveredSource> sources;
        public final boolean limited;
        public final boolean folderUnavailable, saveFailed, cacheUnusable;
        public final long checkedDirectories, skipped, excluded, links, unreadable;
        public final int unavailableDisks, completedDisks, totalDisks;

        private Result(List<MigrationItem.DiscoveredSource> sources, boolean limited, boolean folderUnavailable,
                       long checkedDirectories, long skipped, boolean saveFailed, boolean cacheUnusable) {
            this(sources, limited, folderUnavailable, checkedDirectories, skipped, saveFailed, cacheUnusable,
                0, 0, 0, 0, 0, 0);
        }

        private Result(List<MigrationItem.DiscoveredSource> sources, boolean limited, boolean folderUnavailable,
                       long checkedDirectories, long skipped, boolean saveFailed, boolean cacheUnusable,
                       long excluded, long links, long unreadable, int unavailableDisks, int completedDisks,
                       int totalDisks) {
            sources.sort(ORDER);
            this.sources = Collections.unmodifiableList(sources);
            this.limited = limited;
            this.folderUnavailable = folderUnavailable;
            this.checkedDirectories = checkedDirectories;
            this.skipped = skipped;
            this.saveFailed = saveFailed;
            this.cacheUnusable = cacheUnusable;
            this.excluded = excluded;
            this.links = links;
            this.unreadable = unreadable;
            this.unavailableDisks = unavailableDisks;
            this.completedDisks = completedDisks;
            this.totalDisks = totalDisks;
        }
    }

    public enum ScanPhase { RECHECK, WALK, BORROW, SAVE }

    public static final class DiskProgress {
        public final ScanPhase phase;
        public final Path currentDisk;
        // Finished stages and fully traversed drives are intentionally different.
        public final int processedDisks, completedDisks, totalDisks, found;
        public final long checkedDirectories;

        private DiskProgress(ScanPhase phase, Path disk, int processed, int completed, int total, long directories, int found) {
            this.phase = phase;
            this.currentDisk = disk;
            this.processedDisks = processed;
            this.completedDisks = completed;
            this.totalDisks = total;
            this.checkedDirectories = directories;
            this.found = found;
        }
    }

    private static void report(Consumer<DiskProgress> progress, ScanPhase phase, Path disk, int processed,
                               int completed, int total, long directories, int found) {
        if (progress != null) progress.accept(new DiskProgress(phase, disk, processed, completed, total, directories, found));
    }

    /** With an explicit folder, only that tree is searched (never launcher pointers outside it). */
    public static Result find(Path currentGame, Path folder) {
        return new Search(currentGame, folder != null).find(folder);
    }

    /** Lists drive choices without walking their contents or reading the cache. */
    public static List<Path> fixedDisks() throws IOException {
        return LocalScanVolumes.fixedRoots();
    }

    /** The source page and Refresh repeat the bounded launcher search, then recheck remembered paths. */
    public static Result quick(Path currentGame) {
        Result fresh = find(currentGame, null);
        Map<Path, MigrationItem.DiscoveredSource> combined = new LinkedHashMap<>();
        for (MigrationItem.DiscoveredSource source : fresh.sources) combined.put(source.path, source);
        // A path already checked by the launcher pass need not be probed again or enumerate drive types.
        Result remembered = recall(currentGame, combined);
        for (MigrationItem.DiscoveredSource source : remembered.sources) combined.putIfAbsent(source.path, source);
        boolean saveFailed = false;
        if (!fresh.sources.isEmpty() && !remembered.cacheUnusable) {
            List<Path> discovered = new ArrayList<>();
            for (MigrationItem.DiscoveredSource source : fresh.sources) discovered.add(source.path);
            MigrationProgress.checkCancelled();
            try { KnownClients.merge(currentGame, discovered, Collections.emptyList()); }
            catch (IOException | SecurityException e) { saveFailed = true; }
        }
        return new Result(new ArrayList<>(combined.values()), fresh.limited || remembered.limited,
            remembered.folderUnavailable, fresh.checkedDirectories + remembered.checkedDirectories,
            remembered.skipped, saveFailed, remembered.cacheUnusable);
    }

    /** Checks only persisted paths; the quick source page also runs its separate launcher pass. */
    public static Result recall(Path currentGame) {
        return recall(currentGame, Collections.emptyMap());
    }

    private static Result recall(Path currentGame, Map<Path, MigrationItem.DiscoveredSource> alreadyChecked) {
        Set<Path> records = new LinkedHashSet<>(StoppedScanSaves.pending(currentGame.toAbsolutePath().normalize()));
        KnownClients.Snapshot old = KnownClients.load(currentGame);
        records.addAll(old.paths);
        Map<Path, MigrationItem.DiscoveredSource> verified = new LinkedHashMap<>();
        int checked = 0, skipped = 0;
        boolean limited = false, hasUnavailablePath = false;
        long began = System.nanoTime();
        List<Path> local = null;
        if (records.stream().anyMatch(path -> !alreadyChecked.containsKey(path))
                && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            try { local = fixedDisks(); }
            catch (IOException | SecurityException e) {
                MigrationProgress.checkCancelled();
                return new Result(new ArrayList<>(), false, true, 0, records.size(), false, !old.writable);
            }
        }
        for (Path path : records) {
            MigrationProgress.checkCancelled();
            MigrationItem.DiscoveredSource known = alreadyChecked.get(path);
            if (known != null) { verified.putIfAbsent(known.path, known); continue; }
            if (System.nanoTime() - began >= RECHECK_NANOS) { limited = true; break; }
            if (local != null && !within(path, local)) { skipped++; hasUnavailablePath = true; continue; }
            checked++;
            PathState state = pathState(path);
            if (state == PathState.UNAVAILABLE) hasUnavailablePath = true;
            MigrationItem.DiscoveredSource client = state == PathState.PRESENT ? verifyPresent(currentGame, path) : null;
            if (client == null) skipped++;
            else verified.putIfAbsent(client.path, client);
        }
        return new Result(new ArrayList<>(verified.values()), limited, hasUnavailablePath, checked, skipped, false, !old.writable);
    }

    /** Lightweight count callback used by command-line callers and fixtures. */
    public static Result scanDisks(Path currentGame, List<Path> roots, LongConsumer progress) {
        return scanSelectedDisks(currentGame, roots, progress == null ? null : p -> progress.accept(p.checkedDirectories));
    }

    /** The UI passes its explicitly selected fixed-drive roots; fixtures may pass small local trees. */
    public static Result scanSelectedDisks(Path currentGame, List<Path> roots, Consumer<DiskProgress> progress) {
        return scanSelectedDisks(currentGame, roots, progress, null);
    }

    public static Result scanSelectedDisks(Path currentGame, List<Path> roots, Consumer<DiskProgress> progress, LiveScan live) {
        Path game = currentGame.toAbsolutePath().normalize();
        Set<Path> selected = new LinkedHashSet<>();
        for (Path root : roots) {
            if (root != null && root.isAbsolute()) selected.add(root.normalize());
        }
        int total = selected.size();
        report(progress, ScanPhase.RECHECK, null, 0, 0, total, 0, 0);
        // A letter may have disappeared or become a network mapping while the picker was open.
        // Keep the original selected count for honest progress, but never probe such a drive.
        Set<Path> walkable = new LinkedHashSet<>(selected);
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")
                && selected.stream().anyMatch(path -> path.getNameCount() == 0)) {
            Set<Path> ready = new HashSet<>();
            try { ready.addAll(fixedDisks()); }
            catch (IOException | SecurityException ignored) { MigrationProgress.checkCancelled(); }
            walkable.removeIf(path -> path.getNameCount() == 0 && !ready.contains(path));
        }
        KnownClients.Snapshot old = KnownClients.load(game);
        Map<Path, MigrationItem.DiscoveredSource> combined = new LinkedHashMap<>();
        Consumer<MigrationItem.DiscoveredSource> accept = source -> {
            if (!within(source.path, walkable) || combined.containsKey(source.path)) return;
            if (live == null || live.record(source)) combined.put(source.path, source);
        };
        Map<Path, MigrationItem.DiscoveredSource> confirmedKnown = new LinkedHashMap<>();
        Map<Path, MigrationItem.DiscoveredSource> walkedDonors = new LinkedHashMap<>();
        Set<Path> invalid = new HashSet<>();
        Set<Path> missing = new HashSet<>();
        Set<Path> attempted = new HashSet<>();
        long checked = 0, excluded = 0, links = 0, unreadable = 0;
        int unavailableDrives = total - walkable.size(), processed = unavailableDrives, completed = 0;
        boolean unavailable = true;

        // Saved locations on selected drives are checked before enumerating any directories there.
        for (Path path : old.paths) {
            MigrationProgress.checkCancelled();
            if (!within(path, walkable)) continue;
            attempted.add(path);
            checked++;
            PathState state = pathState(path);
            if (state == PathState.MISSING) {
                missing.add(path);
            } else if (state == PathState.PRESENT) {
                MigrationItem.DiscoveredSource client = verifyPresent(game, path, true);
                if (client != null && within(client.path, walkable)) {
                    accept.accept(client);
                    confirmedKnown.put(path, client);
                    confirmedKnown.put(client.path, client);
                    if (!path.equals(client.path)) invalid.add(path);
                }
            }
            if (checked % 32 == 0) report(progress, ScanPhase.RECHECK, null, processed, completed, total, checked, combined.size());
        }
        for (Path root : walkable) {
            MigrationProgress.checkCancelled();
            final long prior = checked;
            final int finishedBefore = completed, processedBefore = processed;
            report(progress, ScanPhase.WALK, root, processedBefore, finishedBefore, total, prior, combined.size());
            Search scan = new Search(game, true, true, progress == null ? null : partial ->
                report(progress, ScanPhase.WALK, root, processedBefore, finishedBefore, total,
                    prior + partial.probes, combined.size()));
            scan.onCandidate = accept;
            scan.confirmedKnown.addAll(confirmedKnown.keySet());
            Result single = scan.find(root);
            checked += single.checkedDirectories;
            excluded += scan.excludedCount;
            links += scan.linkCount;
            unreadable += scan.unreadableCount;
            if (single.folderUnavailable) unavailableDrives++;
            if (!single.limited && !single.folderUnavailable) completed++;
            processed++;
            unavailable &= single.folderUnavailable;
            for (MigrationItem.DiscoveredSource candidate : single.sources) {
                if (combined.containsKey(candidate.path)) walkedDonors.putIfAbsent(candidate.path, candidate);
            }
            for (Path reached : scan.reachedKnown) {
                MigrationItem.DiscoveredSource direct = confirmedKnown.get(reached);
                walkedDonors.putIfAbsent(direct.path, direct);
            }
            report(progress, ScanPhase.WALK, root, processed, completed, total, checked, combined.size());
        }

        if (!unavailable) {
            report(progress, ScanPhase.BORROW, null, processed, completed, total, checked, combined.size());
            // Only actual visits in this scan can lend records. Reused paths, including ones
            // borrowed on an earlier scan, cannot turn into donors just by being rechecked.
            // Bound only the history of unsuccessful borrowed probes, not the scan itself.
            // Evicting one entry permits rechecking it; it does not suppress any discovery.
            Set<Path> recent = new LinkedHashSet<>();
            for (MigrationItem.DiscoveredSource donor : walkedDonors.values()) {
                MigrationProgress.checkCancelled();
                for (Path path : KnownClients.load(donor.path).paths) {
                    MigrationProgress.checkCancelled();
                    if (!within(path, walkable) || combined.containsKey(path) || attempted.contains(path)
                            || !recent.add(path)) continue;
                    if (recent.size() > BORROW_RECENT_PATHS) {
                        Iterator<Path> retained = recent.iterator();
                        retained.next();
                        retained.remove();
                    }
                    checked++;
                    MigrationItem.DiscoveredSource client = pathState(path) == PathState.PRESENT
                        ? verifyPresent(game, path, true) : null;
                    if (client != null) accept.accept(client);
                    if (checked % 32 == 0) report(progress, ScanPhase.BORROW, null, processed, completed, total, checked, combined.size());
                }
            }
        }
        MigrationProgress.checkCancelled();

        boolean saveFailed = false;
        if (!unavailable && (!combined.isEmpty() || !invalid.isEmpty() || !missing.isEmpty())) {
            report(progress, ScanPhase.SAVE, null, processed, completed, total, checked, combined.size());
            // Re-read before saving to merge with any other newly saved records. No unselected or
            // temporarily inaccessible record is removed. Recheck missing paths here in case
            // a previously disconnected or moved directory became available during the walk.
            for (Path path : missing) if (pathState(path) == PathState.MISSING) invalid.add(path);
            MigrationProgress.checkCancelled();
            try { KnownClients.merge(game, combined.keySet(), invalid); }
            catch (IOException | SecurityException e) { saveFailed = true; }
        }
        MigrationProgress.checkCancelled();
        return new Result(new ArrayList<>(combined.values()), unavailableDrives > 0, unavailable, checked,
            excluded + links + unreadable + unavailableDrives, saveFailed, !old.writable,
            excluded, links, unreadable, unavailableDrives, completed, total);
    }

    private enum PathState { PRESENT, MISSING, UNAVAILABLE }

    private static boolean within(Path path, Iterable<Path> roots) {
        for (Path root : roots) if (path.startsWith(root)) return true;
        return false;
    }

    private static PathState pathState(Path path) {
        if (!path.isAbsolute() || path.getRoot() == null || path.getRoot().toString().startsWith("\\")) return PathState.UNAVAILABLE;
        Path step = path.getRoot();
        // An unmounted drive must not be treated as deletion of all its cached clients.
        if (!directory(step) || !Files.isReadable(step)) return PathState.UNAVAILABLE;
        for (Path name : path) {
            MigrationProgress.checkCancelled();
            step = step.resolve(name);
            if (name.toString().toLowerCase(Locale.ROOT).startsWith("onedrive")) return PathState.UNAVAILABLE;
            try {
                BasicFileAttributes a = Files.readAttributes(step, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!a.isDirectory() || a.isOther() || a.isSymbolicLink()) return PathState.UNAVAILABLE;
            } catch (NoSuchFileException missing) {
                return directory(path.getRoot()) && Files.isReadable(path.getRoot()) ? PathState.MISSING : PathState.UNAVAILABLE;
            } catch (IOException | SecurityException unavailable) {
                return PathState.UNAVAILABLE;
            }
        }
        return PathState.PRESENT;
    }

    private static MigrationItem.DiscoveredSource verifyPresent(Path game, Path path) {
        return verifyPresent(game, path, false);
    }

    private static MigrationItem.DiscoveredSource verifyPresent(Path game, Path path, boolean full) {
        Search probe = new Search(game, false, full, null);
        probe.candidate(path);
        return probe.found.isEmpty() ? null : probe.found.get(0);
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
        return new MarkerReads().text(root, maxBytes, parts);
    }

    /** The absence of a marker and the inability to look for it are not the same result. */
    private static final class MarkerReads {
        boolean incomplete;

        BasicFileAttributes get(Path path) {
            try {
                BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isSymbolicLink() && !attrs.isOther()) return attrs;
            } catch (NoSuchFileException | NotDirectoryException missing) {
                return null;
            } catch (IOException | SecurityException cannotRead) {
                // Unreadable is distinct from a marker that is absent.
            }
            incomplete = true;
            return null;
        }

        boolean directory(Path path) {
            BasicFileAttributes attrs = get(path);
            return attrs != null && attrs.isDirectory();
        }

        boolean regular(Path path) {
            BasicFileAttributes attrs = get(path);
            return attrs != null && attrs.isRegularFile();
        }

        String text(Path root, int maxBytes, String... parts) {
            Path path = root;
            for (int i = 0; i < parts.length - 1; i++) {
                path = path.resolve(parts[i]);
                if (!directory(path)) return "";
            }
            path = path.resolve(parts[parts.length - 1]);
            BasicFileAttributes a = get(path);
            if (a == null || !a.isRegularFile()) return "";
            if (a.size() > maxBytes) { incomplete = true; return ""; }
            try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) != -1;) {
                    MigrationProgress.checkCancelled();
                    if (n > maxBytes - out.size()) { incomplete = true; return ""; }
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } catch (IOException | SecurityException cannotRead) {
                incomplete = true;
                return "";
            }
        }
    }

    private enum ClientVerdict { INSUFFICIENT, UNVERIFIED, DEDICATED_SERVER, CONFIRMED_CLIENT }

    private static final class ClientProbe {
        final ClientVerdict verdict;
        final boolean restrictGameContents;

        ClientProbe(ClientVerdict verdict, boolean restrictGameContents) {
            this.verdict = verdict;
            this.restrictGameContents = restrictGameContents;
        }
    }

    /** One identity policy for launcher discovery, disk traversal, and cached paths. */
    private static ClientProbe classifyClient(Path game, boolean current,
                                               Function<Path, GtnhCoreIdentity.State> coreIdentity,
                                               Function<Path, GtnhCoreIdentity.State> dedicatedForge) {
        MarkerReads layout = new MarkerReads();
        Path modsDir = game.resolve("mods");
        boolean mods = layout.directory(modsDir);
        boolean config = layout.directory(game.resolve("config"));
        if (!mods && !config) return new ClientProbe(
            layout.incomplete ? ClientVerdict.UNVERIFIED : ClientVerdict.INSUFFICIENT, false);

        // Servers ship the very same GTNH core. A positive dedicated role always wins.
        MarkerReads server = new MarkerReads();
        boolean serverProperties = server.regular(game.resolve("server.properties"));
        if (serverProperties && (server.regular(game.resolve("eula.txt"))
                || server.regular(game.resolve("minecraft_server.1.7.10.jar")))) {
            return new ClientProbe(ClientVerdict.DEDICATED_SERVER, true);
        }
        if (serverProperties) {
            GtnhCoreIdentity.State serverArchive = dedicatedForge.apply(game);
            if (serverArchive == GtnhCoreIdentity.State.MATCH) return new ClientProbe(ClientVerdict.DEDICATED_SERVER, true);
            if (serverArchive == GtnhCoreIdentity.State.UNVERIFIED) server.incomplete = true;
        }

        // Only strong layout evidence, not an identity failure, controls subtree pruning.
        // Flat/unknown folders may be containers for other instances and are traversed normally.
        MarkerReads client = new MarkerReads();
        boolean options = client.regular(game.resolve("options.txt"));
        boolean wrapped = isWrappedGame(game);
        if (current) return new ClientProbe(ClientVerdict.INSUFFICIENT, wrapped && options);
        boolean clientEvidence = options || client.regular(game.resolve("servers.dat"))
            || (config && client.regular(game.resolve("config/GTNH-ClientTweaks.properties")))
            || (client.directory(game.resolve("saves")) && client.directory(game.resolve("saves/NEI"))
                && client.directory(game.resolve("saves/NEI/global"))
                && (client.regular(game.resolve("saves/NEI/global/bookmarks.ini"))
                    || client.regular(game.resolve("saves/NEI/global/favorites.ini"))))
            || (wrapped && prismStyleClient(game.getParent(), client));
        boolean restrict = wrapped && clientEvidence;
        if (server.incomplete || (!clientEvidence && (client.incomplete || layout.incomplete))) {
            return new ClientProbe(ClientVerdict.UNVERIFIED, restrict);
        }
        if (!clientEvidence) return new ClientProbe(ClientVerdict.INSUFFICIENT, false);
        if (!mods) return new ClientProbe(layout.incomplete ? ClientVerdict.UNVERIFIED : ClientVerdict.INSUFFICIENT, restrict);

        GtnhCoreIdentity.State archive = coreIdentity.apply(modsDir);
        ClientVerdict verdict = archive == GtnhCoreIdentity.State.MATCH ? ClientVerdict.CONFIRMED_CLIENT
            : archive == GtnhCoreIdentity.State.UNVERIFIED ? ClientVerdict.UNVERIFIED : ClientVerdict.INSUFFICIENT;
        return new ClientProbe(verdict, restrict);
    }

    private static boolean prismStyleClient(Path owner, MarkerReads reads) {
        if (owner == null) return false;
        String config = reads.text(owner, MAX_INSTANCE_CONFIG, "instance.cfg");
        if (config.isEmpty()) return false;
        String type = null, label = null;
        for (String line : config.split("\\r?\\n")) {
            String raw = line.startsWith("\ufeff") ? line.substring(1) : line;
            int eq = raw.indexOf('=');
            if (eq < 1) continue;
            String key = raw.substring(0, eq).trim();
            if (key.equalsIgnoreCase("InstanceType")) {
                if (type != null) return false;
                type = raw.substring(eq + 1).trim();
            } else if (key.equalsIgnoreCase("name")) {
                if (label != null) return false;
                label = raw.substring(eq + 1).trim();
            }
        }
        if (!"OneSix".equals(type) || label == null || label.isEmpty()) return false;
        String rawPack = reads.text(owner, MAX_METADATA, "mmc-pack.json");
        if (rawPack.isEmpty()) return false;
        try {
            Map<String, Object> pack = MiniJson.asObject(MiniJson.parseMetadata(rawPack));
            List<Object> parts = pack == null ? null : MiniJson.asArray(pack.get("components"));
            if (parts == null) return false;
            boolean minecraft = false, forge = false;
            for (Object part : parts) {
                MigrationProgress.checkCancelled();
                Map<String, Object> item = MiniJson.asObject(part);
                if (item == null) return false;
                Object uid = item.get("uid"), version = item.get("version");
                if ("net.minecraft".equals(uid)) {
                    if (minecraft || !"1.7.10".equals(version)) return false;
                    minecraft = true;
                } else if ("net.minecraftforge".equals(uid)) {
                    if (forge || !(version instanceof String) || !FORGE_1_7_10.matcher((String) version).matches()) {
                        return false;
                    }
                    forge = true;
                }
            }
            return minecraft && forge;
        } catch (IllegalArgumentException e) {
            reads.incomplete = true;
            return false;
        }
    }

    private static final class ArchiveCandidate {
        static final Comparator<ArchiveCandidate> BEST_FIRST =
            Comparator.comparing((ArchiveCandidate file) -> !file.hint)
                .thenComparing(Comparator.comparingLong((ArchiveCandidate file) -> file.size).reversed())
                .thenComparing(file -> file.path.toString(), String.CASE_INSENSITIVE_ORDER);
        final Path path;
        final boolean hint;
        final long size;

        ArchiveCandidate(Path path, String name, long size) {
            this.path = path;
            String lower = name.toLowerCase(Locale.ROOT);
            this.hint = lower.contains("gtnh") || lower.contains("horizon") || lower.contains("dreamcraft");
            this.size = size;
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
        final Consumer<Search> progress;
        Consumer<MigrationItem.DiscoveredSource> onCandidate;
        final Set<Path> scannedRoots = new LinkedHashSet<>();
        final Set<Path> launcherRoots = new HashSet<>();
        final Set<Path> inspected = new HashSet<>();
        final Set<Path> gameDirectories = new HashSet<>();
        final Set<Path> confirmedKnown = new HashSet<>();
        final Set<Path> reachedKnown = new HashSet<>();
        final Set<Path> canonical = new HashSet<>();
        final List<MigrationItem.DiscoveredSource> found = new ArrayList<>();
        long entries, probes, excludedCount, linkCount, unreadableCount;
        long lastProgress;
        boolean limited, depthLimited;

        Search(Path current, boolean broad) {
            this(current, broad, false, null);
        }

        Search(Path current, boolean broad, boolean full, Consumer<Search> progress) {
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
            boolean known = confirmedKnown.contains(dir);
            if (known) reachedKnown.add(dir);
            int matchesBefore = found.size();
            boolean game = known ? isWrappedGame(dir) : candidate(dir);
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

        boolean candidate(Path game) {
            ClientProbe probe = classifyClient(game, game.equals(current), this::coreIdentity, this::dedicatedArchive);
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
            MigrationItem.DiscoveredSource source = new MigrationItem.DiscoveredSource(real, false, label, game.toString(), label,
                SourceInfo.detectModpackVersion(game, null), "", "", "", 0L, lastModified(game));
            MigrationProgress.checkCancelled();
            found.add(source);
            if (onCandidate != null) onCandidate.accept(source);
            return probe.restrictGameContents;
        }

        GtnhCoreIdentity.State dedicatedArchive(Path dir) {
            MarkerReads reads = new MarkerReads();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
                for (Path child : files) {
                    if (!active()) return GtnhCoreIdentity.State.UNVERIFIED;
                    entries++;
                    if (DEDICATED_FORGE.matcher(name(child)).matches() && reads.regular(child)) {
                        return GtnhCoreIdentity.State.MATCH;
                    }
                }
            } catch (IOException | DirectoryIteratorException | SecurityException cannotRead) {
                reads.incomplete = true;
            }
            return reads.incomplete ? GtnhCoreIdentity.State.UNVERIFIED : GtnhCoreIdentity.State.NO_MATCH;
        }

        GtnhCoreIdentity.State coreIdentity(Path mods) {
            List<Path> roots = new ArrayList<>(2);
            roots.add(mods);
            MarkerReads reads = new MarkerReads();
            Path legacy = mods.resolve("1.7.10");
            if (reads.directory(legacy)) roots.add(legacy);
            int opened = 0;
            for (Path root : roots) {
                try (DirectoryStream<Path> files = Files.newDirectoryStream(root)) {
                    for (Path child : files) {
                        if (!active()) return GtnhCoreIdentity.State.UNVERIFIED;
                        entries++;
                        if (!CORE_JAR.matcher(name(child)).matches()) continue;
                        BasicFileAttributes attrs = reads.get(child);
                        if (attrs == null || !attrs.isRegularFile()) continue;
                        if (opened >= NAMED_ARCHIVES || attrs.size() > GtnhCoreIdentity.MAX_ARCHIVE_BYTES) {
                            reads.incomplete = true;
                            continue;
                        }
                        opened++;
                        GtnhCoreIdentity.State state = GtnhCoreIdentity.probe(child);
                        if (state == GtnhCoreIdentity.State.MATCH) return state;
                        if (state == GtnhCoreIdentity.State.UNVERIFIED) reads.incomplete = true;
                    }
                } catch (IOException | DirectoryIteratorException | SecurityException cannotRead) {
                    reads.incomplete = true;
                }
            }
            // This function is reached only for a directory with independent client evidence.
            // Try a small shortlist for renamed cores, rather than opening every mod on the disk.
            return renamedCore(roots, reads);
        }

        GtnhCoreIdentity.State renamedCore(List<Path> roots, MarkerReads reads) {
            List<ArchiveCandidate> shortlist = new ArrayList<>();
            int remaining = RENAMED_ENTRIES;
            search: for (Path root : roots) {
                try (DirectoryStream<Path> files = Files.newDirectoryStream(root)) {
                    for (Path child : files) {
                        if (!active()) return GtnhCoreIdentity.State.UNVERIFIED;
                        if (remaining-- == 0) { reads.incomplete = true; break search; }
                        entries++;
                        String name = name(child);
                        if (!name.toLowerCase(Locale.ROOT).endsWith(".jar") || CORE_JAR.matcher(name).matches()) continue;
                        BasicFileAttributes attrs = reads.get(child);
                        if (attrs == null || !attrs.isRegularFile()) continue;
                        if (attrs.size() > GtnhCoreIdentity.MAX_ARCHIVE_BYTES) { reads.incomplete = true; continue; }
                        ArchiveCandidate candidate = new ArchiveCandidate(child, name, attrs.size());
                        int index = Collections.binarySearch(shortlist, candidate, ArchiveCandidate.BEST_FIRST);
                        if (index < 0) index = -index - 1;
                        if (index < RENAMED_ARCHIVES) shortlist.add(index, candidate);
                        else reads.incomplete = true;
                        if (shortlist.size() > RENAMED_ARCHIVES) {
                            shortlist.remove(shortlist.size() - 1);
                            reads.incomplete = true;
                        }
                    }
                } catch (IOException | DirectoryIteratorException | SecurityException cannotRead) {
                    reads.incomplete = true;
                }
            }
            for (ArchiveCandidate candidate : shortlist) {
                if (!active()) return GtnhCoreIdentity.State.UNVERIFIED;
                GtnhCoreIdentity.State state = GtnhCoreIdentity.probe(candidate.path);
                if (state == GtnhCoreIdentity.State.MATCH) return state;
                if (state == GtnhCoreIdentity.State.UNVERIFIED) reads.incomplete = true;
            }
            return reads.incomplete ? GtnhCoreIdentity.State.UNVERIFIED : GtnhCoreIdentity.State.NO_MATCH;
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
