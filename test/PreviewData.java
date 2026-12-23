import gtnhclienttweaks.scale.GuiPixels;
import gtnhclienttweaks.station.Panel;
import java.io.PrintWriter;
import java.lang.reflect.*;
import net.minecraft.client.Minecraft;

final class PreviewData {
    static void export(Class<?> gui, Class<?> layout, Object g, Method select, Field panel) throws Exception {
        Minecraft mc = Minecraft.func_71410_x();
        int width = mc.field_71443_c, height = mc.field_71440_d;
        try (PrintWriter out = new PrintWriter("layouts.csv");
             PrintWriter metrics = new PrintWriter("metrics.csv")) {
            Method original=gui.getMethod("selectChestLayout");
            for(int[] size:new int[][]{{1920,1080},{2560,1350},{2560,1351},{2560,1440},{2560,1500},{2560,1600},{3440,1440},{3840,2160}})
            for(int scale=2;scale<=Math.min(size[0]/160,size[1]/120);scale++)
            for(int header:new int[]{0,10}){
                int W=(size[0]*2+scale-1)/scale,H=(size[1]*2+scale-1)/scale;
                if(scale==3)continue; // No 1.5x option.
                mc.field_71443_c=size[0];
                mc.field_71440_d=size[1];
                if(header==0) metrics.println(size[0]+"x"+size[1]+"/"+scale+","
                    +GuiPixels.outputWidth(W,scale*2)+","+GuiPixels.outputHeight(H,scale*2)+","
                    +GuiPixels.pixels(18,scale*2)+","+GuiPixels.pixels(1,scale*2));
                gui.getField("field_146294_l").set(g,W);
                gui.getField("field_146295_m").set(g,H);
                gui.getField("header").set(g,header);
                for(int n=1;n<=1024;n++){
                    gui.getField("chestSlotCount").set(g,n);
                    Object o=original.invoke(g);
                    Object chosen=select.invoke(g);
                    Field topWidth=layout.getDeclaredField("topColumns");topWidth.setAccessible(true);
                    boolean metal=n==72 && panel.get(g)==null && topWidth.getInt(chosen)==14;
                    boolean gold=n==81 && panel.get(g)==null && topWidth.getInt(chosen)==13;
                    Panel u=Panel.plan(W,H,n,header);
                    StringBuilder row=new StringBuilder(size[0]+"x"+size[1]+"/"+scale+"/"+header+","+n+","+(metal?3:gold?2:panel.get(g)!=null?1:0));
                    for(String key:"lowerPanelWidth panelWidth chestTopOffset craftingTopOffset columns topColumns overhangRows visibleRows topCapacity visibleCapacity panelHeight separatorHeight".split(" ")){
                        Field f=layout.getDeclaredField(key);f.setAccessible(true);row.append(",").append(f.getInt(o));
                    }
                    if(u!=null)row.append(","+u.leftColumns+","+u.topRows+","+u.rows+","+(u.scroll?1:0));
                    Panel adaptive=(Panel)panel.get(g);
                    if (adaptive!=null) row.append(","+adaptive.leftColumns+","+adaptive.topRows+","
                            +adaptive.rows+","+(adaptive.scroll?1:0)+","+adaptive.middle);
                    out.println(row);
                }
            }
            if (out.checkError() || metrics.checkError()) throw new java.io.IOException("Preview export failed");
        } finally {
            mc.field_71443_c = width;
            mc.field_71440_d = height;
        }
    }
}
