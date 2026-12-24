import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Count actual membership checks in the production path iterator rather than timing a quadratic loop. */
public final class VerifySelectedPaths {
    private static final class CountingPaths extends ArrayList<String> {
        int containsCalls;
        @Override public boolean contains(Object path) {
            containsCalls++;
            return super.contains(path);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static CountingPaths paths(MigrationItem item) throws Exception {
        CountingPaths result = new CountingPaths();
        for (int i = 0; i < 20000; i++) result.add("fixture/path_" + i + ".cfg");
        Field files = MigrationItem.class.getField("files");
        files.setAccessible(true);
        files.set(item, result);
        return result;
    }

    private static void readOnly(List<String> selected) {
        try {
            selected.add("outside");
            throw new AssertionError("A selected-path view must be read-only");
        } catch (UnsupportedOperationException expected) { }
    }

    public static void run() throws Exception {
        MigrationItem extra = MigrationItem.simple(Category.PACKS, "resourcepacks/Fixture", "Fixture");
        CountingPaths all = paths(extra);
        extra.choose(true);
        check(extra.includesFile(all.get(0)) && !extra.includesFile("other.cfg") && all.containsCalls == 2,
            "Arbitrary path queries must still enforce real file ownership");
        all.containsCalls = 0;
        List<String> selected = extra.selectedFiles();
        int i = 0;
        for (String path : selected) check(path.equals(all.get(i++)), "Selected order must be preserved");
        check(i == 20000 && all.containsCalls == 0, "Full large-list enumeration must not repeat membership lookups");
        readOnly(selected);
        MigrationPlan frozen = new MigrationPlan(Collections.singletonList(extra), false);
        all.clear();
        check(frozen.selection().get(0).selectedFiles().size() == 20000,
            "A plan keeps its original snapshot, not a mutable source-list view");

        MigrationItem personal = MigrationItem.simple(Category.GAME, "options.txt", "Fixture settings");
        CountingPaths many = paths(personal);
        String first = many.get(0), last = many.get(many.size() - 1);
        for (String path : new String[]{first, last}) {
            MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
            preview.changes.put("setting", new MigrationItem.SettingChange("1", "2"));
            personal.filePreviews.put(path, preview);
        }
        personal.choose(true);
        check(personal.selectedFiles().equals(java.util.Arrays.asList(first, last)) && many.containsCalls == 0
            && !personal.includesSetting(first, "not-previewed"),
            "Full reviewed selection filters observations in one pass and never includes an unpreviewed key");
        personal.toggleSetting(first, "setting");
        check(personal.partial(), "Fixture must have partial selected settings");
        many.containsCalls = 0;
        List<String> subset = personal.selectedFiles();
        check(subset.equals(Collections.singletonList(last)) && many.containsCalls == 0,
            "Partial large-list enumeration filters the known paths once without membership searches");
        readOnly(subset);
        personal.choose(false);
        check(personal.selectedFiles().isEmpty(), "An unselected item has no selected paths");
    }
}
