package gtnhclienttweaks.ui;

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
public final class SettingsScreen extends GuiScreen {
    private final GuiScreen parent;
    private GuiButton btnUpdate;
    private String error = "";
    private int center, first;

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
        field_146292_n.clear();
        center = field_146294_l / 2;
        first = UiChrome.firstRow(field_146295_m);
        for (Layout mode : Layout.values()) {
            int i = mode.ordinal();
            int x = center - 155 + (i % 2) * 160;
            boolean active = mode == Layout.current;
            String label = active ? "§a✓ " + mode.title : mode.title;
            GuiButton choice = addBtn(10 + i, x, first + (i / 2) * 24, 150, label);
            choice.field_146124_l = true;
        }
        btnUpdate = addBtn(6, center - 100, first + 92, 200, updateButtonLabel());
        addBtn(0, center - 100, first + 134, 200, "完成");
    }

    private static String updateButtonLabel() {
        UpdateManager.State st = UpdateManager.getState();
        if (st == UpdateManager.State.READY_TO_APPLY) return "检查更新... §a(待应用)";
        if (st == UpdateManager.State.UPDATE_AVAILABLE) return "检查更新... §e(有新版本)";
        return "检查更新...";
    }

    public void func_73876_c() {
        if (btnUpdate != null) btnUpdate.field_146126_j = updateButtonLabel();
    }

    protected void func_146284_a(GuiButton b) {
        int id = b.field_146127_k;
        if (id == 0) {
            field_146297_k.func_147108_a(parent);
            return;
        }
        if (id == 6) {
            field_146297_k.func_147108_a(new UpdateScreen(this));
            return;
        }
        if (id >= 10 && id < 10 + Layout.values().length) {
            Layout layout = Layout.values()[id - 10];
            if (layout == Layout.current) return;
            try {
                Properties p = ConfigStore.load();
                layout.store(p);
                ConfigStore.write(p);
                Layout.current = layout;
                error = "";
                func_73866_w_();
            } catch (IOException | IllegalArgumentException ex) {
                error = "保存失败，请检查配置文件权限";
            }
        }
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        if (btnUpdate != null) btnUpdate.field_146126_j = updateButtonLabel();

        UiChrome.entryTitle(field_146289_q, field_146294_l, UiChrome.SETTINGS);
        line("合成站储物布局：§a" + Layout.current.title, -15, UiChrome.TEXT_PRIMARY);
        line(Layout.current.hint, 50, UiChrome.TEXT_SUB);
        line("重新打开合成站后生效", 62, UiChrome.TEXT_SUB);
        line("界面缩放可在「视频设置」中调至 3.5 倍", 77, UiChrome.TEXT_SUB);
        if (!error.isEmpty()) line(error, 117, UiChrome.ACCENT_RED);
        else if (field_146297_k.field_71441_e != null && UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY) {
            line("应用更新需先退出当前世界", 117, UiChrome.ACCENT_GOLD);
        }
        super.func_73863_a(mx, my, dt);

        int activeIndex = Layout.current.ordinal();
        int bx = center - 155 + (activeIndex % 2) * 160;
        int by = first + (activeIndex / 2) * 24;
        int bw = 150, bh = 20;
        func_73734_a(bx + 1, by + 1, bx + bw - 1, by + bh - 1, 0x2055ff55);
        func_73734_a(bx, by, bx + bw, by + 1, 0xff55ff55);
        func_73734_a(bx, by + bh - 1, bx + bw, by + bh, 0xff55ff55);
        func_73734_a(bx, by, bx + 1, by + bh, 0xff55ff55);
        func_73734_a(bx + bw - 1, by, bx + bw, by + bh, 0xff55ff55);
    }

    private void line(String text, int dy, int color) {
        UiChrome.centered(field_146289_q, text, center, first + dy, field_146294_l - 12, color);
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) field_146297_k.func_147108_a(parent);
    }
}
