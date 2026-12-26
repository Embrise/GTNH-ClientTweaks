package org.lwjgl.input;
public class Mouse {
    public static int event, accumulated, eventX, eventY, x, y;
    public static int getEventX() { return eventX; }
    public static int getEventY() { return eventY; }
    public static int getX() { return x; }
    public static int getY() { return y; }
    public static int getEventDWheel() { return event; }
    public static int getDWheel() {
        int value = accumulated;
        accumulated = 0;
        return value;
    }
}
