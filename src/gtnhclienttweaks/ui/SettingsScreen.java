package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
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
    private int left, top, right, bottom, innerW;

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private GuiButton addBtn(int id, int bx, int by, int bw, String text) {
        GuiButton b = new GuiButton(id, bx, by, bw, 20, text);
        field_146292_n.add(b);
        return b;
    }

    public void func_73866_w_() {
        field_146292_n.clear();
        int w = Math.min(360, field_146294_l - 20);
        int h = Math.min(228, field_146295_m - 20);
        left = (field_146294_l - w) / 2;
        top = (field_146295_m - h) / 2;
        right = left + w;
        bottom = top + h;
        innerW = w - 24;

        int halfW = (innerW - 8) / 2;
        int col1X = left + 12;
        int col2X = col1X + halfW + 8;

        for (Layout mode : Layout.values()) {
            int i = mode.ordinal();
            int bx = (i % 2 == 0) ? col1X : col2X;
            int by = top + 59 + (i / 2) * 24;
            addBtn(10 + i, bx, by, halfW, (mode == Layout.current ? "§a✓ " : "") + mode.title);
        }

        boolean inWorld = field_146297_k != null && field_146297_k.field_71441_e != null;
        GuiButton migrationBtn = addBtn(5, col1X, top + 139, halfW, "数据迁移与备份...");
        migrationBtn.field_146124_l = !inWorld;
        btnUpdate = addBtn(6, col2X, top + 139, halfW, updateButtonLabel());

        addBtn(0, col1X, bottom - 29, 76, parent != null ? "返回" : "关闭");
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
        if (id == 5) {
            if (field_146297_k.field_71441_e == null) field_146297_k.func_147108_a(new MigrationScreen(this));
            return;
        }
        if (id == 6) {
            field_146297_k.func_147108_a(new UpdateScreen(this));
            return;
        }
        if (id >= 10 && id < 10 + Layout.values().length) {
            Layout layout = Layout.values()[id - 10];
            try {
                Properties p = ConfigStore.load();
                layout.store(p);
                ConfigStore.write(p);
                Layout.current = layout;
                error = "";
                func_73866_w_();
            } catch (IOException | IllegalArgumentException ex) {
                error = "未保存，请检查配置文件权限";
            }
        }
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        if (btnUpdate != null) btnUpdate.field_146126_j = updateButtonLabel();

        UiChrome.drawPanel(left, top, right, bottom);
        UiChrome.drawHeader(field_146289_q, left, top, right, "GTNH 客户端设置", "v" + BuildVersion.VALUE,
            "合成站布局即时保存 · 3.5× 缩放请在「视频设置」调整");

        int x = left + 12;
        UiChrome.drawSectionHeader(field_146289_q, x, top + 46, innerW, "合成站储物布局", "重新打开合成站生效");
        UiChrome.drawTrimmed(field_146289_q, Layout.current.hint, x, top + 109, innerW, UiChrome.TEXT_SUB);
        UiChrome.drawSectionHeader(field_146289_q, x, top + 126, innerW, "数据与更新", "可在控制设置中绑定快捷键");

        boolean inWorld = field_146297_k != null && field_146297_k.field_71441_e != null;
        if (!error.isEmpty()) {
            UiChrome.drawTrimmed(field_146289_q, error, x, bottom - 49, innerW, UiChrome.ACCENT_RED);
        } else if (inWorld) {
            UiChrome.drawTrimmed(field_146289_q, "数据迁移与应用更新需先退出当前世界", x, bottom - 49, innerW, UiChrome.ACCENT_GOLD);
        }

        UiChrome.drawFooterDivider(left, right, bottom - 29);
        super.func_73863_a(mx, my, dt);
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) field_146297_k.func_147108_a(parent);
    }
}
