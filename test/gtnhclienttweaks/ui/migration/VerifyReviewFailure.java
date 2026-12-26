package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.model.MigrationItem;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;

/** Full Screen path: actual export worker fails, error reading returns to same frozen review, retry succeeds. */
public final class VerifyReviewFailure {
    private static void check(boolean value, String description) {
        if (!value) throw new AssertionError(description);
    }

    private static Field field(String name) throws Exception {
        Field f = MigrationScreen.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Object invoke(MigrationScreen screen, String name, Class<?>[] types, Object... args) throws Exception {
        Method m = MigrationScreen.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(screen, args);
    }

    private static void press(MigrationScreen screen, int id) {
        GuiButton b = screen.field_146292_n.stream().filter(button -> button.field_146127_k == id)
            .findFirst().orElseThrow(() -> new AssertionError("Button missing: " + id));
        check(b.field_146124_l, "Button disabled: " + id);
        screen.clickCenter(b);
    }

    private static void edit(MigrationScreen screen, GuiTextField field, String value) {
        screen.func_73864_a(field.xPos + 1, field.yPos + 1, 0);
        check(field.func_146206_l(), "Expected actual input focus");
        field.func_146180_a(value);
        screen.func_73869_a((char) 0, 0);
    }

    private static void waitForWorker(MigrationScreen screen) throws Exception {
        check(screen.activity.busy(), "Action should start real worker");
        // Join only the synthetic fixture worker rather than sleeping on a guessed completion time.
        Field threadField = BackgroundJob.class.getDeclaredField("thread");
        threadField.setAccessible(true);
        Thread thread = (Thread) threadField.get(screen.activity.current());
        thread.join(10000);
        check(!thread.isAlive(), "Fixture worker timed out");
        screen.func_73876_c();
        check(!screen.activity.busy(), "Completion should detach worker");
    }

    static void run(Path temp) throws Exception {
        Path game = Files.createDirectory(temp.resolve("game"));
        Files.write(game.resolve("options.txt"), "soundCategory_music:0.5\n".getBytes(StandardCharsets.UTF_8));
        Path closedParent = Files.write(temp.resolve("not-a-directory"), new byte[]{18});
        Path failing = closedParent.resolve("output.zip");
        Path good = temp.resolve("retry-from-screen.zip");
        Minecraft mc = Minecraft.func_71410_x();
        File oldGame = mc.field_71412_D;
        try {
            mc.field_71412_D = game.toFile();
            long[] now = {1_000_000_000L};
            MigrationScreen screen = new MigrationScreen(null, () -> now[0]);
            screen.field_146294_l = 320;
            screen.field_146295_m = 240;
            field("task").set(screen, HomePage.Task.EXPORT);
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.EXPORT, game, game, "", "", message -> {});
            for (MigrationItem item : preview.items) item.choose(true);
            screen.bindPreview(preview);
            press(screen, 3);
            Object plan = field("plan").get(screen);
            screen.exportForm.enterManualFallback();
            screen.func_73866_w_();
            Path competing = temp.resolve("appeared-after-name.zip");
            edit(screen, screen.exportForm.pathField, competing.toString());
            Files.write(competing, new byte[]{19});
            check(screen.exportForm.canConfirm(false), "Input checks syntax without probing an existing path");
            press(screen, 3);
            waitForWorker(screen);
            check(Files.readAllBytes(competing)[0] == 19 && field("plan").get(screen) == plan
                    && !((String) field("error").get(screen)).isEmpty(),
                "A competing destination appearing after editing is refused in the worker, preserving the plan");
            edit(screen, screen.exportForm.pathField, failing.toString());
            edit(screen, screen.exportForm.noteField, "worker retry note");
            check(screen.exportForm.canConfirm(false), "Valid format reaches worker even when parent unavailable");
            press(screen, 3);
            waitForWorker(screen);
            String error = (String) field("error").get(screen);
            check(!error.isEmpty() && field("page").get(screen) == MigrationScreen.Page.REVIEW,
                "Real export I/O failure is visible and remains in review");
            check(!Files.exists(failing) && Files.readAllBytes(closedParent)[0] == 18,
                "Failure must not overwrite conflicting parent");
            check(screen.exportForm.nameField == null && screen.exportForm.pathField.func_146179_b().equals(failing.toString())
                && screen.exportForm.exportNote.equals("worker retry note"), "Review failure preserves entered destination and note");
            int right = (Integer) invoke(screen, "errorRight", new Class<?>[0]);
            int start = (Integer) invoke(screen, "errorActionX", new Class<?>[]{int.class}, right);
            int y = (Integer) invoke(screen, "statusY", new Class<?>[0]);
            int offset = screen.list.offset;
            screen.func_73864_a(start + 1, y + 1, 0);
            check((Boolean) field("readingError").get(screen) && screen.frame.pageCards.stream()
                .flatMap(card -> card.entries.stream()).anyMatch(entry -> error.equals(entry.value)),
                "Error action opens full actual exception text");
            press(screen, 0);
            check(!(Boolean) field("readingError").get(screen) && field("plan").get(screen) == plan
                && screen.list.offset == offset && error.equals(field("error").get(screen))
                && screen.exportForm.exportNote.equals("worker retry note"), "Returning restores review and unchanged input");
            int destination = -1;
            for (int i = 0; i < screen.list.rows.size(); i++) if ("review:destination".equals(screen.list.rows.get(i).inspectKey)) destination = i;
            check(destination >= 0 && screen.list.capacity > 0, "Destination row is present at 320x240");
            screen.list.scroll(destination);
            screen.func_73864_a(screen.list.left + 12, screen.list.rowY(destination) + 5, 0);
            check(!screen.list.fullDetail, "Narrow review defers single-click detail for double-click detection");
            now[0] += SelectionView.DOUBLE_CLICK_NANOS - 1;
            screen.func_73876_c();
            check(!screen.list.fullDetail, "Detail remains closed until double-click interval expires");
            now[0]++;
            screen.func_73876_c();
            check(screen.list.fullDetail && screen.list.inspectedRow.detailCard.entries.stream()
                .anyMatch(entry -> entry.isPath && failing.toString().equals(entry.value)), "Narrow explicit reading opens full destination");
            press(screen, 0);
            check(!screen.list.fullDetail && screen.exportForm.pathField != null, "Returning to actual path editor");
            edit(screen, screen.exportForm.pathField, good.toString());
            check(screen.exportForm.exportNote.equals("worker retry note"), "Editing only path preserves note");
            press(screen, 3);
            waitForWorker(screen);
            check(field("page").get(screen) == MigrationScreen.Page.DONE && Files.isRegularFile(good)
                && screen.exportForm.doneNote.equals("worker retry note"), "Retry really exports edited path and same note");
        } finally {
            mc.field_71412_D = oldGame;
        }
    }
}
