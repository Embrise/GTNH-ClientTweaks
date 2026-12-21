package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.update.UpdateManager;
import net.minecraft.client.gui.GuiButton;

public final class VerifyPreview {
    public static void checkStableMain(String stableVer, String previewVer, boolean accept) {
        UpdateScreen screen = openScreen();
        String joined = String.join("\n", screen.field_146289_q.lines.values());
        String stableDisp = ModVersion.displayVersion(stableVer);
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.current", stableDisp))
            && joined.contains(L10n.tr("gtnhclienttweaks.update.onLatestStable")),
            "Expected single latest-stable line: " + joined);
        assertTrue(!joined.contains(L10n.tr("gtnhclienttweaks.update.latest", stableDisp)),
            "Stable user must not see duplicate latest line: " + joined);
        assertTrue(!joined.contains("GTNH "), "Must not show GTNH range in UI: " + joined);
        assertTrue(!hasButton(screen, 1) && hasButton(screen, 2) && hasButton(screen, 3)
            && hasButton(screen, 4) && hasButton(screen, 5), "Unexpected buttons on up-to-date stable");

        screen.clickCenter(button(screen, 5));
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        checkInvariants(screen);
        if (UpdateManager.getState() != UpdateManager.State.UP_TO_DATE)
            throw new AssertionError("First click must not download");
        String stage = ModVersion.stageName(previewVer);
        String confirmText = String.join("\n", screen.field_146289_q.lines.values());
        assertTrue(confirmText.contains(L10n.tr("gtnhclienttweaks.update.previewTarget",
            stage, ModVersion.displayVersion(previewVer))), "Missing confirmation target: " + confirmText);
        assertTrue(confirmText.contains(L10n.tr("gtnhclienttweaks.update.previewWarning", stage)),
            "Missing risk warning: " + confirmText);
        assertTrue(hasButton(screen, 1) && hasButton(screen, 2) && hasButton(screen, 3)
            && hasButton(screen, 4) && !hasButton(screen, 5), "Unexpected buttons on confirmation view");

        checkClickGuard(screen);
        screen.clickCenter(button(screen, accept ? 1 : 4));
        if (!accept) {
            screen.field_146289_q.lines.clear();
            screen.func_73863_a(0, 0, 0);
            checkInvariants(screen);
            button(screen, 5);
            button(screen, 2);
            if (UpdateManager.getState() != UpdateManager.State.UP_TO_DATE)
                throw new AssertionError("Cancel must not download");
        }
    }

    public static void checkTrackedPreview(String currentVer, String stableVer, String previewVer, boolean accept) {
        UpdateScreen screen = openScreen();
        String joined = String.join("\n", screen.field_146289_q.lines.values());
        String curDisp = ModVersion.displayVersion(currentVer);
        String stableDisp = ModVersion.displayVersion(stableVer);
        String prevDisp = ModVersion.displayVersion(previewVer);
        String stage = ModVersion.stageName(previewVer);
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.current", curDisp)),
            "Missing current version line: " + joined);
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.latest", stableDisp)),
            "Missing latest stable line: " + joined);
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.state.previewAvailable", stage, prevDisp)),
            "Missing tracked prerelease status: " + joined);
        assertTrue(!joined.contains("GTNH "), "Must not show GTNH range in UI: " + joined);
        assertTrue(hasButton(screen, 1) && hasButton(screen, 2) && hasButton(screen, 3)
            && hasButton(screen, 4) && !hasButton(screen, 5), "Unexpected buttons on tracked preview");

        int footerY = button(screen, 2).field_146129_i;
        screen.clickCenter(button(screen, 1));
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        checkInvariants(screen);
        checkFooter(screen, false, footerY);
        String text = String.join("\n", screen.field_146289_q.lines.values());
        assertTrue(text.contains(L10n.tr("gtnhclienttweaks.update.previewWarning", stage))
            && text.contains(L10n.tr("gtnhclienttweaks.update.previewTarget", stage, prevDisp)),
            "Expected warning and target on confirmation page");
        checkClickGuard(screen);
        assertTrue(button(screen, 1).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.confirmPreview", stage)),
            "Confirmation should be enabled after delay");

        screen.func_73869_a('\0', 1);
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        checkInvariants(screen);
        assertTrue(UpdateManager.getState() == UpdateManager.State.UP_TO_DATE, "Esc must cancel armed state");
        assertTrue(button(screen, 1).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.downloadVersion", prevDisp)),
            "Esc must restore download label");

        int changes = screen.field_146297_k.screenChanges;
        screen.clickCenter(button(screen, 1));
        screen.clickCenter(button(screen, 4));
        assertTrue(screen.field_146297_k.screenChanges == changes, "Back must not close the update screen");
        checkFooter(screen, true, footerY);

        if (accept) {
            screen.clickCenter(button(screen, 1));
            checkClickGuard(screen);
            screen.clickCenter(button(screen, 1));
            screen.field_146289_q.lines.clear();
            screen.func_73863_a(0, 0, 0);
            checkInvariants(screen);
        }
    }

    public static void startStableDownload() {
        UpdateScreen screen = openScreen();
        GuiButton release = button(screen, 3);
        screen.clickCenter(button(screen, 1));
        assertTrue(UpdateManager.getState() == UpdateManager.State.DOWNLOADING, "Click must start the download");
        assertTrue(button(screen, 3) == release, "Download must not move the footer during the click");
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        checkInvariants(screen);
        checkFooter(screen, false, button(screen, 3).field_146129_i);
    }

    private static void checkFooter(UpdateScreen screen, boolean enabled, int y) {
        GuiButton release = button(screen, 3);
        GuiButton check = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 2).findFirst().get();
        GuiButton back = button(screen, 4);
        int x = screen.field_146294_l / 2 - 155;
        for (GuiButton b : new GuiButton[]{release, check, back}) {
            assertTrue(b.field_146128_h == x && b.field_146129_i == y && b.field_146120_f == 100,
                "Footer moved: " + b.field_146126_j);
            x += 105;
        }
        assertTrue(check.field_146124_l == enabled
            && check.field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.checkNow")), "Unexpected Check state");
        if (!enabled) screen.clickCenter(check);
    }

    private static void checkClickGuard(UpdateScreen screen) {
        checkFooter(screen, false, button(screen, 3).field_146129_i);
        for (GuiButton b : screen.field_146292_n) {
            if (b.field_146127_k != 1) continue;
            assertTrue(!b.field_146124_l, "Immediate confirmation must be disabled");
            screen.func_146284_a(b);
            assertTrue(UpdateManager.getState() == UpdateManager.State.UP_TO_DATE, "Double click must not download");
            break;
        }
        for (int i = 0; i < 12; i++) screen.func_73876_c();
        button(screen, 1);
    }

    public static void checkStableAndPreviewAvailable() {
        UpdateScreen screen = openScreen();
        assertTrue(hasButton(screen, 1) && hasButton(screen, 2) && hasButton(screen, 3)
            && hasButton(screen, 4) && hasButton(screen, 5), "Both download and preview buttons expected");
    }

    public static void checkTrackedUpToDate(String currentVer, String stableVer) {
        UpdateScreen screen = openScreen();
        String joined = String.join("\n", screen.field_146289_q.lines.values());
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.current",
            ModVersion.displayVersion(currentVer))), "Missing current version: " + joined);
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.currentUpToDate",
            ModVersion.displayVersion(stableVer))), "Missing latest stable and check result: " + joined);
        assertTrue(!hasButton(screen, 1) && hasButton(screen, 2) && hasButton(screen, 3)
            && hasButton(screen, 4) && !hasButton(screen, 5), "Unexpected action buttons when up-to-date");
    }

    public static void checkQuit(UpdateScreen screen, java.nio.file.Path oldJar) throws Exception {
        net.minecraft.client.Minecraft mc = screen.field_146297_k;
        java.lang.reflect.Field field = UpdateManager.class.getDeclaredField("applierLaunched");
        field.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean launched = (java.util.concurrent.atomic.AtomicBoolean) field.get(null);
        boolean previous = launched.getAndSet(true); // Simulate the helper without starting a process.
        int before = mc.shutdowns;
        try {
            mc.field_71441_e = new net.minecraft.client.multiplayer.WorldClient();
            screen.func_73863_a(0, 0, 0);
            assertTrue(screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 1 && !b.field_146124_l),
                "Guard download double click");
            for (int i = 0; i < 12; i++) screen.func_73876_c();
            checkFooter(screen, false, button(screen, 3).field_146129_i);
            GuiButton quit = button(screen, 1);
            assertTrue(quit.field_146124_l && quit.field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.apply")),
                "Ready in world should offer quit");
            for (int[] size : new int[][]{{320, 240}, {732, 386}, {1280, 720}}) {
                UpdateScreen prism = new UpdateScreen(null, true);
                prism.field_146294_l = size[0];
                prism.field_146295_m = size[1];
                prism.func_73866_w_();
                prism.func_73863_a(0, 0, 0);
                checkInvariants(prism);
                GuiButton restart = button(prism, 1);
                assertTrue(restart.field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.restart"))
                    && prism.field_146289_q.func_78256_a(restart.field_146126_j) <= restart.field_146120_f - 8,
                    "Restart label must fit the primary button");
            }
            byte[] original = java.nio.file.Files.readAllBytes(oldJar);
            java.nio.file.Files.delete(oldJar);
            screen.clickCenter(quit);
            assertTrue(mc.shutdowns == before && mc.field_71441_e.disconnects == 0, "Failed launch must keep world open");
            java.nio.file.Files.write(oldJar, original);
            screen.clickCenter(quit);
            screen.clickCenter(quit);
            assertTrue(mc.shutdowns == before + 1 && mc.field_71441_e.disconnects == 1, "Quit once from world");
            mc.field_71441_e = null;
            UpdateScreen menu = openScreen();
            menu.clickCenter(button(menu, 1));
            assertTrue(mc.shutdowns == before + 2, "Quit from main menu");
        } finally {
            mc.field_71441_e = null;
            launched.set(previous);
        }
    }

    private static UpdateScreen openScreen() {
        UpdateScreen screen = new UpdateScreen(null);
        screen.field_146294_l = 320;
        screen.field_146295_m = 240;
        screen.func_73866_w_();
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        checkInvariants(screen);
        return screen;
    }

    private static void checkInvariants(UpdateScreen screen) {
        for (String text : screen.field_146289_q.lines.values()) {
            assertTrue(!text.contains("gtnhclienttweaks.") && !text.contains("Format error:"),
                "Untranslated text: " + text);
        }
        for (int i = 0; i < screen.field_146292_n.size(); i++) {
            GuiButton b = screen.field_146292_n.get(i);
            assertTrue(!b.field_146126_j.contains("gtnhclienttweaks.") && !b.field_146126_j.contains("Format error:"),
                "Untranslated button: " + b.field_146126_j);
            int x = b.field_146128_h, y = b.field_146129_i, w = b.field_146120_f, h = b.field_146121_g;
            assertTrue(x >= 0 && x + w <= screen.field_146294_l && y >= 0 && y + h <= screen.field_146295_m,
                "Button outside screen: " + b.field_146126_j);
            for (int lineY : screen.field_146289_q.lines.keySet()) {
                assertTrue(!(lineY < y + h && lineY + 9 > y),
                    "Line at y=" + lineY + " overlaps button " + b.field_146126_j + " at y=" + y);
            }
            for (int j = i + 1; j < screen.field_146292_n.size(); j++) {
                GuiButton o = screen.field_146292_n.get(j);
                boolean overlap = x < o.field_146128_h + o.field_146120_f && x + w > o.field_146128_h
                    && y < o.field_146129_i + o.field_146121_g && y + h > o.field_146129_i;
                assertTrue(!overlap, "Buttons overlap: " + b.field_146126_j + " and " + o.field_146126_j);
            }
        }
    }

    private static boolean hasButton(UpdateScreen screen, int id) {
        for (GuiButton button : screen.field_146292_n)
            if (button.field_146127_k == id) return true;
        return false;
    }

    private static GuiButton button(UpdateScreen screen, int id) {
        for (GuiButton button : screen.field_146292_n)
            if (button.field_146127_k == id && button.field_146124_l) return button;
        throw new AssertionError("Missing button " + id);
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
