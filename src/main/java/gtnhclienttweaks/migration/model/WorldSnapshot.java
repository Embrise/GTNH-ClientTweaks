package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Companion;
import java.util.*;

/** File stamps and selected native companion directories for one world. */
public final class WorldSnapshot {
    public final String folder, root, label, id;
    public final long played;
    private final byte[] session;
    final Map<String, List<Long>> stamps;
    final Map<String, Companion> parts;
    private final Map<String, List<String>> rootFiles;
    private final Map<String, Long> rootBytes;
    final EnumSet<Companion> selected = EnumSet.of(Companion.MAP, Companion.PROSPECTING);

    public WorldSnapshot(String folder, String label, String id, long played, byte[] session,
                  Map<String, List<Long>> stamps, Map<String, Companion> parts) {
        this.folder = folder;
        this.root = "saves/" + folder;
        this.label = label;
        this.id = id;
        this.played = played;
        this.session = session == null ? null : session.clone();
        Map<String, List<Long>> frozenStamps = new LinkedHashMap<>();
        stamps.forEach((path, stamp) -> frozenStamps.put(path, Collections.unmodifiableList(new ArrayList<>(stamp))));
        this.stamps = Collections.unmodifiableMap(frozenStamps);
        this.parts = Collections.unmodifiableMap(new LinkedHashMap<>(parts));
        Map<String, List<String>> files = new LinkedHashMap<>();
        Map<String, Long> bytes = new LinkedHashMap<>();
        for (String dir : this.parts.keySet()) { files.put(dir, new ArrayList<>()); bytes.put(dir, 0L); }
        files.put(root, new ArrayList<>()); bytes.put(root, 0L);
        // Index each observed file once by its actual ancestor roots, not once for every
        // linked player directory. Preserve original stamp order within every native root.
        String sessionLock = root + "/session.lock";
        for (Map.Entry<String, List<Long>> entry : this.stamps.entrySet()) {
            String path = entry.getKey();
            if (path.equalsIgnoreCase(sessionLock)) continue;
            for (int slash = path.lastIndexOf('/'); slash >= 0; slash = path.lastIndexOf('/', slash - 1)) {
                String dir = path.substring(0, slash);
                List<String> group = files.get(dir);
                if (group == null) continue;
                group.add(path);
                bytes.put(dir, bytes.get(dir) + entry.getValue().get(0));
            }
        }
        files.replaceAll((dir, paths) -> Collections.unmodifiableList(paths));
        rootFiles = Collections.unmodifiableMap(files);
        rootBytes = Collections.unmodifiableMap(bytes);
    }

    // Only choices change during review. A frozen plan shares the immutable observation/index.
    private WorldSnapshot(WorldSnapshot source) {
        folder = source.folder; root = source.root; label = source.label; id = source.id; played = source.played;
        session = source.session; stamps = source.stamps; parts = source.parts;
        rootFiles = source.rootFiles; rootBytes = source.rootBytes;
        selected.clear(); selected.addAll(source.selected);
    }

    WorldSnapshot snapshot() { return new WorldSnapshot(this); }

    public boolean sameSource(WorldSnapshot other) {
        return Arrays.equals(session, other.session) && stamps.equals(other.stamps)
            && id.equals(other.id) && label.equals(other.label) && played == other.played;
    }

    public Companion companion(String dir) { return parts.get(dir); }
    public List<Long> fileStamp(String path) { return stamps.get(path); }

    public List<String> roots() {
        List<String> roots = new ArrayList<>();
        for (Map.Entry<String, Companion> part : parts.entrySet())
            if (selected.contains(part.getValue())) roots.add(part.getKey());
        roots.add(root); // Publish level.dat and the entire save last.
        return roots;
    }

    public List<String> files(String dir) {
        List<String> indexed = rootFiles.get(dir);
        if (indexed != null) return indexed;
        // The real copy path uses only native roots; keep arbitrary subdirectory lookups
        // compatible without repeatedly scanning the stamp map for linked roots.
        List<String> files = new ArrayList<>();
        for (String path : stamps.keySet()) {
            if (path.startsWith(dir + "/") && !path.equalsIgnoreCase(root + "/session.lock")) files.add(path);
        }
        return files;
    }

    public int payloadSize() {
        int size = 0;
        for (String dir : roots()) size += rootFiles.get(dir).size();
        return size;
    }

    public long payloadBytes() {
        long bytes = 0;
        for (String dir : roots()) bytes += rootBytes.get(dir);
        return bytes;
    }

    public List<String> payload() {
        List<String> result = new ArrayList<>(payloadSize());
        for (String dir : roots()) result.addAll(files(dir));
        return result;
    }
}
