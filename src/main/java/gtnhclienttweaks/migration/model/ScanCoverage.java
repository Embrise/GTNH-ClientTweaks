package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import java.util.*;

/** Observations are separate from selectable items. Absence alone never proves a successful check. */
public final class ScanCoverage {
    public enum Status { NONE, NO_KEYS, DEFAULTS, BASELINE, READ, PARSE, INVALID, WORLD_READ, AVAILABLE, SAME, SKIPPED, SKIPPED_FIELDS }

    // Category-only facts (e.g. missing official baseline) and actual per-path observations are independent.
    private final Map<Category, Status> states = new EnumMap<>(Category.class);
    private final Map<Category, Map<String, Status>> observations = new EnumMap<>(Category.class);

    private final Map<Category, Map<String, SettingsReview.FilePreview>> readOnlySettings = new EnumMap<>(Category.class);

    /** Keep details for fully skipped objects removed from the selectable migration plan. */
    public void retainReadOnly(MigrationItem item) {
        if (!(item.data() instanceof MigrationData.Settings)) return;
        item.settings().comparisons().forEach((path, preview) -> {
            if (!failedPath(item.category, path) && (preview.same() > 0 || preview.skipped() > 0) && preview.changes.isEmpty())
                readOnlySettings.computeIfAbsent(item.category, ignored -> new LinkedHashMap<>()).put(path, preview.snapshot());
        });
    }

    public Map<String, SettingsReview.FilePreview> readOnlySettings(Category category) {
        return Collections.unmodifiableMap(readOnlySettings.getOrDefault(category, Collections.emptyMap()));
    }

    private static boolean failure(Status status) {
        return status == Status.READ || status == Status.PARSE || status == Status.INVALID
            || status == Status.WORLD_READ || status == Status.BASELINE || status == Status.SKIPPED;
    }

    private static int pathPriority(Status status) {
        if (failure(status)) return status == Status.SKIPPED ? 6 : 7;
        if (status == Status.AVAILABLE) return 5;
        if (status == Status.SKIPPED_FIELDS) return 4;
        if (status == Status.SAME) return 3;
        if (status == Status.DEFAULTS) return 2;
        if (status == Status.NO_KEYS) return 1;
        return 0;
    }

    // One successful sibling keeps its category available, without discarding its other observations.
    private static int categoryPriority(Status status) {
        return status == Status.AVAILABLE ? 8 : pathPriority(status);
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

    private boolean failedPath(Category category, String path) {
        return failure(observations.getOrDefault(category, Collections.emptyMap()).get(path));
    }

    public boolean selectable(MigrationItem item) {
        if (item.empty) return false;
        if (!(item.data() instanceof MigrationData.Settings)) return true;
        // A failed file is never a selectable preview, even if it still has a stale change record.
        // Diagnostics from another file or category don't invalidate valid siblings.
        for (String path : item.files()) {
            if (failedPath(item.category, path)) continue;
            if (item.category == Category.CUSTOM_CFG && !item.sourceRelDir.equals(path)) continue;
            SettingsReview.FilePreview preview = item.settings().comparisons().get(path);
            if (preview != null && !preview.changes.isEmpty()) return true;
        }
        return false;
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

    public Status status(Category... categories) {
        Status strongest = Status.NONE;
        for (Category cat : categories) {
            Status state = status(cat);
            if (categoryPriority(state) > categoryPriority(strongest)) strongest = state;
        }
        return strongest;
    }

    public void summarize(List<MigrationItem> items, boolean exporting) {
        for (MigrationItem item : items) {
            if (item.empty) continue;
            Category category = item.category;
            if (!(item.data() instanceof MigrationData.Settings)) {
                record(category, Status.AVAILABLE);
                continue;
            }
            // Reconcile previous whole-file errors before any payload or file metrics are finalized.
            // Per-key skips in a successful preview do not record a whole-file failure.
            item.files().removeIf(path -> failedPath(category, path));
            item.settings().comparisons().keySet().removeIf(path -> failedPath(category, path));
            for (Iterator<String> paths = item.files().iterator(); paths.hasNext();) {
                String path = paths.next();
                SettingsReview.FilePreview preview = item.settings().comparisons().get(path);
                if (preview == null) {
                    fileError(category, path, Status.SKIPPED);
                    paths.remove();
                } else if (!preview.changes.isEmpty()) observe(category, path, Status.AVAILABLE);
                else if (preview.skipped() > 0) observe(category, path, Status.SKIPPED_FIELDS);
                else if (!exporting && preview.same() > 0) observe(category, path, Status.SAME);
                else observe(category, path, Status.NO_KEYS);
            }
        }
    }
}
