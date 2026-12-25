package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.migration.MigrationScreen.Page;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;

/** Explicit reading, separate authorization targets and event-coordinate wheel routing. */
public final class VerifyExplicitReading {
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    // A synthetic proportional font. Unlike the minimal fixed-width stub, long Latin values
    // produce continuation rows with distinct actual pixel positions.
    static final class ProportionalFont extends FontRenderer {
        @Override public int func_78256_a(String text) {
            int width = 0;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                width += c > 127 ? 9 : "il .:!".indexOf(c) >= 0 ? 3 : "MW".indexOf(c) >= 0 ? 8 : 6;
            }
            return width;
        }
        @Override public String func_78269_a(String text, int width) {
            int end = 0;
            while (end < text.length() && func_78256_a(text.substring(0, end + 1)) <= width) end++;
            return text.substring(0, end);
        }
        @Override public List<String> func_78271_c(String text, int width) {
            List<String> rows = new ArrayList<>();
            while (!text.isEmpty()) {
                int end = Math.max(1, func_78269_a(text, width).length());
                int space = text.lastIndexOf(' ', end - 1);
                if (end < text.length() && space > 0) end = space;
                rows.add(text.substring(0, end));
                text = text.substring(end).trim();
            }
            return rows;
        }
    }

    private static DetailCard longCard(String name) {
        DetailCard card = new DetailCard(name, UiChrome.TEXT_PRIMARY);
        for (int i = 0; i < 30; i++) card.addText(name + " line " + i, UiChrome.TEXT_PRIMARY);
        return card;
    }

    private static Row row(String name, Runnable action) {
        Row row = new Row(name, "", UiChrome.TEXT_PRIMARY, action);
        row.inspectKey = name;
        row.detailCard = longCard(name);
        return row;
    }

    private static void entryAndReview(FontRenderer font) {
        int[] actions = {0, 0};
        ItemList list = new ItemList();
        list.interaction = ItemList.Interaction.ENTRY;
        Row first = row("First", () -> actions[0]++);
        Row second = row("Second", () -> actions[0]++);
        list.rows.addAll(Arrays.asList(first, second, row("Third", null), row("Fourth", null)));
        list.setBounds(10, 220, 30, 28, true, 238, 440, 30, 86);
        list.finishInit(86);
        list.draw(font, 40, 63, true, false);
        check(list.inspectedRow == first, "Pointer movement must not change the pinned card");
        check(!list.handleRowClick(40, 63, 0, false) && actions[0] == 0, "Busy entry body must not select");
        check(list.handleRowClick(200, 70, 0, false) && list.inspectedRow == second && actions[0] == 0,
            "Explicit details are available while scanning, without choosing the source");
        list.draw(font, 40, 40, true, false);
        list.wheel(-1, 260, 50, true);
        check(second.detailCard.scrollY > 0 && list.offset == 0, "Wheel uses event coordinates in detail");
        int saved = second.detailCard.scrollY;
        list.wheel(-1, 40, 50, true);
        check(list.offset == 1 && second.detailCard.scrollY == saved, "Wheel switches immediately to list");
        list.wheel(-1, 230, 50, true);
        // x=230 is the scrollbar column; off-panel coordinates cannot scroll either region.
        int offset = list.offset;
        list.wheel(-1, 500, 50, true);
        check(list.offset == offset && second.detailCard.scrollY == saved, "Outside wheel leaves both unchanged");
        list.scroll(0);
        check(list.handleRowClick(40, 41, 0) && actions[0] == 1, "Entry body keeps direct selection action");

        list.clearForInit();
        list.interaction = ItemList.Interaction.REVIEW;
        Row consent = row("Consent", () -> actions[1]++).mark(false, false);
        Row branch = row("Branch", null);
        branch.children = rows -> rows.add(row("Child", null));
        ItemList.TreeState state = new ItemList.TreeState();
        list.bindTree(Arrays.asList(consent, branch), state, false, () -> {});
        list.setBounds(10, 220, 30, 28, true, 238, 440, 30, 114);
        list.finishInit(114);
        check(list.handleRowClick(62, 40, 0) && actions[1] == 0 && list.inspectedRow == consent,
            "Authorization label only inspects");
        int checkboxY = (30 + 56 - 8) / 2;
        check(!list.handleRowClick(21, checkboxY, 1) && actions[1] == 0,
            "Right click cannot authorize");
        check(list.handleRowClick(21, checkboxY, 0) && actions[1] == 1,
            "Only explicit checkbox authorizes");
        check(list.handleRowClick(60, 67, 0) && list.inspectedRow == branch && !list.isExpanded(branch),
            "Review body is independent from disclosure");
        check(list.handleRowClick(210, 67, 0) && list.isExpanded(branch), "Explicit arrow expands");

        list.clearForInit();
        list.interaction = ItemList.Interaction.ENTRY;
        list.rows.add(first);
        list.setBounds(10, 220, 30, 28, false, 0, 0, 30, 86);
        list.finishInit(86);
        check(list.handleRowClick(200, 42, 0) && list.fullDetail && actions[0] == 1,
            "Narrow details require deliberate opening");
        list.clearInspected();
        list.finishInit(30);
        check(list.capacity == 0 && !list.handleRowClick(40, 32, 0), "Zero viewport has no row hot zone");
    }

    private static void continuation(FontRenderer font) {
        int[] clicks = {0};
        DetailCard card = new DetailCard("Settings", UiChrome.TEXT_PRIMARY);
        card.addChange("Example", "example", new SettingChange("OLD",
            "ZZ11 ZZ22 ZZ33 ZZ44 ZZ55 ZZ66 ZZ77 ZZ88 ZZ99 ZZAA ZZBB ZZCC ZZD1 ZZD2 ZZD3 ZZD4 ZZE1 ZZE2 ZZE3 ZZF1"))
            .selectable(false, () -> clicks[0]++);
        for (int i = 0; i < 30; i++) card.addText("tail " + i, UiChrome.TEXT_PRIMARY);
        font.lines.clear();
        net.minecraft.client.gui.GuiScreen.rectangles = new ArrayList<>();
        try {
            DetailRenderer.drawDetailPanel(font, card, 0, 0, 210, 260, "Details", "");
            int[] box = VerifyCompareTable.buttons().get(0);
            int[] readOnly = font.positions.get("OLD");
            card.click(readOnly[0], readOnly[1]);
            check(clicks[0] == 0, "Projected result is not an action");
            List<int[]> lines = new ArrayList<>();
            font.positions.forEach((text, pos) -> {
                if (text.contains("ZZ") && pos[0] > box[0] && pos[0] < box[2]
                        && pos[1] >= box[1] && pos[1] < box[3]) lines.add(pos);
            });
            lines.sort(Comparator.comparingInt(pos -> pos[1]));
            check(lines.size() >= 3, "Fixture must draw wrapped button content");
            int headerHeight = net.minecraft.client.gui.GuiScreen.rectangles.stream()
                .filter(r -> r[4] == 0xff252525).mapToInt(r -> r[3] - r[1]).max().orElseThrow(AssertionError::new);
            int[] first = lines.get(0);
            card.scrollY = first[1] - 24 - headerHeight + 1;
            font.lines.clear();
            net.minecraft.client.gui.GuiScreen.rectangles.clear();
            DetailRenderer.drawDetailPanel(font, card, 0, 0, 210, 140, "Details", "");
            card.click(first[0], first[1] - card.scrollY);
            check(clicks[0] == 0, "Button text clipped under the header is not clickable");
            int[] continuation = font.positions.entrySet().stream().filter(e -> e.getKey().contains("ZZ"))
                .map(java.util.Map.Entry::getValue).filter(pos -> pos[1] >= 24 + headerHeight)
                .min(Comparator.comparingInt(pos -> pos[1])).orElseThrow(() -> new AssertionError("Visible continuation required"));
            card.click(continuation[0], continuation[1] + 2);
            check(clicks[0] == 1, "Visible action continuation invokes the same button");
        } finally {
            net.minecraft.client.gui.GuiScreen.rectangles = null;
        }
    }

    private static void layout(FontRenderer font) {
        for (int width : new int[]{320, 732, 1280}) {
            int height = width == 320 ? 240 : width == 732 ? 386 : 720;
            for (boolean exporting : new boolean[]{false, true}) {
                PageLayout frame = new PageLayout(Page.REVIEW, width, height, exporting, false);
                check(frame.useSidePanel == (width >= 640), "Review has side panel only at sufficient width");
                check(!frame.useSidePanel || (frame.right < frame.detailLeft && frame.detailRight == frame.actionRight),
                    "Review panes do not overlap, header spans both");
                if (!exporting) {
                    frame.layoutImportPaths(font, longCard("Identity"), "From: fixture", "To: fixture", "");
                    frame.drawCards(font, -1, -1);
                    check(frame.importCardHeight >= 24 && frame.wheel(-1, frame.actionRight - 15, frame.importPathTop + 9)
                            && frame.importReviewCard.scrollY > 0,
                        "Static path card wheel uses actual path coordinates, including its right edge");
                    int scroll = frame.importReviewCard.scrollY;
                    check(!frame.wheel(-1, frame.left, frame.footerY) && frame.importReviewCard.scrollY == scroll,
                        "Footer does not scroll summary");
                }
            }
        }
    }

    private static void tinyViewport(FontRenderer font) {
        String url = "https://example.com/details";
        int[] clicks = {0};
        DetailCard card = new DetailCard("", UiChrome.TEXT_PRIMARY);
        card.addLink("", url, UiChrome.TEXT_PRIMARY, () -> clicks[0]++);
        font.lines.clear();
        DetailRenderer.drawDetailPanel(font, card, 0, 0, 260, 120, "Details", "");
        int[] link = font.positions.get(url);
        check(link != null, "Link must be actually drawn in the first viewport");
        card.click(link[0], link[1]);
        check(clicks[0] == 1, "Visible link invokes the explicit opener");
        font.lines.clear();
        // Header and border fit, but the body is below the 10px minimum.
        DetailRenderer.drawDetailPanel(font, card, 0, 0, 260, 40, "Details", "");
        check(!font.drawn.contains(url), "Tiny body must not draw the link");
        card.click(link[0], link[1]);
        check(clicks[0] == 1, "A link from the previous body cannot remain clickable after resize");
    }

    public static void run() {
        FontRenderer font = new ProportionalFont();
        entryAndReview(font);
        continuation(font);
        layout(font);
        tinyViewport(font);
    }
}
