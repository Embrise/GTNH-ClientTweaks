package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationItem;
import java.util.function.Consumer;

/** Worker-owned progress and completion. Only the screen tick runs the returned UI action. */
final class BackgroundJob implements MigrationItem.ProgressListener {
    interface Work { Runnable run(MigrationItem.ProgressListener listener) throws Exception; }

    static final class Progress {
        final String message;
        final int current, total;

        Progress(String message, int current, int total) {
            this.message = message;
            this.current = current;
            this.total = total;
        }
    }

    // Each worker publishes only to its own job. Cancelling detaches it immediately,
    // even when an outstanding filesystem read takes a while to respond to interrupt().
    private final Thread thread;
    private volatile Progress progress;
    private volatile Runnable completed;
    private volatile boolean cancelled;

    BackgroundJob(String initial, Work work, Consumer<String> failure) {
        onProgress(initial);
        thread = new Thread(() -> {
            try {
                completed = work.run(this);
            } catch (Exception e) {
                if (cancelled) return;
                System.err.println("[GTNH-ClientTweaks] Migration: " + e);
                String message = e.getMessage();
                String detail = (message == null || message.trim().isEmpty()) ? e.getClass().getSimpleName() : message;
                completed = () -> failure.accept(detail);
            }
        }, "GTNH-Migration");
        thread.setDaemon(true);
    }

    void start() { thread.start(); }

    void cancel() {
        cancelled = true;
        thread.interrupt();
    }

    Progress progress() { return progress; }
    Runnable completion() { return cancelled ? null : completed; }

    @Override public void onProgress(String message) { onProgress(message, -1, 0); }

    @Override public void onProgress(String message, int current, int total) {
        progress = new Progress(message, current, total);
    }
}
