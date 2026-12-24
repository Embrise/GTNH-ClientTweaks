package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import java.util.*;

/** Observations are separate from selectable items. Absence alone never proves a successful check. */
public final class ScanCoverage {
    public enum Status { NONE, NO_KEYS, DEFAULTS, BASELINE, READ, PARSE, INVALID, WORLD_READ, AVAILABLE, SAME, SKIPPED }

    // Category-only facts (e.g. missing official baseline) and actual per-path observations are independent.
    private final Map<Category, Status> states = new EnumMap<>(Category.class);
    private final Map<Category, Map<String, Status>> observations = new EnumMap<>(Category.class);

    private static boolean failure(Status status) {
        return status == Status.READ || status == Status.PARSE || status == Status.INVALID
            || status == Status.WORLD_READ || status == Status.BASELINE || status == Status.SKIPPED;
    }

    private static int pathPriority(Status status) {
        if (failure(status)) return status == Status.SKIPPED ? 5 : 6;
        if (status == Status.AVAILABLE) return 4;
        if (status == Status.SAME) return 3;
        if (status == Status.DEFAULTS) return 2;
        if (status == Status.NO_KEYS) return 1;
        return 0;
    }

    // One successful sibling keeps its category available, without discarding its other observations.
    private static int categoryPriority(Status status) {
        return status == Status.AVAILABLE ? 7 : pathPriority(status);
    }

    private void observe(Category category, String path, Status status) {
        Map<String, Status> files = observations.computeIfAbsent(category, key -> new LinkedHashMap<>());
        Status previous = files.getOrDefault(path, Status.NONE);
        // Never turn a failed path into a successful comparison; keep specific failures over a generic skip.
        if (pathPriority(status) > pathPriority(previous)) files.put(path, status);
    }

    public void fileError(Category category, String path, Status status) {
        if (!failure(status)) throw new IllegalArgumentException("Not a file failure: " + status);
        observe(category, path, status);
    }

    private Map<String, Status> observed(Category category, boolean errors) {
        Map<String, Status> result = new LinkedHashMap<>();
        observations.getOrDefault(category, Collections.emptyMap()).forEach((path, status) -> {
            if (errors ? failure(status) : status == Status.SAME) result.put(path, status);
        });
        return Collections.unmodifiableMap(result);
    }

    public Map<String, Status> fileErrors(Category category) { return observed(category, true); }

    public Map<String, Status> matching(Category category) { return observed(category, false); }

    public boolean selectable(MigrationItem item) {
        if (item.empty) return false;
        if (item.category == Category.CUSTOM_CFG) return !item.ruleChanges().isEmpty();
        // Category diagnostics do not invalidate successfully previewed sibling files.
        return !item.category.personal() || item.filePreviews.values().stream().anyMatch(p -> !p.changes.isEmpty());
    }

    public void record(Category category, Status status) {
        if (categoryPriority(status) > categoryPriority(states.getOrDefault(category, Status.NONE)))
            states.put(category, status);
    }

    public Status status(Category category) {
        Status strongest = states.getOrDefault(category, Status.NONE);
        for (Status observation : observations.getOrDefault(category, Collections.emptyMap()).values())
            if (categoryPriority(observation) > categoryPriority(strongest)) strongest = observation;
        return strongest;
    }

    public void summarize(List<MigrationItem> items, boolean exporting) {
        for (MigrationItem item : items) {
            if (item.empty) continue;
            Category category = item.category;
            if (!category.personal() && category != Category.CUSTOM_CFG) {
                record(category, Status.AVAILABLE);
                continue;
            }
            for (String path : item.files) {
                MigrationItem.FilePreview preview = item.filePreviews.get(path);
                if (preview == null) fileError(category, path, Status.SKIPPED);
                else if (!preview.changes.isEmpty()) observe(category, path, Status.AVAILABLE);
                else if (preview.skipped > 0) fileError(category, path, Status.SKIPPED);
                else if (!exporting && preview.same > 0) observe(category, path, Status.SAME);
                else observe(category, path, Status.NO_KEYS);
            }
        }
    }
}
