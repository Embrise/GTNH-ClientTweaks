package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.migration.DataSource;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.pack.Inventory.Entry;
import java.nio.file.Path;
import java.util.*;

/** Read-only comparison. A hash match makes no claim about compatibility or dependencies. */
public final class ModCheck {
    public enum State {
        MISSING, DISABLED, UNKNOWN, VERSION, DIFFERENT, BUNDLED, SAME, SOURCE_DISABLED, TARGET_ONLY
    }

    public static final class Difference {
        public final State state;
        public final String id, before, after, sourceFile, targetFile;
        public final boolean replacement;

        Difference(State state, Entry src, Entry dst) {
            this.state = state;
            Entry ref = src != null ? src : dst;
            id = ref.ids.isEmpty() ? ref.name : String.join(", ", ref.ids.keySet());
            before = version(src);
            after = version(dst);
            replacement = ref.replacement || dst != null && dst.replacement;
            sourceFile = src == null ? "" : src.name;
            targetFile = dst == null ? "" : dst.name;
        }

        private static String version(Entry entry) {
            if (entry == null) return "-";
            return entry.ids.isEmpty() || entry.ids.containsValue("") ? "?" :
                String.join(", ", new LinkedHashSet<>(entry.ids.values()));
        }
    }

    public final List<Difference> differences = new ArrayList<>();
    public final boolean unavailable, incomplete, unknownPack;
    public int missing;

    private ModCheck(Inventory source, Inventory target) {
        unavailable = source == null;
        incomplete = !unavailable && (!source.complete || !target.complete);
        unknownPack = !unavailable && (source.version.isEmpty() || target.version.isEmpty());
        if (unavailable) return;
        for (Entry e : source.entries) {
            MigrationProgress.checkCancelled();
            if (e.bundled && unique(source, e)) continue;
            List<Entry> matches = matching(target, e);
            Entry other = matches.size() == 1 ? matches.get(0) : null;
            State state;
            if (e.ids.isEmpty() || !unique(source, e) || matches.size() > 1) state = State.UNKNOWN;
            else if (!e.enabled) state = State.SOURCE_DISABLED;
            else if (other == null) state = target.complete ? State.MISSING : State.UNKNOWN;
            else if (!other.ids.keySet().equals(e.ids.keySet())) state = State.UNKNOWN;
            else if (!other.enabled) state = State.DISABLED;
            else if (other.bundled) state = State.BUNDLED;
            else if (e.hash.equals(other.hash)) state = State.SAME;
            else if (!e.ids.containsValue("") && !other.ids.containsValue("") && !e.ids.equals(other.ids))
                state = State.VERSION;
            else state = State.DIFFERENT;
            if (state == State.MISSING || state == State.DISABLED) missing++;
            differences.add(new Difference(state, e, other));
        }
        for (Entry e : target.entries) {
            MigrationProgress.checkCancelled();
            if (e.bundled) continue;
            List<Entry> from = matching(source, e);
            if (!from.isEmpty()) {
                // A target-side override must remain visible even if the source was pristine.
                if (from.size() == 1 && from.get(0).bundled)
                    differences.add(new Difference(State.UNKNOWN, from.get(0), e));
                continue;
            }
            // ZIPs deliberately omit unmodified official entries.
            if (!Collections.disjoint(source.officialIds, e.ids.keySet())) {
                differences.add(new Difference(State.UNKNOWN, null, e));
                continue;
            }
            boolean certain = source.complete && unique(target, e) && !e.ids.isEmpty() && e.enabled;
            differences.add(new Difference(certain ? State.TARGET_ONLY : State.UNKNOWN, null, e));
        }
        differences.sort(Comparator.comparing((Difference d) -> d.state).thenComparing(d -> d.id));
    }

    private static boolean unique(Inventory inventory, Entry e) {
        return matching(inventory, e).size() == 1;
    }

    private static List<Entry> matching(Inventory inventory, Entry e) {
        List<Entry> matches = new ArrayList<>();
        for (Entry candidate : inventory.entries) {
            if (candidate == e || (!e.hash.isEmpty() && e.hash.equals(candidate.hash))
                    || !Collections.disjoint(candidate.ids.keySet(), e.ids.keySet())) matches.add(candidate);
        }
        return matches;
    }

    public static ModCheck compare(DataSource src, Path source, Path target, String version) {
        Inventory old = src instanceof DataSource.ZipDataSource
            ? Inventory.fromManifest(src.modpackVersion(), src.modSnapshot())
            : Inventory.scan(source, src.modpackVersion());
        return new ModCheck(old, old == null ? null : Inventory.scan(target, version));
    }

    public static Map<String,Object> snapshot(Path source, String version) {
        return Inventory.scan(source, version).manifest();
    }
}
