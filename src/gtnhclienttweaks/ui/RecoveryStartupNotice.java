package gtnhclienttweaks.ui;

import cpw.mods.fml.common.gameevent.TickEvent;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.transfer.BackupTransaction.InterruptedRecord;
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
        for (Path backup : BackupTransaction.list(game)) {
            InterruptedRecord record = BackupTransaction.interruptedRecord(backup);
            if (record != InterruptedRecord.NONE) found.add(record);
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
        if (screen instanceof MigrationScreen && ((MigrationScreen) screen).recoveryRequested()) {
            consumed = true;
            return;
        }
        // A null world alone is also true during connection and loading screens.
        if (mc.field_71441_e != null || !isMainMenu(screen)) return;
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
        private final boolean incomplete, damaged;
        private List<String> heading, message;
        private int left, width, top;
        private boolean responded;

        Prompt(GuiScreen parent, EnumSet<InterruptedRecord> found) {
            this.parent = parent;
            incomplete = found.contains(InterruptedRecord.INCOMPLETE);
            damaged = found.contains(InterruptedRecord.DAMAGED);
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
            width = Math.min(340, Math.max(1, field_146294_l - 24));
            left = (field_146294_l - width) / 2;
            heading = lines("gtnhclienttweaks.migration.recoveryNotice.title");
            message = lines(incomplete ? "gtnhclienttweaks.migration.recoveryNotice.message"
                : "gtnhclienttweaks.migration.recoveryNotice.damagedMessage");
            if (incomplete && damaged) message.addAll(lines("gtnhclienttweaks.migration.recoveryNotice.mixedHint"));
            String later = L10n.tr("gtnhclienttweaks.migration.recoveryNotice.later");
            String view = L10n.tr("gtnhclienttweaks.migration.recoveryNotice.view");
            int laterWidth = Math.min(width, Math.max(90, field_146289_q.func_78256_a(later) + 12));
            int viewWidth = Math.min(width, Math.max(90, field_146289_q.func_78256_a(view) + 12));
            boolean stacked = laterWidth + viewWidth + 8 > width;
            int textHeight = 10 * (heading.size() + message.size()) + 8;
            int height = textHeight + 12 + (stacked ? 44 : 20);
            top = Math.max(4, (field_146295_m - height) / 2);
            int y = top + textHeight + 12;
            if (stacked) {
                button(1, (field_146294_l - viewWidth) / 2, y, viewWidth, view);
                button(0, (field_146294_l - laterWidth) / 2, y + 24, laterWidth, later);
            } else {
                int x = (field_146294_l - laterWidth - viewWidth - 8) / 2;
                button(0, x, y, laterWidth, later);
                button(1, x + laterWidth + 8, y, viewWidth, view);
            }
        }

        @Override public void func_73863_a(int mx, int my, float dt) {
            func_146276_q_();
            int y = top;
            for (String line : heading) {
                UiChrome.centered(field_146289_q, line, field_146294_l / 2, y, width, UiChrome.TEXT_PRIMARY);
                y += 10;
            }
            y += 8;
            for (String line : message) {
                UiChrome.drawTrimmed(field_146289_q, line, left, y, width, UiChrome.TEXT_SUB);
                y += 10;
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
