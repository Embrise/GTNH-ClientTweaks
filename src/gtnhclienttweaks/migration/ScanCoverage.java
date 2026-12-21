package gtnhclienttweaks.migration;

import gtnhclienttweaks.migration.MigrationItem.Category;
import java.util.*;

/** Observations are separate from selectable items. Absence alone never proves a successful check. */
public final class ScanCoverage {
    public enum Status { NONE, NO_KEYS, DEFAULTS, BASELINE, READ, PARSE, AVAILABLE, SAME, SKIPPED }

    private final Map<Category,Status> states = new EnumMap<>(Category.class);
    private final Map<String,Status> matching = new LinkedHashMap<>();
    private final Map<String,Status> problems = new LinkedHashMap<>();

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
            if (status(item.category) != Status.AVAILABLE
                    && (status != Status.SAME || status(item.category) != Status.SKIPPED)) record(item.category, status);
        }
    }
}
