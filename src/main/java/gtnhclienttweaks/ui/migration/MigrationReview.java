package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import java.util.Collections;
import java.util.List;

/** One scan's editable choices and the frozen plan under review. */
final class MigrationReview {
    final MigrationPreview preview;
    final MigrationSelection choices;
    final boolean recommendAvailable, worldsAvailable, ordinaryAvailable, ordinaryExclusions;
    private long statsRevision = -1;
    private FooterStats selectionStats;
    MigrationPlan plan;
    List<MigrationItem> frozenItems;
    FooterStats frozenStats;

    MigrationReview(MigrationPreview preview) {
        this.preview = preview;
        choices = new MigrationSelection(preview.items);
        recommendAvailable = preview.items.stream().anyMatch(i -> i.recommended() && i.ordinaryAvailable());
        worldsAvailable = preview.items.stream().anyMatch(i -> i.category == Category.WORLD && !i.empty && !i.hasRisk());
        ordinaryAvailable = preview.items.stream().anyMatch(MigrationItem::ordinaryAvailable);
        ordinaryExclusions = preview.items.stream().anyMatch(i -> !i.empty && (i.legacyDefaultCount() > 0 || i.hasRisk()));
    }

    static final class FooterStats {
        final int count, legacySelected, legacyTotal;
        final DetailContent.SelectionCounts counts;

        FooterStats(List<MigrationItem> items) {
            counts = DetailContent.SelectionCounts.of(items);
            count = counts.selectedItems;
            legacySelected = items.stream().mapToInt(MigrationItem::selectedSummaryLegacyCount).sum();
            legacyTotal = items.stream().mapToInt(MigrationItem::summaryLegacyCount).sum();
        }
    }

    FooterStats selectionStats() {
        if (selectionStats == null || statsRevision != choices.revision()) {
            selectionStats = new FooterStats(preview.items);
            statsRevision = choices.revision();
        }
        return selectionStats;
    }

    void freeze(boolean includeMods) {
        plan = new MigrationPlan(preview.items, includeMods);
        frozenItems = Collections.unmodifiableList(plan.selection());
        frozenStats = new FooterStats(frozenItems);
    }

    void clearPlan() {
        plan = null;
        frozenItems = Collections.emptyList();
        frozenStats = null;
    }

    boolean toggleConfirmation(MigrationPlan expected, boolean source) {
        if (plan == null || plan != expected) return false;
        if (source && preview.requiresClosedSource(plan))
            plan = plan.withConfirmations(!plan.sourceClosed, plan.modRiskAccepted);
        else if (!source && preview.requiresModRisk(plan))
            plan = plan.withConfirmations(plan.sourceClosed, !plan.modRiskAccepted);
        else return false;
        return true;
    }
}
