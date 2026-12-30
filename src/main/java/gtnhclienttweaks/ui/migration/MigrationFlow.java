package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.ui.migration.HomePage.Task;
import java.util.Objects;

/** Every page owns exactly its live data. A transition replaces the whole state. */
final class MigrationFlow {
    private final Runnable redraw;
    private final java.util.function.LongSupplier clock;
    private State state = new Home();

    private sealed interface State permits Home, Starting, Sources, Reviewing, Restoring, Finished {
        MigrationPage page();
        default Task task() { return null; }
    }
    private record Home() implements State {
        public MigrationPage page() { return MigrationPage.HOME; }
    }
    private record Starting(Task task) implements State {
        public MigrationPage page() { return MigrationPage.HOME; }
    }
    private record Sources(Task task, boolean disks) implements State {
        public MigrationPage page() { return disks ? MigrationPage.DISKS : MigrationPage.SOURCE; }
    }
    private enum ReviewStep {
        CHOOSE(MigrationPage.SELECT), RISK(MigrationPage.WARNING), CONFIRM(MigrationPage.REVIEW);
        final MigrationPage page;
        ReviewStep(MigrationPage page) { this.page = page; }
    }
    private record Reviewing(Task task, MigrationReview review, ReviewStep step) implements State {
        public MigrationPage page() { return step.page; }
    }
    private record Restoring(BackupBrowser backups, boolean confirming) implements State {
        public MigrationPage page() { return confirming ? MigrationPage.RESTORE : MigrationPage.BACKUPS; }
        public Task task() { return Task.RESTORE; }
    }
    private record Finished(Task task, MigrationJobs.Outcome outcome) implements State {
        public MigrationPage page() { return MigrationPage.DONE; }
    }

    MigrationFlow(Runnable redraw, java.util.function.LongSupplier clock) {
        this.redraw = redraw;
        this.clock = clock;
    }

    MigrationPage page() { return state.page(); }
    Task task() { return state.task(); }
    MigrationReview review() { return state instanceof Reviewing r ? r.review() : null; }
    BackupBrowser backups() { return state instanceof Restoring r ? r.backups() : null; }
    MigrationJobs.Outcome outcome() { return state instanceof Finished f ? f.outcome() : null; }
    boolean exporting() { return task() == Task.EXPORT; }

    void start(Task action) {
        Objects.requireNonNull(action);
        // Refresh the visible source list in place; all other tasks start at Home.
        if (!(state instanceof Sources s && s.task() == action && !s.disks()))
            state = new Starting(action);
    }

    void bindPreview(MigrationPreview preview) {
        Task task = task();
        if (!(state instanceof Starting || state instanceof Sources)
                || task == null || task == Task.RESTORE || task.mode() != preview.mode())
            throw new IllegalArgumentException("Preview mode differs from the current task");
        state = new Reviewing(task, new MigrationReview(preview, redraw, clock), ReviewStep.CHOOSE);
    }

    void bindBackups(BackupBrowser found) {
        if (!(state instanceof Starting) || task() != Task.RESTORE) throw new IllegalStateException("Not a restore task");
        state = new Restoring(Objects.requireNonNull(found), false);
    }

    void complete(MigrationJobs.Outcome result) {
        if (page() != MigrationPage.REVIEW && page() != MigrationPage.RESTORE)
            throw new IllegalStateException("No confirmed migration operation");
        state = new Finished(task(), Objects.requireNonNull(result));
    }

    void navigate(MigrationPage next) {
        if (next == page() && next != MigrationPage.HOME) return;
        switch (next) {
            case HOME -> state = new Home();
            case SOURCE, DISKS -> {
                Task task = task();
                if (task != Task.INSTANCE && task != Task.ZIP)
                    throw new IllegalStateException("Source page requires an import task");
                if (next == MigrationPage.DISKS && !(state instanceof Sources))
                    throw new IllegalStateException("Disk selection requires a source list");
                state = new Sources(task, next == MigrationPage.DISKS);
            }
            case SELECT, WARNING, REVIEW -> {
                if (!(state instanceof Reviewing r)) throw new IllegalStateException("No source preview");
                ReviewStep step = switch (next) {
                    case SELECT -> {
                        if (r.step() == ReviewStep.CONFIRM) r.review().clearPlan();
                        yield ReviewStep.CHOOSE;
                    }
                    case WARNING -> {
                        if (r.review().choices.pendingRisk() == null)
                            throw new IllegalStateException("Warning requires a pending risk");
                        yield ReviewStep.RISK;
                    }
                    case REVIEW -> {
                        if (r.review().plan == null)
                            throw new IllegalStateException("Review requires confirmed choices");
                        yield ReviewStep.CONFIRM;
                    }
                    default -> throw new AssertionError(next);
                };
                state = new Reviewing(r.task(), r.review(), step);
            }
            case BACKUPS, RESTORE -> {
                if (!(state instanceof Restoring r)) throw new IllegalStateException("Backup list has not loaded");
                if (next == MigrationPage.RESTORE && r.backups().selected == null)
                    throw new IllegalStateException("Restore requires a selected backup");
                state = new Restoring(r.backups(), next == MigrationPage.RESTORE);
            }
            case DONE -> throw new IllegalStateException("No migration result");
        }
    }
}