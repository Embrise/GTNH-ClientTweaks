package gtnhclienttweaks.ui.shared;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopActionsTest {
    @Test void nativeWindowsDialogScriptsKeepDistinctOptionsAndEscapeInputs() {
        String title = "Player's archive";
        String folder = DesktopActions.buildWindowsDialogScript(false, true, title, null, null);
        String open = DesktopActions.buildWindowsDialogScript(false, false, title, null, null);
        String save = DesktopActions.buildWindowsDialogScript(true, false, title, "Player's settings.zip", null);

        for (String script : new String[]{folder, open, save}) {
            assertTrue(script.contains("$owner.Text = 'Player''s archive'"));
            assertTrue(script.contains("$d.Title = 'Player''s archive'"));
            assertTrue(script.contains("$d.ShowDialog($owner)"));
            assertTrue(script.contains("$owner.Dispose()"));
        }
        assertTrue(folder.contains("System.Windows.Forms.OpenFileDialog"));
        assertTrue(folder.contains("$d.CheckFileExists = $false"));
        assertTrue(folder.contains("$d.ValidateNames = $false"));
        assertFalse(folder.contains("$d.Filter ="));
        assertTrue(folder.contains("[System.IO.Path]::GetDirectoryName($picked)"));

        assertTrue(open.contains("System.Windows.Forms.OpenFileDialog"));
        assertTrue(open.contains("$d.CheckFileExists = $true"));
        assertTrue(open.contains("$d.Multiselect = $false"));
        assertTrue(open.contains("$d.Filter ="));
        assertFalse(open.contains("$d.OverwritePrompt ="));

        assertTrue(save.contains("System.Windows.Forms.SaveFileDialog"));
        assertTrue(save.contains("$d.FileName = 'Player''s settings.zip'"));
        assertTrue(save.contains("$d.OverwritePrompt = $true"));
        assertTrue(save.contains("$d.AddExtension = $true"));
        assertFalse(save.contains("$d.CheckFileExists ="));
    }
}
