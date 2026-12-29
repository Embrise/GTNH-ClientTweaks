package gtnhclienttweaks.ui;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.update.UpdateManager;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Mouse;
import java.util.ArrayList;
import java.util.List;

public final class VerifyPreview {
    public static void checkStableMain(String stableVer, String previewVer, boolean accept) {
        UpdateScreen screen = openScreen();
        String joined = String.join("\n", screen.field_146289_q.drawn);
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
        if (UpdateManager.view().state != UpdateManager.State.UP_TO_DATE)
            throw new AssertionError("First click must not download");
        String stage = ModVersion.stageName(previewVer);
        String confirmText = String.join("\n", screen.field_146289_q.drawn);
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
            if (UpdateManager.view().state != UpdateManager.State.UP_TO_DATE)
                throw new AssertionError("Cancel must not download");
        }
    }

    public static void checkTrackedPreview(String currentVer, String stableVer, String previewVer, boolean accept) {
        UpdateScreen screen = openScreen();
        String joined = String.join("\n", screen.field_146289_q.drawn);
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
        checkFooter(screen, false, button(screen, 3).field_146129_i);
        String text = String.join("\n", screen.field_146289_q.drawn);
        assertTrue(text.contains(L10n.tr("gtnhclienttweaks.update.previewWarning", stage))
            && text.contains(L10n.tr("gtnhclienttweaks.update.previewTarget", stage, prevDisp)),
            "Expected warning and target on confirmation page");
        checkClickGuard(screen);
        assertTrue(button(screen, 1).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.confirmPreview")),
            "Confirmation should be enabled after delay");

        screen.func_73869_a('\0', 1);
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        checkInvariants(screen);
        assertTrue(UpdateManager.view().state == UpdateManager.State.UP_TO_DATE, "Esc must cancel armed state");
        assertTrue(button(screen, 1).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.viewVersion", prevDisp)),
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
        assertTrue(UpdateManager.view().state == UpdateManager.State.DOWNLOADING, "Click must start the download");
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
        int width = Math.min(100, (Math.min(380, screen.field_146294_l - 20) - 10) / 3);
        int x = screen.field_146294_l / 2 - (3 * width + 10) / 2;
        for (GuiButton b : new GuiButton[]{release, check, back}) {
            assertTrue(b.field_146128_h == x && b.field_146129_i == y && b.field_146120_f == width,
                "Footer moved or lost its secondary native style: " + b.field_146126_j);
            x += width + 5;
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
            gtnhclienttweaks.ui.shared.VerifySharedControls.dispatchDirect(screen, b);
            assertTrue(UpdateManager.view().state == UpdateManager.State.UP_TO_DATE, "Double click must not download");
            break;
        }
        for (int i = 0; i < 12; i++) screen.func_73876_c();
        button(screen, 1);
    }

    public static void checkStableUpdate(boolean offerPreview) {
        UpdateScreen screen = openScreen();
        assertTrue(hasButton(screen, 1) && hasButton(screen, 2) && hasButton(screen, 3)
            && hasButton(screen, 4) && hasButton(screen, 5) == offerPreview, "Unexpected stable update actions");
    }

    public static void checkTrackedUpToDate(String currentVer, String stableVer) {
        UpdateScreen screen = openScreen();
        String joined = String.join("\n", screen.field_146289_q.drawn);
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.current",
            ModVersion.displayVersion(currentVer))), "Missing current version: " + joined);
        assertTrue(joined.contains(L10n.tr("gtnhclienttweaks.update.currentUpToDate",
            ModVersion.displayVersion(stableVer))), "Missing latest stable and check result: " + joined);
        assertTrue(!hasButton(screen, 1) && hasButton(screen, 2) && hasButton(screen, 3)
            && hasButton(screen, 4) && !hasButton(screen, 5), "Unexpected action buttons when up-to-date");
    }

    private static final class ProportionalFont extends FontRenderer {
        @Override public int func_78256_a(String text) {
            int width = 0;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                width += c > 127 ? 9 : "il .:!".indexOf(c) >= 0 ? 3 : "MW".indexOf(c) >= 0 ? 8 : 6;
            }
            return width;
        }

        @Override public String func_78269_a(String text, int width) {
            int end = 0;
            while (end < text.length() && func_78256_a(text.substring(0, end + 1)) <= width) end++;
            return text.substring(0, end);
        }

        @Override public List<String> func_78271_c(String text, int width) {
            List<String> rows = new ArrayList<>();
            while (!text.isEmpty()) {
                int end = Math.max(1, func_78269_a(text, width).length());
                int space = text.lastIndexOf(' ', end - 1);
                if (end < text.length() && space > 0) end = space;
                rows.add(text.substring(0, end));
                text = text.substring(end).trim();
            }
            return rows;
        }
    }

    private static Object screenField(UpdateScreen screen, String name) throws Exception {
        java.lang.reflect.Field field = UpdateScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(screen);
    }

    private static String render(UpdateScreen screen) {
        screen.field_146289_q.lines.clear();
        screen.field_146289_q.drawn.clear();
        screen.func_73863_a(0, 0, 0);
        checkInvariants(screen);
        return String.join("\n", screen.field_146289_q.drawn);
    }

    private static void wheelAt(UpdateScreen screen, int x, int y, int delta) {
        Mouse.eventX = Mouse.x = (x * screen.field_146297_k.field_71443_c + screen.field_146294_l - 1) / screen.field_146294_l;
        Mouse.eventY = Mouse.y = ((screen.field_146295_m - y - 1) * screen.field_146297_k.field_71440_d
                + screen.field_146295_m - 1) / screen.field_146295_m;
        Mouse.event = Mouse.accumulated = delta;
        try { screen.func_146269_k(); }
        finally { Mouse.event = Mouse.accumulated = 0; }
    }

    /** Real manager failure first; then make its reason long enough to exercise the bounded reader. */
    public static void checkFailedDownload(String target) throws Exception {
        UpdateManager.View view = UpdateManager.view();
        assertTrue(view.state == UpdateManager.State.ERROR && view.downloadError
            && target.equals(view.active.version), "Real failed target required");
        String original = view.detail;
        assertTrue(!original.isEmpty(), "Actual failure has no reason");
        java.lang.reflect.Field detail = UpdateManager.class.getDeclaredField("statusDetail");
        detail.setAccessible(true);
        StringBuilder longReason = new StringBuilder(original);
        for (int i = 0; i < 100; i++) longReason.append("\nSynthetic failure diagnostic line ").append(i);
        longReason.append("\nFINAL-FAILURE-DETAIL");
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"zh_CN", "en_US"}) {
                I18n.setLanguage(lang);
                for (int width : new int[]{320, 732, 1280}) {
                    detail.set(null, longReason.toString());
                    UpdateScreen screen = new UpdateScreen(null, false, () -> { throw new AssertionError("Read must not recheck"); });
                    screen.field_146289_q = new ProportionalFont();
                    screen.field_146294_l = width;
                    screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
                    screen.func_73866_w_();
                    String displayed = render(screen);
                    String failed = L10n.tr("gtnhclienttweaks.update.failure.target",
                        ModVersion.stageName(target), ModVersion.displayVersion(target));
                    assertTrue(displayed.contains(failed) && displayed.contains(L10n.tr("gtnhclienttweaks.update.state.downloadError"))
                        && !hasButton(screen, 1) && !hasButton(screen, 5) && hasButton(screen, 6)
                        && button(screen, 2).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.recheck")),
                        "Failed target/stage must remain explicit and only recheck can retry: " + displayed);
                    screen.clickCenter(button(screen, 6));
                    displayed = render(screen);
                    assertTrue(displayed.contains(failed) && hasButton(screen, 4) && screen.field_146292_n.size() == 1
                        && ((Integer)screenField(screen, "capacity")) > 0,
                        "Failure details open an explicit reader without any update actions");
                    int before = (Integer) screenField(screen, "offset");
                    int bodyY = (Integer) screenField(screen, "notesTop") + 5;
                    wheelAt(screen, 1, 1, -120);
                    assertTrue(((Integer)screenField(screen, "offset")) == before, "Outside wheel must not scroll failure text");
                    wheelAt(screen, width / 2, bodyY, -120);
                    assertTrue(((Integer)screenField(screen, "offset")) > before, "Failure text must actually scroll");
                    for (int i = 0; i < 120; i++) wheelAt(screen, width / 2, bodyY, -120);
                    displayed = render(screen);
                    assertTrue(displayed.contains("FINAL-FAILURE-DETAIL"), "Final untruncated reason must be reachable");
                    screen.clickCenter(button(screen, 4));
                    displayed = render(screen);
                    assertTrue(displayed.contains(failed) && hasButton(screen, 6) && !hasButton(screen, 1)
                        && UpdateManager.view().state == UpdateManager.State.ERROR, "Returning must not grant a download");
                }
            }
        } finally {
            I18n.setLanguage(previous);
            detail.set(null, original);
        }
    }

    /** Click the actual recheck action, but route the test to the local manifest fixture. */
    public static UpdateScreen recheckFailure(String manifestUrl) {
        UpdateScreen screen = new UpdateScreen(null, false, () -> UpdateManager.checkAsync(manifestUrl, true));
        screen.field_146294_l = 320;
        screen.field_146295_m = 240;
        screen.func_73866_w_();
        render(screen);
        screen.clickCenter(button(screen, 2));
        UpdateManager.State state = UpdateManager.view().state;
        assertTrue(state != UpdateManager.State.DOWNLOADING && state != UpdateManager.State.READY_TO_APPLY, "Recheck cannot download the failed manifest");
        return screen;
    }

    public static void checkRecheckedTarget(UpdateScreen screen, String newTarget, boolean preview) {
        String displayed = render(screen);
        assertTrue(!hasButton(screen, 6) && !displayed.contains(L10n.tr("gtnhclienttweaks.update.state.downloadError")),
            "The previous failure must not become an actionable stale target");
        if (newTarget == null) {
            assertTrue(!hasButton(screen, 1) && !hasButton(screen, 5), "Removed preview must not retain a download action");
        } else if (preview) {
            screen.clickCenter(button(screen, 5));
            displayed = render(screen);
            assertTrue(displayed.contains(L10n.tr("gtnhclienttweaks.update.previewTarget",
                ModVersion.stageName(newTarget), ModVersion.displayVersion(newTarget))),
                "The new prerelease still requires its own confirmation");
            checkClickGuard(screen);
            screen.clickCenter(button(screen, 4));
            render(screen);
        } else {
            assertTrue(button(screen, 1).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.downloadVersion",
                ModVersion.displayVersion(newTarget))), "Stable retry must use the newly verified version");
        }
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
            boolean hasProcessHandle;
            try { Class.forName("java.lang.ProcessHandle"); hasProcessHandle = true; }
            catch (ClassNotFoundException unsupported) { hasProcessHandle = false; }
            if (!hasProcessHandle) {
                assertTrue(!UpdateManager.view().automaticReplacementSupported && !hasButton(screen, 1),
                    "Java 8 must not offer automatic quit or restart");
                assertTrue(screenField(screen, "detailText").equals(L10n.tr("gtnhclienttweaks.update.runtimeManualApply")),
                    "Java 8 shows explicit manual installation instructions");
                checkFooter(screen, false, button(screen, 3).field_146129_i);
                java.lang.reflect.Field pendingField = UpdateManager.class.getDeclaredField("pendingJarPath");
                pendingField.setAccessible(true);
                java.nio.file.Path pending = (java.nio.file.Path) pendingField.get(null);
                java.nio.file.Path sidecar = oldJar.getParent().resolve(UpdateManager.SIDECAR_NAME);
                byte[] original = java.nio.file.Files.readAllBytes(oldJar);
                byte[] staged = java.nio.file.Files.readAllBytes(pending);
                byte[] record = java.nio.file.Files.readAllBytes(sidecar);
                assertTrue(!UpdateManager.launchApplierOnce() && !UpdateManager.applyAndShutdownMinecraft(false),
                    "Java 8 direct apply must also fail closed");
                assertTrue(mc.shutdowns == before && mc.field_71441_e.disconnects == 0,
                    "Java 8 fallback does not quit or disconnect");
                assertTrue(java.util.Arrays.equals(original, java.nio.file.Files.readAllBytes(oldJar))
                    && java.util.Arrays.equals(staged, java.nio.file.Files.readAllBytes(pending))
                    && java.util.Arrays.equals(record, java.nio.file.Files.readAllBytes(sidecar)),
                    "Java 8 fallback keeps actual installed, staged and record bytes");
                for (boolean restart : new boolean[]{false, true}) {
                    UpdateScreen manual = new UpdateScreen(null, restart);
                    manual.field_146294_l = 320;
                    manual.field_146295_m = 240;
                    manual.func_73866_w_();
                    render(manual);
                    assertTrue(!hasButton(manual, 1), "Manual fallback in menu and launcher mode");
                }
                return;
            }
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
            java.lang.reflect.Field pendingField = UpdateManager.class.getDeclaredField("pendingJarPath");
            pendingField.setAccessible(true);
            java.nio.file.Path pending = (java.nio.file.Path) pendingField.get(null);
            byte[] pendingBytes = java.nio.file.Files.readAllBytes(pending);
            java.nio.file.Files.write(pending, new byte[]{1, 2, 3});
            screen.clickCenter(quit);
            assertTrue(mc.shutdowns == before && mc.field_71441_e.disconnects == 0,
                "Changed pending artifact must keep world open even after helper launch");
            java.nio.file.Files.write(pending, pendingBytes);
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
