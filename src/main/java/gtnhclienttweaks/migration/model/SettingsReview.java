package gtnhclienttweaks.migration.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Native field comparisons and their reviewed choices; never constructed for a whole-file item. */
public final class SettingsReview {
    private Map<String, FilePreview> comparisons;
    final ItemSelection selection;

    SettingsReview() {
        this(new LinkedHashMap<>(), new ItemSelection());
    }

    private SettingsReview(Map<String, FilePreview> comparisons, ItemSelection selection) {
        this.comparisons = comparisons;
        this.selection = selection;
    }

    void seal() {
        Map<String, FilePreview> copy = new LinkedHashMap<>();
        comparisons.forEach((path, preview) -> copy.put(path, preview.snapshot()));
        comparisons = Collections.unmodifiableMap(copy);
    }

    SettingsReview snapshot() { return new SettingsReview(comparisons, selection.snapshot()); }
    public Map<String, FilePreview> comparisons() { return comparisons; }

    private boolean selected() { return selection.selected(); }
    private boolean partial() { return selection.partial(); }
    boolean ordinaryAvailable() { return ordinarySettingCount() > 0; }
    boolean ordinarySelected() { return changedDefaultCount() == 0 ? selected() : selectedOrdinarySettingCount() > 0; }

    /** Native values authorized by the review; localization is a presentation operation only. */
    public static final class SettingChange {
        public final String before, value;
        public SettingChange(String before, String value) {
            this.before = before;
            this.value = value;
        }
    }

    public enum SkipReason { TARGET_FILE_MISSING, TARGET_KEY_MISSING, TARGET_VALUE_UNSUPPORTED, INCOMPATIBLE_TYPE, NO_COMPATIBLE_VALUE }

    public static final class DefaultChange {
        public final String sourceDefault, targetDefault;
        public final boolean bothOfficialDefaults;
        public DefaultChange(String sourceDefault, String targetDefault) {
            this(sourceDefault, targetDefault, false);
        }
        public DefaultChange(String sourceDefault, String targetDefault, boolean bothOfficialDefaults) {
            this.sourceDefault = sourceDefault;
            this.targetDefault = targetDefault;
            this.bothOfficialDefaults = bothOfficialDefaults;
        }
    }

    public static final class FilePreview {
        private int same;
        private final boolean frozen;
        public final Map<String, SkipReason> skippedSettings;
        public final Map<String, SettingChange> changes;
        public final Map<String, String> notes;
        public final Map<String, DefaultChange> changedDefaults;

        public FilePreview() {
            frozen = false;
            skippedSettings = new LinkedHashMap<>();
            changes = new LinkedHashMap<>();
            notes = new LinkedHashMap<>();
            changedDefaults = new LinkedHashMap<>();
        }

        private FilePreview(FilePreview source) {
            frozen = true;
            same = source.same;
            skippedSettings = frozenMap(source.skippedSettings);
            changes = frozenMap(source.changes);
            notes = frozenMap(source.notes);
            changedDefaults = frozenMap(source.changedDefaults);
        }

        private static <T> Map<String, T> frozenMap(Map<String, T> input) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(input));
        }

        public int same() { return same; }
        public void markSame() {
            if (frozen) throw new IllegalStateException("File comparison is sealed");
            same++;
        }
        public int skipped() { return skippedSettings.size(); }
        public int bothDefaultCount() {
            return (int) changedDefaults.values().stream().filter(defaults -> defaults.bothOfficialDefaults).count();
        }

        FilePreview snapshot() { return frozen ? this : new FilePreview(this); }
    }

    public boolean includesSetting(String path, String key) {
        FilePreview preview = comparisons.get(path);
        return preview != null && preview.changes.containsKey(key) && selection.includes(path, key);
    }

    /** Native values of exactly the reviewed fields, in their observed order. */
    public Map<String, String> selectedValues(String path) {
        Map<String, String> values = new LinkedHashMap<>();
        FilePreview file = comparisons.get(path);
        if (file != null) file.changes.forEach((key, change) -> {
            if (includesSetting(path, key)) values.put(key, change.value);
        });
        return values;
    }
    public int selectedCount(String path) {
        FilePreview file = comparisons.get(path);
        return file == null ? 0 : selection.count(path, file.changes.size());
    }

    public int settingCount() {
        return comparisons.values().stream().mapToInt(p -> p.changes.size()).sum();
    }

    public boolean reportsSkipped(String path) {
        return selected() && comparisons.containsKey(path) && (selectedCount(path) > 0 || allOrdinarySelected());
    }

    public int selectedSettingCount() {
        return comparisons.keySet().stream().mapToInt(this::selectedCount).sum();
    }

    public int changedDefaultCount(String path) {
        FilePreview p = comparisons.get(path);
        return p == null ? 0 : p.changedDefaults.size();
    }

    public int selectedDefaultCount(String path) {
        FilePreview p = comparisons.get(path);
        return p == null ? 0 : (int) p.changedDefaults.keySet().stream().filter(key -> includesSetting(path, key)).count();
    }

    public int ordinaryCount(String path) {
        FilePreview p = comparisons.get(path);
        return p == null ? 0 : p.changes.size() - changedDefaultCount(path);
    }

    public int selectedOrdinaryCount(String path) { return selectedCount(path) - selectedDefaultCount(path); }
    public int changedDefaultCount() { return comparisons.keySet().stream().mapToInt(this::changedDefaultCount).sum(); }
    public int selectedDefaultCount() { return comparisons.keySet().stream().mapToInt(this::selectedDefaultCount).sum(); }
    public int ordinarySettingCount() { return settingCount() - changedDefaultCount(); }
    public int selectedOrdinarySettingCount() { return selectedSettingCount() - selectedDefaultCount(); }

    /** Both untouched baselines enter displayed migration totals only when explicitly selected. */
    public int offeredCount(String path) {
        FilePreview file = comparisons.get(path);
        if (file == null) return 0;
        int offered = file.changes.size();
        for (var entry : file.changedDefaults.entrySet())
            if (entry.getValue().bothOfficialDefaults && !includesSetting(path, entry.getKey())) offered--;
        return offered;
    }

    public int offeredSettingCount() { return comparisons.keySet().stream().mapToInt(this::offeredCount).sum(); }

    /** Whether known skipped fields belong to an ordinary whole-category selection. */
    public boolean allOrdinarySelected() {
        if (changedDefaultCount() == 0) return selected() && !partial();
        int available = ordinarySettingCount();
        return available > 0 && selectedOrdinarySettingCount() == available;
    }

    public boolean ordinaryPartial() {
        if (changedDefaultCount() == 0) return partial();
        int chosen = selectedOrdinarySettingCount();
        return chosen > 0 && chosen < ordinarySettingCount();
    }

    void toggle(String path, String key) { selection.toggle(path, key, comparisons); }
    void chooseOrdinary(boolean value) { selection.chooseOrdinary(value, comparisons); }
}