package gtnhclienttweaks.station;

import gtnhclienttweaks.config.StorageLayout;

/** Live mode used by both the transformed GUI and its storage button hook. */
public final class Layout {
    private Layout() {}

    public static volatile StorageLayout current = StorageLayout.ADAPTIVE;
}
