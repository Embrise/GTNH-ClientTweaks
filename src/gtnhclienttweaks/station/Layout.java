package gtnhclienttweaks.station;

import gtnhclienttweaks.L10n;
import java.util.Properties;

public enum Layout {
    ADAPTIVE("gtnhclienttweaks.layout.adaptive.title", "gtnhclienttweaks.layout.adaptive.hint"),
    SYMMETRIC("gtnhclienttweaks.layout.symmetric.title", "gtnhclienttweaks.layout.symmetric.hint"),
    MIRROR("gtnhclienttweaks.layout.mirror.title", "gtnhclienttweaks.layout.mirror.hint"),
    ORIGINAL("gtnhclienttweaks.layout.original.title", "gtnhclienttweaks.layout.original.hint");

    public static volatile Layout current = ADAPTIVE;
    private final String titleKey, hintKey;

    Layout(String titleKey, String hintKey) {
        this.titleKey = titleKey;
        this.hintKey = hintKey;
    }

    public String title() {
        return L10n.tr(titleKey);
    }

    public String hint() {
        return L10n.tr(hintKey);
    }

    public static Layout read(Properties p) {
        String key = p.getProperty("storageLayout", "").trim();
        for (Layout mode : values()) if (mode.name().equalsIgnoreCase(key)) return mode;
        return ADAPTIVE;
    }

    public void store(Properties p) {
        p.setProperty("storageLayout", name());
    }

    public static Object storageButtons(Object setter) {
        return current == ORIGINAL ? setter : null;
    }
}
