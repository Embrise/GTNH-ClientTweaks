package gtnhclienttweaks.station;

import gtnhclienttweaks.config.ConfigStore.Options;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.StorageLayout;

/** Live mode used by both the transformed GUI and its storage button hook. */
public final class Layout {
    private Layout() {}

    public static volatile StorageLayout current = StorageLayout.ADAPTIVE;
    public static volatile boolean verticalSort = true;

    public static void apply(Options settings) {
        current = settings.layout;
        verticalSort = settings.enabled(Toggle.VERTICAL_SORT);
    }
}
