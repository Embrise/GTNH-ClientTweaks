package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.migration.pack.ModCheck;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** One immutable review, shared by the confirmation page and the file operation. */
public final class MigrationPlan {
    public enum Mode { INSTANCE, ZIP, EXPORT }
    public enum Confirmation {
        SOURCE_CLOSED("migration.world.closed", "migration.status.closeSource"),
        MOD_RISK("mods.confirmRisk", "migration.status.modRisk");

        public final String labelKey, messageKey;
        Confirmation(String label, String message) {
            labelKey = "gtnhclienttweaks." + label;
            messageKey = "gtnhclienttweaks." + message;
        }
    }

    private final EnumSet<Confirmation> accepted;
    public final List<Confirmation> required;
    private final MigrationSelection origin;
    private final ModCheck comparison;
    private final List<MigrationItem> selected;
    public final SelectionSummary summary;
    public final int skipped, skippedUnwritten;
    public final boolean shareMods;

    MigrationPlan(MigrationSelection choices, ModCheck comparison) {
        Mode mode = choices.mode;
        summary = choices.summary();
        if (mode != Mode.EXPORT && hasWorlds() && comparison == null)
            throw new IllegalStateException("Compare mods before reviewing a world import");
        List<Confirmation> checks = new ArrayList<>();
        if (hasWorlds() && mode == Mode.INSTANCE) checks.add(Confirmation.SOURCE_CLOSED);
        if (hasWorlds() && mode != Mode.EXPORT && comparison.requiresWorldConfirmation()) checks.add(Confirmation.MOD_RISK);
        required = List.copyOf(checks);
        accepted = EnumSet.noneOf(Confirmation.class);
        this.origin = choices;
        this.comparison = comparison;
        List<MigrationItem> chosen = new ArrayList<>();
        int ignored = 0, unwritten = 0;
        for (MigrationItem item : choices.items()) {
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
        selected = List.copyOf(chosen);
        shareMods = choices.shareMods();
        skipped = ignored;
        skippedUnwritten = unwritten;
    }

    private MigrationPlan(MigrationPlan base, Confirmation change) {
        required = base.required;
        accepted = base.accepted.clone();
        if (!accepted.remove(change)) accepted.add(change);
        origin = base.origin;
        comparison = base.comparison;
        summary = base.summary;
        selected = base.selected;
        skipped = base.skipped;
        skippedUnwritten = base.skippedUnwritten;
        shareMods = base.shareMods;
    }

    public MigrationPlan toggle(Confirmation check) {
        if (!required.contains(check)) throw new IllegalArgumentException("Confirmation is not part of this review");
        return new MigrationPlan(this, check);
    }

    public boolean confirmed(Confirmation check) { return accepted.contains(check); }

    public Confirmation pendingConfirmation() {
        for (Confirmation check : required) if (!confirmed(check)) return check;
        return null;
    }

    public boolean belongsTo(MigrationSelection choices, ModCheck checked) {
        return origin == choices && comparison == checked;
    }

    public boolean hasWorlds() { return summary.worlds > 0; }

    /** Every consumer reads the same sealed observations and immutable confirmed choices. */
    public List<MigrationItem> selection() { return selected; }
}
