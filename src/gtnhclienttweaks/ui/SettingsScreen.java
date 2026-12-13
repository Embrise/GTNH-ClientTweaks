package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.station.Layout;
import java.io.IOException;
import java.util.Properties;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiControls;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiVideoSettings;

public final class SettingsScreen extends GuiScreen {
    private enum Page { HOME, STORAGE, SHORTCUTS, UPDATES }
    private final GuiScreen parent;
    private Page page = Page.HOME;
    private Layout layout;
    private boolean main, pause, checkUpdates;
    private String error = "";
    private int center, top, step;

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
    }

    private void show(Page next) {
        error = "";
        page = next;
        layout = Layout.current;
        if (next == Page.SHORTCUTS || next == Page.UPDATES) {
            try {
                Properties p = ConfigStore.load();
                main = ConfigStore.readBoolean(p, ConfigStore.MAIN_BUTTON, true);
                pause = ConfigStore.readBoolean(p, ConfigStore.PAUSE_BUTTON, true);
                checkUpdates = ConfigStore.checkUpdatesEnabled(p);
            } catch (IOException | IllegalArgumentException e) {
                page = Page.HOME;
                error = "读取配置失败，请检查配置文件";
            }
        }
        func_73866_w_();
    }

    @SuppressWarnings("unchecked")
    private GuiButton button(int id, int x, int y, int width, String text) {
        GuiButton b = new GuiButton(id, x, y, width, 20, text);
        field_146292_n.add(b);
        return b;
    }

    private static String state(boolean on) {
        return on ? "  §a开" : "  §7关";
    }

    private boolean inWorld() {
        return field_146297_k.field_71441_e != null;
    }

    public void func_73866_w_() {
        field_146292_n.clear();
        center = field_146294_l / 2;
        step = Math.min(42, (field_146295_m - 66) / 5);
        top = (field_146295_m - 5 * step - 58) / 2;
        int x = center - 130, y = top + 30;
        if (page == Page.HOME) {
            button(1, x, y, 260, "界面显示");
            button(2, x, y + step, 260, "合成站布局");
            button(3, x, y + 2 * step, 260, "数据迁移").field_146124_l = !inWorld();
            button(4, x, y + 3 * step, 260, "模组更新");
            button(5, x, y + 4 * step, 260, "菜单入口与快捷键");
            button(0, center - 64, y + 5 * step + 4, 128, "返回");
            return;
        }
        y += 12;
        if (page == Page.STORAGE) {
            for (Layout mode : Layout.values()) {
                int i = mode.ordinal();
                button(10 + i, x + 132 * (i % 2), y + 26 * (i / 2), 128,
                    (layout == mode ? "§a✓ §f" : "") + mode.title);
            }
            button(14, x, y + 78, 260, "恢复默认布局");
        } else if (page == Page.SHORTCUTS) {
            button(15, x, y, 260, "主菜单显示「客户端设置」" + state(main));
            button(16, x, y + 26, 260, "ESC 菜单显示「客户端设置」" + state(pause));
            button(17, x, y + 52, 260, "前往控制设置绑定快捷键...");
        } else {
            button(18, x, y, 260, "启动时检查更新" + state(checkUpdates));
            button(19, x, y + 32, 260, "检查更新与下载...");
        }
        button(6, x, top + 5 * step + 34, 128, "保存");
        button(0, center + 2, top + 5 * step + 34, 128, "取消");
    }

    private void save() {
        try {
            Properties p = ConfigStore.load();
            if (page == Page.STORAGE) layout.store(p);
            if (page == Page.UPDATES) ConfigStore.setCheckUpdates(p, checkUpdates);
            if (page == Page.SHORTCUTS) {
                p.setProperty(ConfigStore.MAIN_BUTTON, Boolean.toString(main));
                p.setProperty(ConfigStore.PAUSE_BUTTON, Boolean.toString(pause));
            }
            ConfigStore.write(p);
            if (page == Page.STORAGE) Layout.current = layout;
            show(Page.HOME);
        } catch (IOException | IllegalArgumentException e) {
            error = "无法保存配置，请检查文件权限";
        }
    }

    private void back() {
        if (page == Page.HOME) field_146297_k.func_147108_a(parent);
        else show(Page.HOME);
    }

    protected void func_146284_a(GuiButton b) {
        switch (b.field_146127_k) {
            case 0: back(); return;
            case 1: field_146297_k.func_147108_a(new GuiVideoSettings(this, field_146297_k.field_71474_y)); return;
            case 2: show(Page.STORAGE); return;
            case 3:
                if (!inWorld()) field_146297_k.func_147108_a(new MigrationScreen(this));
                return;
            case 4: show(Page.UPDATES); return;
            case 5: show(Page.SHORTCUTS); return;
            case 6: save(); return;
            case 10: case 11: case 12: case 13: layout = Layout.values()[b.field_146127_k - 10]; break;
            case 14: layout = Layout.ADAPTIVE; break;
            case 15: main = !main; break;
            case 16: pause = !pause; break;
            case 17: field_146297_k.func_147108_a(new GuiControls(this, field_146297_k.field_71474_y)); return;
            case 18: checkUpdates = !checkUpdates; break;
            case 19: field_146297_k.func_147108_a(new UpdateScreen(this)); return;
            default: return;
        }
        func_73866_w_();
    }

    private void line(String text, int dy, int color) {
        func_73732_a(field_146289_q, text, center, top + dy, color);
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        int hint = 0xbadffc, note = 0xffdb91;
        if (page == Page.HOME) {
            line("客户端设置", 2, 0xffffff);
            line(error.isEmpty() ? "GTNH-ClientTweaks  " + BuildVersion.VALUE : error, 15,
                error.isEmpty() ? 0xaaaaaa : note);
            line("在视频设置中调整界面缩放", 52, hint);
            line("当前布局  " + Layout.current.title, 52 + step, hint);
            line(inWorld() ? "请返回主菜单后使用" : "导入导出个人设置、按键、地图和存档",
                52 + 2 * step, inWorld() ? note : hint);
            line("检查新版本，管理启动时的更新提醒", 52 + 3 * step, hint);
            line("选择在哪里显示按钮，设置打开此页的按键", 52 + 4 * step, hint);
        } else {
            if (page == Page.STORAGE) {
                line("合成站布局", 12, 0xffffff);
                line(layout.hint, 100, hint);
                line("保存后重新打开合成站即可生效", 152, note);
            } else if (page == Page.SHORTCUTS) {
                line("菜单入口与快捷键", 12, 0xffffff);
                line("在控制中搜索「打开客户端设置」，默认未绑定", 126, hint);
                line("隐藏后仍可从模组列表进入", 148, note);
                line("GTNH-ClientTweaks → Config", 162, note);
            } else {
                line("模组更新", 12, 0xffffff);
                line("启动检查只提示新版本，下载前会由你确认", 112, hint);
                line("保存后下次启动生效", 132, note);
            }
            line(error, 5 * step + 18, 0xff8888);
        }
        super.func_73863_a(mx, my, dt);
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) back();
    }
}
