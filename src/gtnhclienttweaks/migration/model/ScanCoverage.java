package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import java.util.*;

/** Observations are separate from selectable items. Absence alone never proves a successful check. */
public final class ScanCoverage {
    public enum Status { NONE, NO_KEYS, DEFAULTS, BASELINE, READ, PARSE, INVALID, WORLD_READ, AVAILABLE, SAME, SKIPPED }

    private final Map<Category,Status> states = new EnumMap<>(Category.class);
    private final Map<String,Status> matching = new LinkedHashMap<>();
    private final Map<String,Status> problems = new LinkedHashMap<>();

    private final Map<Category, Map<String, Status>> fileErrors = new EnumMap<>(Category.class);

    public void fileError(Category category, String path, Status status) {
        fileErrors.computeIfAbsent(category, key -> new LinkedHashMap<>()).put(path, status);
        record(category, status);
    }

    public Map<String, Status> fileErrors(Category category) {
        return Collections.unmodifiableMap(fileErrors.getOrDefault(category, Collections.emptyMap()));
    }

    public boolean selectable(MigrationItem item) {
        if (item.empty) return false;
        if (item.category == Category.CUSTOM_CFG) return !item.ruleChanges().isEmpty();
        // Category diagnostics do not invalidate successfully previewed sibling files.
        return !item.category.personal() || item.filePreviews.values().stream().anyMatch(p -> !p.changes.isEmpty());
    }

    public void record(Category category, Status status) {
        states.put(category, status);
    }

    public void problem(String path, Status status) {
        problems.put(path, status);
    }

    public Map<String,Status> problems() {
        return Collections.unmodifiableMap(problems);
    }

    public Map<String,Status> matching() {
        return Collections.unmodifiableMap(matching);
    }

    public Status status(Category category) {
        return states.getOrDefault(category, Status.NONE);
    }

    public void summarize(List<MigrationItem> items, boolean exporting) {
        for (MigrationItem item : items) {
            if (item.empty) continue;
            Status status = Status.AVAILABLE;
            if (!exporting && (item.category.personal() || item.category == Category.CUSTOM_CFG)) {
                if (item.filePreviews.size() < item.files.size()) status = Status.SKIPPED;
                else if (item.filePreviews.values().stream().allMatch(p -> p.changes.isEmpty())) {
                    status = item.filePreviews.values().stream().anyMatch(p -> p.skipped > 0)
                        ? Status.SKIPPED : Status.SAME;
                }
            }
            if (item.category == Category.CUSTOM_CFG) {
                if (status == Status.SAME) matching.put(item.sourceRelDir, status);
                if (status == Status.SKIPPED) problem(item.sourceRelDir, status);
            }
            if (status != Status.AVAILABLE && fileErrors.containsKey(item.category)) continue;
            if (status(item.category) != Status.AVAILABLE
                    && (status != Status.SAME || status(item.category) != Status.SKIPPED)) record(item.category, status);
        }
    }
}
