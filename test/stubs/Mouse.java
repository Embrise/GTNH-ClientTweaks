package org.lwjgl.input;
public class Mouse {
    public static int event, accumulated;
    public static int getEventDWheel() { return event; }
    public static int getDWheel() {
        int value = accumulated;
        accumulated = 0;
        return value;
    }
}
