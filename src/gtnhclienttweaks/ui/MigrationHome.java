package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;

/** Native menu buttons with one reserved status line above Done. */
final class MigrationHome {
    private static final String PREFIX = "gtnhclienttweaks.migration.home.";
    static final int STATUS_WIDTH = 310, SINGLE_WIDTH = 200;
    private static final int PAIR_GAP = 8;
    private static final int HALF_WIDTH = (SINGLE_WIDTH - PAIR_GAP) / 2;
    private static final int ROW_STEP = 28;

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

    private final int screenWidth, center, first;
    final int footerY, statusY;

    MigrationHome(int screenWidth, int screenHeight) {
        this.screenWidth = screenWidth;
        center = screenWidth / 2;
        first = UiChrome.firstRow(screenHeight) + 4;
        statusY = first + 3 * ROW_STEP - 2;
        footerY = statusY + 14;
    }

    int statusLeft() { return center - STATUS_WIDTH / 2; }

    void addActions(List<GuiButton> buttons, boolean busy) {
        for (Task task : Task.values()) {
            boolean pair = task == Task.EXPORT || task == Task.ZIP;
            int x = center - SINGLE_WIDTH / 2;
            if (task == Task.ZIP) x += HALF_WIDTH + PAIR_GAP;
            buttons.add(new Action(task, x, first + task.row * ROW_STEP, pair ? HALF_WIDTH : SINGLE_WIDTH, busy));
        }
    }

    void draw(FontRenderer font, String client, String error) {
        UiChrome.entryTitle(font, screenWidth, UiChrome.migrationTitle());
        String current = L10n.tr(PREFIX + "current", client);
        if (font.func_78256_a(current) > screenWidth - 12) current = client;
        UiChrome.centered(font, UiChrome.ellipsis(font, current, screenWidth - 12), center,
            first - 19, screenWidth - 12, UiChrome.TEXT_SUB);
        if (!error.isEmpty()) {
            UiChrome.centered(font, UiChrome.ellipsis(font, error, STATUS_WIDTH), center,
                statusY, STATUS_WIDTH, UiChrome.ACCENT_RED);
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
