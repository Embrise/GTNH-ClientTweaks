package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.ui.UiChrome;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

/** A screen owns at most one worker. Detach before running a completion that can start another job. */
final class TaskActivity {
    private static final long BUSY_STATUS_DELAY_MS = 120L;
    private BackgroundJob activeJob;
    private String busyTitle;
    private boolean busyCancellable, busyImmediate;
    long busySinceMs;
    GuiButton cancelBusyBtn;

    boolean busy() { return activeJob != null; }
    boolean cancellable() { return busy() && busyCancellable; }
    BackgroundJob current() { return activeJob; }

    void attach(BackgroundJob job, String title, boolean cancellable, boolean immediate) {
        if (busy()) throw new IllegalStateException("Migration already running");
        activeJob = job;
        busyTitle = title;
        busyCancellable = cancellable;
        busyImmediate = immediate;
        busySinceMs = System.currentTimeMillis();
    }

    void detach() {
        if (cancellable()) activeJob.cancel();
        clear();
    }

    private void clear() {
        activeJob = null;
        cancelBusyBtn = null;
    }

    void tick() {
        if (!busy()) return;
        Runnable done = activeJob.completion();
        if (done == null) return;
        clear();
        done.run();
    }

    void draw(FontRenderer font, int x, int y, int width, boolean scanning, boolean quickClientSearch) {
        long now = System.currentTimeMillis();
        if (!busy() || (!busyImmediate && now - busySinceMs < BUSY_STATUS_DELAY_MS)) return;
        // Reuse Back (Done on the home page) so the footer never shifts during a scan.
        if (cancelBusyBtn != null && !cancelBusyBtn.field_146124_l) {
            cancelBusyBtn.field_146126_j = L10n.tr(scanning
                ? "gtnhclienttweaks.migration.btn.stopDiskScan" : "gtnhclienttweaks.migration.btn.cancel");
            cancelBusyBtn.field_146124_l = true;
        }
        // Quick client search already gives feedback on the home action button.
        if (quickClientSearch && !scanning) return;
        BackgroundJob.Progress status = activeJob.progress();
        long elapsedMs = Math.max(0L, now - busySinceMs);
        if (scanning) {
            int barWidth = Math.min(48, width / 5);
            if (barWidth >= 8) {
                int gaugeY = y - 10;
                UiChrome.drawActivityBar(x, gaugeY + 2, x + barWidth, gaugeY + 7,
                    status.current, status.total, elapsedMs);
                if (status.total > 0 && status.current >= 0) {
                    // Completed disks are real counts, not an estimate of overall visited directories.
                    int remainingStart = x + 1 + (int) ((long) (barWidth - 2) * Math.min(status.current, status.total) / status.total);
                    int remaining = x + barWidth - 1 - remainingStart;
                    if (remaining > 0) {
                        int marker = Math.min(5, remaining);
                        int markerOffset = (int) ((elapsedMs / 60L) % (remaining - marker + 1));
                        GuiScreen.func_73734_a(remainingStart + markerOffset, gaugeY + 4,
                            remainingStart + markerOffset + marker, gaugeY + 5, 0xffa6c86a);
                    }
                    int labelWidth = width - barWidth - 5;
                    String label = L10n.tr("gtnhclienttweaks.migration.worker.diskStage", status.current, status.total);
                    if (font.func_78256_a(label) > labelWidth) label = status.current + "/" + status.total;
                    UiChrome.drawTrimmed(font, label, x + barWidth + 5, gaugeY, labelWidth, UiChrome.TEXT_PRIMARY);
                }
            }
            // Give the real directory and match counts the full width even in a narrow GUI.
            UiChrome.drawTrimmed(font, status.message, x, y, width, UiChrome.TEXT_PRIMARY);
        } else {
            UiChrome.drawBusyStatus(font, x, y, width, busyTitle, status.message,
                status.current, status.total, elapsedMs);
        }
    }

    /** A single long import bar. Preparation has no overall denominator, regardless of a phase count. */
    void drawImportProgress(FontRenderer font, int x, int textY, int barY, int width) {
        if (!busy() || width <= 0) return;
        long now = System.currentTimeMillis();
        if (!busyImmediate && now - busySinceMs < BUSY_STATUS_DELAY_MS) return;
        BackgroundJob.Progress status = activeJob.progress();
        boolean commit = status.commitMessage != null;
        int current = commit ? status.commitCurrent : -1;
        int total = commit ? status.commitTotal : 0;
        String label = commit ? status.commitMessage : status.message;
        if (label == null || label.isEmpty()) label = busyTitle;
        String suffix = "";
        if (commit && total > 0 && current >= 0) {
            String percent = " " + Math.min(100, 100L * current / total) + "%";
            String count = " " + current + "/" + total;
            suffix = font.func_78256_a(label + count + percent) <= width ? count + percent : percent;
        } else if (!commit && status.total > 0 && status.current >= 0) {
            // These are real counts for the currently named preparation phase, not the transaction.
            suffix = " " + status.current + "/" + status.total;
        }
        if (font.func_78256_a(suffix) >= width) suffix = "";
        int labelWidth = width - font.func_78256_a(suffix);
        UiChrome.drawTrimmed(font, UiChrome.ellipsis(font, label, labelWidth) + suffix,
            x, textY, width, UiChrome.TEXT_PRIMARY);
        UiChrome.drawActivityBar(x, barY, x + width, barY + 6, current, total, Math.max(0L, now - busySinceMs));
    }

}
