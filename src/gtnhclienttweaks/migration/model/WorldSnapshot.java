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
    final EnumSet<Companion> selected = EnumSet.of(Companion.MAP, Companion.PROSPECTING);

    public WorldSnapshot(String folder, String label, String id, long played, byte[] session,
                  Map<String, List<Long>> stamps, Map<String, Companion> parts) {
        this.folder = folder;
        this.root = "saves/" + folder;
        this.label = label;
        this.id = id;
        this.played = played;
        this.session = session;
        this.stamps = stamps;
        this.parts = parts;
    }

    // The file index is built once by WorldSave. Only companion choices change during review.
    WorldSnapshot snapshot() {
        WorldSnapshot copy = new WorldSnapshot(folder, label, id, played, session, stamps, parts);
        copy.selected.clear();
        copy.selected.addAll(selected);
        return copy;
    }

    public boolean sameSource(WorldSnapshot other) {
        return Arrays.equals(session, other.session) && stamps.equals(other.stamps)
            && id.equals(other.id) && label.equals(other.label) && played == other.played;
    }

    public Companion companion(String dir) { return parts.get(dir); }

    public List<String> roots() {
        List<String> roots = new ArrayList<>();
        for (Map.Entry<String, Companion> part : parts.entrySet())
            if (selected.contains(part.getValue())) roots.add(part.getKey());
        roots.add(root); // Publish level.dat and the entire save last.
        return roots;
    }

    public List<String> files(String dir) {
        List<String> files = new ArrayList<>();
        for (String path : stamps.keySet()) {
            if (path.startsWith(dir + "/") && !path.equalsIgnoreCase(root + "/session.lock")) files.add(path);
        }
        return files;
    }

    public List<String> payload() {
        List<String> result = new ArrayList<>();
        for (String dir : roots()) result.addAll(files(dir));
        return result;
    }
}
