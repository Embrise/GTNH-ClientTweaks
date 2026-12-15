package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;

/** The entry menu follows SettingsScreen. Only the active group's hint changes during a scan. */
final class MigrationHome {
    private static final String PREFIX = "gtnhclienttweaks.migration.home.";
    static final int PAIR_WIDTH = 310, SINGLE_WIDTH = 200;

    enum Task {
        INSTANCE(50, "fromOld", 0), EXPORT(51, "export", 1), ZIP(52, "import", 1), RESTORE(53, "restore", 2);

        final int id, group;
        final String key;

        Task(int id, String key, int group) {
            this.id = id;
            this.key = PREFIX + key;
            this.group = group;
        }
    }

    private final int screenWidth, center, first, step;
    final int footerY;

    MigrationHome(int screenWidth, int screenHeight) {
        this.screenWidth = screenWidth;
        center = screenWidth / 2;
        // Allow for the two-line credit and reserve the Done button even at 320 x 240.
        first = Math.min(UiChrome.firstRow(screenHeight), screenHeight - 172);
        step = Math.min(56, (screenHeight - first - 32) / 3);
        footerY = first + 3 * step + 6;
    }

    int left() { return center - PAIR_WIDTH / 2; }
    int hintY(Task task) { return first + task.group * step + 34; }

    void addActions(List<GuiButton> buttons, boolean busy) {
        for (Task task : Task.values()) {
            boolean pair = task == Task.EXPORT || task == Task.ZIP;
            int x = pair ? left() + (task == Task.EXPORT ? 0 : 160) : center - SINGLE_WIDTH / 2;
            buttons.add(new Action(task, x, first + task.group * step + 11, pair ? 150 : SINGLE_WIDTH, busy));
        }
    }

    void draw(FontRenderer font, String client, Task task, boolean busy, String error) {
        UiChrome.entryTitle(font, screenWidth, UiChrome.migrationTitle());
        String current = L10n.tr(PREFIX + "current", client);
        if (font.func_78256_a(current) > screenWidth - 12) current = client;
        UiChrome.centered(font, UiChrome.ellipsis(font, current, screenWidth - 12), center,
            first - 15, screenWidth - 12, UiChrome.TEXT_SUB);
        group(font, Task.INSTANCE, "direct", task, busy, error);
        group(font, Task.EXPORT, "pack", task, busy, error);
        group(font, Task.RESTORE, "backups", task, busy, error);
    }

    private void group(FontRenderer font, Task row, String key, Task task, boolean busy, String error) {
        int y = hintY(row);
        UiChrome.centered(font, L10n.tr(PREFIX + key), center, y - 34, PAIR_WIDTH, UiChrome.TEXT_PRIMARY);
        boolean active = task != null && row.group == task.group;
        if (active && busy) return;
        boolean failed = active && !error.isEmpty();
        String hint = failed ? error : L10n.tr(PREFIX + key + "Hint");
        UiChrome.centered(font, UiChrome.ellipsis(font, hint, screenWidth - 12), center, y,
            screenWidth - 12, failed ? UiChrome.ACCENT_RED : UiChrome.TEXT_SUB);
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
