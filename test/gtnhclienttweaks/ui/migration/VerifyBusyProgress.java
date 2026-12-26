package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiButton;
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
    private static void actualScreen(int width, boolean home, HomePage.Task task, String language) throws Exception {
        boolean quickClientSearch = home && task == HomePage.Task.INSTANCE;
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
        field("task").set(screen, task);
        if (!home) field("page").set(screen, MigrationScreen.Page.SOURCE);
        screen.func_73866_w_();
        GuiButton idleDone = home ? button(screen, 0) : null;
        GuiButton idleInstance = home ? button(screen, HomePage.Task.INSTANCE.id) : null;
        BackgroundJob job = new BackgroundJob("Fixture", progress -> () -> {}, failure -> {});
        // No thread or real scan is started; publish the same progress events as the real listener.
        screen.activity.attach(job, "Fixture", true, false);
        screen.func_73866_w_();
        GuiButton instance = home ? button(screen, HomePage.Task.INSTANCE.id) : null;
        if (home) {
            String expected = quickClientSearch ? UiChrome.ellipsis(screen.field_146289_q,
                L10n.tr("gtnhclienttweaks.migration.worker.recheckingClients"), instance.field_146120_f - 10)
                : idleInstance.field_146126_j;
            check(expected.equals(instance.field_146126_j) && sameBounds(idleInstance, instance)
                && !instance.field_146124_l && screen.field_146289_q.func_78256_a(expected) <= instance.field_146120_f - 10,
                "Only quick search relabels its disabled native button without moving it");
            screen.clickCenter(instance);
            check(screen.activity.current() == job, "Disabled search entry cannot start another worker");
        }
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
            FontRenderer fr = screen.field_146289_q;
            String shown = fr.lines.get(y);
            if (quickClientSearch) {
                check(color(FILL).isEmpty() && color(BORDER).isEmpty(), "Home quick search has no progress gauge");
                check(shown == null && instance == button(screen, HomePage.Task.INSTANCE.id)
                    && instance.field_146126_j.equals(UiChrome.ellipsis(fr,
                        L10n.tr("gtnhclienttweaks.migration.worker.recheckingClients"), instance.field_146120_f - 10)),
                    "Home quick search shows status only in its original native button");
                continue;
            }
            gauge(x, y, bar, stage[0], stage[1]);
            check(shown != null && fr.lineX.get(y) == labelX && labelX + fr.func_78256_a(shown) <= x + available,
                "Stage changes keep the same label anchor and trim to frame");
            if (stage[0] >= 0 && stage[1] > 0) {
                String percent = Math.min(100, stage[0]) + "%";
                check(shown.endsWith(percent), "Long stage clipping keeps actual percent: " + shown);
            } else check(!shown.contains("%"), "Unknown progress must not invent percentages");
        }
        GuiButton cancel = screen.activity.cancelBusyBtn;
        check(cancel.field_146124_l, "Existing cancel timing and availability preserved");
        if (home) check(sameBounds(cancel, idleDone), "Home cancel replaces Done in place");
        if (quickClientSearch) {
            screen.clickCenter(cancel); screen.func_73876_c();
            GuiButton restored = button(screen, HomePage.Task.INSTANCE.id);
            check(!screen.activity.busy() && screen.field_146292_n.stream().allMatch(b -> b.field_146124_l)
                && restored.field_146126_j.equals(idleInstance.field_146126_j) && sameBounds(idleInstance, restored),
                "Cancelling quick search restores all menu actions and the original label");
            quickSearchCompletion(screen, y, idleInstance);
        } else { screen.activity.detach(); screen.func_73866_w_(); }
        GuiScreen.rectangles.clear(); screen.field_146289_q.lines.clear(); screen.func_73863_a(0, 0, 0);
        check(color(FILL).isEmpty() && !screen.field_146289_q.lines.containsKey(y), "Ending activity clears old green block and label");
    }
    private static GuiButton button(MigrationScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst().get();
    }
    private static boolean sameBounds(GuiButton a, GuiButton b) {
        return a.field_146128_h == b.field_146128_h && a.field_146129_i == b.field_146129_i
            && a.field_146120_f == b.field_146120_f && a.field_146121_g == b.field_146121_g;
    }
    private static void quickSearchCompletion(MigrationScreen screen, int y, GuiButton idleInstance) throws Exception {
        Method worker = MigrationScreen.class.getDeclaredMethod("worker", String.class, String.class,
            boolean.class, boolean.class, BackgroundJob.Work.class);
        worker.setAccessible(true);
        String title = L10n.tr("gtnhclienttweaks.migration.worker.recheckingClients");
        BackgroundJob.Work failing = listener -> { throw new java.io.IOException("Fixture failure"); };
        worker.invoke(screen, title, title, true, false, failing);
        finishWorker(screen);
        GuiButton restored = button(screen, HomePage.Task.INSTANCE.id);
        check(!screen.activity.busy() && restored.field_146124_l && restored.field_146126_j.equals(idleInstance.field_146126_j)
            && sameBounds(restored, idleInstance), "Failure restores the native menu action");
        GuiScreen.rectangles.clear(); screen.field_146289_q.lines.clear(); screen.func_73863_a(0, 0, 0);
        FontRenderer font = screen.field_146289_q;
        check(font.drawn.stream().anyMatch(line -> line.contains("Fixture failure") && font.positions.get(line)[1] == y)
            && color(FILL).isEmpty() && color(BORDER).isEmpty(), "A failure still appears in the existing error area");
        Method go = MigrationScreen.class.getDeclaredMethod("go", MigrationScreen.Page.class, int.class);
        go.setAccessible(true);
        BackgroundJob.Work success = listener -> () -> {
            try { go.invoke(screen, MigrationScreen.Page.SOURCE, 0); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        };
        worker.invoke(screen, title, title, true, false, success);
        finishWorker(screen);
        check(!screen.activity.busy() && field("page").get(screen) == MigrationScreen.Page.SOURCE,
            "Successful discovery completes into the existing source page");
        go.invoke(screen, MigrationScreen.Page.HOME, 0);
        restored = button(screen, HomePage.Task.INSTANCE.id);
        check(restored.field_146124_l && restored.field_146126_j.equals(idleInstance.field_146126_j)
            && sameBounds(restored, idleInstance), "Returning from discovery has the idle entry label");
    }
    private static void finishWorker(MigrationScreen screen) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (screen.activity.current().completion() == null && System.nanoTime() < deadline) Thread.sleep(1L);
        check(screen.activity.current().completion() != null, "Synthetic worker completed");
        screen.func_73876_c();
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
        activity.draw(fr, 10, 40, 220, true, false);
        gauge(10, 30, 44, -1, 0);
        check(path.equals(fr.lines.get(40)) && fr.lineX.get(40) == 10, "Disk path and count remain a full-width independent line");
        check(fr.drawn.stream().noneMatch(text -> text.contains("%")), "Disk RECHECK must not fabricate percentage");
        job.onProgress(path, 1, 3);
        GuiScreen.rectangles.clear(); fr.lines.clear();
        activity.draw(fr, 10, 40, 220, true, false);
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
                    actualScreen(width, true, HomePage.Task.INSTANCE, language);
                    actualScreen(width, true, HomePage.Task.EXPORT, language);
                    actualScreen(width, true, HomePage.Task.RESTORE, language);
                    actualScreen(width, true, HomePage.Task.ZIP, language);
                    actualScreen(width, false, HomePage.Task.INSTANCE, language);
                    actualScreen(width, false, HomePage.Task.ZIP, language);
                }
            }
        } finally { GuiScreen.rectangles = old; I18n.setLanguage(prior); }
    }
}
