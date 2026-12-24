package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailEntry;
import gtnhclienttweaks.ui.migration.MigrationScreen.Page;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Real painted comparison columns, one checkbox, stable header and clipping. */
public final class VerifyCompareTable {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static List<int[]> marks() {
        return GuiScreen.rectangles.stream().filter(r -> r[2] - r[0] == 11 && r[3] - r[1] == 1)
            .sorted(Comparator.comparingInt(r -> r[1]))
            .collect(Collectors.toList());
    }

    private static void draw(FontRenderer font, DetailCard card, int width, int height) {
        GuiScreen.rectangles.clear();
        font.lines.clear();
        DetailRenderer.drawDetailPanel(font, card, 0, 0, width, height, "Details", "");
    }

    private static int[] firstMark(FontRenderer font, String name) {
        int[] at = font.positions.get(name);
        check(at != null, "Missing setting title " + name);
        return marks().stream().filter(r -> r[1] == at[1]).findFirst()
            .orElseThrow(() -> new AssertionError("No painted checkbox for " + name));
    }

    private static void mixed(int width, FontRenderer font) {
        int[] count = {0, 0};
        DetailCard card = new DetailCard("Options", UiChrome.TEXT_PRIMARY);
        card.selection = "1 / 2";
        DetailEntry first = card.addChange("First", "raw.first", new SettingChange("AAA", "BBB"));
        DetailEntry second = card.addChange("Second", "raw.second", new SettingChange("CCC", "DDD"));
        first.selectable(true, () -> { count[0]++; first.checked = !first.checked; });
        second.selectable(false, () -> { count[1]++; second.checked = !second.checked; });
        first.note = "First note";
        second.note = "Second note";
        draw(font, card, width, 230);
        List<int[]> boxes = marks();
        check(boxes.size() == 4 && boxes.get(0)[0] == boxes.get(2)[0],
            "Exactly one visible aligned checkbox per row");
        check(font.positions.get("AAA")[0] == font.positions.get("CCC")[0]
            && font.positions.get("BBB")[0] == font.positions.get("DDD")[0]
            && font.positions.get("AAA")[0] < font.positions.get("BBB")[0],
            "Current and old values use stable, separate columns");
        check(font.colors.get("First") == UiChrome.TEXT_PRIMARY && font.colors.get("AAA") == UiChrome.TEXT_PRIMARY
            && font.colors.get("BBB") == UiChrome.TEXT_PRIMARY && font.colors.get("First note") == UiChrome.TEXT_PRIMARY
            && font.colors.get("Second") == UiChrome.TEXT_SECONDARY && font.colors.get("CCC") == UiChrome.TEXT_SECONDARY
            && font.colors.get("DDD") == UiChrome.TEXT_SECONDARY && font.colors.get("Second note") == UiChrome.TEXT_SECONDARY,
            "Whole rows, including notes, use neutral selected/unselected contrast");
        int[] label = font.positions.get("Second"), value = font.positions.get("DDD");
        card.click(label[0], label[1]);
        card.click(value[0], value[1]);
        check(count[0] == 0 && count[1] == 0, "Titles and values are read-only");
        DetailRenderer.drawDetailPanel(font, card, 0, 0, width, 230, "Details", "", label[0], label[1]);
        check("raw.second".equals(card.hoveredKey), "Readable original key on name hover");
        int[] mark = boxes.get(2);
        card.click(mark[0] + 3, mark[1] + 3);
        check(count[1] == 1 && second.checked, "Checkbox toggles its own row exactly once");
        card.click(mark[0] + 3, mark[1] + 3);
        check(count[1] == 2 && !second.checked && count[0] == 0, "Second click toggles back, not another row");
        card.click(mark[2], mark[1] + 3);
        check(count[1] == 2, "Adjacent space is not a checkbox");
    }

    private static void scroll(FontRenderer font, int width) {
        DetailCard card = new DetailCard("Options", UiChrome.TEXT_PRIMARY);
        card.selection = "0 / 31";
        int[] selected = {-1};
        for (int i = 0; i < 31; i++) {
            int index = i;
            card.addChange("Row" + i, "raw." + i, new SettingChange("Old" + i, "New" + i))
                .selectable(false, () -> selected[0] = index);
        }
        draw(font, card, width, 180);
        int[] mark = firstMark(font, "Row0");
        check(card.maxScroll > 0 && !font.drawn.contains("Row30"), "Long table scrolls");
        card.scrollY = mark[1] - 26 + 1;
        draw(font, card, width, 180);
        card.click(mark[0] + 3, mark[1] - card.scrollY + 3);
        check(selected[0] == -1, "Clipped/covered first checkbox cannot be hit");
        check(font.drawn.contains(L10n.tr("gtnhclienttweaks.migration.diff.tableSetting")),
            "Header remains visible during table scroll");
        card.drag(180);
        draw(font, card, width, 180);
        int[] last = firstMark(font, "Row30");
        card.click(last[0] + 2, last[1] + 3);
        check(selected[0] == 30, "Scrolling to the end still has the correct row target");
    }

    private static void longValues(FontRenderer font, int width) {
        String value = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        DetailCard card = new DetailCard("Options", UiChrome.TEXT_PRIMARY);
        card.selection = "0 / 1";
        card.addChange("Long setting name", "long.key", new SettingChange(null, value)).selectable(false, () -> {});
        draw(font, card, width, 250);
        // The value may split across lines/columns; collect the actual text drawn only in its column.
        int[] first = font.positions.entrySet().stream().filter(e -> value.startsWith(e.getKey()) && !e.getKey().isEmpty())
            .filter(e -> e.getValue()[1] > 45)
            .max(Comparator.comparingInt(e -> e.getKey().length())).get().getValue();
        String complete = font.positions.entrySet().stream().filter(e -> e.getValue()[0] == first[0]
                && e.getValue()[1] >= first[1]).sorted(Comparator.comparingInt(e -> e.getValue()[1]))
            .map(e -> e.getKey()).collect(Collectors.joining());
        check(complete.contains(value), "Long values remain completely readable in a single aligned column");
    }

    public static void run() {
        String previous = I18n.getLanguage();
        GuiScreen.rectangles = new ArrayList<>();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (int screenWidth : new int[]{320, 732, 1280}) {
                    PageLayout frame = new PageLayout(Page.SELECT, screenWidth, screenWidth == 320 ? 240 : 386, false, false);
                    int width = frame.useSidePanel ? frame.detailRight - frame.detailLeft : frame.right - frame.left;
                    FontRenderer font = new VerifyExplicitReading.ProportionalFont();
                    mixed(width, font);
                    scroll(font, width);
                    longValues(font, width);
                }
            }
        } finally {
            GuiScreen.rectangles = null;
            I18n.setLanguage(previous);
        }
    }
}
