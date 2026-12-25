package gtnhclienttweaks.ui;

import cpw.mods.fml.common.gameevent.TickEvent;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.ui.migration.MigrationScreen;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.I18n;
import lumien.custommainmenu.gui.GuiCustom;

/** Startup detection is read-only, once per client, and never opens over unrelated screens. */
public final class VerifyStartupRecoveryNotice {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void put(Path path, String text) throws Exception {
        Files.createDirectories(path.getParent());
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    private static Path backup(Path parent, String name, String terminal) throws Exception {
        Path path = Files.createDirectories(parent.resolve(name));
        put(path.resolve("manifest.json"), "{bad fixture");
        put(path.resolve("files/options.txt"), "not a trusted payload");
        if (!terminal.isEmpty()) put(path.resolve(terminal), "");
        return path;
    }

    private static Map<String, String> snapshot(Path game) throws Exception {
        Map<String, String> files = new TreeMap<>();
        try (java.util.stream.Stream<Path> nodes = Files.walk(game)) {
            for (Path p : (Iterable<Path>) nodes::iterator) {
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) files.put(game.relativize(p).toString(), "directory");
                else if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) files.put(game.relativize(p).toString(),
                    Base64.getEncoder().encodeToString(Files.readAllBytes(p)));
            }
        }
        return files;
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static FutureTask<?> future(RecoveryStartupNotice notice) throws Exception {
        return (FutureTask<?>) field(RecoveryStartupNotice.class, "check").get(notice);
    }

    private static void await(RecoveryStartupNotice notice) throws Exception {
        FutureTask<?> f = future(notice);
        check(f != null, "Actual eligible menu tick starts a background check");
        f.get(10, TimeUnit.SECONDS);
    }

    private static void tick(RecoveryStartupNotice notice, Minecraft mc) {
        notice.tick(mc, TickEvent.Phase.END);
    }

    private static RecoveryStartupNotice.Prompt prompt(RecoveryStartupNotice notice, Minecraft mc, GuiScreen menu)
            throws Exception {
        mc.field_71462_r = menu;
        tick(notice, mc);
        await(notice);
        tick(notice, mc);
        check(mc.field_71462_r instanceof RecoveryStartupNotice.Prompt, "Real eligible menu opens the recovery prompt");
        return (RecoveryStartupNotice.Prompt) mc.field_71462_r;
    }

    private static GuiButton button(GuiScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst()
            .orElseThrow(() -> new AssertionError("Missing actual button " + id));
    }

    private static void layout(RecoveryStartupNotice.Prompt screen, int width) {
        screen.field_146294_l = width;
        screen.field_146295_m = width <= 320 ? 240 : width == 732 ? 386 : 720;
        screen.func_73866_w_();
        GuiButton later = button(screen, 0), view = button(screen, 1);
        check(screen.field_146292_n.size() == 2, "Only Later and View recovery backups actions");
        for (GuiButton b : Arrays.asList(later, view)) {
            check(b.field_146128_h >= 0 && b.field_146129_i >= 0
                && b.field_146128_h + b.field_146120_f <= width
                && b.field_146129_i + b.field_146121_g <= screen.field_146295_m
                && !b.field_146126_j.isEmpty() && b.field_146124_l, "Buttons visible, usable and within the screen");
        }
        check(later.field_146128_h + later.field_146120_f <= view.field_146128_h
            || view.field_146128_h + view.field_146120_f <= later.field_146128_h
            || later.field_146129_i + later.field_146121_g <= view.field_146129_i
            || view.field_146129_i + view.field_146121_g <= later.field_146129_i, "Actions must not overlap");
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(-1, -1, 0);
        String key = "gtnhclienttweaks.migration.recoveryNotice.";
        check(later.field_146126_j.equals(L10n.tr(key + "later")) && view.field_146126_j.equals(L10n.tr(key + "view")),
            "Both button labels use the complete localized wording");
        String drawn = String.join("", screen.field_146289_q.drawn).replaceAll("\\s+", "");
        String expected = (L10n.tr(key + "title") + L10n.tr(key + "message")).replaceAll("\\s+", "");
        check(drawn.equals(expected), "All actual localized notice copy is drawn without truncation");
        for (Map.Entry<String, int[]> e : screen.field_146289_q.positions.entrySet()) {
            int[] xy = e.getValue();
            check(xy[0] >= 0 && xy[0] + screen.field_146289_q.func_78256_a(e.getKey()) <= width
                && xy[1] >= 0 && xy[1] + 9 <= screen.field_146295_m, "Actual prompt text remains on screen");
        }
    }

    public static void run() throws Exception {
        Path game = Files.createTempDirectory("ct-startup-recovery");
        Minecraft mc = Minecraft.func_71410_x();
        java.io.File previousGame = mc.field_71412_D;
        GuiScreen previousScreen = mc.field_71462_r;
        WorldClient previousWorld = mc.field_71441_e;
        int previousChanges = mc.screenChanges;
        String previousLanguage = I18n.getLanguage();
        try {
            check(!RecoveryStartupNotice.hasInterrupted(game) && snapshot(game).size() == 1,
                "Empty client detection must not create feature folders");
            mc.field_71412_D = game.toFile();
            mc.field_71441_e = null;
            GuiMainMenu emptyMenu = new GuiMainMenu();
            mc.field_71462_r = emptyMenu;
            RecoveryStartupNotice empty = new RecoveryStartupNotice();
            tick(empty, mc);
            await(empty);
            tick(empty, mc);
            check(mc.field_71462_r == emptyMenu && snapshot(game).size() == 1,
                "Actual empty-client startup does not show a notice or create directories");
            Path root = ClientTweaksPaths.backups(game);
            Path complete = backup(root, "20260101-010101-v1", "complete");
            put(complete.resolve("complete"), "kept=2");
            backup(root, "20260101-010102-v1", "rolled-back");
            backup(root, "20260101-010103", "");
            backup(game.resolve("gtnh-migration-backups"), "20260101-010104", "");
            backup(root, "not-a-managed-backup-v1", "");
            backup(ClientTweaksPaths.temp(game), "20260101-010105-v1", "");
            put(root.resolve("20260101-010106-v1"), "not a directory");
            check(!RecoveryStartupNotice.hasInterrupted(game), "Completed, rolled-back, legacy, private and unrelated artifacts do not trigger");
            Path interrupted = backup(root, "20260101-010107-v1", "");
            check(RecoveryStartupNotice.hasInterrupted(game), "A published interrupted directory triggers even when manifest/payload is invalid");
            backup(root, "20260101-010108-v1", "");
            Map<String,String> before = snapshot(game);
            check(RecoveryStartupNotice.hasInterrupted(game) && before.equals(snapshot(game)), "Multiple interruptions are read-only");
            check(RecoveryStartupNotice.isMainMenu(new GuiMainMenu())
                && RecoveryStartupNotice.isMainMenu(new GuiCustom("mainmenu"))
                && !RecoveryStartupNotice.isMainMenu(new GuiCustom("other"))
                && !RecoveryStartupNotice.isMainMenu(new GuiScreen()), "Only actual vanilla/CMM main-menu identities qualify");
            for (String variant : new String[]{"mainmenu_auto", "mainmenu_small", "mainmenu_normal", "mainmenu_large"})
                check(RecoveryStartupNotice.isMainMenu(new GuiCustom(variant)), "Recognized exact CMM title variant " + variant);
            check(!RecoveryStartupNotice.isMainMenu(new GuiCustom("mainmenu-other"))
                && !RecoveryStartupNotice.isMainMenu(new GuiCustom(null)), "Unknown title-like and null config names are ignored");
            mc.field_71412_D = game.toFile();
            GuiMainMenu menu = new GuiMainMenu();
            RecoveryStartupNotice notice = new RecoveryStartupNotice();
            mc.field_71462_r = menu;
            mc.field_71441_e = null;
            notice.tick(mc, TickEvent.Phase.START);
            check(future(notice) == null, "START tick is ignored");
            mc.field_71441_e = new WorldClient();
            tick(notice, mc);
            check(future(notice) == null, "Even a menu with actual loaded world cannot start detection");
            mc.field_71441_e = null;
            mc.field_71462_r = new GuiScreen();
            tick(notice, mc);
            check(future(notice) == null, "Ordinary/connection screens cannot start detection");
            mc.field_71462_r = menu;
            tick(notice, mc);
            GuiScreen other = new GuiScreen();
            mc.field_71462_r = other;
            await(notice);
            tick(notice, mc);
            check(mc.field_71462_r == other, "Completion must not steal a screen switched while worker ran");
            mc.field_71462_r = menu;
            tick(notice, mc);
            check(mc.field_71462_r instanceof RecoveryStartupNotice.Prompt, "Returning to menu presents queued notice");
            RecoveryStartupNotice.Prompt screen = (RecoveryStartupNotice.Prompt) mc.field_71462_r;
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (int width : new int[]{230, 320, 732, 1280}) layout(screen, width);
            }
            screen.clickCenter(button(screen, 0));
            check(mc.field_71462_r == menu, "Later returns to actual parent menu");
            tick(notice, mc);
            check(mc.field_71462_r == menu, "Later consumes the notice for this process");
            RecoveryStartupNotice second = new RecoveryStartupNotice();
            screen = prompt(second, mc, menu);
            layout(screen, 320);
            screen.func_73869_a((char) 27, 1);
            tick(second, mc);
            check(mc.field_71462_r == menu, "ESC returns and consumes this process; next coordinator can notice again");
            RecoveryStartupNotice unavailable = new RecoveryStartupNotice();
            FutureTask<Boolean> failed = new FutureTask<>(() -> { throw new java.io.IOException("fixture unavailable"); });
            failed.run();
            field(RecoveryStartupNotice.class, "check").set(unavailable, failed);
            tick(unavailable, mc);
            check(mc.field_71462_r == menu && before.equals(snapshot(game)),
                "A failed read neither invents a result nor disturbs current menu or data");
            RecoveryStartupNotice third = new RecoveryStartupNotice();
            screen = prompt(third, mc, menu);
            layout(screen, 732);
            screen.clickCenter(button(screen, 1));
            check(mc.field_71462_r instanceof MigrationScreen, "View opens the actual migration recovery screen");
            MigrationScreen recovery = (MigrationScreen) mc.field_71462_r;
            recovery.field_146294_l = 732;
            recovery.field_146295_m = 386;
            recovery.func_73866_w_();
            recovery.func_73876_c();
            Field page = field(MigrationScreen.class, "page");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!page.get(recovery).toString().equals("BACKUPS") && System.nanoTime() < deadline) {
                Thread.sleep(5);
                recovery.func_73876_c();
            }
            check(page.get(recovery).toString().equals("BACKUPS"), "Actual first tick loads existing backup list");
            for (int i = 0; i < 4; i++) recovery.func_73876_c();
            check(page.get(recovery).toString().equals("BACKUPS") && before.equals(snapshot(game)) && Files.exists(interrupted),
                "Listing does not automatically restore, mutate or erase interrupted records");
            RecoveryStartupNotice pending = new RecoveryStartupNotice();
            mc.field_71462_r = menu;
            tick(pending, mc);
            mc.field_71462_r = recovery;
            tick(pending, mc);
            await(pending);
            mc.field_71462_r = menu;
            tick(pending, mc);
            check(mc.field_71462_r == menu, "An already visited real recovery list consumes the pending startup notice");
        } finally {
            mc.field_71412_D = previousGame;
            mc.field_71462_r = previousScreen;
            mc.field_71441_e = previousWorld;
            mc.screenChanges = previousChanges;
            I18n.setLanguage(previousLanguage);
            try (java.util.stream.Stream<Path> nodes = Files.walk(game)) {
                for (Path p : nodes.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(p);
            }
        }
    }
}
