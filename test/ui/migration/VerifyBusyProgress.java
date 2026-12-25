package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.ui.UiChrome;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;

/** Capture real draw rectangles and labels while one worker changes phases. */
public final class VerifyBusyProgress {
    private static final int BORDER = 0xff171717, FILL = 0xff80b438;
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    private static Field field(String name) throws Exception {
        Field result = MigrationScreen.class.getDeclaredField(name);
        result.setAccessible(true); return result;
    }
    private static List<int[]> color(int color) {
        List<int[]> result = new ArrayList<>();
        for (int[] r : GuiScreen.rectangles) if (r[4] == color) result.add(r);
        return result;
    }
    private static void gauge(int x, int y, int width, int current, int total) {
        int right = x + width, top = y + 2, bottom = y + 7;
        check(GuiScreen.rectangles.stream().anyMatch(r -> r[4] == BORDER && r[0] == x
            && r[1] == top && r[2] == right && r[3] == top + 1), "Stable original dark progress frame at reserved coordinates");
        List<int[]> green = color(FILL);
        if (total > 0 && current >= 0) {
            int expected = (int) ((long) (width - 2) * Math.min(current, total) / total);
            if (expected == 0) { check(green.isEmpty(), "Zero progress has an empty interior"); return; }
            check(green.size() == 1 && green.get(0)[0] == x + 1 && green.get(0)[2] == x + 1 + expected,
                "Determinate fill follows real clamped progress");
        } else {
            check(green.size() == 1 && green.get(0)[2] - green.get(0)[0] < width - 2,
                "Unknown progress has a block, not a fake percentage or full bar");
        }
        for (int[] r : green) check(r[0] >= x + 1 && r[2] <= right - 1 && r[2] > r[0]
            && r[1] >= top + 1 && r[3] <= bottom - 1 && r[3] > r[1], "Fill stays within frame");
    }
    private static void actualScreen(int width, boolean home, String language) throws Exception {
        MigrationScreen screen = new MigrationScreen(null);
        screen.field_146289_q = new FontRenderer() {
            @Override public int func_78256_a(String text) {
                int width = 0;
                for (char ch : text.toCharArray()) width += ch > 127 ? 10 : ch == ' ' || ch == 'i' ? 3 : ch == '%' ? 7 : 6;
                return width;
            }
            @Override public String func_78269_a(String text, int width) {
                int end = 0, used = 0;
                while (end < text.length() && (used += func_78256_a(text.substring(end, end + 1))) <= width) end++;
                return text.substring(0, end);
            }
        };
        screen.field_146294_l = width;
        screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
        field("instance").set(screen, "Fixture client");
        field("currentPackVersion").set(screen, "GTNH 2.9.3");
        if (!home) {
            field("task").set(screen, HomePage.Task.ZIP);
            field("page").set(screen, MigrationScreen.Page.SOURCE);
        }
        BackgroundJob job = new BackgroundJob("Fixture", progress -> () -> {}, failure -> {});
        // No thread or real scan is started; publish the same progress events as the real listener.
        screen.activity.attach(job, "Fixture", true, false);
        screen.func_73866_w_();
        Method yMethod = MigrationScreen.class.getDeclaredMethod("statusY"); yMethod.setAccessible(true);
        int y = (Integer) yMethod.invoke(screen);
        HomePage page = (HomePage) field("home").get(screen);
        int x = home ? page.left : screen.frame.left;
        int available = home ? UiChrome.ENTRY_WIDTH : screen.frame.right - screen.frame.left;
        int bar = Math.min(56, available / 5), labelX = x + bar + 6;
        check(!home || x == width / 2 - available / 2, "Home container centered once");
        screen.activity.busySinceMs = System.currentTimeMillis() + 100_000L;
        GuiScreen.rectangles.clear(); screen.field_146289_q.lines.clear(); screen.func_73863_a(0, 0, 0);
        check(color(FILL).isEmpty() && !screen.activity.cancelBusyBtn.field_146124_l, "120ms debounce has not made status or cancel visible");
        screen.activity.busySinceMs = 0L;
        String longLabel = String.join("", java.util.Collections.nCopies(40, language.equals("zh_CN") ? "长阶段" : "Long stage "));
        int[][] stages = {{-1,0}, {19,100}, {-1,100}, {0,0}, {0,100}, {100,100}, {120,100}};
        for (int[] stage : stages) {
            job.onProgress(longLabel, stage[0], stage[1]);
            GuiScreen.rectangles.clear(); screen.field_146289_q.lines.clear(); screen.func_73863_a(0, 0, 0);
            gauge(x, y, bar, stage[0], stage[1]);
            FontRenderer fr = screen.field_146289_q;
            String shown = fr.lines.get(y);
            check(shown != null && fr.lineX.get(y) == labelX && labelX + fr.func_78256_a(shown) <= x + available,
                "Stage changes keep the same label anchor and trim to frame");
            if (stage[0] >= 0 && stage[1] > 0) {
                String percent = Math.min(100, stage[0]) + "%";
                check(shown.endsWith(percent), "Long stage clipping keeps actual percent: " + shown);
            } else check(!shown.contains("%"), "Unknown progress must not invent percentages");
        }
        check(screen.activity.cancelBusyBtn.field_146124_l, "Existing cancel timing and availability preserved");
        screen.activity.detach(); screen.func_73866_w_();
        GuiScreen.rectangles.clear(); screen.field_146289_q.lines.clear(); screen.func_73863_a(0, 0, 0);
        check(color(FILL).isEmpty() && !screen.field_146289_q.lines.containsKey(y), "Ending activity clears old green block and label");
    }
    private static void motion() {
        Set<Integer> positions = new HashSet<>();
        for (long elapsed : new long[]{0,250,500,750,1000,1500,2250,4000}) {
            GuiScreen.rectangles.clear(); UiChrome.drawActivityBar(30, 42, 86, 47, -1, 0, elapsed);
            gauge(30, 40, 56, -1, 0); positions.add(color(FILL).get(0)[0]);
        }
        check(positions.size() > 1, "Indeterminate green block moves over elapsed time");
        FontRenderer fr = new FontRenderer();
        GuiScreen.rectangles.clear(); UiChrome.drawBusyStatus(fr, 30, 40, 35, "", "Short", -1, 0, 0L);
        check(color(FILL).isEmpty() && color(BORDER).isEmpty(), "Insufficient width omits entire gauge");
        check(fr.lineX.get(40) == 30, "Omitted gauge releases label space consistently");
    }
    private static void diskUnknown() {
        TaskActivity activity = new TaskActivity(); BackgroundJob job = new BackgroundJob("RECHECK", p -> () -> {}, e -> {});
        activity.attach(job, "RECHECK", false, true);
        FontRenderer fr = new FontRenderer();
        String path = "Z:" + "/fixture 2 matches";
        job.onProgress(path, -1, 0); GuiScreen.rectangles.clear();
        activity.draw(fr, 10, 40, 220, true);
        gauge(10, 30, 44, -1, 0);
        check(path.equals(fr.lines.get(40)) && fr.lineX.get(40) == 10, "Disk path and count remain a full-width independent line");
        check(fr.drawn.stream().noneMatch(text -> text.contains("%")), "Disk RECHECK must not fabricate percentage");
        job.onProgress(path, 1, 3);
        GuiScreen.rectangles.clear(); fr.lines.clear();
        activity.draw(fr, 10, 40, 220, true);
        gauge(10, 30, 44, 1, 3);
        check(path.equals(fr.lines.get(40)) && fr.lineX.get(40) == 10
            && fr.lines.get(30).contains("1/3") && !fr.lines.get(30).contains("%"),
            "Disk counts stay separate from the full-width path in known phases");
        activity.detach();
    }
    public static void run() throws Exception {
        String prior = I18n.getLanguage(); List<int[]> old = GuiScreen.rectangles;
        GuiScreen.rectangles = new ArrayList<>();
        try {
            motion(); diskUnknown();
            for (String language : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(language);
                for (int width : new int[]{320, 732, 1280}) {
                    actualScreen(width, true, language); actualScreen(width, false, language);
                }
            }
        } finally { GuiScreen.rectangles = old; I18n.setLanguage(prior); }
    }
}
