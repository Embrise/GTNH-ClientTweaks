package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.migration.model.MigrationItem.SkipReason;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.*;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;

/** Read-only observations, aligned value cells and precise explicit link hit targets. */
public final class VerifyMigrationDetailAdjustments {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static List<Row> children(Row row) {
        List<Row> rows = new ArrayList<>();
        row.children.accept(rows);
        return rows;
    }

    public static void checkReadOnlyScan(MigrationPreview preview) {
        List<Row> roots = new ArrayList<>();
        SelectionTree.render(new MigrationSelection(preview.items), roots, false, preview.coverage, () -> {}, item -> {});
        Row group = roots.get(0);
        check("branch:personal".equals(group.inspectKey) && "1/1".equals(group.rightMeta),
            "Fully skipped binding file contributes neither selection nor keys to the denominator");
        Row keys = children(group).stream().filter(row -> row.name.equals(Category.KEYS.tag())).findFirst().get();
        check(keys.mark == null && keys.click == null && keys.children != null,
            "Fully skipped category retains a read-only disclosure, not a choice");
        Row file = children(keys).get(0);
        check(file.inspectKey.equals("file:KEYS:options.txt") && file.mark == null && file.click == null
            && file.detailCard.entries.stream().noneMatch(e -> e.toggle != null || e.change != null),
            "Fully skipped native file is inspectable without a migration item");
        check(file.detailCard.entries.stream().anyMatch(e -> e.value.equals(L10n.tr("gtnhclienttweaks.migration.diff.skipReason.TARGET_KEY_MISSING")))
            && file.detailCard.entries.stream().anyMatch(e -> e.value.equals(L10n.tr("gtnhclienttweaks.migration.diff.skipReason.TARGET_VALUE_UNSUPPORTED"))),
            "Native observations appear in read-only file detail");
    }

    private static void mixedSkipped() {
        String path = "options.txt", key = "key_key.jump";
        MigrationItem item = MigrationItem.simple(Category.KEYS, path, "Example");
        item.files.add(path);
        FilePreview preview = new FilePreview();
        preview.changes.put("key_key.forward", new SettingChange("17", "18"));
        preview.skippedSettings.put(key, SkipReason.TARGET_KEY_MISSING);
        preview.same = 5;
        item.filePreviews.put(path, preview);
        item.choose(true);
        MigrationSelection selection = new MigrationSelection(Collections.singletonList(item));
        PreferenceRows views = new PreferenceRows(selection, false, () -> {});
        Row row = views.root(item, item.category.tag(), () -> selection.toggle(item));
        check(row.rightMeta.equals("1/1") && row.detailCard.entries.stream().filter(e -> e.toggle != null).count() == 1,
            "Skipped fields don't count toward selectable file keys");
        DetailRenderer.DetailEntry skipped = row.detailCard.entries.stream().filter(e -> key.equals(e.rawKey) || key.equals(e.value))
            .findFirst().get();
        check(skipped.toggle == null && skipped.change == null && skipped.open == null, "Skipped field is read-only");
        DetailCard overview = new DetailCard("Overview", UiChrome.TEXT_PRIMARY);
        views.appendFiles(overview, Collections.singletonList(item));
        check(overview.entries.stream().noneMatch(e -> key.equals(e.rawKey) || key.equals(e.value) || e.toggle != null)
            && overview.entries.stream().anyMatch(e -> e.fileCounts != null && e.fileCounts.equals("1/1") && e.skippedStat.isEmpty())
            && row.detailCard.entries.stream().anyMatch(e -> e.value.equals(L10n.tr("gtnhclienttweaks.migration.diff.skipped", 1))),
            "File listing stays concise; the file's own detail carries its exact skip count");
        FontRenderer font = new FontRenderer();
        DetailRenderer.drawDetailPanel(font, row.detailCard, 0, 0, 430, 300, "Details", "");
        int[] at = font.positions.get(skipped.value);
        check(at != null, "Skipped field rendered");
        row.detailCard.click(at[0], at[1]);
        check(item.selectedCount(path) == 1, "Clicking skipped field cannot modify choices");
        if (!skipped.value.equals(key)) {
            DetailRenderer.drawDetailPanel(font, row.detailCard, 0, 0, 430, 300, "Details", "", at[0], at[1]);
            check(key.equals(row.detailCard.hoveredKey), "Translated skipped field exposes original identifier");
        }
    }

    private static void choices() {
        String path = "config/bogosorter/keybinds.json";
        SettingChange[] changes = {
            PreferenceNames.displayChange(path, "move_single", new SettingChange("[-100,29]", "[-100,56]")),
            PreferenceNames.displayChange(path, "move_all", new SettingChange("[-99,56]", "[-99,29]"))
        };
        DetailCard card = new DetailCard("keybinds.json", UiChrome.TEXT_PRIMARY);
        card.selection = "0 / 2";
        int[] picked = {-1};
        FontRenderer font = new FontRenderer();
        String[] before = new String[2], after = new String[2];
        int longest = 0;
        for (int i = 0; i < changes.length; i++) {
            int index = i;
            card.addChange("Combination " + i, "combo" + i, changes[i]).selectable(false, () -> picked[0] = index);
            before[i] = changes[i].before;
            after[i] = changes[i].value;
            longest = Math.max(longest, Math.max(font.func_78256_a(before[i]), font.func_78256_a(after[i])));
        }
        int width = 4 * longest + 120;
        net.minecraft.client.gui.GuiScreen.rectangles = new ArrayList<>();
        try {
            DetailRenderer.drawDetailPanel(font, card, 0, 0, width, 280, "Details", "");
            int[] left = font.positions.get(before[0]), nextLeft = font.positions.get(before[1]);
            List<int[]> buttons = VerifyCompareTable.buttons();
            check(left != null && nextLeft != null && left[0] == nextLeft[0] && buttons.size() == 2,
                "Aligned projected keyboard combinations: " + font.drawn);
            check(VerifyCompareTable.buttonText(font, buttons.get(0)).contains(after[0])
                && VerifyCompareTable.buttonText(font, buttons.get(1)).contains(after[1]),
                "Alternative binding values belong in their corresponding actions");
            card.click(nextLeft[0], nextLeft[1]);
            check(picked[0] == -1, "Projected value is not a button");
            int[] action = buttons.get(1);
            card.click(action[0] + 5, action[1] + 6);
            check(picked[0] == 1, "Aligned button retains exact target");
            font.lines.clear();
            net.minecraft.client.gui.GuiScreen.rectangles.clear();
            DetailRenderer.drawDetailPanel(font, card, 0, 0, 192, 420, "Details", "");
            String all = String.join("", font.drawn);
            for (int i = 0; i < changes.length; i++)
                check(all.contains(before[i]) && all.contains(after[i]), "Narrow result and alternative action retain complete values: " + all);
        } finally {
            net.minecraft.client.gui.GuiScreen.rectangles = null;
        }
    }

    private static void links() {
        String url = "https://example.org/path/to/a/very/long/mod/release/resource";
        int[] opened = {0};
        DetailCard card = new DetailCard("Metadata", UiChrome.TEXT_PRIMARY);
        card.addText("Name", UiChrome.TEXT_PRIMARY);
        card.addLink("URL", url, UiChrome.ACCENT_BLUE, () -> opened[0]++);
        for (int width : new int[]{145, 285, 600}) {
            FontRenderer font = new FontRenderer();
            DetailRenderer.drawDetailPanel(font, card, 0, 0, width, 240, "Details", "");
            List<String> parts = new ArrayList<>();
            for (String drawn : font.drawn) if (font.colors.get(drawn) == UiChrome.ACCENT_BLUE) parts.add(drawn);
            check(url.equals(String.join("", parts)), "Every link character visible at " + width + ": " + parts);
            int count = opened[0];
            int[] label = font.positions.get("URL");
            card.click(label[0], label[1]);
            check(opened[0] == count, "URL label isn't a link");
            for (String part : parts) {
                int[] at = font.positions.get(part);
                card.click(at[0], at[1]);
                check(opened[0] == ++count, "Each visible wrapped value line opens exactly once");
                card.click(at[0] + font.func_78256_a(part), at[1]);
                check(opened[0] == count, "Blank space beside link isn't clickable");
            }
        }
        DetailCard scroll = new DetailCard("Scroll", UiChrome.TEXT_PRIMARY);
        for (int i = 0; i < 18; i++) scroll.addText("Description " + i, UiChrome.TEXT_SUB);
        scroll.addLink("URL", url, UiChrome.ACCENT_BLUE, () -> opened[0]++);
        FontRenderer font = new FontRenderer();
        DetailRenderer.drawDetailPanel(font, scroll, 0, 0, 285, 120, "Details", "");
        check(scroll.maxScroll > 0 && font.drawn.stream().noneMatch(text -> text.startsWith("https://")), "Off-screen link invisible");
        int before = opened[0];
        scroll.click(12, 60);
        check(opened[0] == before, "Off-screen link can't open");
        scroll.scrollY = scroll.maxScroll;
        font.lines.clear();
        DetailRenderer.drawDetailPanel(font, scroll, 0, 0, 285, 120, "Details", "");
        String last = font.drawn.stream().filter(text -> font.colors.get(text) == UiChrome.ACCENT_BLUE).reduce((a,b) -> b).get();
        int[] at = font.positions.get(last);
        scroll.click(at[0], at[1]);
        check(opened[0] == before + 1, "Link hit follows scrolling");
    }

    private static void ordering() {
        List<MigrationItem> data = new ArrayList<>();
        for (Category cat : Arrays.asList(Category.PLANS, Category.SHOTS, Category.PACKS, Category.SHADERS)) {
            MigrationItem item = MigrationItem.simple(cat, cat.name() + ".zip", "Fixture");
            item.files.add(cat.name() + ".zip");
            data.add(item);
        }
        List<Row> roots = new ArrayList<>();
        SelectionTree.render(new MigrationSelection(data), roots, false, new ScanCoverage(), () -> {}, item -> {});
        List<Row> children = children(roots.get(5));
        check(children.size() == 4 && children.get(0).inspectKey.equals("branch:extra:PACKS")
            && children.get(1).inspectKey.equals("branch:extra:SHADERS") && children.get(2).inspectKey.equals("branch:extra:SHOTS")
            && children.get(3).inspectKey.equals("branch:extra:PLANS"), "Canonical resource order independent of scan order");
        Row root = new Row("root", "", UiChrome.TEXT_PRIMARY, null); root.inspectKey = "root";
        root.children = out -> {
            Row leaf = new Row("leaf", "", UiChrome.TEXT_PRIMARY, null);
            Row gray = new Row("gray", "", UiChrome.TEXT_MUTED, null); gray.inactive = true;
            Row branch = new Row("branch", "", UiChrome.TEXT_PRIMARY, null); branch.children = ignored -> {};
            out.add(leaf); out.add(gray); out.add(branch);
        };
        Row emptyRoot = new Row("empty", "", UiChrome.TEXT_MUTED, null); emptyRoot.inactive = true;
        ItemList list = new ItemList();
        ItemList.TreeState state = new ItemList.TreeState(); state.toggle(root);
        Row unselected = new Row("available", "", UiChrome.TEXT_PRIMARY, () -> {}).mark(false, false);
        Row modInfo = new Row("mod info", "", UiChrome.ACCENT_GOLD, null);
        list.bindTree(Arrays.asList(emptyRoot, root, unselected, modInfo), state, true, () -> {});
        check(list.rows.get(0) == root && list.rows.get(1).name.equals("branch")
            && list.rows.get(2).name.equals("leaf") && list.rows.get(3).name.equals("gray")
            && list.rows.get(4) == unselected && list.rows.get(5) == modInfo && list.rows.get(6) == emptyRoot,
            "No-data roots sink below available unchecked data and mod information; nested branches precede leaves");
        // Repeat the actual screenshot shape: a default-only rules group must follow usable extras.
        ScanCoverage defaults = new ScanCoverage();
        defaults.record(Category.CUSTOM_CFG, ScanCoverage.Status.DEFAULTS);
        roots.clear();
        SelectionTree.render(new MigrationSelection(data), roots, false, defaults, () -> {}, item -> {});
        Row extras = roots.get(5), rules = roots.get(2);
        check(rules.inactive && !extras.inactive && extras.mark == ItemList.Mark.NONE, "Distinguish unavailable rules from unchecked usable data");
        roots.add(modInfo);
        list.bindTree(roots, new ItemList.TreeState(), true, () -> {});
        check(list.rows.get(0) == extras && list.rows.get(1) == modInfo && list.rows.indexOf(rules) > 1
            && list.rows.subList(2, list.rows.size()).stream().allMatch(row -> row.inactive),
            "Default-only gameplay rules sink with other no-data groups, even if usable data is unchecked");
        extras.mark(true, false);
        list.bindTree(roots, new ItemList.TreeState(), true, () -> {});
        check(list.rows.get(0) == extras && list.rows.indexOf(rules) > 1,
            "Toggling selection never reorders the roots");
    }

    static void run() {
        String previous = I18n.getLanguage();
        try {
            for (String language : Arrays.asList("zh_CN", "en_US")) {
                I18n.setLanguage(language);
                mixedSkipped(); choices(); links(); ordering();
            }
        } finally { I18n.setLanguage(previous); }
    }
}
