package gtnhclienttweaks.migration.model;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** A choice belongs to one item. Bulk actions always clear explicit risk consent. */
final class ItemSelection {
    private boolean selected;
    private MigrationItem.Risk acceptedRisk;
    // Null means the entire category. Identical keys in different files are independent.
    private Map<String, Set<String>> keys;

    boolean selected() { return selected; }

    void choose(boolean enabled) {
        keys = null;
        acceptedRisk = null;
        selected = enabled;
    }

    void accept(MigrationItem.Risk risk) {
        choose(true);
        acceptedRisk = risk;
    }

    boolean approved(MigrationItem.Risk risk) {
        return risk == null || risk == acceptedRisk;
    }

    boolean includes(String path, String key) {
        return selected && (keys == null || (keys.containsKey(path) && keys.get(path).contains(key)));
    }

    void toggle(String path, String key, Map<String, MigrationItem.FilePreview> previews) {
        MigrationItem.FilePreview file = previews.get(path);
        if (file == null || file.changes.isEmpty() || (key != null && !file.changes.containsKey(key))) return;
        expand(previews);
        Set<String> chosen = keys.computeIfAbsent(path, ignored -> new HashSet<>());
        if (key == null) {
            Set<String> ordinary = new HashSet<>(file.changes.keySet());
            ordinary.removeAll(file.legacyDefaults.keySet());
            if (chosen.containsAll(ordinary)) chosen.removeAll(ordinary);
            else chosen.addAll(ordinary);
        } else if (!chosen.remove(key)) chosen.add(key);
        normalize(previews);
    }

    private void expand(Map<String, MigrationItem.FilePreview> previews) {
        if (keys != null) return;
        keys = new HashMap<>();
        if (selected) previews.forEach((name, preview) -> {
            if (!preview.changes.isEmpty()) keys.put(name, new HashSet<>(preview.changes.keySet()));
        });
    }

    void chooseOrdinary(boolean enabled, Map<String, MigrationItem.FilePreview> previews, boolean resetLegacy) {
        expand(previews);
        for (Map.Entry<String, MigrationItem.FilePreview> entry : previews.entrySet()) {
            MigrationItem.FilePreview file = entry.getValue();
            Set<String> chosen = keys.computeIfAbsent(entry.getKey(), ignored -> new HashSet<>());
            if (resetLegacy) chosen.clear();
            Set<String> ordinary = new HashSet<>(file.changes.keySet());
            ordinary.removeAll(file.legacyDefaults.keySet());
            if (enabled) chosen.addAll(ordinary);
            else chosen.removeAll(ordinary);
        }
        normalize(previews);
    }

    private void normalize(Map<String, MigrationItem.FilePreview> previews) {
        keys.values().removeIf(Set::isEmpty);
        selected = !keys.isEmpty();
        if (!selected || previews.entrySet().stream().allMatch(e ->
                count(e.getKey(), 0) == e.getValue().changes.size())) keys = null;
    }

    boolean partial() { return keys != null; }

    int count(String path, int total) {
        if (!selected || keys == null) return selected ? total : 0;
        return keys.containsKey(path) ? keys.get(path).size() : 0;
    }

    ItemSelection snapshot() {
        ItemSelection copy = new ItemSelection();
        copy.selected = selected;
        copy.acceptedRisk = acceptedRisk;
        if (keys != null) {
            copy.keys = new HashMap<>();
            keys.forEach((path, chosen) -> copy.keys.put(path, new HashSet<>(chosen)));
        }
        return copy;
    }
}
