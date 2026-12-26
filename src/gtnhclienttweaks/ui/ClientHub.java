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
    public void func_73866_w_() {
        field_146292_n.clear();
        int width = Math.max(1, Math.min(200, field_146294_l - 16));
        int x = (field_146294_l - width) / 2;
        int y = Math.max(22, field_146295_m / 2 - 22);
        boolean atTitle = field_146297_k.field_71441_e == null;
        GuiButton settings = new GuiButton(SETTINGS, x, y, width, 20,
            L10n.tr("gtnhclienttweaks.menu.settings"));
        settings.field_146124_l = true;
        field_146292_n.add(settings);
        GuiButton migration = new GuiButton(MIGRATION, x, y + 24, width, 20,
            L10n.tr(atTitle ? "gtnhclienttweaks.menu.migration" : "gtnhclienttweaks.menu.migrationDisabled"));
        migration.field_146124_l = atTitle;
        field_146292_n.add(migration);
    }

    @Override
    protected void onButton(GuiButton button) {
        if (!button.field_146124_l) return;
        switch (button.field_146127_k) {
            case SETTINGS: field_146297_k.func_147108_a(new SettingsScreen(this)); break;
            case MIGRATION:
                if (field_146297_k.field_71441_e == null) {
                    field_146297_k.func_147108_a(new MigrationScreen(this));
                }
                break;
            default: break;
        }
    }

    @Override
    protected void func_73869_a(char key, int code) {
        if (code == 1) field_146297_k.func_147108_a(parent);
    }

    @Override
    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        UiChrome.centered(field_146289_q, "GTNH-ClientTweaks", field_146294_l / 2,
            Math.max(6, field_146295_m / 2 - 42), Math.max(1, field_146294_l - 12), UiChrome.TEXT_PRIMARY);
        super.func_73863_a(mx, my, dt);
    }
}
