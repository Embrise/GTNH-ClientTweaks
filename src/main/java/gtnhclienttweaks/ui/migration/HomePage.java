package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;

/** Native menu buttons with one reserved status line above Done. */
final class HomePage {
    private static final String PREFIX = "gtnhclienttweaks.migration.home.";

    enum Task {
        INSTANCE(50, "fromOld", 0), EXPORT(51, "export", 1), ZIP(52, "import", 1), RESTORE(53, "restore", 2);

        final int id, row;
        final String key;

        MigrationPreview.Mode mode() {
            switch (this) {
                case EXPORT: return MigrationPreview.Mode.EXPORT;
                case ZIP: return MigrationPreview.Mode.ZIP;
                case INSTANCE: return MigrationPreview.Mode.INSTANCE;
                default: throw new IllegalStateException("Restore does not read migration sources");
            }
        }

        Task(int id, String key, int row) {
            this.id = id;
            this.key = PREFIX + key;
            this.row = row;
        }
    }

    private static final int BUTTON_HEIGHT = 20;
    private static final int STATUS_HEIGHT = 20;
    private final int screenWidth, right, firstY, rowStep;
    final int left, footerY, statusY;

    HomePage(int screenWidth, int screenHeight) {
        this.screenWidth = screenWidth;
        UiChrome.EntryLayout layout = new UiChrome.EntryLayout(screenWidth, screenHeight);
        left = layout.left;
        right = layout.right;
        rowStep = BUTTON_HEIGHT + (layout.tight ? 6 : 8);
        // Center the group within the settings body without stretching the gaps between actions.
        int span = 2 * rowStep + BUTTON_HEIGHT + STATUS_HEIGHT;
        firstY = layout.firstButtonY + (layout.actionY - layout.firstButtonY - span) / 2;
        footerY = firstY + span;
        statusY = footerY - 14;
    }

    void addActions(List<GuiButton> buttons, FontRenderer font, boolean busy, Task activeTask) {
        for (Task task : Task.values()) {
            boolean pair = task == Task.EXPORT || task == Task.ZIP;
            int x = task == Task.ZIP ? right : left;
            int y = firstY + rowStep * task.row;
            int width = pair ? UiChrome.COLUMN_WIDTH : UiChrome.ENTRY_WIDTH;
            String label = L10n.tr(task.key);
            if (busy && task == Task.INSTANCE && task == activeTask) {
                label = UiChrome.ellipsis(font, L10n.tr("gtnhclienttweaks.migration.worker.recheckingClients"), width - 10);
            }
            buttons.add(new Action(task, x, y, width, label, busy));
        }
    }

    void draw(FontRenderer font, String client, String error) {
        UiChrome.entryTitle(font, screenWidth, UiChrome.migrationTitle());
        int center = screenWidth / 2;
        String current = L10n.tr(PREFIX + "current", client);
        if (font.getStringWidth(current) > screenWidth - 12) current = client;
        UiChrome.centered(font, UiChrome.ellipsis(font, current, screenWidth - 12), center,
            firstY - 16, screenWidth - 12, UiChrome.TEXT_SUB);
        if (!error.isEmpty()) {
            UiChrome.centered(font, UiChrome.ellipsis(font, error, UiChrome.ENTRY_WIDTH), center,
                statusY, UiChrome.ENTRY_WIDTH, UiChrome.ACCENT_RED);
        }
    }

    // Keep task identity on the control; let the game draw every button state.
    static final class Action extends GuiButton {
        final Task task;

        Action(Task task, int x, int y, int width, String label, boolean busy) {
            super(task.id, x, y, width, BUTTON_HEIGHT, label);
            this.task = task;
            this.enabled = !busy;
        }
    }
}
