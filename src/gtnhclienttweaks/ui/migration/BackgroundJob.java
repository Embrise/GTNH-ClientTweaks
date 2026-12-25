package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationItem;
import java.util.function.Consumer;

/** Worker-owned progress and completion. Only the screen tick runs the returned UI action. */
final class BackgroundJob implements MigrationItem.ProgressListener {
    interface Work { Runnable run(MigrationItem.ProgressListener listener) throws Exception; }

    static final class Progress {
        final String message;
        final int current, total;
        final String commitMessage;
        final int commitCurrent, commitTotal;

        Progress(String message, int current, int total, String commitMessage, int commitCurrent, int commitTotal) {
            this.message = message;
            this.current = current;
            this.total = total;
            this.commitMessage = commitMessage;
            this.commitCurrent = commitCurrent;
            this.commitTotal = commitTotal;
        }

        Progress withCommit(String label, int done, int count) {
            return new Progress(message, current, total, label, done, count);
        }
    }

    // Each worker publishes only to its own job. Cancelling detaches it immediately,
    // even when an outstanding filesystem read takes a while to respond to interrupt().
    private final Thread thread;
    private volatile Progress progress;
    private volatile Runnable completed;
    private volatile boolean cancelled;

    BackgroundJob(String initial, Work work, Consumer<Exception> failure) {
        onProgress(initial);
        thread = new Thread(() -> {
            try {
                Runnable done = work.run(this);
                Progress last = progress;
                // A commit is never called complete by an intermediate filesystem event.
                // The actual Work, including resource closing, must have returned successfully.
                if (!cancelled && done != null && last.commitTotal > 0 && last.commitCurrent >= 0)
                    progress = last.withCommit(last.commitMessage, last.commitTotal, last.commitTotal);
                completed = done;
            } catch (Exception e) {
                if (cancelled) return;
                Progress last = progress;
                if (last.commitMessage != null && last.commitTotal > 0)
                    progress = last.withCommit(last.commitMessage, -1, 0);
                System.err.println("[GTNH-ClientTweaks] Migration: " + e);
                completed = () -> failure.accept(e);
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
        Progress last = progress;
        progress = new Progress(message, current, total, last == null ? null : last.commitMessage,
            last == null ? -1 : last.commitCurrent, last == null ? 0 : last.commitTotal);
    }

    @Override public void onCommitProgress(String message, int current, int total) {
        Progress last = progress;
        // Legacy stage messages cannot overwrite the typed transaction's denominator.
        boolean measured = total > 0 && current >= 0 && current < total;
        progress = last.withCommit(message, measured ? current : -1, measured ? total : 0);
    }
}
