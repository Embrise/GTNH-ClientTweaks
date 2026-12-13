package gtnhclienttweaks;

import java.util.Properties;

public enum Layout {
    ADAPTIVE("倒 U 形 · 自适应", "优先保留书签和物品列表的空间"),
    SYMMETRIC("倒 U 形 · 对称", "超过 60 格且空间足够时，两侧等宽展开"),
    MIRROR("原版镜像", "将储物区移到右侧，保留左侧书签空间"),
    ORIGINAL("原版", "沿用匠魂布局和整理按钮");

    public static volatile Layout current = ADAPTIVE;
    final String title, hint;

    Layout(String title, String hint) {
        this.title = title;
        this.hint = hint;
    }

    public static Layout read(Properties p) {
        String key = p.getProperty("storageLayout", "").trim();
        for (Layout mode : values()) if (mode.name().equalsIgnoreCase(key)) return mode;
        return "false".equalsIgnoreCase(p.getProperty("balancedStorage","true").trim()) ? ORIGINAL : ADAPTIVE;
    }

    void store(Properties p) {
        p.setProperty("storageLayout", name());
        p.remove("balancedStorage");
    }

    public static Object storageButtons(Object setter) {
        return current == ORIGINAL ? setter : null;
    }
}
