package gtnhclienttweaks.migration.model;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** A whole selection or explicit nonempty field membership, never both and never a stale risk. */
final class ItemSelection {
    private sealed interface Choice permits Whole, Fields {}
    private record Whole(boolean selected, MigrationItem.Risk accepted) implements Choice {}
    private record Fields(Map<String, Set<String>> membership) implements Choice {}

    private Choice choice = new Whole(false, null);

    boolean selected() { return choice instanceof Fields || choice instanceof Whole w && w.selected(); }
    boolean partial() { return choice instanceof Fields; }
    void choose(boolean enabled) { choice = new Whole(enabled, null); }
    void accept(MigrationItem.Risk risk) { choice = new Whole(true, risk); }
    boolean approved(MigrationItem.Risk risk) {
        return risk == null || choice instanceof Whole w && w.accepted() == risk;
    }

    boolean includes(String path, String key) {
        if (choice instanceof Whole w) return w.selected();
        Set<String> chosen = ((Fields) choice).membership().get(path);
        return chosen != null && chosen.contains(key);
    }

    int count(String path, int total) {
        if (choice instanceof Whole w) return w.selected() ? total : 0;
        Set<String> chosen = ((Fields) choice).membership().get(path);
        return chosen == null ? 0 : chosen.size();
    }

    void toggle(String path, String key, Map<String, SettingsReview.FilePreview> previews) {
        SettingsReview.FilePreview preview = previews.get(path);
        if (preview == null || preview.changes.isEmpty() || key != null && !preview.changes.containsKey(key)) return;
        Map<String, Set<String>> fields = expand(previews);
        Set<String> chosen = fields.computeIfAbsent(path, ignored -> new HashSet<>());
        if (key == null) {
            Set<String> ordinary = ordinary(preview);
            if (chosen.containsAll(ordinary)) chosen.removeAll(ordinary);
            else chosen.addAll(ordinary);
        } else if (!chosen.remove(key)) chosen.add(key);
        normalize(fields, previews);
    }

    void chooseOrdinary(boolean enabled, Map<String, SettingsReview.FilePreview> previews) {
        Map<String, Set<String>> fields = expand(previews);
        previews.forEach((path, preview) -> {
            Set<String> chosen = fields.computeIfAbsent(path, ignored -> new HashSet<>());
            Set<String> ordinary = ordinary(preview);
            if (enabled) chosen.addAll(ordinary);
            else chosen.removeAll(ordinary);
        });
        normalize(fields, previews);
    }

    private static Set<String> ordinary(SettingsReview.FilePreview preview) {
        Set<String> keys = new HashSet<>(preview.changes.keySet());
        keys.removeAll(preview.changedDefaults.keySet());
        return keys;
    }

    private Map<String, Set<String>> expand(Map<String, SettingsReview.FilePreview> previews) {
        if (choice instanceof Fields f) return f.membership();
        Map<String, Set<String>> fields = new HashMap<>();
        if (selected()) previews.forEach((path, preview) -> {
            if (!preview.changes.isEmpty()) fields.put(path, new HashSet<>(preview.changes.keySet()));
        });
        return fields;
    }

    private void normalize(Map<String, Set<String>> fields, Map<String, SettingsReview.FilePreview> previews) {
        fields.values().removeIf(Set::isEmpty);
        if (fields.isEmpty()) choice = new Whole(false, null);
        else if (previews.entrySet().stream().allMatch(e ->
                fields.getOrDefault(e.getKey(), Set.of()).size() == e.getValue().changes.size()))
            choice = new Whole(true, null);
        else choice = new Fields(fields);
    }

    ItemSelection snapshot() {
        ItemSelection copy = new ItemSelection();
        if (choice instanceof Fields f) {
            Map<String, Set<String>> frozen = new HashMap<>();
            f.membership().forEach((path, chosen) -> frozen.put(path, Set.copyOf(chosen)));
            copy.choice = new Fields(Map.copyOf(frozen));
        } else copy.choice = choice;
        return copy;
    }
}