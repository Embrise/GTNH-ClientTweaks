package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Disclosure;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.List;

/** Shared tree state: default, explicit and fixed branches, using the real list click/scroll path. */
public final class VerifyTreeState {
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static Row row(String key) {
        Row row = new Row(key, "", UiChrome.TEXT_PRIMARY, null);
        row.inspectKey = key;
        row.detailCard = new DetailRenderer.DetailCard(key, UiChrome.TEXT_PRIMARY);
        return row;
    }

    private static Row find(ItemList list, String key) {
        return list.rows.stream().filter(r -> key.equals(r.inspectKey)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing row " + key));
    }

    private static boolean present(ItemList list, String key) {
        return list.rows.stream().anyMatch(r -> key.equals(r.inspectKey));
    }

    private static int index(ItemList list, String key) { return list.rows.indexOf(find(list, key)); }

    private static void bounds(ItemList list, boolean sidePanel) {
        list.setBounds(0, 200, 0, 28, sidePanel, 218, 500, 0, 112);
        list.finishInit(112, new net.minecraft.client.gui.FontRenderer());
    }

    private static void click(ItemList list, String key, int x) {
        int i = index(list, key);
        if (i < list.offset || i >= list.offset + list.capacity) list.scroll(i);
        check(i >= list.offset && i < list.offset + list.capacity, "Click target must be visible");
        check(list.handleRowClick(x, list.rowY(i) + 5, 0), "Real row click must be handled: " + key);
    }

    private static final class ReviewFixture {
        final ItemList list = new ItemList();
        final ItemList.TreeState state = new ItemList.TreeState();
        boolean shift;

        void refresh() {
            List<Row> roots = new ArrayList<>();
            if (shift) {
                roots.add(row("inserted1"));
                roots.add(row("inserted2"));
            }
            Row fixed = row("fixed");
            fixed.disclosure = Disclosure.FIXED;
            fixed.children = children -> children.add(row("fixed-child"));
            roots.add(fixed);
            Row settings = row("settings");
            settings.disclosure = Disclosure.OPEN;
            settings.children = children -> {
                Row file = row("file");
                file.children = changes -> changes.add(row("change"));
                children.add(file);
            };
            roots.add(settings);
            roots.add(row("tail"));
            list.clearForInit();
            list.interaction = ItemList.Interaction.REVIEW;
            list.bindTree(roots, state, false, this::refresh);
            bounds(list, true);
        }

        void open(String key) { click(list, key, find(list, key).disclosable() ? list.right - 12 : list.rowLeft(find(list, key)) + 8); }
    }

    private static final class SelectFixture {
        final ItemList list = new ItemList();
        final SelectionView view = new SelectionView(this::refresh);
        boolean checked;

        void refresh() {
            List<Row> roots = new ArrayList<>();
            Row root = new Row("root", "settings", UiChrome.TEXT_PRIMARY, () -> { checked = !checked; refresh(); });
            root.inspectKey = "root";
            root.detailCard = new DetailRenderer.DetailCard("root", UiChrome.TEXT_PRIMARY);
            root.mark(checked, false);
            root.children = children -> {
                Row branch = row("branch");
                branch.children = leaves -> leaves.add(row("leaf"));
                children.add(branch);
            };
            roots.add(root);
            list.clearForInit();
            view.bind(list, roots);
            bounds(list, true);
        }

        void expand(String key) { click(list, key, SelectionView.disclosureStart(list)); }
        void inspect(String key) { click(list, key, list.rowLeft(find(list, key)) + SelectionView.TITLE_INSET); }
    }

    public static void run() {
        ReviewFixture review = new ReviewFixture();
        review.refresh();
        ItemList list = review.list;
        check(list.isExpanded(find(list, "fixed")) && !find(list, "fixed").disclosable()
            && find(list, "fixed-child").depth == 1, "Fixed review group is open without an arrow");
        check(list.isExpanded(find(list, "settings")) && !list.isExpanded(find(list, "file"))
            && !present(list, "change"), "Default-open ancestor and default-closed child");
        review.open("fixed");
        check(present(list, "fixed-child") && list.isExpanded(find(list, "fixed")),
            "Clicking a fixed review group must not collapse it");
        // Expansion must reveal the new branch position even if an earlier row was added during refresh.
        review.shift = true;
        review.open("file");
        int child = index(list, "change");
        check(find(list, "change").depth == 2 && child >= list.offset && child < list.offset + list.capacity,
            "Reveal must use the rebuilt key rather than the previous list index");
        review.open("settings");
        check(!present(list, "file") && !present(list, "change"), "Closing parent hides the subtree");
        review.open("settings");
        check(present(list, "change") && list.isExpanded(find(list, "file")), "Nested explicit state survives parent closure");
        review.state.clear();
        review.refresh();
        check(present(list, "file") && !present(list, "change"), "Clearing state restores branch defaults");

        SelectFixture selection = new SelectFixture();
        selection.refresh();
        ItemList selected = selection.list;
        check(!present(selected, "branch"), "Selection defaults collapsed independently of review");
        selection.expand("root");
        selection.expand("branch");
        selection.inspect("leaf");
        click(selected, "root", SelectionView.checkboxStart(selected));
        check(selection.checked && "leaf".equals(selected.inspectedKey) && present(selected, "leaf"),
            "Checkbox neither changes expansion nor pinned inspection");
        selection.expand("root");
        check(!present(selected, "leaf") && "root".equals(selected.inspectedKey) && selection.view.hasExpanded(),
            "Hide focused descendant, focus nearest visible branch, retain remembered subtree");
        selection.expand("root");
        check(present(selected, "leaf"), "Selection nested state reappears on reopening");
        selection.view.collapseAll(selected);
        check(!present(selected, "branch") && !selection.view.hasExpanded() && selection.checked,
            "Collapse all discards remembered disclosure choices, not migration choices");
        check(present(list, "file") && !present(list, "change"), "Review state remains independent");
    }
}
