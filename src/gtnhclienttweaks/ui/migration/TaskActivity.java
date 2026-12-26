package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.ui.shared.UiChrome;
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

    /** One estimated total bar; milestones are work estimates, not elapsed time or byte percentages. */
    void drawImportProgress(FontRenderer font, int x, int textY, int barY, int width) {
        if (!busy() || width <= 0) return;
        long now = System.currentTimeMillis();
        if (!busyImmediate && now - busySinceMs < BUSY_STATUS_DELAY_MS) return;
        BackgroundJob.Progress status = activeJob.progress();
        boolean commit = status.commitMessage != null;
        int estimate = Math.max(0, status.importEstimate);
        String label = commit ? status.commitMessage : status.message;
        if (label == null || label.isEmpty()) label = busyTitle;
        if (commit && status.commitTotal > 0 && status.commitCurrent >= 0)
            label += " " + status.commitCurrent + "/" + status.commitTotal;
        String overall = L10n.tr("gtnhclienttweaks.migration.worker.estimatedOverall", estimate);
        if (font.func_78256_a(overall) + font.func_78256_a(label) + 6 > width)
            overall = L10n.tr("gtnhclienttweaks.migration.worker.estimatedOverallShort", estimate);
        int overallWidth = font.func_78256_a(overall);
        int labelWidth = width - overallWidth - 6;
        if (labelWidth > 0)
            UiChrome.drawTrimmed(font, UiChrome.ellipsis(font, label, labelWidth), x, textY, labelWidth, UiChrome.TEXT_PRIMARY);
        UiChrome.drawTrimmed(font, overall, x + Math.max(0, width - overallWidth), textY, width, UiChrome.TEXT_PRIMARY);
        UiChrome.drawProgressBar(x, barY, x + width, barY + 6, estimate, 100);
    }

}
