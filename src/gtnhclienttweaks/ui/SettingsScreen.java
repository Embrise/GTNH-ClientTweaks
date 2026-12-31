package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.shared.SingleClickScreen;

import gtnhclienttweaks.ClientSettings;
import gtnhclienttweaks.ClientSettings.StationState;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.update.UpdateManager;
import java.io.IOException;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

/**
 * Unified single-page settings screen opened from vanilla Options or keybinding.
 */
public final class SettingsScreen extends SingleClickScreen {
    private final GuiScreen parent;
    private GuiButton btnUpdate;
    private ClientSettings settings;
    private boolean editable, confirmReset;
    private String error = "";
    private int center, first;
    private int patchRow, header2, layoutRow1, layoutRow2, hintY, header3, updateRow, errorY, actionRow, tipY;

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
            settings = ClientSettings.load();
            editable = settings.editable();
            error = editable ? "" : L10n.tr("gtnhclienttweaks.settings.readonly");
        } catch (IOException | IllegalArgumentException ex) {
            settings = ClientSettings.defaults();
            editable = false;
            error = L10n.tr("gtnhclienttweaks.settings.readError");
        }
        rebuild();
    }

    private boolean on(String key) {
        return settings.enabled(key);
    }

    private String toggle(String titleKey, String key) {
        String stateKey = on(key) ? "gtnhclienttweaks.settings.toggleOn" : "gtnhclienttweaks.settings.toggleOff";
        String label = L10n.tr(stateKey, L10n.tr(titleKey));
        // Only a desired patch state that differs from the actually loaded patch is pending.
        boolean pending = settings.needsRestart(key);
        if (!pending || !editable) return label;
        String suffix = " §e" + L10n.tr("gtnhclienttweaks.settings.pendingRestart");
        if (field_146289_q.func_78256_a(label + suffix) > UiChrome.COLUMN_WIDTH - 8) {
            String shortTitle = ConfigStore.SCALE_PATCH.equals(key)
                ? "gtnhclienttweaks.settings.scalePatchShort" : "gtnhclienttweaks.settings.stationPatchShort";
            label = L10n.tr(stateKey, L10n.tr(shortTitle));
        }
        return label + suffix;
    }

    private void rebuild() {
        field_146292_n.clear();
        center = field_146294_l / 2;
        UiChrome.EntryLayout layout = new UiChrome.EntryLayout(field_146294_l, field_146295_m);
        first = layout.headingY;
        patchRow = layout.firstButtonY;
        errorY = layout.statusY;
        actionRow = layout.actionY;
        if (layout.tight) {
            header2 = first + 34;
            layoutRow1 = first + 45;
            layoutRow2 = first + 68;
            hintY = first + 90;
            header3 = first + 102;
            updateRow = first + 113;
            tipY = first + 171;
        } else {
            header2 = first + 41;
            layoutRow1 = first + 53;
            layoutRow2 = first + 77;
            hintY = first + 100;
            header3 = first + 118;
            updateRow = first + 130;
            tipY = first + 196;
        }

        int left = layout.left, right = layout.right;
        int column = UiChrome.COLUMN_WIDTH;
        addBtn(1, left, patchRow, column, toggle("gtnhclienttweaks.settings.scalePatch", ConfigStore.SCALE_PATCH)).field_146124_l = editable;
        addBtn(2, right, patchRow, column, toggle("gtnhclienttweaks.settings.stationPatch", ConfigStore.STATION_PATCH)).field_146124_l = editable;

        boolean station = settings.stationState().allowsLayoutPreference();
        // Share the second row between the two shorter layout names and the placement toggle.
        int mirrorWidth = 106, originalWidth = 76, gap = 5;
        int originalX = left + mirrorWidth + gap, placementX = originalX + originalWidth + gap;
        for (StorageLayout mode : StorageLayout.values()) {
            int i = mode.ordinal();
            String marker = mode == settings.layout() ? (station ? "§a✓ §f" : "✓ ") : "";
            int rowY = i < 2 ? layoutRow1 : layoutRow2;
            int bx = i % 2 == 0 ? left : right;
            int bw = column;
            if (mode == StorageLayout.MIRROR) bw = mirrorWidth;
            if (mode == StorageLayout.ORIGINAL) { bx = originalX; bw = originalWidth; }
            addBtn(10 + i, bx, rowY, bw, marker + mode.title())
                .field_146124_l = editable && station;
        }
        String placement = settings.enabled(ConfigStore.VERTICAL_SORT) ? "sortSide" : "sortTop";
        addBtn(8, placementX, layoutRow2, right + column - placementX,
            L10n.tr("gtnhclienttweaks.settings." + placement)).field_146124_l =
            editable && station && settings.layout() != StorageLayout.ORIGINAL;

        addBtn(3, left, updateRow, column, toggle("gtnhclienttweaks.settings.autoCheck", ConfigStore.UPDATES)).field_146124_l = editable;
        btnUpdate = addBtn(6, right, updateRow, column, updateButtonLabel());

        if (confirmReset) {
            addBtn(5, left, actionRow, column, L10n.tr("gtnhclienttweaks.settings.resetCancel"));
            addBtn(7, right, actionRow, column, L10n.tr("gtnhclienttweaks.settings.resetConfirm"))
                .field_146124_l = editable;
        } else {
            addBtn(4, left, actionRow, column, L10n.tr("gtnhclienttweaks.settings.reset"))
                .field_146124_l = editable;
            addBtn(0, right, actionRow, column, L10n.tr("gtnhclienttweaks.settings.done"));
        }
    }

    private static String updateButtonLabel() {
        UpdateManager.Badge badge = UpdateManager.badge();
        if (badge == UpdateManager.Badge.READY) return L10n.tr("gtnhclienttweaks.settings.updatesReady");
        if (badge == UpdateManager.Badge.AVAILABLE) return L10n.tr("gtnhclienttweaks.settings.updatesAvailable");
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
            confirmReset = true;
            rebuild();
            return;
        }
        if (id == 5) {
            confirmReset = false;
            rebuild();
            return;
        }
        if (id == 7 && !confirmReset) return;
        boolean wasConfirming = confirmReset;
        confirmReset = false;
        if (id >= 10 && id < 10 + StorageLayout.values().length
                && StorageLayout.values()[id - 10] == settings.layout()) {
            if (wasConfirming) rebuild();
            return;
        }

        try {
            if (id >= 10 && id < 10 + StorageLayout.values().length) settings.selectLayout(StorageLayout.values()[id - 10]);
            else if (id == 7) settings.reset();
            else if (id == 1) settings.toggle(ConfigStore.SCALE_PATCH);
            else if (id == 2) settings.toggle(ConfigStore.STATION_PATCH);
            else if (id == 3) settings.toggle(ConfigStore.UPDATES);
            else if (id == 8) settings.toggle(ConfigStore.VERTICAL_SORT);
            else return;
            error = "";
            rebuild();
        } catch (IOException | IllegalArgumentException ex) {
            error = L10n.tr("gtnhclienttweaks.settings.saveError");
            // A newer configuration may have appeared since opening the screen.
            // Do not pretend to save it or leave editable controls for a now read-only file.
            try {
                settings = ClientSettings.load();
                editable = settings.editable();
                if (!editable) error = L10n.tr("gtnhclienttweaks.settings.readonly");
            } catch (IOException | IllegalArgumentException unreadable) {
                // Keep the last known display preferences, but disable editing until reopened.
                editable = false;
            }
            rebuild();
        }
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        UiChrome.entryTitle(field_146289_q, field_146294_l, UiChrome.settingsTitle());

        StationState station = settings.stationState();
        lineAt(L10n.tr("gtnhclienttweaks.settings.section.patches"), first, UiChrome.TEXT_PRIMARY);

        String headerKey, layoutHint;
        switch (station) {
            case ACTIVE:
                headerKey = "layout";
                layoutHint = settings.layout().hint();
                break;
            case STOP_PENDING:
                headerKey = "layoutStopping";
                layoutHint = L10n.tr("gtnhclienttweaks.settings.layoutStoppingHint");
                break;
            case START_PENDING:
                headerKey = "layoutStarting";
                layoutHint = L10n.tr("gtnhclienttweaks.settings.layoutStartingHint");
                break;
            default:
                headerKey = "layoutOff";
                layoutHint = L10n.tr("gtnhclienttweaks.settings.layoutOffHint");
                break;
        }
        lineAt(L10n.tr("gtnhclienttweaks.settings.section." + headerKey), header2,
            station == StationState.OFF ? UiChrome.TEXT_MUTED : UiChrome.TEXT_PRIMARY);
        lineAt(layoutHint, hintY, UiChrome.TEXT_SUB);

        lineAt(L10n.tr("gtnhclienttweaks.settings.section.updates"), header3, UiChrome.TEXT_PRIMARY);
        if (!error.isEmpty()) lineAt(error, errorY, UiChrome.ACCENT_RED);

        super.func_73863_a(mx, my, dt);

        int hoverId = hoveredButton(mx, my);
        String hoverTip = confirmReset ? L10n.tr("gtnhclienttweaks.settings.tip.resetConfirm") : hoverHint(hoverId);
        int barLeft = Math.max(4, center - UiChrome.ENTRY_WIDTH / 2);
        int barRight = Math.min(field_146294_l - 4, center + UiChrome.ENTRY_WIDTH / 2);
        int tipW = Math.max(40, barRight - barLeft - 8);
        if (hoverTip != null) {
            func_73734_a(barLeft, tipY - 3, barRight, tipY + 12, 0x55000000);
            int tipColor = confirmReset ? UiChrome.ACCENT_GOLD : 0xd8d8d8;
            UiChrome.centered(field_146289_q, hoverTip, center, tipY, tipW, tipColor);
        } else {
            UiChrome.centered(field_146289_q, L10n.tr("gtnhclienttweaks.settings.tip.idle"),
                center, tipY, tipW, UiChrome.TEXT_MUTED);
        }
    }

    private int hoveredButton(int mx, int my) {
        for (Object obj : field_146292_n) {
            GuiButton b = (GuiButton) obj;
            if (!b.field_146125_m) continue;
            if (mx >= b.field_146128_h && mx < b.field_146128_h + b.field_146120_f
                    && my >= b.field_146129_i && my < b.field_146129_i + b.field_146121_g) {
                return b.field_146127_k;
            }
        }
        return -1;
    }

    private String hoverHint(int id) {
        if (id >= 10 && id < 10 + StorageLayout.values().length) {
            return StorageLayout.values()[id - 10].hint();
        }
        switch (id) {
            case 1: return L10n.tr("gtnhclienttweaks.settings.tip.scale");
            case 2: return L10n.tr("gtnhclienttweaks.settings.tip.station");
            case 3: return L10n.tr("gtnhclienttweaks.settings.tip.autoCheck");
            case 4: return L10n.tr("gtnhclienttweaks.settings.tip.reset");
            case 6: return L10n.tr("gtnhclienttweaks.settings.tip.updates");
            case 8: return L10n.tr("gtnhclienttweaks.settings.tip.sortPlacement");
            default: return null;
        }
    }

    private void lineAt(String text, int y, int color) {
        UiChrome.centered(field_146289_q, text, center, y, field_146294_l - 12, color);
    }

    @Override
    public void func_146281_b() {
        confirmReset = false;
        super.func_146281_b();
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) {
            confirmReset = false;
            field_146297_k.func_147108_a(parent);
        }
    }
}
