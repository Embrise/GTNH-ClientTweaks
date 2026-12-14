package gtnhclienttweaks.ui;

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
public final class SettingsScreen extends GuiScreen {
    private final GuiScreen parent;
    private GuiButton btnUpdate;
    private Properties settings;
    private boolean editable;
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
        try {
            settings = ConfigStore.load();
            editable = !ConfigStore.newer(settings);
            error = editable ? "" : "配置来自更高版本，仅可查看";
        } catch (IOException | IllegalArgumentException ex) {
            settings = ConfigStore.defaults();
            editable = false;
            error = "无法读取配置，请检查文件及权限";
        }
        rebuild();
    }

    private boolean on(String key) {
        return ConfigStore.enabled(settings, key);
    }

    private String toggle(String title, String key) {
        return title + (on(key) ? "：§a开" : "：关");
    }

    private void rebuild() {
        field_146292_n.clear();
        center = field_146294_l / 2;
        first = Math.max(52, Math.min(UiChrome.firstRow(field_146295_m), field_146295_m - 184));
        int left = center - 155, right = center + 5;
        addBtn(1, left, first, 150, toggle("3.5× 界面缩放", ConfigStore.SCALE_PATCH)).field_146124_l = editable;
        addBtn(2, right, first, 150, toggle("合成站布局增强", ConfigStore.STATION_PATCH)).field_146124_l = editable;
        boolean station = on(ConfigStore.STATION_PATCH);
        for (Layout mode : Layout.values()) {
            int i = mode.ordinal();
            String marker = mode == Layout.read(settings) ? (station ? "§a✓ " : "✓ ") : "";
            addBtn(10 + i, left + i % 2 * 160, first + 42 + i / 2 * 24, 150, marker + mode.title)
                .field_146124_l = editable && station;
        }
        addBtn(3, left, first + 108, 150, toggle("启动时检查更新", ConfigStore.UPDATES)).field_146124_l = editable;
        btnUpdate = addBtn(6, right, first + 108, 150, updateButtonLabel());
        addBtn(4, left, first + 152, 150, "恢复默认设置").field_146124_l = editable;
        addBtn(0, right, first + 152, 150, "完成");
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
        if (!editable || !b.field_146124_l) return;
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
            error = "保存失败，请检查配置版本和文件权限";
        }
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        UiChrome.entryTitle(field_146289_q, field_146294_l, UiChrome.SETTINGS);
        boolean station = on(ConfigStore.STATION_PATCH);
        line("合成站储物布局", 27, station ? UiChrome.TEXT_PRIMARY : UiChrome.TEXT_MUTED);
        String hint = station ? Layout.read(settings).hint : "布局增强已关闭，保留上次选择";
        if (my >= first && my < first + 20) {
            if (mx >= center - 155 && mx < center - 5) hint = "重启后在视频设置中添加或移除 3.5× 档位";
            if (mx >= center + 5 && mx < center + 155) hint = "开关需重启，切换布局只需重新打开合成站";
        } else if (my >= first + 108 && my < first + 128 && mx >= center - 155 && mx < center - 5) {
            hint = "下次启动时自动检查本模组的更新";
        } else if (my >= first + 152 && my < first + 172 && mx >= center - 155 && mx < center - 5) {
            hint = "仅重置本页开关和布局，保留视频设置中的倍率";
        }
        line(hint, 93, UiChrome.TEXT_SUB);
        if (!error.isEmpty()) line(error, 135, UiChrome.ACCENT_RED);
        else if (station != Plugin.stationLoaded || on(ConfigStore.SCALE_PATCH) != Plugin.scaleLoaded)
            line("部分设置将在重启游戏后生效", 135, UiChrome.ACCENT_GOLD);
        else if (station) line("重新打开合成站后应用布局", 135, UiChrome.TEXT_SUB);
        super.func_73863_a(mx, my, dt);

        if (!station) return;
        int activeIndex = Layout.read(settings).ordinal();
        int bx = center - 155 + (activeIndex % 2) * 160;
        int by = first + 42 + (activeIndex / 2) * 24;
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
