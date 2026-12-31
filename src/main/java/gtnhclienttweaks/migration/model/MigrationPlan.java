package gtnhclienttweaks.migration.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Review and execution share the same selected records. Only the selection page edits them. */
public final class MigrationPlan {
    private final List<MigrationItem> origin, selected;
    public final SelectionSummary summary;
    public final int skipped, skippedUnwritten;
    public final boolean shareMods, sourceClosed, modRiskAccepted;

    public MigrationPlan(List<MigrationItem> items, boolean shareMods) {
        List<MigrationItem> chosen = new ArrayList<>();
        int ignored = 0, unwritten = 0;
        for (MigrationItem item : items) {
            if (!item.selected()) continue;
            chosen.add(item.snapshot());
            if (!(item.data() instanceof MigrationData.Settings)) continue;
            for (java.util.Map.Entry<String, SettingsReview.FilePreview> file : item.settings().comparisons().entrySet()) {
                if (!item.settings().reportsSkipped(file.getKey())) continue;
                int skipped = file.getValue().skipped();
                ignored += skipped;
                if (item.settings().selectedCount(file.getKey()) == 0) unwritten += skipped;
            }
        }
        origin = items;
        summary = new SelectionSummary(items);
        selected = Collections.unmodifiableList(chosen);
        this.shareMods = shareMods;
        sourceClosed = false;
        modRiskAccepted = false;
        skipped = ignored;
        skippedUnwritten = unwritten;
    }

    private MigrationPlan(MigrationPlan base, boolean sourceClosed, boolean modRiskAccepted) {
        origin = base.origin;
        summary = base.summary;
        selected = base.selected;
        skipped = base.skipped;
        skippedUnwritten = base.skippedUnwritten;
        shareMods = base.shareMods;
        this.sourceClosed = sourceClosed;
        this.modRiskAccepted = modRiskAccepted;
    }

    /** Changing a review confirmation never rescans, recalculates or changes the frozen selection. */
    public MigrationPlan withConfirmations(boolean sourceClosed, boolean modRiskAccepted) {
        return this.sourceClosed == sourceClosed && this.modRiskAccepted == modRiskAccepted
            ? this : new MigrationPlan(this, sourceClosed, modRiskAccepted);
    }

    public boolean belongsTo(List<MigrationItem> items) { return origin == items; }

    public boolean hasWorlds() { return summary.worlds > 0; }

    public enum PendingConfirmation {
        SOURCE_CLOSED("gtnhclienttweaks.migration.status.closeSource"),
        MOD_RISK("gtnhclienttweaks.migration.status.modRisk");

        public final String messageKey;
        PendingConfirmation(String messageKey) { this.messageKey = messageKey; }
    }

    public PendingConfirmation pendingConfirmation(boolean requiresClosedSource, boolean requiresModRisk) {
        if (!hasWorlds()) return null;
        if (requiresClosedSource && !sourceClosed) return PendingConfirmation.SOURCE_CLOSED;
        if (requiresModRisk && !modRiskAccepted) return PendingConfirmation.MOD_RISK;
        return null;
    }

    /** Every consumer reads the same sealed observations and immutable confirmed choices. */
    public List<MigrationItem> selection() { return selected; }
}
