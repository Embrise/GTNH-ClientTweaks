package gtnhclienttweaks.migration.discovery;

import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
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
import java.util.function.LongConsumer;

/** Discover or recheck local clients without opening worlds; only explicit scans save verified paths. */
public final class InstanceDiscovery {
    private static final long RECHECK_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final int BORROW_RECENT_PATHS = 4096;
    private static final Comparator<DiscoveredSource> ORDER =
        Comparator.comparing((DiscoveredSource s) -> s.modpackVersion.isEmpty())
            .thenComparing(s -> s.displayName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(s -> s.path.toString(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(s -> s.path.toString());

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
        private final Map<Path, DiscoveredSource> confirmed = new LinkedHashMap<>();
        private final Deque<DiscoveredSource> pending = new ArrayDeque<>();
        private boolean sealed;
        private int added;

        public LiveScan(Collection<Path> initial) { this.initial = new HashSet<>(initial); }

        public synchronized boolean record(DiscoveredSource candidate) {
            if (sealed || candidate == null || candidate.isZip || confirmed.containsKey(candidate.path)) return false;
            confirmed.put(candidate.path, candidate);
            if (!initial.contains(candidate.path)) added++;
            pending.addLast(candidate);
            return true;
        }

        public synchronized List<DiscoveredSource> take(int max) {
            int n = Math.max(0, Math.min(max, pending.size()));
            List<DiscoveredSource> batch = new ArrayList<>(n);
            for (int i = 0; i < n; i++) batch.add(pending.removeFirst());
            return batch;
        }

        public synchronized List<DiscoveredSource> sealAndSnapshot() {
            sealed = true;
            pending.clear();
            return new ArrayList<>(confirmed.values());
        }

        public synchronized Counts counts() { return new Counts(confirmed.size(), added); }
    }

    /** Publish the sealed list immediately; save only the confirmed paths on a different worker. */
    public static void rememberStopped(Path currentGame, List<DiscoveredSource> verified,
                                       Consumer<Boolean> completedSuccessfully) {
        Path game = currentGame.toAbsolutePath().normalize();
        Set<Path> paths = new LinkedHashSet<>();
        for (DiscoveredSource source : verified) {
            if (!source.isZip && !source.path.equals(game)) paths.add(source.path);
        }
        if (!paths.isEmpty()) StoppedScanSaves.submit(game, paths, completedSuccessfully);
    }

    public static final class Result {
        public final List<DiscoveredSource> sources;
        public final boolean limited;
        public final boolean folderUnavailable, saveFailed, cacheUnusable;
        public final long checkedDirectories, skipped, excluded, links, unreadable;
        public final int unavailableDisks, completedDisks, totalDisks;

        Result(List<DiscoveredSource> sources, boolean limited, boolean folderUnavailable,
                       long checkedDirectories, long skipped, boolean saveFailed, boolean cacheUnusable) {
            this(sources, limited, folderUnavailable, checkedDirectories, skipped, saveFailed, cacheUnusable,
                0, 0, 0, 0, 0, 0);
        }

        private Result(List<DiscoveredSource> sources, boolean limited, boolean folderUnavailable,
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
        return new InstanceSearch(currentGame, folder != null).find(folder);
    }

    /** Lists drive choices without walking their contents or reading the cache. */
    public static List<Path> fixedDisks() throws IOException {
        return LocalScanVolumes.fixedRoots();
    }

    public static Result quick(Path currentGame) {
        MigrationProgress.checkCancelled();
        Result fresh = find(currentGame, null);
        Map<Path, DiscoveredSource> combined = new LinkedHashMap<>();
        for (DiscoveredSource source : fresh.sources) combined.put(source.path, source);
        // Recheck the saved path hints separately. Only a match from this same refresh can
        // supply an already fresh validation; a stored path is never evidence by itself.
        Result remembered = recall(currentGame, combined);
        for (DiscoveredSource source : remembered.sources) combined.putIfAbsent(source.path, source);
        return new Result(new ArrayList<>(combined.values()), fresh.limited || remembered.limited,
            remembered.folderUnavailable, fresh.checkedDirectories + remembered.checkedDirectories,
            remembered.skipped, remembered.saveFailed, remembered.cacheUnusable);
    }

    /** Checks only persisted paths; the quick source page also runs its separate launcher pass. */
    public static Result recall(Path currentGame) {
        return recall(currentGame, Collections.emptyMap());
    }

    private static Result recall(Path currentGame, Map<Path, DiscoveredSource> alreadyChecked) {
        Set<Path> records = new LinkedHashSet<>(StoppedScanSaves.pending(currentGame.toAbsolutePath().normalize()));
        KnownClients.Snapshot old = KnownClients.load(currentGame);
        records.addAll(old.paths);
        Map<Path, DiscoveredSource> verified = new LinkedHashMap<>();
        Set<Path> missing = new LinkedHashSet<>();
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
            DiscoveredSource known = alreadyChecked.get(path);
            if (known != null) { verified.putIfAbsent(known.path, known); continue; }
            if (System.nanoTime() - began >= RECHECK_NANOS) { limited = true; break; }
            if (local != null && !within(path, local)) { skipped++; hasUnavailablePath = true; continue; }
            checked++;
            PathState state = pathState(path);
            if (state == PathState.UNAVAILABLE) hasUnavailablePath = true;
            else if (state == PathState.MISSING) missing.add(path);
            DiscoveredSource client = state == PathState.PRESENT ? verifyPresent(currentGame, path) : null;
            if (client == null) skipped++;
            else verified.putIfAbsent(client.path, client);
        }
        boolean saveFailed = false;
        if (!missing.isEmpty()) {
            missing.removeIf(path -> pathState(path) != PathState.MISSING);
            MigrationProgress.checkCancelled();
            try { KnownClients.prune(currentGame, missing); }
            catch (IOException | SecurityException e) { saveFailed = true; }
        }
        return new Result(new ArrayList<>(verified.values()), limited, hasUnavailablePath, checked, skipped, saveFailed, !old.writable);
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
        Map<Path, DiscoveredSource> combined = new LinkedHashMap<>();
        Consumer<DiscoveredSource> accept = source -> {
            if (!within(source.path, walkable) || combined.containsKey(source.path)) return;
            if (live == null || live.record(source)) combined.put(source.path, source);
        };
        Map<Path, DiscoveredSource> walkedDonors = new LinkedHashMap<>();
        Set<Path> availableScopes = new LinkedHashSet<>();
        long checked = 0, excluded = 0, links = 0, unreadable = 0;
        int unavailableDrives = total - walkable.size(), processed = unavailableDrives, completed = 0;
        boolean unavailable = true;

        // An explicit scan starts at every selected root. Previously saved paths do not
        // feed shortcuts, bypass folder exclusions, or appear as hits before the walk.
        for (Path root : walkable) {
            MigrationProgress.checkCancelled();
            final long prior = checked;
            final int finishedBefore = completed, processedBefore = processed;
            report(progress, ScanPhase.WALK, root, processedBefore, finishedBefore, total, prior, combined.size());
            InstanceSearch scan = new InstanceSearch(game, true, true, progress == null ? null : partial ->
                report(progress, ScanPhase.WALK, root, processedBefore, finishedBefore, total,
                    prior + partial.probes, combined.size()));
            scan.onCandidate = accept;
            Result single = scan.find(root);
            checked += single.checkedDirectories;
            excluded += scan.excludedCount;
            links += scan.linkCount;
            unreadable += scan.unreadableCount;
            if (single.folderUnavailable) unavailableDrives++;
            else availableScopes.add(root);
            if (!single.limited && !single.folderUnavailable) completed++;
            processed++;
            unavailable &= single.folderUnavailable;
            for (DiscoveredSource candidate : single.sources) {
                if (combined.containsKey(candidate.path)) walkedDonors.putIfAbsent(candidate.path, candidate);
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
            for (DiscoveredSource donor : walkedDonors.values()) {
                MigrationProgress.checkCancelled();
                for (Path path : KnownClients.load(donor.path).paths) {
                    MigrationProgress.checkCancelled();
                    if (!within(path, availableScopes) || combined.containsKey(path) || !recent.add(path)) continue;
                    if (recent.size() > BORROW_RECENT_PATHS) {
                        Iterator<Path> retained = recent.iterator();
                        retained.next();
                        retained.remove();
                    }
                    checked++;
                    DiscoveredSource client = pathState(path) == PathState.PRESENT
                        ? verifyPresent(game, path, true) : null;
                    if (client != null) accept.accept(client);
                    if (checked % 32 == 0) report(progress, ScanPhase.BORROW, null, processed, completed, total, checked, combined.size());
                }
            }
        }
        MigrationProgress.checkCancelled();

        boolean saveFailed = false, cacheUnusable = !old.writable;
        if (!unavailable) {
            Set<Path> missing = new LinkedHashSet<>();
            // Check physical existence only within selected, accessible scopes. An inaccessible
            // disk or an existing folder that fails identity verification keeps its hint.
            for (Path path : old.paths) {
                MigrationProgress.checkCancelled();
                if (within(path, availableScopes) && pathState(path) == PathState.MISSING) missing.add(path);
            }
            if (!combined.isEmpty() || !missing.isEmpty() || cacheUnusable) {
                report(progress, ScanPhase.SAVE, null, processed, completed, total, checked, combined.size());
                missing.removeIf(path -> pathState(path) != PathState.MISSING);
                MigrationProgress.checkCancelled();
                try {
                    KnownClients.merge(game, combined.keySet(), missing);
                    cacheUnusable = false;
                } catch (IOException | SecurityException e) { saveFailed = true; }
            }
        }
        MigrationProgress.checkCancelled();
        return new Result(new ArrayList<>(combined.values()), unavailableDrives > 0, unavailable, checked,
            excluded + links + unreadable + unavailableDrives, saveFailed, cacheUnusable,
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
        if (!InstanceSearch.directory(step) || !Files.isReadable(step)) return PathState.UNAVAILABLE;
        for (Path name : path) {
            MigrationProgress.checkCancelled();
            step = step.resolve(name);
            if (name.toString().toLowerCase(Locale.ROOT).startsWith("onedrive")) return PathState.UNAVAILABLE;
            try {
                BasicFileAttributes a = Files.readAttributes(step, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!a.isDirectory() || a.isOther() || a.isSymbolicLink()) return PathState.UNAVAILABLE;
            } catch (NoSuchFileException missing) {
                return InstanceSearch.directory(path.getRoot()) && Files.isReadable(path.getRoot()) ? PathState.MISSING : PathState.UNAVAILABLE;
            } catch (IOException | SecurityException unavailable) {
                return PathState.UNAVAILABLE;
            }
        }
        return PathState.PRESENT;
    }

    private static DiscoveredSource verifyPresent(Path game, Path path) {
        return verifyPresent(game, path, false);
    }

    private static DiscoveredSource verifyPresent(Path game, Path path, boolean full) {
        InstanceSearch probe = new InstanceSearch(game, false, full, null);
        probe.candidate(path);
        return probe.found.isEmpty() ? null : probe.found.get(0);
    }

}
