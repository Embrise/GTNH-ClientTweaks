package org.lwjgl.opengl;
public class GL11 {
    public static float valueY, valueScale;
    public static int depth;
    public static void glPushMatrix() { depth++; }
    public static void glPopMatrix() { depth--; }
    public static void glTranslatef(float x, float y, float z) { valueY = y; }
    public static void glScalef(float x, float y, float z) { valueScale = y; }
    public static double[] ortho;
    public static void glOrtho(double left, double right, double bottom, double top, double near, double far) {
        ortho = new double[]{left,right,bottom,top,near,far};
    }
    public static int[] rect;
    public static void glScissor(int x, int y, int w, int h) { rect = new int[]{x,y,w,h}; }
}
