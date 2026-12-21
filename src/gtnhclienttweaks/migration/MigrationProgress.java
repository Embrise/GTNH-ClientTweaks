package gtnhclienttweaks.migration;

import gtnhclienttweaks.migration.model.MigrationItem;

public final class MigrationProgress {
    private MigrationProgress() {}

    public static final class CancelledException extends RuntimeException {}

    public static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancelledException();
    }

    public static void report(MigrationItem.ProgressListener progress, String message) {
        if (progress != null) progress.onProgress(message);
    }

    public static void report(MigrationItem.ProgressListener progress, String message, int current, int total) {
        if (progress != null) progress.onProgress(message, current, total);
    }
}
