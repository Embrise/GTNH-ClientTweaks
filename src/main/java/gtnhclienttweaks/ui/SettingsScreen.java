package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.shared.SingleClickScreen;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.ConfigStore.Options;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.LoadedPatches;
import gtnhclienttweaks.config.LoadedPatches.StationState;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.station.Layout;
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
    private Options settings;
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
        b.enabled = true;
        this.buttonList.add(b);
        return b;
    }

    public void initGui() {
        confirmReset = false;
        readSettings(false);
        rebuild();
    }

    // A failed write may mean another process replaced the file since this screen opened.
    private void readSettings(boolean saveFailed) {
        try {
            settings = ConfigStore.load();
            editable = settings.editable();
            error = editable ? "" : L10n.tr("gtnhclienttweaks.settings.readonly");
            if (editable && saveFailed) error = L10n.tr("gtnhclienttweaks.settings.saveError");
        } catch (IOException | IllegalArgumentException ex) {
            if (settings == null) settings = ConfigStore.defaults();
            editable = false;
            error = L10n.tr("gtnhclienttweaks.settings.readError");
        }
    }

    private boolean on(Toggle key) {
        return settings.enabled(key);
    }

    private String toggle(String titleKey, Toggle key) {
        String stateKey = on(key) ? "gtnhclienttweaks.settings.toggleOn" : "gtnhclienttweaks.settings.toggleOff";
        String label = L10n.tr(stateKey, L10n.tr(titleKey));
        // Only a desired patch state that differs from the actually loaded patch is pending.
        boolean pending = LoadedPatches.current().needsRestart(settings, key);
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
        UiChrome.EntryLayout layout = new UiChrome.EntryLayout(this.width, this.height);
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
        addBtn(1, left, patchRow, column, toggle("gtnhclienttweaks.settings.scalePatch", Toggle.SCALE_PATCH)).enabled = editable;
        addBtn(2, right, patchRow, column, toggle("gtnhclienttweaks.settings.stationPatch", Toggle.STATION_PATCH)).enabled = editable;

        boolean station = LoadedPatches.current().stationState(settings).allowsLayoutPreference();
        // Share the second row with the two shorter layout names.
        int mirrorWidth = 106, originalWidth = 76, gap = 5;
        int originalX = left + mirrorWidth + gap, placementX = originalX + originalWidth + gap;
        layoutButton(StorageLayout.ADAPTIVE, left, layoutRow1, column, station);
        layoutButton(StorageLayout.SYMMETRIC, right, layoutRow1, column, station);
        layoutButton(StorageLayout.MIRROR, left, layoutRow2, mirrorWidth, station);
        layoutButton(StorageLayout.ORIGINAL, originalX, layoutRow2, originalWidth, station);
        String placement = on(Toggle.VERTICAL_SORT) ? "sortSide" : "sortTop";
        addBtn(8, placementX, layoutRow2, right + column - placementX,
            L10n.tr("gtnhclienttweaks.settings." + placement)).enabled =
            editable && station && settings.layout != StorageLayout.ORIGINAL;

        addBtn(3, left, updateRow, column, toggle("gtnhclienttweaks.settings.autoCheck", Toggle.UPDATES)).enabled = editable;
        btnUpdate = addBtn(6, right, updateRow, column, updateButtonLabel());

        if (confirmReset) {
            addBtn(5, left, actionRow, column, L10n.tr("gtnhclienttweaks.settings.resetCancel"));
            addBtn(7, right, actionRow, column, L10n.tr("gtnhclienttweaks.settings.resetConfirm"))
                .enabled = editable;
        } else {
            addBtn(4, left, actionRow, column, L10n.tr("gtnhclienttweaks.settings.reset"))
                .enabled = editable;
            addBtn(0, right, actionRow, column, L10n.tr("gtnhclienttweaks.settings.done"));
        }
    }

    static final class LayoutButton extends GuiButton {
        final StorageLayout mode;

        LayoutButton(StorageLayout mode, int x, int y, int width, String marker) {
            super(10 + mode.ordinal(), x, y, width, 20, marker + mode.title());
            this.mode = mode;
        }

        Options select(Options current) { return current.withLayout(mode); }
    }

    @SuppressWarnings("unchecked")
    private void layoutButton(StorageLayout mode, int x, int y, int width, boolean station) {
        String marker = mode == settings.layout ? (station ? "§a✓ §f" : "✓ ") : "";
        LayoutButton button = new LayoutButton(mode, x, y, width, marker);
        button.enabled = editable && station;
        this.buttonList.add(button);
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
        int id = b.id;
        if (id == 0) {
            confirmReset = false;
            this.mc.displayGuiScreen(parent);
            return;
        }
        if (id == 6) {
            confirmReset = false;
            this.mc.displayGuiScreen(new UpdateScreen(this));
            return;
        }
        if (!editable || !b.enabled) return;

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
        if (b instanceof LayoutButton layout && layout.mode == settings.layout) {
            if (wasConfirming) rebuild();
            return;
        }

        try {
            if (b instanceof LayoutButton layout) {
                settings = ConfigStore.edit(layout::select);
            } else if (id == 7) {
                settings = ConfigStore.edit(Options::resetPreferences);
            } else {
                Toggle key = switch (id) {
                    case 1 -> Toggle.SCALE_PATCH;
                    case 2 -> Toggle.STATION_PATCH;
                    case 3 -> Toggle.UPDATES;
                    case 8 -> Toggle.VERTICAL_SORT;
                    default -> null;
                };
                if (key == null) return;
                settings = ConfigStore.edit(current -> current.toggle(key));
            }
            if (b instanceof LayoutButton || id == 7 || id == 8) Layout.apply(settings);
            error = "";
        } catch (IOException | IllegalArgumentException ex) {
            readSettings(true);
        }
        rebuild();
    }

    public void drawScreen(int mx, int my, float dt) {
        drawDefaultBackground();
        UiChrome.entryTitle(this.fontRendererObj, this.width, UiChrome.settingsTitle());

        StationState station = LoadedPatches.current().stationState(settings);
        lineAt(L10n.tr("gtnhclienttweaks.settings.section.patches"), first, UiChrome.TEXT_PRIMARY);

        String headerKey, layoutHint;
        switch (station) {
            case ACTIVE:
                headerKey = "layout";
                layoutHint = settings.layout.hint();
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

        String hoverTip = confirmReset ? L10n.tr("gtnhclienttweaks.settings.tip.resetConfirm") : hoverHint(mx, my);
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
        for (Object obj : this.buttonList) {
            GuiButton b = (GuiButton) obj;
            if (!b.visible) continue;
            if (mx >= b.xPosition && mx < b.xPosition + b.width
                    && my >= b.yPosition && my < b.yPosition + b.height) {
                return hoverHint(b);
            }
        }
        return null;
    }

    private static String hoverHint(GuiButton button) {
        if (button instanceof LayoutButton layout) return layout.mode.hint();
        switch (button.id) {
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
