package gtnhclienttweaks;

import java.util.Properties;
import java.io.IOException;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

public final class SettingsScreen extends GuiScreen {
    private final GuiScreen parent;
    private boolean fractional, balanced;
    private int scale;
    private String error = "";

    public SettingsScreen(GuiScreen parent) {
        this.parent = parent;
        try {
            Properties p = Plugin.readSettings();
            fractional = Boolean.parseBoolean(p.getProperty("fractionalGuiScale","true"));
            balanced = Boolean.parseBoolean(p.getProperty("balancedStorage","true"));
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
        button(0,x-110,y-66,220,"半档缩放与任务书修正    " + (fractional?"开启":"关闭"));
        button(1,x-110,y-40,220,"界面尺寸    " + Scale.label(scale==0?"自动":scale+"x",scale));
        button(2,x-110,y-14,220,"合成站储物布局    " + (balanced?"倒 U 形":"原版"));
        button(3,x-110,y+12,220,"恢复默认设置");
        button(4,x-110,y+63,107,"保存");
        button(5,x+3,y+63,107,"取消");
    }

    protected void func_146284_a(GuiButton b) {
        switch (b.field_146127_k) {
            case 0: fractional=!fractional; if(!fractional && scale==4)scale=3; break;
            case 1: scale=scale==3 && fractional?4:scale==4?5:3; break;
            case 2: balanced=!balanced; break;
            case 3: fractional=true; balanced=true; scale=4; break;
            case 4:
                try {
                    Properties settings=Plugin.readSettings();
                    settings.setProperty("fractionalGuiScale",Boolean.toString(fractional));
                    settings.setProperty("balancedStorage",Boolean.toString(balanced));
                    settings.setProperty("scale",scale==4?"3.5":"3.0");
                    Scale.write(settings);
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
        func_73732_a(field_146289_q,"GTNH-ClientTweaks",x,y-91,0xffffff);
        func_73732_a(field_146289_q,error.isEmpty()?"更改功能开关或布局后，请重启客户端":error,x,y+42,0xffdb91);
        super.func_73863_a(mx,my,dt);
    }

    protected void func_73869_a(char key,int code) {
        if (code==1) field_146297_k.func_147108_a(parent);
    }
}
