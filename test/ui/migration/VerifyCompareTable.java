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

/** Real projected result, one reversible button, stable columns and scrolling. */
public final class VerifyCompareTable {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static List<int[]> buttons() {
        return GuiScreen.rectangles.stream().filter(r -> r[4] == 0xff242424 || r[4] == 0xff343434)
            .sorted(Comparator.comparingInt(r -> r[1])).collect(Collectors.toList());
    }

    static String buttonText(FontRenderer font, int[] bounds) {
        return font.positions.entrySet().stream().filter(e -> e.getValue()[0] > bounds[0]
                && e.getValue()[0] < bounds[2] && e.getValue()[1] >= bounds[1] && e.getValue()[1] < bounds[3])
            .sorted(Comparator.comparingInt(e -> e.getValue()[1])).map(e -> e.getKey()).collect(Collectors.joining());
    }

    private static String compact(String value) { return value.replace(" ", ""); }

    private static void draw(FontRenderer font, DetailCard card, int width, int height) {
        GuiScreen.rectangles.clear();
        font.lines.clear();
        DetailRenderer.drawDetailPanel(font, card, 0, 0, width, height, "Details", "");
    }

    private static void click(DetailCard card, int[] bounds) {
        card.click((bounds[0] + bounds[2]) / 2, bounds[1] + 6);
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
        draw(font, card, width, 270);
        List<int[]> rows = buttons();
        check(rows.size() == 2 && rows.get(0)[2] == rows.get(1)[2], "One right-aligned button per setting");
        int[] one = font.positions.get("BBB"), two = font.positions.get("CCC");
        check(one != null && two != null && one[0] == two[0], "Projected result column is stable");
        check(compact(buttonText(font, rows.get(0))).contains(compact(L10n.tr("gtnhclienttweaks.migration.compare.cancel", "AAA")))
                && compact(buttonText(font, rows.get(1))).contains(compact(L10n.tr("gtnhclienttweaks.migration.compare.bring", "DDD"))),
            "Every action explicitly states the alternative result: " + font.drawn);
        check(font.colors.get("First") == UiChrome.TEXT_PRIMARY && font.colors.get("BBB") == UiChrome.TEXT_PRIMARY
            && font.colors.get("Second") == UiChrome.TEXT_PRIMARY && font.colors.get("CCC") == UiChrome.TEXT_PRIMARY
            && font.colors.get("First note") == UiChrome.TEXT_MUTED && font.colors.get("Second note") == UiChrome.TEXT_MUTED,
            "Both results are legible; notes are subordinate and no selection color is added");
        int[] label = font.positions.get("Second");
        card.click(label[0], label[1]);
        card.click(two[0], two[1]);
        check(count[0] == 0 && count[1] == 0, "Titles and projected values are read-only");
        DetailRenderer.drawDetailPanel(font, card, 0, 0, width, 270, "Details", "", label[0], label[1]);
        check("raw.second".equals(card.hoveredKey), "Original setting key remains on hover");
        click(card, rows.get(1));
        check(count[1] == 1 && second.checked, "Only the clicked button changes its own setting");
        draw(font, card, width, 270);
        check(font.positions.get("DDD") != null && font.positions.get("DDD")[0] == two[0]
            && compact(buttonText(font, buttons().get(1))).contains(compact(L10n.tr("gtnhclienttweaks.migration.compare.cancel", "CCC"))),
            "Result and reverse action change immediately after selecting");
        click(card, buttons().get(1));
        check(count[1] == 2 && !second.checked && count[0] == 0, "Reverse action restores exactly that setting");
        draw(font, card, width, 270);
        int[] button = buttons().get(1);
        card.click(button[2], button[1] + 6);
        check(count[1] == 2, "Space immediately outside button is not clickable");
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
        int[] first = buttons().get(0);
        check(card.maxScroll > 0 && !font.drawn.contains("Row30"), "Long list scrolls");
        card.scrollY = first[1] - 26 + 2;
        draw(font, card, width, 180);
        card.click(first[0] + 3, first[1] - card.scrollY + 2);
        check(selected[0] == -1, "Clipped/covered initial action cannot be hit");
        check(compact(String.join("", font.drawn)).contains(compact(L10n.tr("gtnhclienttweaks.migration.compare.after"))),
            "Result header stays visible during scrolling");
        card.drag(180);
        draw(font, card, width, 180);
        List<int[]> last = buttons();
        click(card, last.get(last.size() - 1));
        check(selected[0] == 30, "Scrolling to the end still has the correct row target");
    }

    private static void missingAndLong(FontRenderer font, int width) {
        String value = "ABCDEFGHIJKLMNOPQRSTUVWXYZABCDEFGHIJKLMNOPQRSTUVWXYZ";
        DetailCard card = new DetailCard("Options", UiChrome.TEXT_PRIMARY);
        card.selection = "0 / 1";
        DetailEntry entry = card.addChange("Long setting name", "long.key", new SettingChange(null, value));
        entry.selectable(false, () -> entry.checked = !entry.checked);
        draw(font, card, width, 270);
        int[] button = buttons().get(0);
        check(compact(buttonText(font, button)).contains(value), "Complete old value in the bring action");
        check(font.drawn.contains(L10n.tr("gtnhclienttweaks.migration.diff.noCurrentValue")), "Truly absent target is shown as such");
        click(card, button);
        draw(font, card, width, 270);
        String actual = compact(String.join("", font.drawn));
        check(actual.contains(value)
            && compact(buttonText(font, buttons().get(0))).contains(compact(L10n.tr("gtnhclienttweaks.migration.compare.cancelMissing"))),
            "Selected result is complete and cancellation explicitly leaves the target absent");
        click(card, buttons().get(0));
        check(!entry.checked, "Absent target selection can be reverted");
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
                    missingAndLong(font, width);
                }
            }
        } finally {
            GuiScreen.rectangles = null;
            I18n.setLanguage(previous);
        }
    }
}
