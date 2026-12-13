package gtnhclienttweaks;

import java.util.Properties;
import java.io.IOException;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

public final class SettingsScreen extends GuiScreen {
    private final GuiScreen parent;
    private Layout layout = Layout.current;
    private String error = "";

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private void button(int id, int x, int y, int width, String text) {
        field_146292_n.add(new GuiButton(id,x,y,width,20,text));
    }

    public void func_73866_w_() {
        field_146292_n.clear();
        int x=field_146294_l/2, y=field_146295_m/2;
        for (Layout mode : Layout.values()) {
            int i=mode.ordinal();
            button(10+i,x-134+136*(i%2),y-34+24*(i/2),132,
                (mode==layout?"§a✓ §f":"")+mode.title);
        }
        button(3,x-134,y+54,88,"默认布局");
        button(4,x-42,y+54,86,"保存");
        button(5,x+48,y+54,86,"取消");
        button(6,x-134,y+80,268,"数据迁移（探矿 / 地图 / 书签）...");
    }

    protected void func_146284_a(GuiButton b) {
        switch (b.field_146127_k) {
            case 10: case 11: case 12: case 13: layout=Layout.values()[b.field_146127_k-10]; break;
            case 3: layout=Layout.ADAPTIVE; break;
            case 4:
                try {
                    Properties settings=ConfigStore.load();
                    layout.store(settings);
                    ConfigStore.write(settings);
                    Layout.current=layout;
                } catch (IOException | IllegalArgumentException e) { error="无法保存配置"; break; }
                field_146297_k.func_147108_a(parent);
                return;
            case 5: field_146297_k.func_147108_a(parent); return;
            case 6:
                if (field_146297_k.field_71441_e != null) {
                    error = "请先退回主菜单再执行数据迁移";
                    return;
                }
                field_146297_k.func_147108_a(new MigrationScreen(this));
                return;
        }
        func_73866_w_();
    }

    public void func_73863_a(int mx,int my,float dt) {
        func_146276_q_();
        int x=field_146294_l/2, y=field_146295_m/2;
        func_73732_a(field_146289_q,"GTNH-ClientTweaks",x,y-76,0xffffff);
        func_73732_a(field_146289_q,"合成站储物布局",x,y-53,0xffffff);
        func_73732_a(field_146289_q,layout.hint,x,y+21,0xbadffc);
        func_73732_a(field_146289_q,error.isEmpty()?"保存后重新打开合成站即可应用布局":error,x,y+36,0xffdb91);
        super.func_73863_a(mx,my,dt);
    }

    protected void func_73869_a(char key,int code) {
        if (code==1) field_146297_k.func_147108_a(parent);
    }
}
