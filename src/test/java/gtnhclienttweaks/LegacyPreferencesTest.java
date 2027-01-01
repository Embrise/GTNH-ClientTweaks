package gtnhclienttweaks;

import gtnhclienttweaks.config.LegacyPreferences;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class LegacyPreferencesTest {
    @Test void earlySwitchAndIntegerScaleRetainTheirOriginalMeaning() throws IOException {
        byte[] early = LegacyPreferences.convert("fractionalGuiScale=true\nbalancedStorage=false\nscale=3.5\n".getBytes(UTF_8));
        assertEquals("scale.enabled=true\nstation.enabled=false\nscale.half=3.5\n", new String(early, UTF_8));
        byte[] converted = LegacyPreferences.convert(("balancedStorage=false\nstorageLayout=mirror\nscale=3.0\n"
            + "checkUpdates= FALSE \nfractionalGuiScale=maybe\n").getBytes(UTF_8));
        assertEquals("updates.check=false\nstation.layout=MIRROR\nscale.half=off\n", new String(converted, UTF_8));
    }
}
