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
    private final GuiScreen parent;
    private String error = "";
    private int x, top;
    private boolean main, pause, updates;

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private GuiButton button(int id, int dx, int dy, int width, String text) {
        GuiButton b = new GuiButton(id, x + dx, top + dy, width, 20, text);
        field_146292_n.add(b);
        return b;
    }

    private static String state(boolean value) {
        return value ? "  §a开" : "  §7关";
    }

    public void func_73866_w_() {
        field_146292_n.clear();
        x = field_146294_l / 2 - 144;
        top = (field_146295_m - 230) / 2;
        try {
            Properties p = ConfigStore.load();
            main = ConfigStore.readBoolean(p, ConfigStore.MAIN_BUTTON, true);
            pause = ConfigStore.readBoolean(p, ConfigStore.PAUSE_BUTTON, true);
            updates = ConfigStore.checkUpdatesEnabled(p);
        } catch (IOException | IllegalArgumentException e) {
            error = "无法读取配置文件";
        }
        for (Layout mode : Layout.values()) {
            int i = mode.ordinal();
            button(10+i, (i%2)*146, 36+(i/2)*23, 142, (mode == Layout.current ? "§a✓ " : "") + mode.title);
        }
        button(1, 0, 108, 142, "视频与界面缩放...");
        button(2, 146, 108, 142, "控制与快捷键...");
        button(3, 0, 131, 142, "主菜单入口" + state(main));
        button(4, 146, 131, 142, "ESC 菜单入口" + state(pause));
        button(5, 0, 166, 142, "数据迁移与备份...").field_146124_l = field_146297_k.field_71441_e == null;
        button(6, 146, 166, 142, "检查更新...");
        button(7, 0, 207, 142, "启动时检查更新" + state(updates));
        button(0, 146, 207, 142, "完成");
    }

    protected void func_146284_a(GuiButton b) {
        int id = b.field_146127_k;
        switch (id) {
            case 0: field_146297_k.func_147108_a(parent); return;
            case 1: field_146297_k.func_147108_a(new GuiVideoSettings(this, field_146297_k.field_71474_y)); return;
            case 2: field_146297_k.func_147108_a(new GuiControls(this, field_146297_k.field_71474_y)); return;
            case 5:
                if (field_146297_k.field_71441_e == null) field_146297_k.func_147108_a(new MigrationScreen(this));
                return;
            case 6: field_146297_k.func_147108_a(new UpdateScreen(this)); return;
        }
        try {
            Properties p = ConfigStore.load();
            Layout layout = Layout.current;
            if (id == 3) p.setProperty(ConfigStore.MAIN_BUTTON, Boolean.toString(!main));
            else if (id == 4) p.setProperty(ConfigStore.PAUSE_BUTTON, Boolean.toString(!pause));
            else if (id == 7) ConfigStore.setCheckUpdates(p, !updates);
            else if (id >= 10 && id < 10 + Layout.values().length) {
                layout = Layout.values()[id-10];
                layout.store(p);
            } else return;
            ConfigStore.write(p);
            Layout.current = layout;
            error = "";
            func_73866_w_();
        } catch (IOException | IllegalArgumentException ex) {
            error = "未保存，请检查配置文件权限";
        }
    }

    public void func_73863_a(int mx,int my,float dt) {
        func_146276_q_();
        int c = x+144;
        func_73734_a(x-6,top-3,x+294,top+232,0xb810151c);
        func_73732_a(field_146289_q,"客户端设置  §7" + BuildVersion.VALUE,c,top+4,0xffffff);
        func_73731_b(field_146289_q,"合成站布局  §7·  重新打开合成站后生效",x,top+23,0x8de6ac);
        func_73732_a(field_146289_q,Layout.current.hint,c,top+83,0xbadffc);
        func_73731_b(field_146289_q,"显示与菜单  §7·  搜索「打开客户端设置」可绑键",x,top+97,0x8de6ac);
        func_73731_b(field_146289_q,"迁移与更新",x,top+155,0x8de6ac);
        String hint = field_146297_k.field_71441_e != null ? "请返回主菜单后再迁移数据"
            : !main && !pause ? "入口已隐藏，可从模组列表的 Config 恢复" : "点击即保存，迁移前请退出世界";
        func_73732_a(field_146289_q,error.isEmpty()?hint:error,c,top+191,error.isEmpty()?0xffdb91:0xff8888);
        super.func_73863_a(mx,my,dt);
    }

    protected void func_73869_a(char key,int code) {
        if (code == 1) field_146297_k.func_147108_a(parent);
    }
}
