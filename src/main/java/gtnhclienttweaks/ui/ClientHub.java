package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.shared.SingleClickScreen;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.ui.migration.MigrationScreen;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

/** Navigation from Forge's mod-list Config button, without changing the Options shortcuts. */
public final class ClientHub extends SingleClickScreen {
    private static final int SETTINGS = 1, MIGRATION = 2;
    private final GuiScreen parent;

    // Forge's IModGuiFactory uses this public constructor.
    public ClientHub(GuiScreen parent) {
        this.parent = parent;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void initGui() {
        this.buttonList.clear();
        int width = Math.max(1, Math.min(200, this.width - 16));
        int x = (this.width - width) / 2;
        int y = Math.max(22, this.height / 2 - 22);
        boolean atTitle = this.mc.theWorld == null;
        GuiButton settings = new GuiButton(SETTINGS, x, y, width, 20,
            L10n.tr("gtnhclienttweaks.menu.settings"));
        settings.enabled = true;
        this.buttonList.add(settings);
        GuiButton migration = new GuiButton(MIGRATION, x, y + 24, width, 20,
            L10n.tr(atTitle ? "gtnhclienttweaks.menu.migration" : "gtnhclienttweaks.menu.migrationDisabled"));
        migration.enabled = atTitle;
        this.buttonList.add(migration);
    }

    @Override
    protected void onButton(GuiButton button) {
        if (!button.enabled) return;
        switch (button.id) {
            case SETTINGS: this.mc.displayGuiScreen(new SettingsScreen(this)); break;
            case MIGRATION:
                if (this.mc.theWorld == null) {
                    this.mc.displayGuiScreen(new MigrationScreen(this));
                }
                break;
            default: break;
        }
    }

    @Override
    protected void keyTyped(char key, int code) {
        if (code == 1) this.mc.displayGuiScreen(parent);
    }

    @Override
    public void drawScreen(int mx, int my, float dt) {
        drawDefaultBackground();
        UiChrome.centered(this.fontRendererObj, "GTNH-ClientTweaks", this.width / 2,
            Math.max(6, this.height / 2 - 42), Math.max(1, this.width - 12), UiChrome.TEXT_PRIMARY);
        super.drawScreen(mx, my, dt);
    }
}
