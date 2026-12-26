package org.lwjgl.input;
public class Keyboard {
    public static String getKeyName(int code) {
        if (code == 30) return "A";
        if (code == 1) return "ESCAPE";
        return null;
    }
}
