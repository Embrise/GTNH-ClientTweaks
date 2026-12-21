package gtnhclienttweaks.migration.model;

import java.util.HashSet;
import java.util.Set;

/** A choice belongs to one item. Bulk actions always clear explicit risk consent. */
final class ItemSelection {
    private boolean selected;
    private String acceptedRisk;
    // Null means the whole file. A partial selection is a positive key allowlist.
    private Set<String> rules;

    boolean selected() { return selected; }

    void choose(boolean enabled) {
        rules = null;
        acceptedRisk = null;
        selected = enabled;
    }

    void accept(String warning) {
        choose(true);
        acceptedRisk = warning;
    }

    boolean approved(String warning) {
        return warning == null || warning.equals(acceptedRisk);
    }

    boolean includes(String key) {
        return selected && (rules == null || rules.contains(key));
    }

    void toggle(String key, Set<String> available) {
        if (!available.contains(key)) return;
        if (rules == null) rules = selected ? new HashSet<>(available) : new HashSet<>();
        if (!rules.remove(key)) rules.add(key);
        selected = !rules.isEmpty();
    }

    int count(int total) {
        return !selected ? 0 : rules == null ? total : rules.size();
    }

    ItemSelection snapshot() {
        ItemSelection copy = new ItemSelection();
        copy.selected = selected;
        copy.acceptedRisk = acceptedRisk;
        if (rules != null) copy.rules = new HashSet<>(rules);
        return copy;
    }
}
