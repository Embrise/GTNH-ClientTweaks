package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.common.L10n;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class MigrationReport {
    public final int itemsProcessed;
    public final int filesWritten;
    public final int settingsFiles, extraFiles;
    public final int addedVeins;
    public final int addedFluids;
    public final int addedWaypoints;
    public final int mergedTiles;
    public final int addedNodes;
    public final int addedNeiLines;
    public final int addedServers;
    public final Path backupDir;
    public final Path outputZip;
    public final List<String> warnings, importedWorlds;

    public MigrationReport(
        int itemsProcessed,
        int filesWritten, int settingsFiles, int extraFiles,
        int addedVeins,
        int addedFluids,
        int addedWaypoints,
        int mergedTiles,
        int addedNodes,
        int addedNeiLines,
        int addedServers,
        Path backupDir,
        Path outputZip,
        List<String> warnings, List<String> importedWorlds
    ) {
        this.itemsProcessed = itemsProcessed;
        this.filesWritten = filesWritten;
        this.settingsFiles = settingsFiles;
        this.extraFiles = extraFiles;
        this.addedVeins = addedVeins;
        this.addedFluids = addedFluids;
        this.addedWaypoints = addedWaypoints;
        this.mergedTiles = mergedTiles;
        this.addedNodes = addedNodes;
        this.addedNeiLines = addedNeiLines;
        this.addedServers = addedServers;
        this.backupDir = backupDir;
        this.outputZip = outputZip;
        this.warnings = warnings;
        this.importedWorlds = java.util.Collections.unmodifiableList(new ArrayList<>(importedWorlds));
    }

    public String toSummaryText() {
        if (outputZip != null) {
            return L10n.tr("gtnhclienttweaks.migration.report.export", outputZip.getFileName(), filesWritten);
        }
        List<String> parts = new ArrayList<>();
        if (settingsFiles > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.settings", settingsFiles));
        if (extraFiles > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.extra", extraFiles));
        if (addedVeins > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.veins", addedVeins));
        if (addedFluids > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.fluids", addedFluids));
        if (addedWaypoints > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.waypoints", addedWaypoints));
        if (mergedTiles > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.tiles", mergedTiles));
        if (addedNodes > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.nodes", addedNodes));
        if (addedNeiLines > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.neiLines", addedNeiLines));
        if (addedServers > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.report.servers", addedServers));
        String delta = parts.isEmpty()
            ? L10n.tr(filesWritten == 0 ? "gtnhclienttweaks.migration.report.noChange" : "gtnhclienttweaks.migration.report.written")
            : String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), parts);
        String backupNote = backupDir != null ? L10n.tr("gtnhclienttweaks.migration.report.backup", backupDir.getFileName()) : "";
        String warnNote = warnings.isEmpty() ? "" : L10n.tr("gtnhclienttweaks.migration.report.warnings", warnings.size());
        return L10n.tr("gtnhclienttweaks.migration.report.import", filesWritten, delta, backupNote, warnNote);
    }
}
