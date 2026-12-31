package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.VerifySharedControls;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import gtnhclienttweaks.ui.shared.UiChrome;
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
        int buttonWidth = Math.min(100, (width - 30) / 3);
        int footerLeft = width / 2 - (3 * buttonWidth + 10) / 2;
        if (updates.field_146292_n.size() != 3
                || !updates.field_146292_n.get(0).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.openRelease"))
                || !updates.field_146292_n.get(1).field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.checkNow"))
                || updates.field_146292_n.get(0).field_146128_h != footerLeft
                || updates.field_146292_n.get(1).field_146128_h != footerLeft + buttonWidth + 5)
            throw new AssertionError("Compact update page");
        Field state = UpdateManager.class.getDeclaredField("state");
        Field latest = UpdateManager.class.getDeclaredField("latestManifest");
        Field detail = UpdateManager.class.getDeclaredField("statusDetail");
        state.setAccessible(true);
        latest.setAccessible(true);
        detail.setAccessible(true);
        Object previousDetail = detail.get(null);
        try {
            String title = "§l" + L10n.tr("gtnhclienttweaks.update.title");
            String current = L10n.tr("gtnhclienttweaks.update.current",
                ModVersion.displayVersion(UpdateManager.getCurrentVersion()));
            int titleY = textY(updates, title), currentY = textY(updates, current);
            int currentX = updates.field_146289_q.lineX.get(currentY);
            boolean internal = ModVersion.isDevelopment(UpdateManager.getCurrentVersion());
            int statusY = textY(updates, L10n.tr(internal
                ? "gtnhclienttweaks.update.mgr.internalReadOnly" : "gtnhclienttweaks.update.state.idle"));
            List<Integer> compact = buttonBounds(updates);
            UpdateManifest stable = new UpdateManifest("2.9-0.2.1", "", "", "", "", 0, "", "",
                java.util.Collections.emptyMap());
            for (UpdateManager.State next : new UpdateManager.State[]{UpdateManager.State.CHECKING,
                    UpdateManager.State.UP_TO_DATE, UpdateManager.State.CHECKING, UpdateManager.State.NO_MANIFEST,
                    UpdateManager.State.CHECKING, UpdateManager.State.ERROR}) {
                state.set(null, next);
                latest.set(null, next == UpdateManager.State.UP_TO_DATE ? stable : null);
                detail.set(null, next == UpdateManager.State.ERROR ? "Synthetic check failed" : "");
                updates.field_146289_q.lines.clear();
                updates.func_73863_a(0, 0, 0);
                if (next == UpdateManager.State.ERROR) {
                    GuiButton recheck = updates.field_146292_n.stream().filter(b -> b.field_146127_k == 2).findFirst().get();
                    GuiButton reason = updates.field_146292_n.stream().filter(b -> b.field_146127_k == 6).findFirst().get();
                    if (!reason.field_146124_l || !recheck.field_146124_l
                            || !recheck.field_146126_j.equals(L10n.tr("gtnhclienttweaks.update.btn.recheck"))
                            || !updates.field_146289_q.lines.containsValue("Synthetic check failed")
                            || updates.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 1 || b.field_146127_k == 5))
                        throw new AssertionError("Check failure must offer an explicit reason and recheck, not a download");
                    textY(updates, title);
                    textY(updates, current);
                    continue;
                }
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
                "- first\n" + String.join("\n", java.util.Collections.nCopies(80, "more")), java.util.Collections.emptyMap()));
            updates.field_146289_q.lines.clear();
            updates.func_73863_a(0, 0, 0);
            if (!updates.field_146289_q.lines.containsValue("first")) throw new AssertionError("Missing notes");
            String latestLabel = L10n.tr("gtnhclienttweaks.update.latest", "v1.0.0");
            String transition = current + "  →  " + latestLabel;
            if (updates.field_146289_q.func_78256_a(transition) <= Math.min(380, width - 20)) {
                int[] from = updates.field_146289_q.positions.get(current + "  →  ");
                int[] to = updates.field_146289_q.positions.get(latestLabel);
                if (from == null || to == null || from[1] != to[1]
                    || updates.field_146289_q.colors.get(latestLabel) != UiChrome.TEXT_PRIMARY)
                    throw new AssertionError("Current and highlighted target share the version line");
            } else if (textY(updates, current) >= textY(updates, latestLabel))
                throw new AssertionError("Narrow version display keeps both full identities");
            int y = textY(updates, "first");
            Mouse.x = updates.field_146297_k.field_71443_c / 2;
            Mouse.y = ((height - y - 1) * updates.field_146297_k.field_71440_d + height - 1) / height;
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
            if (textY(updates, "§lv9.2.0") >= textY(updates, "newest")
                    || textY(updates, "newest") >= textY(updates, "§lv9.1.0"))
                throw new AssertionError("Version headings must precede notes in descending order");
        } finally {
            latest.set(null, null);
            detail.set(null, previousDetail);
            state.set(null, UpdateManager.State.IDLE);
        }
    }

    public static void checkEntry(GuiScreen screen, int count) {
        String header = String.join(" ", screen.field_146289_q.lines.values());
        String version = ModVersion.displayVersion(BuildVersion.VALUE);
        if (screen.field_146292_n.size() != count || !header.contains("GTNH-ClientTweaks")
                || !header.contains(version) || header.contains("vdev"))
            throw new AssertionError("Entry header: " + header);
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

    private static GuiButton settingsButton(SettingsScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst()
            .orElseThrow(() -> new AssertionError("Missing settings button " + id));
    }

    private static void settingsClick(SettingsScreen screen, int id) {
        GuiButton button = settingsButton(screen, id);
        if (!button.field_146124_l) throw new AssertionError("Disabled settings button " + id);
        screen.clickCenter(button);
    }

    private static void checkStation(SettingsScreen screen, String header, boolean editable) {
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        checkEntry(screen, 11);
        if (!screen.field_146289_q.lines.containsValue(L10n.tr("gtnhclienttweaks.settings.section." + header)))
            throw new AssertionError("Wrong layout state heading " + header);
        for (int id = 10; id < 14; id++) {
            if (settingsButton(screen, id).field_146124_l != editable)
                throw new AssertionError("Wrong layout availability in " + header);
        }
    }

    public static void checkSettings(int width, int height) throws Exception {
        checkClientHub(width, height);
        java.util.Properties before = ConfigStore.load();
        boolean oldStation = Plugin.stationLoaded, oldScale = Plugin.scaleLoaded;
        gtnhclienttweaks.config.StorageLayout oldLayout = gtnhclienttweaks.station.Layout.current;
        try {
            ConfigStore.write(ConfigStore.defaults());
            ConfigStore.saveScale("3.5");
            new Plugin().getASMTransformerClass();
            SettingsScreen settings = new SettingsScreen(null);
            settings.field_146294_l = width;
            settings.field_146295_m = height;
            settings.func_73866_w_();
            checkStation(settings, "layout", true);
            int checkedCount = 0;
            for (int i = 0; i < 4; i++) {
                GuiButton b = settingsButton(settings, 10 + i);
                boolean isCurrent = i == gtnhclienttweaks.station.Layout.current.ordinal();
                if (isCurrent != b.field_146126_j.contains("✓")) throw new AssertionError("Active layout marker mismatch");
                if (b.field_146126_j.contains("✓")) checkedCount++;
            }
            if (checkedCount != 1) throw new AssertionError("Expected exactly one checked layout button");
            if (!gtnhclienttweaks.station.Layout.verticalSort) throw new AssertionError("Expected side placement");
            settingsClick(settings, 8);
            if (gtnhclienttweaks.station.Layout.verticalSort
                    || ConfigStore.enabled(ConfigStore.load(), ConfigStore.VERTICAL_SORT))
                throw new AssertionError("Top placement not applied and saved");
            gtnhclienttweaks.station.Layout.verticalSort=true;
            new Plugin().getASMTransformerClass();
            if (gtnhclienttweaks.station.Layout.verticalSort) throw new AssertionError("Top placement lost on restart");
            settingsClick(settings, 8);
            if (!gtnhclienttweaks.station.Layout.verticalSort) throw new AssertionError("Cannot return to side placement");
            settingsClick(settings, 8);
            settingsClick(settings, 13);
            if (settingsButton(settings, 8).field_146124_l) throw new AssertionError("Original uses native buttons");
            settingsClick(settings, 10);
            if (!settingsButton(settings, 8).field_146124_l) throw new AssertionError("Placement disabled");

            settingsClick(settings, 2);
            checkStation(settings, "layoutStopping", true);
            if (!Plugin.stationLoaded || ConfigStore.enabled(ConfigStore.load(), ConfigStore.STATION_PATCH))
                throw new AssertionError("Pending stop cannot unload actual patch");
            settingsClick(settings, 11);
            if (gtnhclienttweaks.station.Layout.current != gtnhclienttweaks.config.StorageLayout.SYMMETRIC
                    || gtnhclienttweaks.config.StorageLayout.read(ConfigStore.load()) != gtnhclienttweaks.config.StorageLayout.SYMMETRIC)
                throw new AssertionError("Pending stop still permits live/saved layout choice");
            if (!settings.field_146292_n.stream().filter(b -> b.field_146127_k == 2).findFirst().get().field_146126_j
                    .contains(L10n.tr("gtnhclienttweaks.settings.pendingRestart")))
                throw new AssertionError("Only the pending station toggle needs the restart hint");

            // Model a new client start with the saved disabled setting, without invoking a game.
            new Plugin().getASMTransformerClass();
            settings.func_73866_w_();
            checkStation(settings, "layoutOff", false);
            settingsClick(settings, 2);
            checkStation(settings, "layoutStarting", true);
            settingsClick(settings, 12);
            if (Plugin.stationLoaded || gtnhclienttweaks.config.StorageLayout.read(ConfigStore.load())
                    != gtnhclienttweaks.config.StorageLayout.MIRROR)
                throw new AssertionError("Pending start saves layout but does not load patch");
            settingsClick(settings, 1);
            if (Plugin.scaleLoaded || !ConfigStore.enabled(ConfigStore.load(), ConfigStore.SCALE_PATCH))
                throw new AssertionError("Scale patch must wait for restart");
            settingsClick(settings, 3);
            if (ConfigStore.checkUpdatesEnabled(ConfigStore.load())) throw new AssertionError("Startup check toggle");

            settingsClick(settings, 4);
            GuiButton cancel = settingsButton(settings, 5), confirm = settingsButton(settings, 7);
            if (cancel.field_146128_h == confirm.field_146128_h)
                throw new AssertionError("Reset confirmation must occupy different position");
            settings.field_146289_q.lines.clear();
            settings.func_73863_a(0, 0, 0);
            checkEntry(settings, 11);
            if (!settings.field_146289_q.drawn.contains(L10n.tr("gtnhclienttweaks.settings.tip.resetConfirm")))
                throw new AssertionError("Reset scope must remain visible without hover");
            // A physical double click at the old reset position reaches cancel, not confirm.
            settings.clickCenter(cancel);
            if (ConfigStore.checkUpdatesEnabled(ConfigStore.load()))
                throw new AssertionError("Repeated left click performed reset");
            settingsClick(settings, 4);
            settingsClick(settings, 12); // Already-chosen layout still cancels confirmation.
            settingsButton(settings, 4);
            settingsClick(settings, 4);
            settings.func_73869_a((char) 0, 1);
            settings.func_73866_w_();
            settingsButton(settings, 4);
            settingsClick(settings, 4);
            settingsClick(settings, 7);
            if (!gtnhclienttweaks.station.Layout.verticalSort || !ConfigStore.enabled(ConfigStore.load(), ConfigStore.VERTICAL_SORT))
                throw new AssertionError("Reset did not restore side placement");
            if (!ConfigStore.checkUpdatesEnabled(ConfigStore.load())
                    || !ConfigStore.enabled(ConfigStore.load(), ConfigStore.STATION_PATCH)
                    || ConfigStore.enabled(ConfigStore.load(), ConfigStore.SCALE_PATCH)
                    || !"3.5".equals(ConfigStore.scale(ConfigStore.load()))
                    || gtnhclienttweaks.config.StorageLayout.read(ConfigStore.load()) != gtnhclienttweaks.config.StorageLayout.ADAPTIVE)
                throw new AssertionError("Explicit reset restores page preferences and retains video scale");
            checkStation(settings, "layoutStarting", true);
            new Plugin().getASMTransformerClass();
            settings.func_73866_w_();
            checkStation(settings, "layout", true);
            GuiButton scaleBtn = settingsButton(settings, 1);
            settings.field_146289_q.lines.clear();
            settings.func_73863_a(scaleBtn.field_146128_h + 10, scaleBtn.field_146129_i + 10, 0);
            checkEntry(settings, 11);
            String tipScale = L10n.tr("gtnhclienttweaks.settings.tip.scale");
            if (!settings.field_146289_q.drawn.contains(tipScale))
                throw new AssertionError("Missing or truncated scale hint at width " + width + ": " + tipScale);

            // Test live file replacement only in the build's isolated config fixture.
            byte[] newer = "configVersion=999\nstorageLayoutEnabled=false\nstorageLayout=ORIGINAL\nunknown=preserved\n"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.write(ConfigStore.PATH, newer);
            settingsClick(settings, 2); // Save from existing screen must discover newer config and refuse.
            if (!java.util.Arrays.equals(newer, java.nio.file.Files.readAllBytes(ConfigStore.PATH))
                    || settingsButton(settings, 2).field_146124_l || settingsButton(settings, 4).field_146124_l)
                throw new AssertionError("Newer config must stay byte-identical and read-only");
            settings.func_73866_w_();
            checkStation(settings, "layoutStopping", false);
            java.nio.file.Files.delete(ConfigStore.PATH);
            ConfigStore.write(ConfigStore.defaults());
            settings.func_73866_w_();
            gtnhclienttweaks.config.StorageLayout liveLayout = gtnhclienttweaks.station.Layout.current;
            java.nio.file.Files.delete(ConfigStore.PATH);
            java.nio.file.Files.createDirectory(ConfigStore.PATH);
            try {
                settingsClick(settings, 11);
                if (gtnhclienttweaks.station.Layout.current != liveLayout
                        || settingsButton(settings, 11).field_146124_l
                        || !java.nio.file.Files.isDirectory(ConfigStore.PATH))
                    throw new AssertionError("Failed save cannot change live layout or claim writable settings");
            } finally {
                java.nio.file.Files.delete(ConfigStore.PATH);
            }
        } finally {
            // The fixture's original state is restored for existing UI and settings tests.
            if (java.nio.file.Files.isRegularFile(ConfigStore.PATH)) {
                java.nio.file.Files.delete(ConfigStore.PATH);
            }
            ConfigStore.write(before);
            Plugin.stationLoaded = oldStation;
            Plugin.scaleLoaded = oldScale;
            gtnhclienttweaks.station.Layout.current = oldLayout;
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
        VerifySharedControls.checkDialogs();
    }

}
