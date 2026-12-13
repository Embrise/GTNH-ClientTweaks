package gtnhclienttweaks;

import java.util.Properties;
import java.io.IOException;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

public final class SettingsScreen extends GuiScreen {
    private final GuiScreen parent;
    private boolean fractional;
    private Layout layout = Layout.current;
    private int scale;
    private String error = "";

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
        try {
            Properties p = Plugin.readSettings();
            fractional = Boolean.parseBoolean(p.getProperty("fractionalGuiScale","true"));
            layout = Layout.read(p);
            scale = Scale.position(net.minecraft.client.Minecraft.func_71410_x().field_71474_y.field_74335_Z);
        } catch (IOException | IllegalArgumentException e) { error = "读取配置失败"; }
    }

    @SuppressWarnings("unchecked")
    private void button(int id, int x, int y, int width, String text) {
        field_146292_n.add(new GuiButton(id,x,y,width,20,text));
    }

    public void func_73866_w_() {
        field_146292_n.clear();
        int x=field_146294_l/2, y=field_146295_m/2;
        button(0,x-134,y-80,156,"半档缩放与任务书修正  " + (fractional?"开":"关"));
        button(1,x+26,y-80,108,"界面尺寸  " + Scale.label(scale==0?"自动":scale+"×",scale));
        for (Layout mode : Layout.values()) {
            int i=mode.ordinal();
            button(10+i,x-134+136*(i%2),y-20+24*(i/2),132,
                (mode==layout?"§a✓ §f":"")+mode.title);
        }
        button(3,x-134,y+76,88,"恢复默认");
        button(4,x-42,y+76,86,"保存");
        button(5,x+48,y+76,86,"取消");
    }

    protected void func_146284_a(GuiButton b) {
        switch (b.field_146127_k) {
            case 0: fractional=!fractional; if(!fractional && scale==4)scale=3; break;
            case 1: scale=scale==3 && fractional?4:scale==4?5:3; break;
            case 10: case 11: case 12: case 13: layout=Layout.values()[b.field_146127_k-10]; break;
            case 3: fractional=true; layout=Layout.ADAPTIVE; scale=3; break;
            case 4:
                try {
                    Properties settings=Plugin.readSettings();
                    settings.setProperty("fractionalGuiScale",Boolean.toString(fractional));
                    layout.store(settings);
                    settings.setProperty("scale",scale==4?"3.5":"3.0");
                    Scale.write(settings);
                    Layout.current=layout;
                    field_146297_k.field_71474_y.field_74335_Z=Scale.select(scale);
                    field_146297_k.field_71474_y.func_74303_b();
                } catch (IOException | IllegalArgumentException e) { error="无法保存配置"; break; }
                field_146297_k.func_147108_a(parent);
                return;
            case 5: field_146297_k.func_147108_a(parent); return;
        }
        func_73866_w_();
    }

    public void func_73863_a(int mx,int my,float dt) {
        func_146276_q_();
        int x=field_146294_l/2, y=field_146295_m/2;
        func_73732_a(field_146289_q,"GTNH-ClientTweaks",x,y-102,0xffffff);
        func_73732_a(field_146289_q,"合成站储物布局",x,y-37,0xffffff);
        func_73732_a(field_146289_q,layout.hint,x,y+33,0xbadffc);
        String note=fractional!=Plugin.scaleInstalled?"半档开关需重启客户端，布局下次打开生效":"保存后重新打开合成站即可应用布局";
        func_73732_a(field_146289_q,error.isEmpty()?note:error,x,y+53,0xffdb91);
        super.func_73863_a(mx,my,dt);
    }

    protected void func_73869_a(char key,int code) {
        if (code==1) field_146297_k.func_147108_a(parent);
    }
}
