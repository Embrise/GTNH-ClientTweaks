package gtnhclienttweaks.ui;

import cpw.mods.fml.common.gameevent.TickEvent;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.ui.migration.MigrationScreen;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Constructor;
import java.io.ByteArrayInputStream;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.transfer.BackupTransaction.InterruptedRecord;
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

    private static List<String> layout(RecoveryStartupNotice.Prompt screen, int width) throws Exception {
        screen.field_146294_l = width;
        screen.field_146295_m = width < 200 ? 320 : width <= 320 ? 240 : width == 500 ? 320 : width == 732 ? 386 : 720;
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
        boolean incomplete = field(RecoveryStartupNotice.Prompt.class, "incomplete").getBoolean(screen);
        StringBuilder expectedText = new StringBuilder(L10n.tr(key + "title")).append("GTNH-ClientTweaks");
        for (int i = 1; i <= 3; i++) expectedText.append(L10n.tr(key + (incomplete ? "message." : "damagedMessage.") + i));
        String expected = expectedText.toString().replaceAll("\\s+", "");
        check(drawn.equals(expected), "All actual localized notice copy is drawn without truncation");
        check(screen.field_146289_q.drawn.contains("GTNH-ClientTweaks"), "Literal mod source is drawn separately");
        check(later.field_146120_f == view.field_146120_f, "Both actions have equal width");
        int left = field(RecoveryStartupNotice.Prompt.class, "left").getInt(screen);
        int content = field(RecoveryStartupNotice.Prompt.class, "width").getInt(screen);
        if (later.field_146129_i == view.field_146129_i) {
            check(Math.min(later.field_146128_h, view.field_146128_h) == left
                && Math.max(later.field_146128_h + later.field_146120_f, view.field_146128_h + view.field_146120_f) == left + content,
                "Horizontal actions share the text content's full measured span");
        } else {
            check(later.field_146128_h == left && view.field_146128_h == left && later.field_146120_f == content,
                "Stacked equal actions use the entire text column");
        }
        int minimum = Math.max(90, 12 + Math.max(screen.field_146289_q.func_78256_a(later.field_146126_j),
            screen.field_146289_q.func_78256_a(view.field_146126_j)));
        check((later.field_146129_i == view.field_146129_i) == ((content - 10) / 2 >= minimum),
            "Actual buttons stack only when their measured labels cannot fit equal horizontal halves");
        if (width == 180) check(later.field_146129_i != view.field_146129_i, "Extreme narrow width exercises stacked actions");
        List<String> drawLines = screen.field_146289_q.drawn;
        int sourceIndex = drawLines.indexOf("GTNH-ClientTweaks");
        int nextLine = sourceIndex + 1;
        for (int i = 1; i <= 3; i++) {
            String sentence = L10n.tr(key + (incomplete ? "message." : "damagedMessage.") + i).replaceAll("\\s+", "");
            StringBuilder actual = new StringBuilder();
            while (nextLine < drawLines.size() && actual.length() < sentence.length())
                actual.append(drawLines.get(nextLine++).replaceAll("\\s+", ""));
            check(actual.toString().equals(sentence), "Each localized sentence is independently wrapped, never joined into the next");
        }
        check(nextLine == drawLines.size(), "No duplicated or extra body paragraphs");
        for (Map.Entry<String, int[]> e : screen.field_146289_q.positions.entrySet()) {
            int[] xy = e.getValue();
            check(xy[0] >= 0 && xy[0] + screen.field_146289_q.func_78256_a(e.getKey()) <= width
                && xy[1] >= 0 && xy[1] + 9 <= screen.field_146295_m
                && xy[1] + 9 <= Math.min(later.field_146129_i, view.field_146129_i), "Actual prompt text remains on screen above actions");
        }
        return new ArrayList<>(screen.field_146289_q.drawn);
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
            check(RecoveryStartupNotice.records(game).isEmpty() && snapshot(game).size() == 1,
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
            check(RecoveryStartupNotice.records(game).isEmpty(), "Completed, rolled-back, legacy, private and unrelated artifacts do not trigger");
            Files.createDirectories(root.resolve("20260101-010107-v1"));
            check(RecoveryStartupNotice.records(game).isEmpty(), "An empty date-shaped folder is not a real recovery record");
            Path interrupted = backup(root, "20260101-010108-v1", "");
            Path trace = Files.createDirectories(root.resolve("20260101-010109-v1/added")).getParent();
            Path badHash = backup(root, "20260101-010110-v1", "");
            put(badHash.resolve("manifest.sha256"), "invalid");
            Path badStructure = backup(root, "20260101-010111-v1", "");
            put(badStructure.resolve("manifest.json"), "{\"formatVersion\":2,\"changes\":[]}");
            put(badStructure.resolve("manifest.sha256"), Base64.getEncoder().encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(badStructure.resolve("manifest.json")))));
            for (Path damaged : Arrays.asList(interrupted, trace, badHash, badStructure)) {
                check(BackupTransaction.interruptedRecord(damaged) == InterruptedRecord.DAMAGED
                    && BackupTransaction.inspect(damaged).invalid, "Damaged record is identifiable but not a restorable backup");
            }
            check(RecoveryStartupNotice.records(game).equals(EnumSet.of(InterruptedRecord.DAMAGED)), "Only damaged record class is present");
            Map<String,String> before = snapshot(game);
            check(RecoveryStartupNotice.records(game).equals(EnumSet.of(InterruptedRecord.DAMAGED)) && before.equals(snapshot(game)), "Multiple interruptions are read-only");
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
                for (int width : new int[]{180, 230, 320, 500, 732, 1280}) layout(screen, width);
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
            FutureTask<EnumSet<InterruptedRecord>> failed = new FutureTask<>(() -> { throw new java.io.IOException("fixture unavailable"); });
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
            // Separate real restoration game: damaged records cannot contaminate the next startup check.
            badTerminalMarkers(Files.createDirectories(game.resolve("invalid-terminal")));
            realRestore(Files.createDirectories(game.resolve("real-restore")), mc, menu);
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

    private static Method method(Class<?> type, String name, Class<?>... args) throws Exception {
        Method m = type.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return m;
    }

    private static Path createInterrupted(Path game) throws Exception {
        put(game.resolve("options.txt"), "original-options");
        put(game.resolve("screenshots/unrelated.png"), "unrelated");
        Constructor<BackupTransaction> ctor = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
        ctor.setAccessible(true);
        Path record;
        try (BackupTransaction tx = ctor.newInstance(game, "import")) {
            method(BackupTransaction.class, "write", Path.class, byte[].class).invoke(tx,
                game.resolve("options.txt"), "imported-options".getBytes(StandardCharsets.UTF_8));
            for (String name : Arrays.asList("owned.png", "not-written.png", "foreign.png"))
                method(BackupTransaction.class, "writeNew", Path.class, java.io.InputStream.class).invoke(tx,
                    game.resolve("screenshots").resolve(name), new ByteArrayInputStream(new byte[]{7}));
            Path staged = (Path) method(BackupTransaction.class, "newTree", String.class).invoke(tx, "saves/ImportedWorld");
            Files.write(staged.resolve("level.dat"), new byte[]{9});
            method(BackupTransaction.class, "commit", gtnhclienttweaks.migration.model.MigrationItem.ProgressListener.class)
                .invoke(tx, (Object) null);
            record = (Path) field(BackupTransaction.class, "dir").get(tx);
        }
        check(Files.isRegularFile(record.resolve("complete")), "Real format2 fixture committed before simulating interruption");
        Files.delete(record.resolve("complete"));
        Files.delete(game.resolve("screenshots/not-written.png"));
        Files.delete(game.resolve("screenshots/foreign.png"));
        Files.write(game.resolve("screenshots/foreign.png"), new byte[]{7}, StandardOpenOption.CREATE_NEW);
        check(BackupTransaction.interruptedRecord(record) == InterruptedRecord.INCOMPLETE
            && !BackupTransaction.inspect(record).invalid, "Actual incomplete format2 record is structurally valid");
        return record;
    }

    private static void waitPage(MigrationScreen screen, String expected) throws Exception {
        Field page = field(MigrationScreen.class, "page");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!expected.equals(page.get(screen).toString()) && System.nanoTime() < deadline) {
            Thread.sleep(5);
            screen.func_73876_c();
        }
        check(expected.equals(page.get(screen).toString()), "Expected actual page " + expected + ", got " + page.get(screen));
    }

    private static void badTerminalMarkers(Path game) throws Exception {
        Path record = createInterrupted(game);
        for (String name : Arrays.asList("complete", "rolled-back")) {
            Path marker = Files.createDirectory(record.resolve(name));
            Map<String,String> before = snapshot(game);
            check(RecoveryStartupNotice.records(game).equals(EnumSet.of(InterruptedRecord.DAMAGED))
                && BackupTransaction.list(game).contains(record) && BackupTransaction.inspect(record).invalid,
                "An abnormal termination marker makes the real record damaged and blocks its list action");
            try {
                BackupTransaction.restore(game, record);
                throw new AssertionError("An invalid termination marker must prevent actual recovery");
            } catch (java.io.IOException refused) {
                check(before.equals(snapshot(game)), "Direct recovery rejects the abnormal marker before any write or new backup");
            }
            Files.delete(marker); // only the deliberately created empty fixture directory
        }
        check(BackupTransaction.interruptedRecord(record) == InterruptedRecord.INCOMPLETE,
            "A normal absent completion marker is still an incomplete record");
        put(record.resolve("complete"), "handled in fixture");
        check(RecoveryStartupNotice.records(game).isEmpty() && !BackupTransaction.inspect(record).invalid,
            "A safely owned ordinary completion marker closes the record regardless of its contents");
    }

    private static Path createComplete(Path game) throws Exception {
        Constructor<BackupTransaction> ctor = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
        ctor.setAccessible(true);
        Path actual;
        try (BackupTransaction tx = ctor.newInstance(game, "newer-complete-fixture")) {
            method(BackupTransaction.class, "writeNew", Path.class, java.io.InputStream.class).invoke(tx,
                game.resolve("screenshots/newer-complete.png"), new ByteArrayInputStream(new byte[]{8}));
            method(BackupTransaction.class, "commit", gtnhclienttweaks.migration.model.MigrationItem.ProgressListener.class)
                .invoke(tx, (Object) null);
            actual = (Path) field(BackupTransaction.class, "dir").get(tx);
        }
        Path newer = actual.getParent().resolve("20990101-010102-v1");
        Files.move(actual, newer);
        check(BackupTransaction.interruptedRecord(newer) == InterruptedRecord.NONE
            && !BackupTransaction.inspect(newer).invalid, "Real newer completed fixture remains valid");
        return newer;
    }

    private static List<String> backupOrder(MigrationScreen screen) throws Exception {
        Object list = field(MigrationScreen.class, "list").get(screen);
        List<?> rows = (List<?>) field(list.getClass(), "rows").get(list);
        List<String> order = new ArrayList<>();
        for (Object row : rows) order.add((String) field(row.getClass(), "inspectKey").get(row));
        return order;
    }

    private static void realRestore(Path game, Minecraft mc, GuiScreen menu) throws Exception {
        // This is a separately selected synthetic client, not a real player instance.
        Path record = createInterrupted(game);
        mc.field_71412_D = game.toFile();
        Path damaged = Files.createDirectory(ClientTweaksPaths.backups(game).resolve("20990101-010101-v1"));
        put(damaged.resolve("manifest.sha256"), "fixture missing manifest");
        check(RecoveryStartupNotice.records(game).equals(EnumSet.of(InterruptedRecord.INCOMPLETE, InterruptedRecord.DAMAGED)),
            "The real startup aggregation folds both classes into one notice");
        RecoveryStartupNotice.Prompt mixed = prompt(new RecoveryStartupNotice(), mc, menu);
        check(field(RecoveryStartupNotice.Prompt.class, "incomplete").getBoolean(mixed),
            "Actual mixed notice uses the recoverable-record presentation");
        for (String lang : new String[]{"en_US", "zh_CN"}) {
            I18n.setLanguage(lang);
            for (int width : new int[]{180, 230, 320, 500, 732, 1280}) {
                List<String> mixedDraw = layout(mixed, width);
                List<String> normalDraw = layout(new RecoveryStartupNotice.Prompt(menu, EnumSet.of(InterruptedRecord.INCOMPLETE)), width);
                check(mixedDraw.equals(normalDraw), "Mixed finding renders exactly the same copy as recoverable-only");
            }
        }
        mixed.clickCenter(button(mixed, 0));
        Path newerComplete = createComplete(game);
        // The HOME path retains normal chronological ordering; neither path preselects a record.
        MigrationScreen ordinary = new MigrationScreen(menu);
        ordinary.field_146294_l = 732;
        ordinary.field_146295_m = 386;
        ordinary.func_73866_w_();
        ordinary.clickCenter(button(ordinary, 53));
        waitPage(ordinary, "BACKUPS");
        check(backupOrder(ordinary).equals(Arrays.asList(newerComplete.toString(), damaged.toString(), record.toString()))
            && field(MigrationScreen.class, "backup").get(ordinary) == null,
            "Home recovery retains newest-first date order without automatically selecting a backup");
        RecoveryStartupNotice.Prompt screen = prompt(new RecoveryStartupNotice(), mc, menu);
        for (String lang : new String[]{"en_US", "zh_CN"}) {
            I18n.setLanguage(lang);
            for (int width : new int[]{180, 230, 320, 500, 732, 1280}) layout(screen, width);
        }
        layout(screen, 732);
        Map<String,String> before = snapshot(game);
        screen.clickCenter(button(screen, 1));
        check(mc.field_71462_r instanceof MigrationScreen, "View recovery uses the product screen");
        MigrationScreen recovery = (MigrationScreen) mc.field_71462_r;
        recovery.field_146294_l = 732;
        recovery.field_146295_m = 386;
        recovery.func_73866_w_();
        recovery.func_73876_c();
        waitPage(recovery, "BACKUPS");
        check(before.equals(snapshot(game)), "Actual list does not modify any existing file");
        check(backupOrder(recovery).equals(Arrays.asList(record.toString(), damaged.toString(), newerComplete.toString()))
            && field(MigrationScreen.class, "backup").get(recovery) == null,
            "Notice recovery prioritizes recoverable interruptions, damaged records, then ordinary backups without selecting one");
        Object list = field(MigrationScreen.class, "list").get(recovery);
        List<?> rows = (List<?>) field(list.getClass(), "rows").get(list);
        check(field(rows.get(1).getClass(), "click").get(rows.get(1)) == null,
            "The actual damaged row has no restore action");
        String pendingTitle = (String) field(rows.get(0).getClass(), "name").get(rows.get(0));
        String damagedTitle = (String) field(rows.get(1).getClass(), "name").get(rows.get(1));
        check(pendingTitle.endsWith(L10n.tr("gtnhclienttweaks.migration.backup.pending", "").trim())
                && damagedTitle.endsWith(L10n.tr("gtnhclienttweaks.migration.backup.unverified", "").trim()),
            "Attention rows display their own distinct localized state after the real date");
        int index = -1;
        for (int i = 0; i < rows.size(); i++) {
            Object row = rows.get(i);
            if (record.toString().equals(field(row.getClass(), "inspectKey").get(row))) index = i;
        }
        check(index >= 0, "Actual backup list includes exact interrupted record");
        method(list.getClass(), "scroll", int.class).invoke(list, index);
        int x = field(list.getClass(), "left").getInt(list) + 12;
        int y = ((Integer) method(list.getClass(), "rowY", int.class).invoke(list, index)) + 5;
        method(MigrationScreen.class, "func_73864_a", int.class, int.class, int.class).invoke(recovery, x, y, 0);
        waitPage(recovery, "RESTORE");
        check(record.equals(field(MigrationScreen.class, "backup").get(recovery)), "Actual click selects exact backup");
        check(button(recovery, 3).field_146124_l, "Valid interrupted record permits explicit recovery");
        recovery.clickCenter(button(recovery, 3));
        waitPage(recovery, "DONE");
        check(new String(Files.readAllBytes(game.resolve("options.txt")), StandardCharsets.UTF_8).equals("original-options")
            && !Files.exists(game.resolve("screenshots/owned.png"))
            && !Files.exists(game.resolve("screenshots/not-written.png"))
            && Arrays.equals(Files.readAllBytes(game.resolve("screenshots/foreign.png")), new byte[]{7})
            && Arrays.equals(Files.readAllBytes(game.resolve("saves/ImportedWorld/level.dat")), new byte[]{9})
            && new String(Files.readAllBytes(game.resolve("screenshots/unrelated.png")), StandardCharsets.UTF_8).equals("unrelated"),
            "Real restore restores original bytes and removes only genuine owned new files; retains unrelated and world data");
        check(Files.isRegularFile(record.resolve("complete"))
            && RecoveryStartupNotice.records(game).equals(EnumSet.of(InterruptedRecord.DAMAGED))
            && Files.exists(game.resolve("screenshots/newer-complete.png")),
            "Successful recovery closes only the selected record; other backup and damage remain untouched");
        // Remove only the intentionally created damaged fixture before checking next startup.
        Files.delete(damaged.resolve("manifest.sha256"));
        Files.delete(damaged);
        check(RecoveryStartupNotice.records(game).isEmpty(), "No remaining interrupted records after fixture cleanup");
        mc.field_71462_r = menu;
        RecoveryStartupNotice next = new RecoveryStartupNotice();
        tick(next, mc);
        await(next);
        tick(next, mc);
        check(mc.field_71462_r == menu, "Next startup actually stays on the main menu after recovery");
    }

}
