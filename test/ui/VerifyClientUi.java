package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import java.lang.reflect.Field;
import java.nio.file.Paths;
import java.util.List;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Mouse;

public final class VerifyClientUi {
    private VerifyClientUi() {}

    public static int textY(GuiScreen screen, String text) {
        for (java.util.Map.Entry<Integer, String> line : screen.field_146289_q.lines.entrySet()) {
            if (line.getValue().equals(text)) return line.getKey();
        }
        throw new AssertionError("Missing line: " + text + " in " + screen.field_146289_q.lines);
    }

    public static List<Integer> buttonBounds(GuiScreen screen) {
        List<Integer> bounds = new java.util.ArrayList<>();
        for (GuiButton b : screen.field_146292_n) {
            java.util.Collections.addAll(bounds, b.field_146127_k, b.field_146128_h, b.field_146129_i,
                b.field_146120_f, b.field_146121_g);
        }
        return bounds;
    }

    private static void checkUpdates(int width, int height) throws Exception {
        UpdateScreen updates = new UpdateScreen(null);
        updates.field_146294_l = width;
        updates.field_146295_m = height;
        updates.func_73866_w_();
        updates.func_73863_a(0, 0, 0);
        if (updates.field_146292_n.size() != 3
                || !updates.field_146292_n.get(0).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.openRelease"))
                || !updates.field_146292_n.get(1).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.checkNow"))
                || updates.field_146292_n.get(0).field_146128_h != width / 2 - 155
                || updates.field_146292_n.get(1).field_146128_h != width / 2 - 50)
            throw new AssertionError("Compact update page");
        Field state = UpdateManager.class.getDeclaredField("state");
        Field latest = UpdateManager.class.getDeclaredField("latestManifest");
        state.setAccessible(true);
        latest.setAccessible(true);
        try {
            String title = L10n.tr("gtnhclienttweaks.update.title");
            String current = L10n.tr("gtnhclienttweaks.update.current",
                gtnhclienttweaks.common.ModVersion.displayVersion(UpdateManager.getCurrentVersion()));
            int titleY = textY(updates, title), currentY = textY(updates, current);
            int currentX = updates.field_146289_q.lineX.get(currentY);
            int statusY = textY(updates, L10n.tr("gtnhclienttweaks.update.state.idle"));
            List<Integer> compact = buttonBounds(updates);
            UpdateManifest stable = new UpdateManifest("2.9-0.2.1", "", "", "", "", 0, "", "",
                java.util.Collections.emptyMap());
            for (UpdateManager.State next : new UpdateManager.State[]{UpdateManager.State.CHECKING,
                    UpdateManager.State.UP_TO_DATE, UpdateManager.State.CHECKING, UpdateManager.State.NO_MANIFEST,
                    UpdateManager.State.CHECKING, UpdateManager.State.ERROR}) {
                state.set(null, next);
                latest.set(null, next == UpdateManager.State.UP_TO_DATE ? stable : null);
                updates.field_146289_q.lines.clear();
                updates.func_73863_a(0, 0, 0);
                if (!compact.equals(buttonBounds(updates)) || titleY != textY(updates, title)
                        || currentY != textY(updates, current) || currentX != updates.field_146289_q.lineX.get(currentY)
                        || !updates.field_146289_q.lines.containsKey(statusY))
                    throw new AssertionError("Update page moved in " + next);
                boolean checking = next == UpdateManager.State.CHECKING;
                GuiButton check = updates.field_146292_n.get(1);
                if (check.field_146124_l == checking
                        || !check.field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.checkNow"))
                        || (checking && statusY != textY(updates, L10n.tr("gtnhclienttweaks.update.state.checking"))))
                    throw new AssertionError("Check must only change its enabled state and the status line");
            }
            state.set(null, UpdateManager.State.UPDATE_AVAILABLE);
            latest.set(null, new UpdateManifest("1.0.0", "", "", "", "", 0, "",
                "- first\n" + String.join("\n", java.util.Collections.nCopies(20, "more")), java.util.Collections.emptyMap()));
            updates.field_146289_q.lines.clear();
            updates.func_73863_a(0, 0, 0);
            if (!updates.field_146289_q.lines.containsValue("first")) throw new AssertionError("Missing notes");
            if (textY(updates, L10n.tr("gtnhclienttweaks.update.latest", "1.0.0")) >= textY(updates, current))
                throw new AssertionError("Latest stable version must appear above the current version");
            Mouse.accumulated = -120;
            updates.func_146269_k();
            updates.field_146289_q.lines.clear();
            updates.func_73863_a(0, 0, 0);
            if (updates.field_146289_q.lines.containsValue("first")) throw new AssertionError("Scroll notes");
            List<Integer> expanded = buttonBounds(updates);
            latest.set(null, null);
            state.set(null, UpdateManager.State.CHECKING);
            updates.field_146289_q.lines.clear();
            updates.func_73863_a(0, 0, 0);
            if (!expanded.equals(buttonBounds(updates)) || !updates.field_146289_q.lines.containsValue("more")
                    || updates.field_146289_q.lines.containsValue("first")
                    || updates.field_146292_n.stream().anyMatch(b -> b.field_146124_l
                        && b.field_146127_k != 3 && b.field_146127_k != 4))
                throw new AssertionError("Rechecking must keep scrolled notes without stale downloads");
            latest.set(null, UpdateManifest.parse("{\"version\":\"2.9-9.2.0\",\"summary\":\"- newest\","
                + "\"downloadUrl\":\"url\",\"fileName\":\"file\",\"sha256\":\"hash\","
                + "\"history\":{\"2.9-9.1.0\":\"- older\"}}"));
            state.set(null, UpdateManager.State.UPDATE_AVAILABLE);
            updates.field_146289_q.lines.clear();
            updates.func_73863_a(0, 0, 0);
            if (textY(updates, "9.2.0") >= textY(updates, "newest")
                    || textY(updates, "newest") >= textY(updates, "9.1.0"))
                throw new AssertionError("Version headings must precede notes in descending order");
        } finally {
            latest.set(null, null);
            state.set(null, UpdateManager.State.IDLE);
        }
    }

    public static void checkEntry(GuiScreen screen, int count) {
        String header = String.join(" ", screen.field_146289_q.lines.values());
        if (screen.field_146292_n.size() != count || !header.contains("GTNH-ClientTweaks")
                || !header.contains("v" + BuildVersion.VALUE))
            throw new AssertionError("Entry header");
        for (String lineText : screen.field_146289_q.lines.values()) {
            if (lineText.contains("gtnhclienttweaks.") || lineText.contains("Format error:"))
                throw new AssertionError("Untranslated text in line: " + lineText);
        }
        for (GuiButton b : screen.field_146292_n) {
            if (b.field_146126_j.contains("gtnhclienttweaks.") || b.field_146126_j.contains("Format error:"))
                throw new AssertionError("Untranslated button label: " + b.field_146126_j);
            int y = b.field_146129_i;
            int bottom = y + b.field_146121_g;
            if (y < 0 || bottom > screen.field_146295_m || b.field_146128_h < 0
                    || b.field_146128_h + b.field_146120_f > screen.field_146294_l)
                throw new AssertionError("Button outside screen");
            for (int line : screen.field_146289_q.lines.keySet()) {
                if (line >= bottom || line + 9 <= y) continue;
                int x = screen.field_146289_q.lineX.get(line);
                int end = x + screen.field_146289_q.func_78256_a(screen.field_146289_q.lines.get(line));
                if (end <= b.field_146128_h || x >= b.field_146128_h + b.field_146120_f) continue;
                throw new AssertionError("Text overlaps button: " + b.field_146126_j);
            }
        }
    }

    private static void checkClientHub(int width, int height) {
        ClientHub hub = new ClientHub(new GuiScreen());
        hub.field_146294_l = width;
        hub.field_146295_m = height;
        net.minecraft.client.Minecraft mc = hub.field_146297_k;
        net.minecraft.client.multiplayer.WorldClient previousWorld = mc.field_71441_e;
        int priorChanges = mc.screenChanges;
        try {
            mc.field_71441_e = null;
            hub.func_73866_w_();
            if (hub.field_146292_n.size() != 2) throw new AssertionError("Config hub buttons");
            GuiButton settings = hub.field_146292_n.get(0);
            GuiButton migration = hub.field_146292_n.get(1);
            hub.clickCenter(settings);
            hub.clickCenter(migration);
            hub.func_73869_a((char) 27, 1);
            if (mc.screenChanges != priorChanges + 3) throw new AssertionError("Config hub navigation");
            mc.field_71441_e = new net.minecraft.client.multiplayer.WorldClient();
            hub.clickCenter(migration);
            if (mc.screenChanges != priorChanges + 3) throw new AssertionError("Config hub live world guard");
            hub.func_73866_w_();
            if (hub.field_146292_n.get(1).field_146124_l
                    || !L10n.tr("gtnhclienttweaks.menu.migrationDisabled").equals(hub.field_146292_n.get(1).field_146126_j)) {
                throw new AssertionError("Config hub disabled migration");
            }
        } finally {
            mc.field_71441_e = previousWorld;
            mc.screenChanges = priorChanges;
        }
    }

    public static void checkSettings(int width, int height) throws Exception {
        checkClientHub(width, height);
        new Plugin().getASMTransformerClass();
        SettingsScreen settings = new SettingsScreen(null);
        settings.field_146294_l = width;
        settings.field_146295_m = height;
        settings.func_73866_w_();
        settings.func_73863_a(0, 0, 0);
        checkEntry(settings, 10);
        int checkedCount = 0;
        for (int i = 0; i < 4; i++) {
            GuiButton b = settings.field_146292_n.get(i + 2);
            if (!b.field_146124_l) throw new AssertionError("Active layout button must stay enabled");
            boolean isCurrent = i == gtnhclienttweaks.station.Layout.current.ordinal();
            if (isCurrent != b.field_146126_j.contains("✓")) throw new AssertionError("Active layout marker mismatch");
            if (b.field_146126_j.contains("✓")) checkedCount++;
        }
        if (checkedCount != 1) throw new AssertionError("Expected exactly one checked layout button");
        settings.func_146284_a(settings.field_146292_n.get(1));
        if (settings.field_146292_n.get(2).field_146124_l || !Plugin.stationLoaded
                || ConfigStore.enabled(ConfigStore.load(), ConfigStore.STATION_PATCH))
            throw new AssertionError("Station toggle should disable choices without unloading");
        settings.field_146289_q.lines.clear();
        settings.func_73863_a(0, 0, 0);
        if (!settings.field_146289_q.lines.containsValue(L10n.tr("gtnhclienttweaks.settings.section.patches.restart")))
            throw new AssertionError("Restart hint");
        settings.func_146284_a(settings.field_146292_n.get(0));
        if (Plugin.scaleLoaded || !ConfigStore.enabled(ConfigStore.load(), ConfigStore.SCALE_PATCH))
            throw new AssertionError("Scale patch must wait for restart");
        settings.func_146284_a(settings.field_146292_n.get(6));
        if (ConfigStore.checkUpdatesEnabled(ConfigStore.load())) throw new AssertionError("Startup check toggle");
        settings.func_146284_a(settings.field_146292_n.get(8));
        if (ConfigStore.checkUpdatesEnabled(ConfigStore.load())
                || !L10n.tr("gtnhclienttweaks.settings.resetConfirm").equals(settings.field_146292_n.get(8).field_146126_j))
            throw new AssertionError("First reset click must require confirmation");
        settings.func_146284_a(settings.field_146292_n.get(8));
        settings.field_146289_q.lines.clear();
        settings.func_73863_a(0, 0, 0);
        if (settings.field_146289_q.lines.containsValue(L10n.tr("gtnhclienttweaks.settings.section.patches.restart"))
                || !settings.field_146292_n.get(2).field_146124_l
                || !ConfigStore.checkUpdatesEnabled(ConfigStore.load())
                || !L10n.tr("gtnhclienttweaks.settings.reset").equals(settings.field_146292_n.get(8).field_146126_j))
            throw new AssertionError("Reset toggles");
        GuiButton scaleBtn = settings.field_146292_n.get(0);
        settings.field_146289_q.lines.clear();
        settings.func_73863_a(scaleBtn.field_146128_h + 10, scaleBtn.field_146129_i + 10, 0);
        checkEntry(settings, 10);
        String tipScale = L10n.tr("gtnhclienttweaks.settings.tip.scale");
        String tipScaleShown = UiChrome.ellipsis(settings.field_146289_q, tipScale, Math.min(302, settings.field_146294_l - 16));
        if (settings.field_146289_q.drawn.stream().noneMatch(t -> t.startsWith(tipScale.substring(0, Math.min(8, tipScale.length()))))) {
            throw new AssertionError("Settings fixed bottom bar missing hovered hint: " + tipScaleShown);
        }
        checkUpdates(width, height);
    }

    public static void checkShortcuts(int width, int height) {
        checkShortcutRow(width, height, 150, false);
        checkShortcutRow(300, 288, 140, false);
        checkShortcutRow(317, 240, 148, false);
        checkShortcutRow(318, 240, 150, false);
        checkShortcutRow(300, 288, 140, true);
    }

    private static void checkShortcutRow(int width, int height, int size, boolean occupied) {
        for (boolean title : new boolean[]{true, false}) {
            List<GuiButton> buttons = new java.util.ArrayList<>();
            int y = height / 6 + 42;
            buttons.add(new GuiButton(1, 0, y - 48, width, 20, "FOV"));
            buttons.add(new GuiButton(2, 0, y + 30, width, 20, "Sound"));
            if (occupied) buttons.add(new GuiButton(3, 10, y, 60, 20, "Mod"));
            int start = buttons.size();
            GuiButton left = MenuHook.addShortcuts(buttons, width, height, title);
            GuiButton right = buttons.get(start + 1);
            if (left != buttons.get(start) || left.field_146120_f != size || right.field_146120_f != size
                    || left.field_146128_h != width / 2 - size - 5 || right.field_146128_h != width / 2 + 5
                    || left.field_146129_i != y - (occupied ? 24 : 0)
                    || left.field_146129_i != right.field_146129_i || right.field_146124_l != title
                    || left.field_146127_k != MenuHook.SETTINGS_BUTTON_ID
                    || right.field_146127_k != MenuHook.MIGRATION_BUTTON_ID)
                throw new AssertionError("Options shortcuts");
        }
    }

    public static void checkDialogs() {
        String ps = DesktopActions.buildWindowsDialogScript(true, "Title's", "pack.zip", Paths.get("."));
        if (!ps.contains("AutoUpgradeEnabled = $true") || !ps.contains("ShowInTaskbar = $true")
                || !ps.contains("TopMost = $true") || !ps.contains("Title''s")
                || !ps.contains("SaveFileDialog") || !ps.contains("ShowDialog($owner)")) {
            throw new AssertionError("Windows dialog script missing required properties");
        }
        String folderPs = DesktopActions.buildWindowsFolderDialogScript("Folder's", Paths.get("."));
        if (!folderPs.contains("AutoUpgradeEnabled = $true") || !folderPs.contains("ShowInTaskbar = $true")
                || !folderPs.contains("TopMost = $true") || !folderPs.contains("ValidateNames = $false")
                || !folderPs.contains("GetDirectoryName")) {
            throw new AssertionError("Windows folder dialog script missing required properties");
        }
    }
}
