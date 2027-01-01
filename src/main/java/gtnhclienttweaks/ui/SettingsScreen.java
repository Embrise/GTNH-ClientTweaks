package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.shared.SingleClickScreen;

import gtnhclienttweaks.ClientSettings;
import gtnhclienttweaks.ClientSettings.StationState;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.config.ConfigStore.Toggle;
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
    private UiChrome.EntryLayout layout;
    private GuiButton btnUpdate;
    private ClientSettings settings;
    private boolean editable, confirmReset;
    private String error = "";
    private int center, first;
    private int patchRow, header2, layoutRow1, layoutRow2, hintY, header3, updateRow, errorY, actionRow, tipY;

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @FunctionalInterface
    private interface Action {
        void run() throws IOException;
    }

    private static final class Control extends GuiButton {
        final Action action;
        final String hint;

        Control(int id, int x, int y, int width, String title, String hint, Action action) {
            super(id, x, y, width, 20, title);
            this.hint = hint;
            this.action = action;
        }
    }

    @SuppressWarnings("unchecked")
    private Control button(int x, int y, int width, String title, String hint, Action action) {
        Control control = new Control(buttonList.size(), x, y, width, title, hint, action);
        buttonList.add(control);
        return control;
    }

    private static String tip(String key) { return L10n.tr("gtnhclienttweaks.settings.tip." + key); }

    public void initGui() {
        confirmReset = false;
        try {
            settings = ClientSettings.load();
            editable = true;
            error = "";
        } catch (IOException | IllegalArgumentException ex) {
            settings = ClientSettings.defaults();
            editable = false;
            error = L10n.tr("gtnhclienttweaks.settings.readError");
        }
        rebuild();
    }

    private boolean on(Toggle key) {
        return settings.enabled(key);
    }

    private String toggle(String titleKey, Toggle key) {
        String stateKey = on(key) ? "gtnhclienttweaks.settings.toggleOn" : "gtnhclienttweaks.settings.toggleOff";
        String label = L10n.tr(stateKey, L10n.tr(titleKey));
        // Only a desired patch state that differs from the actually loaded patch is pending.
        boolean pending = settings.needsRestart(key);
        if (!pending || !editable) return label;
        String suffix = " §e" + L10n.tr("gtnhclienttweaks.settings.pendingRestart");
        if (this.fontRendererObj.getStringWidth(label + suffix) > UiChrome.COLUMN_WIDTH - 8) {
            String shortTitle = Toggle.SCALE_PATCH == key
                ? "gtnhclienttweaks.settings.scalePatchShort" : "gtnhclienttweaks.settings.stationPatchShort";
            label = L10n.tr(stateKey, L10n.tr(shortTitle));
        }
        return label + suffix;
    }

    private void rebuild() {
        this.buttonList.clear();
        center = this.width / 2;
        layout = new UiChrome.EntryLayout(this.width, this.height);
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
        toggleButton(left, patchRow, Toggle.SCALE_PATCH, "scalePatch", "scale");
        toggleButton(right, patchRow, Toggle.STATION_PATCH, "stationPatch", "station");

        boolean station = settings.stationState().allowsLayoutPreference();
        // Share the second row with the two shorter layout names.
        int mirrorWidth = 106, originalWidth = 76, gap = 5;
        int originalX = left + mirrorWidth + gap, placementX = originalX + originalWidth + gap;
        layoutButton(StorageLayout.ADAPTIVE, left, layoutRow1, column, station);
        layoutButton(StorageLayout.SYMMETRIC, right, layoutRow1, column, station);
        layoutButton(StorageLayout.MIRROR, left, layoutRow2, mirrorWidth, station);
        layoutButton(StorageLayout.ORIGINAL, originalX, layoutRow2, originalWidth, station);
        String placement = on(Toggle.VERTICAL_SORT) ? "sortSide" : "sortTop";
        button(placementX, layoutRow2, right + column - placementX,
            L10n.tr("gtnhclienttweaks.settings." + placement), tip("sortPlacement"),
            () -> settings.toggle(Toggle.VERTICAL_SORT)).enabled =
            editable && station && settings.layout() != StorageLayout.ORIGINAL;

        boolean tracked = VersionRules.isTrackedRelease(UpdateManager.view().updateBase());
        if (tracked) toggleButton(left, updateRow, Toggle.UPDATES, "autoCheck", "autoCheck");
        btnUpdate = button(tracked ? right : center - column / 2, updateRow, column, updateButtonLabel(),
            tracked ? tip("updates") : null,
            () -> mc.displayGuiScreen(new UpdateScreen(this)));

        if (confirmReset) {
            button(left, actionRow, column, L10n.tr("gtnhclienttweaks.settings.resetCancel"), null,
                () -> confirmReset = false);
            button(right, actionRow, column, L10n.tr("gtnhclienttweaks.settings.resetConfirm"), null,
                settings::reset).enabled = editable;
        } else {
            button(left, actionRow, column, L10n.tr("gtnhclienttweaks.settings.reset"), tip("reset"),
                () -> confirmReset = true).enabled = editable;
            button(right, actionRow, column, L10n.tr("gtnhclienttweaks.settings.done"), null,
                () -> mc.displayGuiScreen(parent));
        }
    }

    private void toggleButton(int x, int y, Toggle key, String title, String hint) {
        button(x, y, UiChrome.COLUMN_WIDTH, toggle("gtnhclienttweaks.settings." + title, key), tip(hint),
            () -> settings.toggle(key)).enabled = editable;
    }

    private void layoutButton(StorageLayout mode, int x, int y, int width, boolean station) {
        String marker = mode == settings.layout() ? (station ? "§a✓ §f" : "✓ ") : "";
        button(x, y, width, marker + mode.title(), mode.hint(), () -> {
            if (mode != settings.layout()) settings.selectLayout(mode);
        }).enabled = editable && station;
    }

    private static String updateButtonLabel() {
        UpdateManager.Badge badge = UpdateManager.badge();
        if (badge == UpdateManager.Badge.READY) return L10n.tr("gtnhclienttweaks.settings.updatesReady");
        if (badge == UpdateManager.Badge.AVAILABLE) return L10n.tr("gtnhclienttweaks.settings.updatesAvailable");
        return L10n.tr("gtnhclienttweaks.settings.updates");
    }

    public void updateScreen() {
        if (btnUpdate != null) btnUpdate.displayString = updateButtonLabel();
    }

    @Override
    protected void onButton(GuiButton b) {
        if (!(b instanceof Control control) || !control.enabled || !buttonList.contains(b)) return;
        confirmReset = false;
        try {
            control.action.run();
            error = "";
        } catch (IOException | IllegalArgumentException failure) {
            error = L10n.tr("gtnhclienttweaks.settings.saveError");
            try {
                settings = ClientSettings.load();
            } catch (IOException unreadable) {
                editable = false;
            }
        }
        if (mc.currentScreen == this) rebuild();
    }

    public void drawScreen(int mx, int my, float dt) {
        drawDefaultBackground();
        layout.drawTitle(this.fontRendererObj, UiChrome.settingsTitle());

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

        super.drawScreen(mx, my, dt);

        String hoverTip = confirmReset ? tip("resetConfirm") : hoverHint(mx, my);
        int barLeft = Math.max(4, center - UiChrome.ENTRY_WIDTH / 2);
        int barRight = Math.min(this.width - 4, center + UiChrome.ENTRY_WIDTH / 2);
        int tipW = Math.max(40, barRight - barLeft - 8);
        if (hoverTip != null) {
            drawRect(barLeft, tipY - 3, barRight, tipY + 12, 0x55000000);
            int tipColor = confirmReset ? UiChrome.ACCENT_GOLD : 0xd8d8d8;
            UiChrome.centered(this.fontRendererObj, hoverTip, center, tipY, tipW, tipColor);
        } else {
            UiChrome.centered(this.fontRendererObj, L10n.tr("gtnhclienttweaks.settings.tip.idle"),
                center, tipY, tipW, UiChrome.TEXT_MUTED);
        }
    }

    private String hoverHint(int mx, int my) {
        for (Object obj : buttonList) {
            if (obj instanceof Control b && b.visible && mx >= b.xPosition && mx < b.xPosition + b.width
                    && my >= b.yPosition && my < b.yPosition + b.height) return b.hint;
        }
        return null;
    }

    private void lineAt(String text, int y, int color) {
        UiChrome.centered(this.fontRendererObj, text, center, y, this.width - 12, color);
    }

    @Override
    public void onGuiClosed() {
        confirmReset = false;
        super.onGuiClosed();
    }

    protected void keyTyped(char key, int code) {
        if (code == 1) {
            confirmReset = false;
            this.mc.displayGuiScreen(parent);
        }
    }
}
