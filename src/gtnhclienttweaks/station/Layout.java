package gtnhclienttweaks.station;

import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.config.ConfigStore;
import java.util.Properties;

/** Live mode used by both the transformed GUI and its storage button hook. */
public final class Layout {
    private Layout() {}

    public static volatile StorageLayout current = StorageLayout.ADAPTIVE;
    public static volatile boolean verticalSort = true;

    public static void apply(Properties settings) {
        current = StorageLayout.read(settings);
        verticalSort = ConfigStore.enabled(settings, ConfigStore.VERTICAL_SORT);
    }
}
