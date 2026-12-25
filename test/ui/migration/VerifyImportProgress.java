package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** The import review's actual draw, worker snapshots and non-cancellable input path. */
public final class VerifyImportProgress {
    private static final int BORDER = 0xff171717, FILL = 0xff80b438;
    private static final String COMMIT = "gtnhclienttweaks.migration.worker.commitStage";
    private static final String ROLLBACK = "gtnhclienttweaks.migration.worker.rollingBack";

    private static void check(boolean ok, String description) { if (!ok) throw new AssertionError(description); }
    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name); f.setAccessible(true); return f;
    }
    private static GuiButton button(MigrationScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst().get();
    }
    private static int[] geometry(MigrationScreen screen) {
        ReviewFooter f = screen.frame.reviewFooter;
        return new int[]{f.left, f.right, f.feedbackY, f.barY, f.listEnd, f.rangeY, f.rangeRight,
            button(screen, 0).field_146129_i, button(screen, 3).field_146129_i, screen.frame.listY};
    }
    private static void paint(MigrationScreen screen, int current, int total, boolean percentage) {
        ReviewFooter footer = screen.frame.reviewFooter;
        GuiScreen.rectangles.clear(); screen.field_146289_q.lines.clear(); screen.func_73863_a(-1, -1, 0);
        int x = footer.left, right = footer.right, y = footer.barY;
        check(GuiScreen.rectangles.stream().filter(r -> r[4] == BORDER && r[0] == x && r[1] == y
            && r[2] == right && r[3] == y + 1).count() == 1, "One actual long activity bar in its fixed slot");
        List<int[]> fill = new ArrayList<>();
        for (int[] r : GuiScreen.rectangles) if (r[4] == FILL && r[1] >= y && r[3] <= y + 6) fill.add(r);
        if (total > 0 && current >= 0) {
            int w = (int) ((long) (right - x - 2) * current / total);
            check(w == 0 ? fill.isEmpty() : fill.size() == 1 && fill.get(0)[0] == x + 1
                    && fill.get(0)[2] == x + 1 + w, "Only actual commit actions determine the fill");
        } else check(fill.size() == 1 && fill.get(0)[2] - fill.get(0)[0] < right - x - 2,
            "The unknown preparation or rollback uses a moving block, not fake progress");
        String label = screen.field_146289_q.lines.get(footer.feedbackY);
        check(label != null && screen.field_146289_q.lineX.get(footer.feedbackY) == x
            && screen.field_146289_q.func_78256_a(label) <= right - x, "Progress label stays in its measured slot");
        check(label.contains("%") == percentage, "Only a real commit count may show a percentage: " + label);
        if (percentage) check(label.endsWith(100L * current / total + "%"), "Displayed commit percentage is exact");
    }

    private static MigrationScreen review(Path target, Path source, int width, int height) throws Exception {
        MigrationScreen screen = new MigrationScreen(null);
        screen.field_146289_q = new VerifyExplicitReading.ProportionalFont();
        screen.field_146294_l = width; screen.field_146295_m = height;
        field(MigrationScreen.class,"task").set(screen, HomePage.Task.INSTANCE);
        field(MigrationScreen.class,"instance").set(screen, "Current Fixture");
        field(MigrationScreen.class,"currentPackVersion").set(screen, "GTNH 2.9.3");
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "2.9.3", message -> {});
        for (MigrationItem item : preview.items) item.choose(true);
        screen.bindPreview(preview);
        screen.clickCenter(button(screen,3));
        check(field(MigrationScreen.class,"page").get(screen) == MigrationScreen.Page.REVIEW
            && button(screen,3).field_146124_l, "Actual Step 3 can review a selected ordinary screenshot");
        return screen;
    }

    private static void screenProgress(Path target, Path source, int width, int height) throws Exception {
        MigrationScreen screen = review(target, source, width, height);
        int[] initial = geometry(screen);
        BackgroundJob job = new BackgroundJob("Preparing", listener -> () -> {}, failure -> {});
        screen.activity.attach(job, "Import", false, true);
        screen.func_73866_w_();
        check(java.util.Arrays.equals(initial,geometry(screen)), "Starting a write does not shift the geometry");
        check(!button(screen,0).field_146124_l && !button(screen,3).field_146124_l,
            "Writing cannot cancel, navigate or start a second job");
        String copying = L10n.tr("gtnhclienttweaks.migration.world.copy", "Map", 1, 10);
        job.onProgress(copying, 0, 10);
        paint(screen, -1,0,false);
        String shown = screen.field_146289_q.lines.get(screen.frame.reviewFooter.feedbackY);
        check(shown.equals(copying) && shown.contains("1/10") && !shown.contains("0/10"),
            "Preparation renders the actual producer text once, without a duplicate counter");
        job.onCommitProgress(L10n.tr(COMMIT),0,6);
        paint(screen,0,6,true);
        job.onCommitProgress(L10n.tr(COMMIT),2,6);
        job.onProgress("World copy", 99,100);
        paint(screen,2,6,true);
        check(screen.field_146289_q.lines.get(screen.frame.reviewFooter.feedbackY).startsWith(L10n.tr(COMMIT)),
            "Legacy phase changes do not replace the measured commit stage or denominator");
        job.onCommitProgress(L10n.tr(COMMIT),5,6);
        paint(screen,5,6,true);
        job.onCommitProgress(L10n.tr(ROLLBACK),-1,0);
        job.onProgress("Other phase",1,1);
        paint(screen,-1,0,false);
        check(java.util.Arrays.equals(initial,geometry(screen)), "All progress phases and rollback keep the same list and controls");
        screen.func_73869_a((char)0,1);
        screen.clickCenter(button(screen,0)); screen.clickCenter(button(screen,3));
        check(screen.activity.current() == job, "Busy review input cannot cancel or repeat the worker");
        screen.activity.detach();
    }

    /** Real worker handoff: even after the last filesystem action, closure can still fail. */
    private static void completion(boolean fail) throws Exception {
        CountDownLatch reached = new CountDownLatch(1), release = new CountDownLatch(1);
        int[] done = {0}, errors = {0};
        BackgroundJob job = new BackgroundJob("Preparing", listener -> {
            listener.onCommitProgress(L10n.tr(COMMIT),3,4);
            reached.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Worker fixture timed out");
            if (fail) throw new java.io.IOException("Synthetic close failure");
            return () -> done[0]++;
        }, e -> errors[0]++);
        TaskActivity activity = new TaskActivity(); activity.attach(job,"Import",false,true);
        job.start();
        try {
            check(reached.await(10,TimeUnit.SECONDS) && job.progress().commitCurrent == 3 && job.completion() == null,
                "Not complete while the actual work is still running");
        } finally { release.countDown(); }
        Thread thread = (Thread) field(BackgroundJob.class,"thread").get(job);
        thread.join(10000);
        check(!thread.isAlive() && job.completion() != null, "Actual worker provides completion");
        BackgroundJob.Progress p = job.progress();
        check(fail ? p.commitCurrent == -1 && p.commitTotal == 0 : p.commitCurrent == 4 && p.commitTotal == 4,
            "Only actual success fills the final commit step");
        activity.tick(); activity.tick();
        check(!activity.busy() && done[0] == (fail ? 0 : 1) && errors[0] == (fail ? 1 : 0),
            "Completion runs once, then immediately releases the same worker");
    }

    public static void run() throws Exception {
        String prior = I18n.getLanguage(); List<int[]> oldRects = GuiScreen.rectangles;
        Minecraft mc = Minecraft.func_71410_x(); File old = mc.field_71412_D;
        Path temp = Files.createTempDirectory("review-progress-ui");
        try {
            Path source = Files.createDirectories(temp.resolve("source")), target = Files.createDirectories(temp.resolve("target"));
            Files.createDirectories(source.resolve("screenshots"));
            Files.write(source.resolve("screenshots/progress.png"),new byte[]{1,2});
            mc.field_71412_D = target.toFile(); GuiScreen.rectangles = new ArrayList<>();
            for (String lang : new String[]{"en_US","zh_CN"}) {
                I18n.setLanguage(lang);
                for (int[] size : new int[][]{{230,240},{320,240},{510,320},{732,386},{1280,720}})
                    screenProgress(target,source,size[0],size[1]);
            }
            completion(false); completion(true);
        } finally {
            mc.field_71412_D = old; GuiScreen.rectangles = oldRects; I18n.setLanguage(prior);
            try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
}
