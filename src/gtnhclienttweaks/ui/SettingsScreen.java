package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.station.Layout;
import gtnhclienttweaks.update.UpdateManager;
import java.io.IOException;
import java.util.Properties;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

/**
 * Unified single-page settings screen opened from vanilla Options or keybinding.
 */
public final class SettingsScreen extends SingleClickScreen {
    private final GuiScreen parent;
    private GuiButton btnUpdate;
    private Properties settings;
    private boolean editable, confirmReset;
    private String error = "";
    private int center, first;
    private int patchRow, header2, layoutRow1, layoutRow2, hintY, header3, updateRow, errorY, actionRow;

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private GuiButton addBtn(int id, int bx, int by, int bw, String text) {
        GuiButton b = new GuiButton(id, bx, by, bw, 20, text);
        b.field_146124_l = true;
        field_146292_n.add(b);
        return b;
    }

    public void func_73866_w_() {
        confirmReset = false;
        try {
            settings = ConfigStore.load();
            editable = !ConfigStore.newer(settings);
            error = editable ? "" : L10n.tr("gtnhclienttweaks.settings.readonly");
        } catch (IOException | IllegalArgumentException ex) {
            settings = ConfigStore.defaults();
            editable = false;
            error = L10n.tr("gtnhclienttweaks.settings.readError");
        }
        rebuild();
    }

    private boolean on(String key) {
        return ConfigStore.enabled(settings, key);
    }

    private String toggle(String titleKey, String key) {
        return L10n.tr(on(key) ? "gtnhclienttweaks.settings.toggleOn" : "gtnhclienttweaks.settings.toggleOff",
            L10n.tr(titleKey));
    }

    private void rebuild() {
        field_146292_n.clear();
        center = field_146294_l / 2;
        boolean tight = field_146295_m < 280;
        if (tight) {
            int totalH = 169;
            first = Math.max(52, Math.min(68, field_146295_m - totalH - 10));
            patchRow = first + 11;
            header2 = first + 35;
            layoutRow1 = first + 46;
            layoutRow2 = first + 69;
            hintY = first + 91;
            header3 = first + 104;
            updateRow = first + 115;
            errorY = first + 138;
            actionRow = first + 149;
        } else {
            int totalH = 190;
            first = Math.max(54, Math.min(UiChrome.firstRow(field_146295_m) - 6, field_146295_m - totalH - 12));
            patchRow = first + 12;
            header2 = first + 41;
            layoutRow1 = first + 53;
            layoutRow2 = first + 77;
            hintY = first + 100;
            header3 = first + 118;
            updateRow = first + 130;
            errorY = first + 156;
            actionRow = first + 170;
        }

        int left = center - 155, right = center + 5;
        addBtn(1, left, patchRow, 150, toggle("gtnhclienttweaks.settings.scalePatch", ConfigStore.SCALE_PATCH)).field_146124_l = editable;
        addBtn(2, right, patchRow, 150, toggle("gtnhclienttweaks.settings.stationPatch", ConfigStore.STATION_PATCH)).field_146124_l = editable;

        boolean station = on(ConfigStore.STATION_PATCH);
        for (Layout mode : Layout.values()) {
            int i = mode.ordinal();
            String marker = mode == Layout.read(settings) ? (station ? "§a✓ §f" : "✓ ") : "";
            int rowY = i < 2 ? layoutRow1 : layoutRow2;
            addBtn(10 + i, left + i % 2 * 160, rowY, 150, marker + mode.title())
                .field_146124_l = editable && station;
        }

        addBtn(3, left, updateRow, 150, toggle("gtnhclienttweaks.settings.autoCheck", ConfigStore.UPDATES)).field_146124_l = editable;
        btnUpdate = addBtn(6, right, updateRow, 150, updateButtonLabel());

        addBtn(4, left, actionRow, 150, L10n.tr(confirmReset ? "gtnhclienttweaks.settings.resetConfirm" : "gtnhclienttweaks.settings.reset"))
            .field_146124_l = editable;
        addBtn(0, right, actionRow, 150, L10n.tr("gtnhclienttweaks.settings.done"));
    }

    private static String updateButtonLabel() {
        UpdateManager.State st = UpdateManager.getState();
        if (st == UpdateManager.State.READY_TO_APPLY) return L10n.tr("gtnhclienttweaks.settings.updatesReady");
        if (UpdateManager.hasBadgeUpdate()) return L10n.tr("gtnhclienttweaks.settings.updatesAvailable");
        return L10n.tr("gtnhclienttweaks.settings.updates");
    }

    public void func_73876_c() {
        if (btnUpdate != null) btnUpdate.field_146126_j = updateButtonLabel();
    }

    @Override
    protected void onButton(GuiButton b) {
        int id = b.field_146127_k;
        if (id == 0) {
            confirmReset = false;
            field_146297_k.func_147108_a(parent);
            return;
        }
        if (id == 6) {
            confirmReset = false;
            field_146297_k.func_147108_a(new UpdateScreen(this));
            return;
        }
        if (!editable || !b.field_146124_l) return;

        if (id == 4) {
            if (!confirmReset) {
                confirmReset = true;
                rebuild();
                return;
            }
            confirmReset = false;
        } else {
            boolean wasConfirming = confirmReset;
            confirmReset = false;
            if (id >= 10 && id < 10 + Layout.values().length && Layout.values()[id - 10] == Layout.read(settings)) {
                if (wasConfirming) rebuild();
                return;
            }
        }

        Properties next = (Properties) settings.clone();
        if (id >= 10 && id < 10 + Layout.values().length) {
            Layout.values()[id - 10].store(next);
        } else if (id == 4) {
            next = ConfigStore.defaults();
            next.setProperty("scale", ConfigStore.normalizeScale(settings.getProperty("scale")));
        } else {
            String key = id == 1 ? ConfigStore.SCALE_PATCH : id == 2 ? ConfigStore.STATION_PATCH : ConfigStore.UPDATES;
            next.setProperty(key, Boolean.toString(!on(key)));
        }
        try {
            ConfigStore.write(next);
            settings = next;
            if (id >= 10 || id == 4) Layout.current = Layout.read(next);
            error = "";
            rebuild();
        } catch (IOException | IllegalArgumentException ex) {
            error = L10n.tr("gtnhclienttweaks.settings.saveError");
            rebuild();
        }
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        UiChrome.entryTitle(field_146289_q, field_146294_l, UiChrome.settingsTitle());

        boolean station = on(ConfigStore.STATION_PATCH);
        boolean needRestart = station != Plugin.stationLoaded || on(ConfigStore.SCALE_PATCH) != Plugin.scaleLoaded;
        lineAt(L10n.tr(needRestart ? "gtnhclienttweaks.settings.section.patches.restart"
            : "gtnhclienttweaks.settings.section.patches"), first, UiChrome.TEXT_PRIMARY);

        String stationHeader = L10n.tr(station ? "gtnhclienttweaks.settings.section.layout"
            : "gtnhclienttweaks.settings.section.layoutOff");
        lineAt(stationHeader, header2, station ? UiChrome.TEXT_PRIMARY : UiChrome.TEXT_MUTED);
        lineAt(station ? Layout.read(settings).hint() : L10n.tr("gtnhclienttweaks.settings.layoutOffHint"),
            hintY, UiChrome.TEXT_SUB);

        lineAt(L10n.tr("gtnhclienttweaks.settings.section.updates"), header3, UiChrome.TEXT_PRIMARY);
        if (!error.isEmpty()) lineAt(error, errorY, UiChrome.ACCENT_RED);

        super.func_73863_a(mx, my, dt);

        if (station) {
            int activeIndex = Layout.read(settings).ordinal();
            int bx = center - 155 + (activeIndex % 2) * 160;
            int by = activeIndex < 2 ? layoutRow1 : layoutRow2;
            int bw = 150, bh = 20;
            func_73734_a(bx + 1, by + 1, bx + bw - 1, by + bh - 1, 0x2055ff55);
            func_73734_a(bx, by, bx + bw, by + 1, 0xff55ff55);
            func_73734_a(bx, by + bh - 1, bx + bw, by + bh, 0xff55ff55);
            func_73734_a(bx, by, bx + 1, by + bh, 0xff55ff55);
            func_73734_a(bx + bw - 1, by, bx + bw, by + bh, 0xff55ff55);
        }

        String hoverTip = hoverHint(mx, my);
        if (hoverTip != null) {
            drawHoverTip(hoverTip, mx, my);
        }
    }

    private String hoverHint(int mx, int my) {
        for (Object obj : field_146292_n) {
            GuiButton b = (GuiButton) obj;
            if (!b.field_146125_m) continue;
            if (mx >= b.field_146128_h && mx < b.field_146128_h + b.field_146120_f
                    && my >= b.field_146129_i && my < b.field_146129_i + b.field_146121_g) {
                switch (b.field_146127_k) {
                    case 1: return L10n.tr("gtnhclienttweaks.settings.tip.scale");
                    case 2: return L10n.tr("gtnhclienttweaks.settings.tip.station");
                    case 3: return L10n.tr("gtnhclienttweaks.settings.tip.autoCheck");
                    case 4: return L10n.tr(confirmReset ? "gtnhclienttweaks.settings.tip.resetConfirm"
                        : "gtnhclienttweaks.settings.tip.reset");
                    default: return null;
                }
            }
        }
        return null;
    }

    private void drawHoverTip(String text, int mx, int my) {
        int limit = Math.max(120, Math.min(280, field_146294_l - 20));
        java.util.List<?> lines = field_146289_q.func_78271_c(text, limit);
        int width = 0;
        for (Object line : lines) {
            width = Math.max(width, field_146289_q.func_78256_a(String.valueOf(line)));
        }
        int height = lines.size() * 11;
        int x = Math.max(8, Math.min(mx + 10, field_146294_l - width - 8));
        int y = my + height + 22 < field_146295_m ? my + 14 : Math.max(8, my - height - 10);
        func_73734_a(x - 5, y - 5, x + width + 5, y + height + 4, 0xff553388);
        func_73734_a(x - 4, y - 4, x + width + 4, y + height + 3, 0xff100010);
        for (Object line : lines) {
            field_146289_q.func_78261_a(String.valueOf(line), x, y, UiChrome.TEXT_PRIMARY);
            y += 11;
        }
    }

    private void lineAt(String text, int y, int color) {
        UiChrome.centered(field_146289_q, text, center, y, field_146294_l - 12, color);
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) {
            confirmReset = false;
            field_146297_k.func_147108_a(parent);
        }
    }
}
