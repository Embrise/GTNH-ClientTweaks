package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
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
    private static void paint(MigrationScreen screen, int percent) {
        ReviewFooter footer = screen.frame.reviewFooter;
        GuiScreen.rectangles.clear(); screen.field_146289_q.lines.clear(); screen.func_73863_a(-1, -1, 0);
        int x = footer.left, right = footer.right, y = footer.barY;
        check(GuiScreen.rectangles.stream().filter(r -> r[4] == BORDER && r[0] == x && r[1] == y
            && r[2] == right && r[3] == y + 1).count() == 1, "One actual long activity bar in its fixed slot");
        List<int[]> fill = new ArrayList<>();
        for (int[] r : GuiScreen.rectangles) if (r[4] == FILL && r[1] >= y && r[3] <= y + 6) fill.add(r);
        int w = (int) ((long) (right - x - 2) * percent / 100);
        check(w == 0 ? fill.isEmpty() : fill.size() == 1 && fill.get(0)[0] == x + 1
                && fill.get(0)[2] == x + 1 + w, "Estimated total determinate fill matches the milestone");
        String label = screen.field_146289_q.lines.get(footer.feedbackY);
        String full = L10n.tr("gtnhclienttweaks.migration.worker.estimatedOverall", percent);
        String shortLabel = L10n.tr("gtnhclienttweaks.migration.worker.estimatedOverallShort", percent);
        int[] anchor = screen.field_146289_q.positions.get(label);
        check((full.equals(label) || shortLabel.equals(label)) && anchor[0] + screen.field_146289_q.func_78256_a(label) == right,
            "Exactly the estimated overall percentage is anchored at the bar's right edge: " + label);
        check(screen.field_146289_q.positions.entrySet().stream().filter(e -> e.getValue()[1] == footer.feedbackY)
            .filter(e -> e.getKey().contains("%")).count() == 1,
            "No second stage percentage is rendered");
    }

    private static String phase(MigrationScreen screen) {
        ReviewFooter f = screen.frame.reviewFooter;
        return screen.field_146289_q.positions.entrySet().stream()
            .filter(e -> e.getValue()[0] == f.left && e.getValue()[1] == f.feedbackY)
            .map(java.util.Map.Entry::getKey).findFirst().orElse("");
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
        paint(screen, 0);
        job.onImportProgress("Checking",0);
        job.onImportProgress(null,5);
        paint(screen,5);
        job.onImportProgress("Preparing",10);
        paint(screen,10);
        String copying = L10n.tr("gtnhclienttweaks.migration.world.copy", "Map", 1, 10);
        job.onProgress(copying, 0, 10);
        job.onImportProgress(null,42);
        paint(screen,42);
        String shown = phase(screen);
        check(!shown.isEmpty() && copying.startsWith(shown.replace("...", "")) && !shown.contains("0/10"),
            "Preparation displays the actual producer's stage text once, without a generic count");
        // The old per-phase count may refer to MiB or another local denominator, never the overall bar.
        job.onProgress("Chunk 9/10 MiB", 9, 10);
        paint(screen,42);
        job.onImportProgress("Rechecking",75);
        paint(screen,75);
        job.onImportProgress(null,85);
        paint(screen,85);
        job.onCommitProgress(L10n.tr(COMMIT),0,6);
        paint(screen,85);
        job.onCommitProgress(L10n.tr(COMMIT),2,6);
        job.onProgress("World copy", 99,100);
        paint(screen,90);
        check(phase(screen).startsWith(L10n.tr(COMMIT)),
            "Legacy stage changes never replace the commit label or overall estimate");
        job.onCommitProgress(L10n.tr(COMMIT),5,6);
        paint(screen,99);
        job.onCommitProgress(L10n.tr(ROLLBACK),-1,0);
        job.onProgress("Other phase",1,1);
        job.onImportProgress("Old phase",75);
        paint(screen,99);
        check(!phase(screen).isEmpty() && L10n.tr(ROLLBACK).startsWith(phase(screen).replace("...", "")),
            "Rollback freezes the estimate and displays its actual label");
        check(java.util.Arrays.equals(initial,geometry(screen)), "All progress phases and rollback keep the same list and controls");
        screen.func_73869_a((char)0,1);
        screen.clickCenter(button(screen,0)); screen.clickCenter(button(screen,3));
        check(screen.activity.current() == job, "Busy review input cannot cancel or repeat the worker");
        screen.activity.detach();
    }

    /** Real worker handoff: even after the last filesystem action, closure can still fail. */
    private static void completion(boolean fail, boolean noWrites) throws Exception {
        CountDownLatch reached = new CountDownLatch(1), release = new CountDownLatch(1);
        int[] done = {0}, errors = {0};
        BackgroundJob job = new BackgroundJob("Preparing", listener -> {
            listener.onImportProgress("Checking",0);
            listener.onImportProgress("Rechecked",85);
            if (!noWrites) listener.onCommitProgress(L10n.tr(COMMIT),3,4);
            reached.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Worker fixture timed out");
            if (fail) throw new java.io.IOException("Synthetic close failure");
            return () -> done[0]++;
        }, e -> errors[0]++);
        TaskActivity activity = new TaskActivity(); activity.attach(job,"Import",false,true);
        job.start();
        try {
            check(reached.await(10,TimeUnit.SECONDS) && job.progress().importEstimate == (noWrites ? 85 : 99)
                && job.completion() == null, "Estimated total is below 100 while actual work is still running");
        } finally { release.countDown(); }
        Thread thread = (Thread) field(BackgroundJob.class,"thread").get(job);
        thread.join(10000);
        check(!thread.isAlive() && job.completion() != null, "Actual worker provides completion");
        BackgroundJob.Progress p = job.progress();
        check(p.importEstimate == (fail ? (noWrites ? 85 : 99) : 100),
            "Only actual success, including no-write success, can reach 100");
        if (!noWrites) check(fail ? p.commitCurrent == -1 && p.commitTotal == 0
            : p.commitCurrent == 4 && p.commitTotal == 4, "Original typed commit completion remains correct");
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
            completion(false, false); completion(true, false);
            completion(false, true); completion(true, true);
        } finally {
            mc.field_71412_D = old; GuiScreen.rectangles = oldRects; I18n.setLanguage(prior);
            try (java.util.stream.Stream<Path> paths = Files.walk(temp)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
}
