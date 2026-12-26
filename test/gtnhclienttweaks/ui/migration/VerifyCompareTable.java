package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.ui.shared.UiChrome;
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

    private static List<java.util.Map.Entry<Integer, String>> buttonLines(FontRenderer font, int[] bounds) {
        // The action is drawn after the name and result. The per-Y draw records also retain repeated text
        // fragments which the stub's text-keyed positions map would otherwise collapse.
        return font.lines.entrySet().stream().filter(line -> {
            Integer x = font.lineX.get(line.getKey());
            return x != null && x > bounds[0] && x < bounds[2]
                && line.getKey() >= bounds[1] && line.getKey() < bounds[3];
        }).sorted(Comparator.comparingInt(java.util.Map.Entry::getKey)).collect(Collectors.toList());
    }

    static String buttonText(FontRenderer font, int[] bounds) {
        return buttonLines(font, bounds).stream().map(java.util.Map.Entry::getValue).collect(Collectors.joining());
    }

    static void rowColor(FontRenderer font, int[] bounds, String name, String result, boolean selected) {
        int color = selected ? DetailRenderer.IMPORT_SELECTED_TEXT : DetailRenderer.IMPORT_RETAINED_TEXT;
        check(font.colors.get(name) != null && font.colors.get(name) == color
                && font.colors.get(result) != null && font.colors.get(result) == color,
            "Name and projected result use precisely the same state colour");
        List<java.util.Map.Entry<Integer, String>> lines = buttonLines(font, bounds);
        check(!lines.isEmpty() && lines.stream().allMatch(line -> font.colors.get(line.getValue()) == color),
            "Every visible action fragment uses the same row colour");
    }

    private static void centered(FontRenderer font, int[] bounds) {
        List<java.util.Map.Entry<Integer, String>> lines = buttonLines(font, bounds);
        check(!lines.isEmpty(), "Actual button text must be visible");
        int first = lines.get(0).getKey(), last = lines.get(lines.size() - 1).getKey();
        check(Math.abs((first - bounds[1]) - (bounds[3] - last - 9)) <= 1,
            "Visible text block must be vertically centered");
    }

    private static void aligned(List<int[]> rows) {
        check(!rows.isEmpty(), "Buttons must be actually drawn");
        int[] first = rows.get(0);
        for (int[] row : rows) check(row[0] == first[0] && row[2] == first[2],
            "Every action has the same left and right edges");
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
        check(rows.size() == 2, "One button per setting");
        aligned(rows);
        for (int[] row : rows) {
            check(row[3] - row[1] >= 20, "All actions use a common minimum height");
            centered(font, row);
        }
        int[] one = font.positions.get("BBB"), two = font.positions.get("CCC");
        check(one != null && two != null && one[0] == two[0], "Projected result column is stable");
        check(compact(buttonText(font, rows.get(0))).contains(compact(L10n.tr("gtnhclienttweaks.migration.compare.cancel", "AAA")))
                && compact(buttonText(font, rows.get(1))).contains(compact(L10n.tr("gtnhclienttweaks.migration.compare.bring", "DDD"))),
            "Every action explicitly states the alternative result: " + font.drawn);
        rowColor(font, rows.get(0), "First", "BBB", true);
        rowColor(font, rows.get(1), "Second", "CCC", false);
        check(font.colors.get("First note") == UiChrome.TEXT_MUTED && font.colors.get("Second note") == UiChrome.TEXT_MUTED,
            "Both row states are legible; auxiliary notes stay subordinate");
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
        rowColor(font, buttons().get(0), "First", "BBB", true);
        rowColor(font, buttons().get(1), "Second", "DDD", true);
        click(card, buttons().get(1));
        check(count[1] == 2 && !second.checked && count[0] == 0, "Reverse action restores exactly that setting");
        draw(font, card, width, 270);
        int[] button = buttons().get(1);
        rowColor(font, buttons().get(0), "First", "BBB", true);
        rowColor(font, button, "Second", "CCC", false);
        card.click(button[2], button[1] + 6);
        check(count[1] == 2, "Space immediately outside button is not clickable");
    }

    private static void sharedWidthAndCenter(FontRenderer font, int width) {
        DetailCard card = new DetailCard("Options", UiChrome.TEXT_PRIMARY);
        card.selection = "1 / 3";
        DetailEntry shortEntry = card.addChange("Small", "small.key", new SettingChange("Off", "On"));
        shortEntry.selectable(false, () -> shortEntry.checked = !shortEntry.checked);
        DetailEntry medium = card.addChange("Medium", "medium.key", new SettingChange("100%", "57%"));
        medium.selectable(false, () -> medium.checked = !medium.checked);
        String longValue = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdefghijklmnopqrstuvwxyz";
        DetailEntry longEntry = card.addChange("Long", "long.key", new SettingChange("Keep", longValue));
        longEntry.selectable(true, () -> longEntry.checked = !longEntry.checked);
        // Keep enough subsequent content to reach the exact clipping offset without maxScroll clamping
        // it back into the fully visible button. These are ordinary non-clickable notes, not more actions.
        for (int i = 0; i < 12; i++) card.addText("Subsequent detail " + i, UiChrome.TEXT_MUTED);
        // Use a tall synthetic panel to measure all complete rows at the real detail width first.
        draw(font, card, width, 550);
        List<int[]> original = buttons();
        check(original.size() == 3, "Mixed-length fixture must draw three controls");
        aligned(original);
        check(original.get(0)[2] - original.get(0)[0] <= 160,
            "One long value cannot inflate all action buttons");
        check(buttonLines(font, original.get(2)).size() < (original.get(2)[3] - original.get(2)[1]) / 11,
            "Short current action has vertical room reserved for its longer alternative");
        for (int[] button : original) centered(font, button);
        click(card, original.get(2));
        check(!longEntry.checked, "Short centered action reverses the selection");
        draw(font, card, width, 550);
        List<int[]> changed = buttons();
        aligned(changed);
        for (int i = 0; i < original.size(); i++) {
            check(java.util.Arrays.equals(original.get(i), changed.get(i)), "Changing actions cannot move or resize any row");
            centered(font, changed.get(i));
        }
        check(buttonLines(font, changed.get(2)).size() > 1
            && compact(buttonText(font, changed.get(2))).contains(longValue), "Wrapped action remains complete and centered");
        // Scroll until its first line is covered by the pinned header; a visible continuation is still clickable.
        int[] longButton = changed.get(2);
        int firstLine = buttonLines(font, longButton).get(0).getKey();
        int headerHeight = GuiScreen.rectangles.stream().filter(r -> r[4] == 0xff252525)
            .mapToInt(r -> r[3] - r[1]).max().orElseThrow(AssertionError::new);
        int requestedScroll = Math.max(0, firstLine - 26 - headerHeight + 1);
        card.scrollY = requestedScroll;
        draw(font, card, width, 130);
        int clippedY = firstLine - card.scrollY;
        check(card.scrollY == requestedScroll
                && GuiScreen.rectangles.stream().anyMatch(r -> r[4] == 0xff252525
                    && clippedY >= r[1] && clippedY < r[3]),
            "Fixture must actually cover its first action line with the painted pinned heading");
        card.click(longButton[0] + 3, clippedY);
        check(!longEntry.checked, "A covered button line cannot change selection");
        int[] clipped = buttons().get(buttons().size() - 1);
        List<java.util.Map.Entry<Integer, String>> visible = buttonLines(font, clipped);
        check(!visible.isEmpty(), "Visible wrapped continuation must remain readable");
        card.click(clipped[0] + 3, visible.get(0).getKey() + 2);
        check(longEntry.checked, "Visible continuation performs the same reversible action");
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
        check(DetailRenderer.IMPORT_RETAINED_TEXT == UiChrome.TEXT_SECONDARY,
            "Unselected rows use the original readable medium gray rather than near-white");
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
                    sharedWidthAndCenter(font, width);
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
