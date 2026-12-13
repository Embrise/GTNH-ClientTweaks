package net.minecraft.client.gui;

// Verify the atlas and destination bounds without creating an OpenGL context.
public class Gui {
    public static void func_152125_a(int x,int y,float u,float v,int sw,int sh,int w,int h,float tw,float th) {
        if (w<=0 || h<=0 || u<0 || v<0 || u+sw>tw || v+sh>th) throw new AssertionError();
    }
}
