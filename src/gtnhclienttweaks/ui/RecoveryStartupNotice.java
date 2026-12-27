package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.shared.SingleClickScreen;

import cpw.mods.fml.common.gameevent.TickEvent;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.transfer.BackupTransaction.InterruptedRecord;
import gtnhclienttweaks.migration.transfer.BackupTransaction.NoticeSnapshot;
import gtnhclienttweaks.migration.transfer.RecoveryNoticeState;
import gtnhclienttweaks.ui.migration.MigrationScreen;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;

/** One optional startup check. The client tick alone may display its read-only finding. */
final class RecoveryStartupNotice {
    private static final String CMM = "lumien.custommainmenu.gui.GuiCustom";
    private FutureTask<EnumSet<InterruptedRecord>> check;
    private boolean consumed;

    static EnumSet<InterruptedRecord> records(Path game) throws IOException {
        // Only plausible published records in the existing directly owned backup roots.
        // Classification reads candidate metadata, never original files or data payloads.
        EnumSet<InterruptedRecord> found = EnumSet.noneOf(InterruptedRecord.class);
        RecoveryNoticeState acknowledged = RecoveryNoticeState.read(game);
        for (Path backup : BackupTransaction.list(game)) {
            NoticeSnapshot record = BackupTransaction.noticeSnapshot(backup);
            if (record.kind != InterruptedRecord.NONE && !acknowledged.acknowledged(backup, record))
                found.add(record.kind);
            if (found.contains(InterruptedRecord.INCOMPLETE) && found.contains(InterruptedRecord.DAMAGED)) break;
        }
        return found;
    }

    static boolean isMainMenu(GuiScreen screen) {
        if (screen == null) return false;
        if (screen.getClass() == GuiMainMenu.class) return true;
        if (!CMM.equals(screen.getClass().getName())) return false;
        // CustomMainMenu also supplies arbitrary other screens. Only the actual
        // title configuration (including GTNH's size variants) qualifies.
        try {
            Object config = screen.getClass().getField("guiConfig").get(screen);
            Object name = config.getClass().getField("name").get(config);
            return "mainmenu".equals(name) || "mainmenu_auto".equals(name)
                || "mainmenu_small".equals(name) || "mainmenu_normal".equals(name)
                || "mainmenu_large".equals(name);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return false;
        }
    }

    void tick(Minecraft mc, TickEvent.Phase phase) {
        if (phase != TickEvent.Phase.END || consumed) return;
        GuiScreen screen = mc.field_71462_r;
        if (mc.field_71441_e != null
                || (screen instanceof MigrationScreen && ((MigrationScreen) screen).recoveryRequested())) {
            consumed = true;
            if (check != null) check.cancel(true);
            return;
        }
        // A null world alone is also true during connection and loading screens.
        if (!isMainMenu(screen)) return;
        if (check == null) {
            if (mc.field_71412_D == null) return;
            try {
                Path game = mc.field_71412_D.toPath().toAbsolutePath().normalize();
                check = new FutureTask<>(() -> records(game));
                Thread worker = new Thread(check, "GTNH-Recovery-Startup");
                worker.setDaemon(true);
                worker.start();
            } catch (RuntimeException unavailable) {
                consumed = true;
                System.err.println("[GTNH-ClientTweaks] Startup recovery check unavailable");
            }
            return;
        }
        if (!check.isDone()) return;
        consumed = true;
        try {
            EnumSet<InterruptedRecord> found = check.get();
            if (!found.isEmpty()) mc.func_147108_a(new Prompt(screen, found));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failed) {
            // Unavailable backup directories are not a confirmed result. This
            // optional notice must not interrupt menu startup.
            System.err.println("[GTNH-ClientTweaks] Startup recovery check unavailable");
        }
    }

    static final class Prompt extends SingleClickScreen {
        private final GuiScreen parent;
        private final boolean incomplete;
        private List<String> heading;
        private List<List<String>> message;
        private int left, width, top;
        private boolean responded;

        Prompt(GuiScreen parent, EnumSet<InterruptedRecord> found) {
            this.parent = parent;
            incomplete = found.contains(InterruptedRecord.INCOMPLETE);
        }

        private List<String> lines(String key) {
            List<String> result = new ArrayList<>();
            for (String line : UiChrome.wrapText(field_146289_q, L10n.tr(key), width)) {
                if (field_146289_q.func_78256_a(line) <= width) result.add(line);
                else result.addAll(UiChrome.wrapPath(field_146289_q, line, width));
            }
            return result;
        }

        @SuppressWarnings("unchecked")
        private void button(int id, int x, int y, int w, String label) {
            GuiButton button = new GuiButton(id, x, y, w, 20, label);
            button.field_146124_l = true;
            field_146292_n.add(button);
        }

        @Override public void func_73866_w_() {
            field_146292_n.clear();
            width = Math.min(UiChrome.ENTRY_WIDTH, Math.max(1, field_146294_l - 16));
            if (width > 1 && (width & 1) != 0) width--;
            left = (field_146294_l - width) / 2;
            heading = lines("gtnhclienttweaks.migration.recoveryNotice.title");
            message = new ArrayList<>();
            String prefix = "gtnhclienttweaks.migration.recoveryNotice."
                + (incomplete ? "message." : "damagedMessage.");
            int textHeight = 10 * heading.size() + 24;
            for (int i = 1; i <= 3; i++) {
                List<String> sentence = lines(prefix + i);
                message.add(sentence);
                textHeight += 10 * sentence.size() + (i < 3 ? 4 : 0);
            }
            String later = L10n.tr("gtnhclienttweaks.migration.recoveryNotice.later");
            String view = L10n.tr("gtnhclienttweaks.migration.recoveryNotice.view");
            int minButton = Math.max(90, Math.max(field_146289_q.func_78256_a(later),
                field_146289_q.func_78256_a(view)) + 12);
            int column = (width - 10) / 2;
            boolean stacked = column < minButton;
            int height = textHeight + 14 + (stacked ? 44 : 20);
            top = Math.max(4, (field_146295_m - height) / 2);
            int y = top + textHeight + 14;
            if (stacked) {
                button(1, left, y, width, view);
                button(0, left, y + 24, width, later);
            } else {
                button(0, left, y, column, later);
                button(1, left + column + 10, y, column, view);
            }
        }

        @Override public void func_73863_a(int mx, int my, float dt) {
            func_146276_q_();
            int y = top;
            for (String line : heading) {
                UiChrome.centered(field_146289_q, line, field_146294_l / 2, y, width, UiChrome.TEXT_PRIMARY);
                y += 10;
            }
            y += 4;
            UiChrome.centered(field_146289_q, "GTNH-ClientTweaks", field_146294_l / 2,
                y, width, UiChrome.TEXT_MUTED);
            y += 20;
            for (List<String> sentence : message) {
                for (String line : sentence) {
                    UiChrome.drawTrimmed(field_146289_q, line, left, y, width, UiChrome.TEXT_SUB);
                    y += 10;
                }
                y += 4;
            }
            super.func_73863_a(mx, my, dt);
        }

        private void dismiss() {
            if (responded) return;
            responded = true;
            field_146297_k.func_147108_a(parent);
        }

        @Override protected void func_73869_a(char typed, int key) {
            if (key == 1) dismiss();
        }

        @Override protected void onButton(GuiButton button) {
            if (!button.field_146124_l || responded) return;
            if (button.field_146127_k == 0) dismiss();
            else if (button.field_146127_k == 1 && field_146297_k.field_71441_e == null) {
                responded = true;
                field_146297_k.func_147108_a(MigrationScreen.forRecovery(parent));
            }
        }
    }
}
