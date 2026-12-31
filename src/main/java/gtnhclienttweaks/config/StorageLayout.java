package gtnhclienttweaks.config;

import gtnhclienttweaks.common.L10n;


public enum StorageLayout {
    ADAPTIVE("gtnhclienttweaks.layout.adaptive.title", "gtnhclienttweaks.layout.adaptive.hint"),
    SYMMETRIC("gtnhclienttweaks.layout.symmetric.title", "gtnhclienttweaks.layout.symmetric.hint"),
    MIRROR("gtnhclienttweaks.layout.mirror.title", "gtnhclienttweaks.layout.mirror.hint"),
    ORIGINAL("gtnhclienttweaks.layout.original.title", "gtnhclienttweaks.layout.original.hint");

    private final String titleKey, hintKey;

    StorageLayout(String titleKey, String hintKey) {
        this.titleKey = titleKey;
        this.hintKey = hintKey;
    }

    public String title() {
        return L10n.tr(titleKey);
    }

    public String hint() {
        return L10n.tr(hintKey);
    }
}
