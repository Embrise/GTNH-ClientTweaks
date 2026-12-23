package net.minecraft.client.gui;

// Verify the atlas and destination bounds without creating an OpenGL context.
public class Gui {
    public static int[][] atlas;
    public static void func_146110_a(int x,int y,float u,float v,int w,int h,float tw,float th) {
        func_152125_a(x,y,u,v,w,h,w,h,tw,th);
    }
    public static void func_152125_a(int x,int y,float u,float v,int sw,int sh,int w,int h,float tw,float th) {
        if (w<=0 || h<=0 || u<0 || v<0 || u+sw>tw || v+sh>th) throw new AssertionError();
        if (atlas!=null) for(int j=0;j<h;j++) for(int i=0;i<w;i++)
            atlas[y+j][x+i]=1+(int)u+i*sw/w+64*((int)v+j*sh/h);
    }
}
