package gtnhclienttweaks.migration;

import gtnhclienttweaks.migration.model.MigrationItem;

public final class MigrationProgress {
    private MigrationProgress() {}

    public interface Listener {
        void onProgress(String message);

        default void onProgress(String message, int current, int total) {
            onProgress(message);
        }

        /** Optional transaction-only feedback, independent of per-stage counts. A negative
         * current indicates recovery; success is reported only by the enclosing worker. */
        default void onCommitProgress(String message, int current, int total) { }

        /** Optional import-only estimate; null message retains the current actual stage text. */
        default void onImportProgress(String message, int percent) { }
    }

    public static final class CancelledException extends RuntimeException {}

    public static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancelledException();
    }

    public static void importProgress(Listener progress, String message, int percent) {
        if (progress != null) {
            try { progress.onImportProgress(message, percent); }
            catch (RuntimeException ignored) { /* Optional feedback never controls a transaction. */ }
        }
    }

    /** Weighted preparation by selected records/files; not a time estimate. */
    public static final class ImportEstimate {
        private final Listener progress;
        private final long total;
        private long done;
        private int last = 10;

        public ImportEstimate(Listener progress, Iterable<MigrationItem> items) {
            this.progress = progress;
            long units = 0;
            for (MigrationItem item : items) if (item.selected()) {
                units += item.world() != null ? item.world().payloadSize()
                    : item.category.extra() || item.category == MigrationItem.Category.JM_MP ? item.files().size() : 1;
            }
            total = units;
        }

        public void advance() {
            ++done;
            // Leave the distinct 75% milestone for actual start of final verification.
            if (total == 0 || progress == null) return;
            int percent = (int) Math.min(74L, 10L + 65L * done / total);
            if (percent > last) {
                last = percent;
                importProgress(progress, null, percent);
            }
        }
    }

    public static void report(Listener progress, String message) {
        if (progress != null) progress.onProgress(message);
    }

    public static void report(Listener progress, String message, int current, int total) {
        if (progress != null) progress.onProgress(message, current, total);
    }
}
