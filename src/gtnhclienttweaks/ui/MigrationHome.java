package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;

/** Native menu buttons with one reserved status line above Done. */
final class MigrationHome {
    private static final String PREFIX = "gtnhclienttweaks.migration.home.";
    static final int SINGLE_WIDTH = 264;
    private static final int PAIR_GAP = 8;
    private static final int HALF_WIDTH = (SINGLE_WIDTH - PAIR_GAP) / 2;
    private static final int HEADER_HEIGHT = 64;
    private static final int BUTTON_HEIGHT = 20;
    private static final int STATUS_HEIGHT = 20;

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

    private final int screenWidth, center, titleY, first, rowStep;
    final int footerY, statusY;

    MigrationHome(int screenWidth, int screenHeight) {
        this.screenWidth = screenWidth;
        center = screenWidth / 2;
        // Center the complete menu, including the reserved scan line, as a single block.
        rowStep = Math.max(28, Math.min(34, screenHeight / 11));
        int height = HEADER_HEIGHT + 2 * rowStep + 2 * BUTTON_HEIGHT + STATUS_HEIGHT;
        titleY = Math.max(0, (screenHeight - height) / 2);
        first = titleY + HEADER_HEIGHT;
        int statusTop = first + 2 * rowStep + BUTTON_HEIGHT;
        statusY = statusTop + 6;
        footerY = statusTop + STATUS_HEIGHT;
    }

    int buttonLeft() { return center - SINGLE_WIDTH / 2; }

    void addActions(List<GuiButton> buttons, boolean busy) {
        for (Task task : Task.values()) {
            boolean pair = task == Task.EXPORT || task == Task.ZIP;
            int x = buttonLeft();
            if (task == Task.ZIP) x += HALF_WIDTH + PAIR_GAP;
            buttons.add(new Action(task, x, first + task.row * rowStep, pair ? HALF_WIDTH : SINGLE_WIDTH, busy));
        }
    }

    void draw(FontRenderer font, String client, String error) {
        UiChrome.entryTitle(font, screenWidth, UiChrome.migrationTitle(), titleY);
        String current = L10n.tr(PREFIX + "current", client);
        if (font.func_78256_a(current) > screenWidth - 12) current = client;
        UiChrome.centered(font, UiChrome.ellipsis(font, current, screenWidth - 12), center,
            first - 21, screenWidth - 12, UiChrome.TEXT_SUB);
        if (!error.isEmpty()) {
            UiChrome.centered(font, UiChrome.ellipsis(font, error, SINGLE_WIDTH), center,
                statusY, SINGLE_WIDTH, UiChrome.ACCENT_RED);
        }
    }

    // Keep task identity on the control; let the game draw every button state.
    static final class Action extends GuiButton {
        final Task task;

        Action(Task task, int x, int y, int width, boolean busy) {
            super(task.id, x, y, width, BUTTON_HEIGHT, L10n.tr(task.key));
            this.task = task;
            field_146124_l = !busy;
        }
    }
}
