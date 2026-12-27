package gtnhclienttweaks.migration.pack;

import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.pack.Inventory.Entry;
import gtnhclienttweaks.migration.source.DataSource;
import java.nio.file.Path;
import java.util.*;

/** Read-only comparison. A hash match makes no claim about compatibility or dependencies. */
public final class ModCheck {
    public enum State {
        MISSING, DISABLED, UNKNOWN, VERSION, DIFFERENT, BUNDLED, SAME, SOURCE_DISABLED, TARGET_ONLY, TARGET_ONLY_DISABLED
    }

    public static final class Difference {
        public final State state;
        public final String id, name, before, after, sourceFile, targetFile;
        public final boolean replacement;
        public final List<JarMetadata.Declaration> sourceMetadata, targetMetadata;

        Difference(State state, Entry src, Entry dst) {
            this.state = state;
            Entry ref = src != null ? src : dst;
            id = ref.ids.isEmpty() ? ref.name : String.join(", ", ref.ids.keySet());
            String rawName = src != null && !src.displayName.isEmpty() ? src.displayName
                : (dst != null ? dst.displayName : "");
            name = rawName.equalsIgnoreCase(id) ? "" : rawName;
            before = version(src);
            after = version(dst);
            replacement = ref.replacement || dst != null && dst.replacement;
            sourceFile = src == null ? "" : src.name;
            targetFile = dst == null ? "" : dst.name;
            sourceMetadata = declarations(src);
            targetMetadata = declarations(dst);
        }

        public boolean needsReview() {
            return state == State.MISSING || state == State.DISABLED || state == State.UNKNOWN
                || state == State.VERSION || state == State.DIFFERENT || replacement;
        }

        public String label() {
            return name.isEmpty() ? id : name;
        }

        private static List<JarMetadata.Declaration> declarations(Entry entry) {
            if (entry == null || entry.declarations.isEmpty()) return Collections.emptyList();
            return Collections.unmodifiableList(new ArrayList<>(entry.declarations.values()));
        }

        private static String version(Entry entry) {
            if (entry == null) return "-";
            return entry.ids.isEmpty() || entry.ids.containsValue("") ? "?" :
                String.join(", ", new LinkedHashSet<>(entry.ids.values()));
        }
    }

    public final List<Difference> differences = new ArrayList<>();
    public final boolean unavailable, incomplete, unknownPack, manifestOnly;
    public int missing, unconfirmed;

    private final List<String> inventory;

    private static void record(List<String> rows, String side, Inventory inv) {
        if (inv == null) return;
        rows.add(side + inv.version + ":" + inv.complete);
        for (Entry e : inv.entries) {
            rows.add(side + e.enabled + ":" + e.hash + ":" + e.name + ":" + e.ids);
        }
    }

    public boolean requiresWorldConfirmation() {
        return unavailable || incomplete || missing > 0 || unconfirmed > 0;
    }

    public boolean needsReview() {
        return requiresWorldConfirmation() || unknownPack || differences.stream().anyMatch(Difference::needsReview);
    }

    public boolean sameInventory(ModCheck other) {
        return other != null && inventory.equals(other.inventory);
    }

    private ModCheck(Inventory source, Inventory target, boolean archive) {
        inventory = new ArrayList<>();
        record(inventory, "src:", source);
        record(inventory, "dst:", target);
        Collections.sort(inventory);
        unavailable = source == null;
        unknownPack = !unavailable && (source.version.isEmpty() || target.version.isEmpty());
        // A v1 manifest can omit bundled JARs. Without both catalogs, absence from
        // the ZIP cannot establish that a file exists only on the target.
        manifestOnly = archive && unknownPack;
        incomplete = manifestOnly || !unavailable && (!source.complete || !target.complete);
        if (unavailable) return;
        for (Entry e : source.entries) {
            MigrationProgress.checkCancelled();
            if (e.bundled && unique(source, e)) continue;
            List<Entry> matches = matching(target, e);
            Entry other = matches.size() == 1 ? matches.get(0) : null;
            State state;
            if (!unique(source, e) || matches.size() > 1) {
                state = State.UNKNOWN;
            } else if (other != null && !e.hash.isEmpty() && e.hash.equals(other.hash)
                    && e.ids.keySet().equals(other.ids.keySet())) {
                state = e.enabled == other.enabled ? State.SAME : e.enabled ? State.DISABLED : State.SOURCE_DISABLED;
            } else if (e.ids.isEmpty()) {
                state = State.UNKNOWN;
            } else if (!e.enabled) {
                state = State.SOURCE_DISABLED;
            } else if (other == null) {
                state = target.complete ? State.MISSING : State.UNKNOWN;
            } else if (!other.ids.keySet().equals(e.ids.keySet())) {
                state = State.UNKNOWN;
            } else if (!other.enabled) {
                state = State.DISABLED;
            } else if (other.bundled) {
                state = State.BUNDLED;
            } else if (!e.ids.containsValue("") && !other.ids.containsValue("") && !e.ids.equals(other.ids)) {
                state = State.VERSION;
            } else {
                state = State.DIFFERENT;
            }
            if (state == State.MISSING || state == State.DISABLED) missing++;
            else if (state == State.UNKNOWN && e.enabled) unconfirmed++;
            differences.add(new Difference(state, e, other));
        }
        if (!manifestOnly) compareTargetOnly(source, target);
        differences.sort(Comparator.comparing((Difference d) -> d.state).thenComparing(d -> d.id));
    }

    private void compareTargetOnly(Inventory source, Inventory target) {
        for (Entry e : target.entries) {
            MigrationProgress.checkCancelled();
            boolean singleTarget = unique(target, e);
            // Normal official upgrades remain hidden, but duplicate official IDs aren't normal.
            if (e.bundled && singleTarget) continue;
            List<Entry> from = matching(source, e);
            if (!from.isEmpty()) {
                // The source loop already handled non-original or ambiguous source entries.
                // It skipped only unique bundled entries, so check their target overrides here.
                List<Entry> untouched = new ArrayList<>();
                for (Entry candidate : from)
                    if (candidate.bundled && unique(source, candidate)) untouched.add(candidate);
                if (!untouched.isEmpty()) {
                    boolean sourceEnabled = untouched.stream().anyMatch(candidate -> candidate.enabled);
                    Entry bundled = from.size() == 1 ? from.get(0) : null;
                    boolean oneIdentity = singleTarget && bundled != null;
                    boolean exact = oneIdentity && bundled.ids.keySet().equals(e.ids.keySet());
                    recordOfficialOverride(e, bundled, sourceEnabled, oneIdentity, exact);
                }
                continue;
            }
            // ZIPs deliberately omit unmodified official entries. The catalog supplies
            // enabled identity sets, not proof that a target replacement is compatible.
            if (!Collections.disjoint(source.officialIds, e.ids.keySet())) {
                boolean sourceEnabled = !Collections.disjoint(source.enabledOfficialIds, e.ids.keySet());
                boolean exact = source.enabledOfficialIdentities.contains(e.ids.keySet());
                recordOfficialOverride(e, null, sourceEnabled, singleTarget, exact);
                continue;
            }
            // A genuinely unrelated target-only file remains informational.
            boolean certain = source.complete && target.complete && singleTarget && !e.ids.isEmpty()
                && e.ids.keySet().stream().allMatch(Inventory::validId);
            State state = !certain ? State.UNKNOWN : e.enabled ? State.TARGET_ONLY : State.TARGET_ONLY_DISABLED;
            differences.add(new Difference(state, null, e));
        }
    }

    private void recordOfficialOverride(Entry target, Entry source, boolean sourceEnabled,
                                        boolean singleIdentity, boolean exactIdentity) {
        State state;
        if (!sourceEnabled) state = target.enabled ? State.TARGET_ONLY : State.SOURCE_DISABLED;
        else if (!singleIdentity) state = State.UNKNOWN;
        else if (!target.enabled) state = State.DISABLED;
        else if (target.replacement && exactIdentity) state = State.DIFFERENT;
        else state = State.UNKNOWN;
        if (state == State.DISABLED) missing++;
        else if (state == State.UNKNOWN) unconfirmed++;
        differences.add(new Difference(state, source, target));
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
        return compare(src, source, target, version, null);
    }

    public static ModCheck compare(DataSource src, Path source, Path target, String version,
                                   MigrationItem.ProgressListener progress) {
        Inventory old;
        Inventory dst;
        boolean archive = src instanceof DataSource.ZipDataSource;
        if (archive) {
            old = Inventory.fromManifest(src.modpackVersion(), src.modSnapshot());
            if (old == null) return new ModCheck(null, null, true);
            Inventory.Listing dstFiles = Inventory.listFiles(target);
            dst = Inventory.scan(target, old.version.isEmpty() ? "" : version, dstFiles, progress, 0, dstFiles.files.size());
        } else {
            Inventory.Listing srcFiles = Inventory.listFiles(source);
            Inventory.Listing dstFiles = Inventory.listFiles(target);
            int total = srcFiles.files.size() + dstFiles.files.size();
            // A directory has the full inventory. With only one baseline, filtering one side
            // would turn identical official JARs into apparent overrides on the other side.
            boolean bothKnown = PackCatalog.hasVersion(src.modpackVersion()) && PackCatalog.hasVersion(version);
            old = Inventory.scan(source, bothKnown ? src.modpackVersion() : "", srcFiles, progress, 0, total);
            dst = Inventory.scan(target, bothKnown ? version : "", dstFiles, progress, srcFiles.files.size(), total);
        }
        return new ModCheck(old, dst, archive);
    }

    public static Map<String,Object> snapshot(Path source, String version) {
        return snapshot(source, version, null);
    }

    public static Map<String,Object> snapshot(Path source, String version,
                                              MigrationItem.ProgressListener progress) {
        Inventory.Listing files = Inventory.listFiles(source);
        return Inventory.scan(source, version, files, progress, 0, files.files.size()).manifest();
    }
}
