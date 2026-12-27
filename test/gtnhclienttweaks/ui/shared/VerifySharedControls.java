package gtnhclienttweaks.ui.shared;

import java.nio.file.Paths;
import net.minecraft.client.gui.GuiButton;

/** Test access stays in the actual shared controls package; no production visibility expansion. */
public final class VerifySharedControls {
    public static void dispatchDirect(SingleClickScreen screen, GuiButton button) {
        screen.func_146284_a(button);
    }

    public static void checkDialogs() {
        String ps = DesktopActions.buildWindowsDialogScript(true, "Title's", "pack.zip", Paths.get("."));
        if (!ps.contains("AutoUpgradeEnabled = $true") || !ps.contains("ShowInTaskbar = $true")
                || !ps.contains("TopMost = $true") || !ps.contains("Title''s")
                || !ps.contains("SaveFileDialog") || !ps.contains("ShowDialog($owner)")) {
            throw new AssertionError("Windows dialog script missing required properties");
        }
        String folderPs = DesktopActions.buildWindowsFolderDialogScript("Folder's", Paths.get("."));
        if (!folderPs.contains("AutoUpgradeEnabled = $true") || !folderPs.contains("ShowInTaskbar = $true")
                || !folderPs.contains("TopMost = $true") || !folderPs.contains("ValidateNames = $false")
                || !folderPs.contains("GetDirectoryName")) {
            throw new AssertionError("Windows folder dialog script missing required properties");
        }
    }
}
