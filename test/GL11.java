package org.lwjgl.opengl;
public class GL11 {
    public static int[] rect;
    public static void glScissor(int x, int y, int w, int h) { rect = new int[]{x,y,w,h}; }
}
