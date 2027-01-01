package gtnhclienttweaks.migration;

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
        default void onImportProgress(ImportStage stage, String message, int percent) { }
    }

    public static final class CancelledException extends RuntimeException {}

    public static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancelledException();
    }

    /** An import enters each stage before doing its work. Only preparation has intermediate updates. */
    public enum ImportStage {
        CHECK_PLAN(0), CHECK_CONTENTS(5), PREPARE(10), VERIFY_WORLDS(75), VERIFY_CONFLICTS(82), VERIFY_FILES(85);

        public final int percent;

        ImportStage(int percent) { this.percent = percent; }

        public void report(Listener listener, String message) {
            report(listener, message, percent);
        }

        private void report(Listener listener, String message, int estimate) {
            if (listener == null) return;
            try { listener.onImportProgress(this, message, estimate); }
            catch (RuntimeException ignored) { /* Optional feedback never controls a transaction. */ }
        }
    }

    /** The worker reserves 100% until the transaction and all resource closes have succeeded. */
    public static int commitEstimate(int current, int total) {
        int start = ImportStage.VERIFY_FILES.percent;
        return start + (int) ((99L - start) * current / Math.max(1, total - 1));
    }

    /** Weighted preparation by selected records/files; not a time estimate. */
    public static final class ImportEstimate {
        private final Listener progress;
        private final long total;
        private long done;
        private int last = ImportStage.PREPARE.percent;

        public ImportEstimate(Listener progress, long total) {
            this.progress = progress;
            this.total = total;
        }

        public void advance() {
            ++done;
            if (total == 0 || progress == null) return;
            int start = ImportStage.PREPARE.percent, end = ImportStage.VERIFY_WORLDS.percent;
            int percent = (int) Math.min(end - 1, start + (end - start) * done / total);
            if (percent > last) {
                last = percent;
                ImportStage.PREPARE.report(progress, null, percent);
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
