package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.transfer.BackupCatalog.BackupInfo;
import java.nio.file.*;
import java.util.*;
import static gtnhclienttweaks.migration.transfer.BackupCatalog.*;

/** Read-only summaries for the backup list. Restore validates the original files separately. */
final class BackupInspection {
    private enum ScopeBucket {
        PERSONAL("gtnhclienttweaks.migration.backup.scope.personal"),
        CUSTOM_CFG("gtnhclienttweaks.migration.cat.customCfg"),
        SERVERS("gtnhclienttweaks.migration.cat.serversDat"),
        MAPS("gtnhclienttweaks.migration.cat.jmMp"),
        VP("gtnhclienttweaks.migration.cat.vpClient"),
        NODES("gtnhclienttweaks.migration.cat.tcNodes"),
        PACKS("gtnhclienttweaks.migration.cat.packs"),
        SHADERS("gtnhclienttweaks.migration.cat.shaders"),
        PLANS("gtnhclienttweaks.migration.cat.plans"),
        SHOTS("gtnhclienttweaks.migration.cat.shots");

        final String key;
        ScopeBucket(String key) { this.key = key; }
    }

    private BackupInspection() {}

    static BackupInfo inspect(Path point) {
        Observation seen = observe(point, true);
        Journal journal = seen.journal();
        NoticeSnapshot notice = seen.notice().kind == InterruptedRecord.NONE ? null : seen.notice();
        if (journal == null)
            return new BackupInfo(point, seen.interrupted(), false, true, "", "", "", 0, 0, 0, List.of(), List.of(), notice);

        EnumSet<ScopeBucket> buckets = EnumSet.noneOf(ScopeBucket.class);
        int added = 0;
        long bytes = 0;
        for (Change change : journal.changes()) {
            classifyScope(slash(change.path()), buckets);
            if (change.addition()) added++;
            bytes += change.bytes();
        }
        List<String> tags = new ArrayList<>();
        for (ScopeBucket bucket : buckets) tags.add(L10n.tr(bucket.key));
        return new BackupInfo(point, seen.interrupted(), true, false, journal.operation(), journal.modVersion(),
            journal.source(), journal.changes().size() - added, added, bytes, tags, seen.treeNotes(), notice);
    }

    private static void classifyScope(String rawPath, EnumSet<ScopeBucket> buckets) {
        if (rawPath == null || rawPath.isEmpty()) return;
        String path = rawPath.replace('\\', '/');
        if (PersonalSettings.supports(path) || path.startsWith("saves/NEI/global/")) {
            buckets.add(ScopeBucket.PERSONAL);
        } else if (CustomConfigs.supports(path)) {
            buckets.add(ScopeBucket.CUSTOM_CFG);
        } else if (path.equals("servers.dat")) {
            buckets.add(ScopeBucket.SERVERS);
        } else if (path.startsWith("journeymap/data/")) {
            buckets.add(ScopeBucket.MAPS);
        } else if (path.startsWith("visualprospecting/")) {
            buckets.add(ScopeBucket.VP);
        } else if (path.startsWith("TCNodeTracker/")) {
            buckets.add(ScopeBucket.NODES);
        } else if (path.startsWith("resourcepacks/")) {
            buckets.add(ScopeBucket.PACKS);
        } else if (path.startsWith("shaderpacks/")) {
            buckets.add(ScopeBucket.SHADERS);
        } else if (path.startsWith("blueprints/") || path.startsWith("schematics/")) {
            buckets.add(ScopeBucket.PLANS);
        } else if (path.startsWith("screenshots/")) {
            buckets.add(ScopeBucket.SHOTS);
        }
    }
}
