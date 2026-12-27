package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.DiscoveredSource;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Full instance cards with measured proportional text, including a path taller than the viewport. */
public final class VerifyInstanceSourceList {
    private static final class Text {
        final String text;
        final int x, y, right;
        Text(String text, int x, int y, int right) {
            this.text = text; this.x = x; this.y = y; this.right = right;
        }
    }
    private static final class Font extends FontRenderer {
        final List<Text> calls = new ArrayList<>();
        @Override public int func_78256_a(String text) {
            int result = 0;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                result += c > 127 ? 9 : "il.: ".indexOf(c) >= 0 ? 3 : "WM".indexOf(c) >= 0 ? 8 : 6;
            }
            return result;
        }
        @Override public String func_78269_a(String text, int width) {
            int n = 0;
            while (n < text.length() && func_78256_a(text.substring(0, n + 1)) <= width) n++;
            return text.substring(0, n);
        }
        @Override public int func_78261_a(String text, int x, int y, int color) {
            int right = x + func_78256_a(text);
            calls.add(new Text(text, x, y, right));
            return right;
        }
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    public static void run() {
        String original = I18n.getLanguage();
        try {
            for (String language : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(language);
                for (int[] viewport : new int[][]{{320, 240}, {732, 386}, {1280, 720}})
                    checkSize(viewport[0], viewport[1], language);
            }
        } finally {
            I18n.setLanguage(original);
        }
    }

    private static void checkSize(int width, int height, String language) {
        Font font = new Font();
        int left = 22, right = Math.min(width - 22, 742), top = 56, bottom = Math.min(height - 74, 300);
        SourceBrowser browser = new SourceBrowser();
        StringBuilder name = new StringBuilder();
        Path path = Paths.get("synthetic");
        for (int i = 0; i < 90; i++) {
            path = path.resolve("Directory_" + i + "_longcomponent");
            name.append(i).append(" Example instance ");
        }
        Path shortPath = Paths.get("synthetic", "short");
        long date = 1800000000000L;
        browser.sources.add(new DiscoveredSource(shortPath, false, "Short", "not the path", "", "", "", "", 0, date));
        browser.sources.add(new DiscoveredSource(path, false, name.toString(), "not the path", "", "", "", "", 0, date));
        browser.sources.add(new DiscoveredSource(Paths.get("synthetic", "no-date"), false, "No date", "not the path"));
        ItemList list = new ItemList();
        list.interaction = ItemList.Interaction.INSTANCE;
        List<Path> scans = new ArrayList<>();
        int rowHeight = browser.instanceRows(list.rows, font, right - left, (p, n) -> scans.add(p));
        list.setBounds(left, right, top, rowHeight, false, 0, 0, top, bottom);
        list.finishInit(bottom, font);
        check(list.rows.size() == 3 && list.rows.stream().noneMatch(r -> r.detailCard != null),
            "Instance list must expose exactly one source row each, with no detail button/card");
        check(list.rows.get(1).description.equals(path.toString()) && list.rows.get(1).instanceLines.stream()
            .map(line -> line.left).reduce("", String::concat).endsWith(path.toString()),
            "Render from actual readable path without shortening or fake subtitle");
        ItemList.SourceLine header = list.rows.get(0).instanceLines.get(0);
        check(header.left.equals("Short") && header.right.equals(DetailContent.formatFullDate(date)),
            "Short title and real modification time align on first line");
        check(list.rows.get(1).rightMeta.equals(DetailContent.formatFullDate(date))
                && list.rows.get(2).rightMeta.isEmpty(),
            "Long title retains actual date; unavailable time stays absent");
        // Inspect actual rendered geometry, not merely the stored nominal card height.
        List<int[]> previousRects = GuiScreen.rectangles;
        GuiScreen.rectangles = new ArrayList<>();
        try {
            list.draw(font, 0, 0, true, false);
            Text title = font.calls.stream().filter(t -> t.text.equals("Short")).findFirst().orElseThrow(AssertionError::new);
            Text timestamp = font.calls.stream().filter(t -> t.text.equals(DetailContent.formatFullDate(date)))
                .findFirst().orElseThrow(AssertionError::new);
            Text shortPathText = font.calls.stream().filter(t -> t.text.equals(shortPath.toString()))
                .findFirst().orElseThrow(AssertionError::new);
            int cardBottom = list.rowY(1) - 5;
            check(GuiScreen.rectangles.stream().anyMatch(r -> r[0] == left && r[1] == top
                    && r[2] == right && r[3] == cardBottom), "Actual first card background bounds");
            check(title.y == timestamp.y && shortPathText.y - title.y == 12
                    && title.y - top == 6 && cardBottom - shortPathText.y - 9 == 6,
                "Two-line card must have equal real top/bottom padding, matched title/date and 12px pitch");
            int longCardHeight = list.rowY(2) - list.rowY(1) - 5;
            check(longCardHeight == 12 + 9 + 12 * (list.rows.get(1).instanceLines.size() - 1),
                "Oversized card uses the same balanced padding and text pitch");
        } finally {
            GuiScreen.rectangles = previousRects;
        }
        Set<String> allDrawn = new HashSet<>();
        int steps = 0;
        while (true) {
            font.calls.clear();
            list.draw(font, left + 5, top + 10, true, false);
            check(list.capacity > 0, "A partially visible oversized card must still render and respond");
            for (int i = 0; i < font.calls.size(); i++) {
                Text text = font.calls.get(i);
                check(text.x >= left + 10 && text.right <= right - 10 && text.y >= top && text.y + 9 <= bottom,
                    "Text escaped the measured viewport: " + width + "/" + language);
                allDrawn.add(text.text);
                for (int j = 0; j < i; j++) {
                    Text other = font.calls.get(j);
                    if (other.y == text.y)
                        check(other.right <= text.x || text.right <= other.x, "Title/date overlap");
                }
            }
            int old = list.offset;
            list.wheel(-1, left + 20, top + 10, true);
            if (list.offset == old) break;
            check(list.offset > old && list.offset <= old + 12 && ++steps < 3000, "Source wheel scrolls real lines");
        }
        for (ItemList.Row row : list.rows)
            for (ItemList.SourceLine line : row.instanceLines) {
                check(line.left.isEmpty() || allDrawn.contains(line.left), "Complete wrapped left text must be reachable");
                check(line.right.isEmpty() || allDrawn.contains(line.right), "Complete time must be reachable");
            }
        check(steps > 0 && !list.fullDetail && list.inspectedRow == null, "Scrollable source list cannot open hidden details");
        list.scroll(0);
        check(!list.handleRowClick(left + 8, top + 7, 1) && scans.isEmpty(), "Right click is no-op");
        check(!list.handleRowClick(left + 8, top + 7, 0, false) && scans.isEmpty(), "Busy browsing must not select");
        check(list.handleRowClick(left + 8, top + 7, 0) && scans.equals(java.util.Collections.singletonList(shortPath)),
            "Left click still starts exact source selection");
        list.scrollKey(208);
        check(list.offset == 12, "Keyboard moves by a complete source text line");
        check(list.handleScrollbarClick(right + 4, bottom - 7, 0, true), "Scrollbar remains available during read-only browsing");
        list.mouseReleased();
        check(list.offset > 12 && !list.fullDetail, "Scrollbar reaches later parts without detail view");
    }
}
