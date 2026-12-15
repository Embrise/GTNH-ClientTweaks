package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;

/** Native menu buttons with one reserved status line above Done. */
final class MigrationHome {
    private static final String PREFIX = "gtnhclienttweaks.migration.home.";

    enum Task {
        INSTANCE(50, "fromOld", 0), EXPORT(51, "export", 1), ZIP(52, "import", 1), RESTORE(53, "restore", 2);

        final int id, row;
        final String key;

        Task(int id, String key, int row) {
            this.id = id;
            this.key = PREFIX + key;
            this.row = row;
        }
    }

    final UiChrome.EntryLayout layout;
    private final int screenWidth;

    MigrationHome(int screenWidth, int screenHeight) {
        this.screenWidth = screenWidth;
        layout = new UiChrome.EntryLayout(screenWidth, screenHeight);
    }

    void addActions(List<GuiButton> buttons, boolean busy) {
        int span = layout.actionY - layout.firstButtonY;
        for (Task task : Task.values()) {
            boolean pair = task == Task.EXPORT || task == Task.ZIP;
            int x = task == Task.ZIP ? layout.right : layout.left;
            int y = layout.firstButtonY + span * task.row / 3;
            buttons.add(new Action(task, x, y, pair ? UiChrome.COLUMN_WIDTH : UiChrome.ENTRY_WIDTH, busy));
        }
    }

    void draw(FontRenderer font, String client, String error) {
        UiChrome.entryTitle(font, screenWidth, UiChrome.migrationTitle());
        int center = screenWidth / 2;
        String current = L10n.tr(PREFIX + "current", client);
        if (font.func_78256_a(current) > screenWidth - 12) current = client;
        UiChrome.centered(font, UiChrome.ellipsis(font, current, screenWidth - 12), center,
            layout.headingY, screenWidth - 12, UiChrome.TEXT_SUB);
        if (!error.isEmpty()) {
            UiChrome.centered(font, UiChrome.ellipsis(font, error, UiChrome.ENTRY_WIDTH), center,
                layout.statusY, UiChrome.ENTRY_WIDTH, UiChrome.ACCENT_RED);
        }
    }

    // Keep task identity on the control; let the game draw every button state.
    static final class Action extends GuiButton {
        final Task task;

        Action(Task task, int x, int y, int width, boolean busy) {
            super(task.id, x, y, width, 20, L10n.tr(task.key));
            this.task = task;
            field_146124_l = !busy;
        }
    }
}
