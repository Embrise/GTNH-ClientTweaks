package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RecoveryStartupNoticeTest {
    @Test void recoveryPromptFitsTheCurrentScreenWithEvenButtonColumns() {
        assertEquals(304, RecoveryStartupNotice.promptWidth(320));
        assertEquals(UiChrome.ENTRY_WIDTH, RecoveryStartupNotice.promptWidth(854));
        assertEquals(302, RecoveryStartupNotice.promptWidth(319));
        assertEquals(1, RecoveryStartupNotice.promptWidth(16));
    }
}
