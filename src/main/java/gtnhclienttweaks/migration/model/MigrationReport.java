package gtnhclienttweaks.migration.model;

import gtnhclienttweaks.common.L10n;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The import worker publishes one immutable receipt after the backup is committed. */
public record MigrationReport(int filesWritten, Path backupDir, Map<Change, Integer> changes,
        List<String> warnings, List<String> importedWorlds) {
    public enum Change {
        SETTINGS("settings"), EXTRAS("extra"), VEINS("veins"), FLUIDS("fluids"), WAYPOINTS("waypoints"),
        TILES("tiles"), NODES("nodes"), BOOKMARKS("neiLines"), SERVERS("servers");

        final String key;
        Change(String name) { key = "gtnhclienttweaks.migration.report." + name; }
    }

    public MigrationReport {
        changes = Map.copyOf(changes);
        warnings = List.copyOf(warnings);
        importedWorlds = List.copyOf(importedWorlds);
    }

    public int count(Change type) { return changes.getOrDefault(type, 0); }

    public String toSummaryText() {
        List<String> parts = new ArrayList<>();
        for (Change type : Change.values()) {
            int count = count(type);
            if (count > 0) parts.add(L10n.tr(type.key, count));
        }
        String delta = parts.isEmpty()
            ? L10n.tr(filesWritten == 0 ? "gtnhclienttweaks.migration.report.noChange" : "gtnhclienttweaks.migration.report.written")
            : String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), parts);
        String backupNote = backupDir != null ? L10n.tr("gtnhclienttweaks.migration.report.backup", backupDir.getFileName()) : "";
        String warnNote = warnings.isEmpty() ? "" : L10n.tr("gtnhclienttweaks.migration.report.warnings", warnings.size());
        return L10n.tr("gtnhclienttweaks.migration.report.import", filesWritten, delta, backupNote, warnNote);
    }
}
