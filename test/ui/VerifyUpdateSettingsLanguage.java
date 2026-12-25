package gtnhclienttweaks.ui;

import gtnhclienttweaks.ClientSettings;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Read-only in-memory state fixtures; no actual update request, config write, game or reset. */
public final class VerifyUpdateSettingsLanguage {
    private static final String U = "gtnhclienttweaks.update.", S = "gtnhclienttweaks.settings.";

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static GuiButton button(GuiScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst()
            .orElseThrow(() -> new AssertionError("Missing visible button " + id));
    }

    private static void draw(GuiScreen screen) {
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
    }

    private static void bounds(GuiScreen screen) {
        for (GuiButton b : screen.field_146292_n) {
            check(b.field_146128_h >= 0 && b.field_146128_h + b.field_146120_f <= screen.field_146294_l
                && b.field_146129_i >= 0 && b.field_146129_i + b.field_146121_g <= screen.field_146295_m,
                "Every actual action remains within the viewport");
        }
    }

    private static UpdateManifest manifest(String version, String text) {
        return new UpdateManifest(version, "", "", "", "", 0L, "", text, Collections.emptyMap());
    }

    private static void updates(int width, int height) throws Exception {
        Map<Field, Object> original = new LinkedHashMap<>();
        String[] fields = {"state", "latestManifest", "preview", "activeManifest", "activeRunningJar", "activeModsDir", "runningSha",
            "currentVersion", "previewConflict", "downloadError", "statusDetail", "pendingVersion"};
        for (String name : fields) {
            Field f = field(UpdateManager.class, name);
            original.put(f, f.get(null));
        }
        int[] checks = {0};
        try {
            UpdateManifest stable = manifest("2.9-9.1.0", "- stable note");
            UpdateManifest preview = manifest("2.9-9.2.0-beta2", "- preview note");
            field(UpdateManager.class, "latestManifest").set(null, stable);
            field(UpdateManager.class, "preview").set(null, preview);
            field(UpdateManager.class, "activeManifest").set(null, null);
            field(UpdateManager.class, "activeRunningJar").set(null, Paths.get("fixture", "fixture-running.jar").toAbsolutePath());
            field(UpdateManager.class, "activeModsDir").set(null, Paths.get("fixture").toAbsolutePath());
            field(UpdateManager.class, "runningSha").set(null, "verified-fixture");
            field(UpdateManager.class, "previewConflict").set(null, null);
            field(UpdateManager.class, "downloadError").set(null, false);
            field(UpdateManager.class, "statusDetail").set(null, "");
            field(UpdateManager.class, "currentVersion").set(null, "2.9-9.0.0");
            field(UpdateManager.class, "state").set(null, UpdateManager.State.UPDATE_AVAILABLE);
            UpdateScreen screen = new UpdateScreen(null, false, () -> checks[0]++);
            screen.field_146294_l = width;
            screen.field_146295_m = height;
            screen.func_73866_w_();
            draw(screen);
            check(button(screen, 1).field_146126_j.equals(L10n.tr(U + "btn.downloadVersion",
                ModVersion.displayVersion(stable.version))), "Stable button still directly offers download");
            check(button(screen, 5).field_146126_j.equals(L10n.tr(U + "btn.viewVersion",
                ModVersion.displayVersion(preview.version))), "Preview candidate enters review, not download");
            check(screen.field_146289_q.drawn.contains(L10n.tr(U + "notesVersion", ModVersion.displayVersion(stable.version)))
                && screen.field_146289_q.drawn.contains("stable note"), "Stable release notes identify the actual shown stable version");
            bounds(screen);

            screen.clickCenter(button(screen, 5));
            draw(screen);
            check(UpdateManager.getState() == UpdateManager.State.UPDATE_AVAILABLE
                && !button(screen, 1).field_146124_l
                && button(screen, 1).field_146126_j.equals(L10n.tr(U + "btn.confirmPreview")),
                "Opening a preview does not download; only guarded confirmation says confirm download");
            check(screen.field_146289_q.drawn.contains(L10n.tr(U + "notesVersion", ModVersion.displayVersion(preview.version)))
                && screen.field_146289_q.drawn.contains("preview note"), "Preview review identifies the preview notes correctly");
            for (int i = 0; i < 12; i++) screen.func_73876_c();
            check(button(screen, 1).field_146124_l, "Existing confirmation delay still enables the download action");
            // Cancel without pressing confirmation/download.
            screen.func_73869_a((char) 0, 1);
            draw(screen);
            check(UpdateManager.getState() == UpdateManager.State.UPDATE_AVAILABLE && checks[0] == 0,
                "Cancel is not a check or download");

            field(UpdateManager.class, "currentVersion").set(null, "2.9-9.2.0-beta1");
            field(UpdateManager.class, "state").set(null, UpdateManager.State.UP_TO_DATE);
            draw(screen);
            check(button(screen, 1).field_146126_j.equals(L10n.tr(U + "btn.viewVersion",
                ModVersion.displayVersion(preview.version)))
                && screen.field_146289_q.drawn.contains(L10n.tr(U + "notesVersion", ModVersion.displayVersion(preview.version))),
                "Tracked prerelease primary action is also a version review, with the matching log");
            screen.clickCenter(button(screen, 1));
            check(UpdateManager.getState() == UpdateManager.State.UP_TO_DATE, "Tracked review never starts download");
            screen.func_73869_a((char) 0, 1);
            draw(screen);

            field(UpdateManager.class, "state").set(null, UpdateManager.State.ERROR);
            field(UpdateManager.class, "activeManifest").set(null, preview);
            field(UpdateManager.class, "downloadError").set(null, true);
            field(UpdateManager.class, "statusDetail").set(null, "Fixture download failure");
            draw(screen);
            check(screen.field_146292_n.stream().noneMatch(b -> b.field_146127_k == 1 || b.field_146127_k == 5)
                && button(screen, 2).field_146126_j.equals(L10n.tr(U + "btn.recheck")),
                "Failed target is not a fresh download target; retry remains a recheck");
            screen.clickCenter(button(screen, 2));
            check(checks[0] == 1 && UpdateManager.getState() == UpdateManager.State.ERROR,
                "Real retry control uses injected recheck callback only");
            screen.clickCenter(button(screen, 6));
            draw(screen);
            check(screen.field_146289_q.drawn.contains("Fixture download failure"),
                "Explicit failure detail remains readable");
            screen.clickCenter(button(screen, 4));
            draw(screen);
            bounds(screen);
        } finally {
            for (Map.Entry<Field, Object> entry : original.entrySet()) entry.getKey().set(null, entry.getValue());
        }
    }

    private static void rebuild(SettingsScreen screen, boolean scaleDesired, boolean stationDesired,
                                boolean readOnly) throws Exception {
        Properties values = ConfigStore.defaults();
        values.setProperty(ConfigStore.SCALE_PATCH, Boolean.toString(scaleDesired));
        values.setProperty(ConfigStore.STATION_PATCH, Boolean.toString(stationDesired));
        if (readOnly) values.setProperty("configVersion", Integer.toString(ConfigStore.CURRENT_VERSION + 1));
        Constructor<ClientSettings> ctor = ClientSettings.class.getDeclaredConstructor(Properties.class);
        ctor.setAccessible(true);
        ClientSettings settings = ctor.newInstance(values);
        field(SettingsScreen.class, "settings").set(screen, settings);
        field(SettingsScreen.class, "editable").set(screen, settings.editable());
        Method rebuild = SettingsScreen.class.getDeclaredMethod("rebuild");
        rebuild.setAccessible(true);
        rebuild.invoke(screen);
        draw(screen);
    }

    private static void settings(int width, int height) throws Exception {
        boolean oldScale = Plugin.scaleLoaded, oldStation = Plugin.stationLoaded;
        try {
            SettingsScreen screen = new SettingsScreen(null);
            screen.field_146294_l = width;
            screen.field_146295_m = height;
            String pending = L10n.tr(S + "pendingRestart");
            for (boolean loaded : new boolean[]{false, true}) {
                for (boolean desired : new boolean[]{false, true}) {
                    Plugin.stationLoaded = loaded;
                    Plugin.scaleLoaded = false;
                    rebuild(screen, true, desired, false);
                    check(button(screen, 1).field_146126_j.contains(pending), "Actual pending scale switch identifies the restart");
                    check(button(screen, 2).field_146126_j.contains(pending) == (loaded != desired),
                        "Station switch marks only its actual loaded-state mismatch");
                    check(!button(screen, 3).field_146126_j.contains(pending), "Startup check never requires restart");
                    String header = loaded ? desired ? "layout" : "layoutStopping"
                        : desired ? "layoutStarting" : "layoutOff";
                    check(screen.field_146289_q.drawn.contains(L10n.tr(S + "section." + header)),
                        "Each real station layout state remains distinct");
                    check(screen.field_146289_q.drawn.contains(L10n.tr(S + "section.patches")),
                        "Patch section has plain heading without repeated generic restart message");
                    for (int id = 10; id < 14; id++)
                        check(button(screen, id).field_146124_l == (loaded || desired), "Layout state remains editable only as before");
                    int x = button(screen, 2).field_146128_h + 3, y = button(screen, 2).field_146129_i + 3;
                    screen.field_146289_q.lines.clear();
                    screen.func_73863_a(x, y, 0);
                    check(screen.field_146289_q.drawn.stream().noneMatch(text -> text.contains(pending)),
                        "No duplicate pending-state markers in station heading or hover text");
                    bounds(screen);
                }
            }
            Plugin.scaleLoaded = true;
            Plugin.stationLoaded = true;
            rebuild(screen, true, true, false);
            check(!button(screen, 1).field_146126_j.contains(pending) && !button(screen, 2).field_146126_j.contains(pending),
                "No pending marker when both configured and loaded states match");
            // Recovery wording and its confirmation/cancel route remain unchanged; do not execute the write.
            check(button(screen, 4).field_146126_j.equals(L10n.tr(S + "reset")), "Reset label remains exactly the existing wording");
            screen.clickCenter(button(screen, 4));
            check(button(screen, 5).field_146126_j.equals(L10n.tr(S + "resetCancel"))
                && button(screen, 7).field_146126_j.equals(L10n.tr(S + "resetConfirm")), "Reset confirmation labels are untouched");
            screen.clickCenter(button(screen, 5));
            rebuild(screen, false, false, true);
            check(!button(screen, 1).field_146124_l && !button(screen, 2).field_146124_l
                && !button(screen, 3).field_146124_l && !button(screen, 4).field_146124_l,
                "Read-only settings and reset continue to be disabled");
        } finally {
            Plugin.stationLoaded = oldStation;
            Plugin.scaleLoaded = oldScale;
        }
    }

    public static void run() throws Exception {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (int width : new int[]{320, 732, 1280}) {
                    int height = width == 320 ? 240 : width == 732 ? 386 : 720;
                    settings(width, height);
                    updates(width, height);
                }
            }
        } finally {
            I18n.setLanguage(previous);
        }
    }
}
