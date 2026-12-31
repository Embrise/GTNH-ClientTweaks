package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.transfer.BackupCatalog.BackupInfo;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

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

    static BackupInfo inspect(Path path) {
        Path backup = path.toAbsolutePath().normalize();
        BackupCatalog.NoticeObservation observation = BackupCatalog.observeNotice(backup, true);
        boolean interrupted = observation.complete != BackupCatalog.TerminalMarker.PRESENT;
        boolean invalid = observation.complete.invalid() || observation.rolledBack != BackupCatalog.TerminalMarker.MISSING;
        BackupCatalog.NoticeSnapshot notice = observation.notice.kind == BackupCatalog.InterruptedRecord.NONE
            ? null : observation.notice;
        BackupManifest manifest = observation.metadata;
        if (manifest == null)
            return new BackupInfo(backup, interrupted, false, true, "", "", "", 0, 0, 0, List.of(), List.of(), notice);

        int originals = 0, additions = 0;
        long bytes = 0;
        EnumSet<ScopeBucket> buckets = EnumSet.noneOf(ScopeBucket.class);
        for (BackupManifest.Change change : manifest.changes) {
            MigrationProgress.checkCancelled();
            classifyScope(change.rel.toString(), buckets);
            if (change.added()) {
                additions++;
            } else {
                originals++;
                // Count only declared originals. Restoration independently verifies their content.
                try {
                    Path original = DataSource.checkedPath(backup.getParent(), backup.resolve("files").resolve(change.rel));
                    BasicFileAttributes attrs = Files.readAttributes(original, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    if (!attrs.isRegularFile()) invalid = true;
                    else bytes = Math.addExact(bytes, attrs.size());
                } catch (IOException | SecurityException | ArithmeticException unavailable) {
                    invalid = true;
                    break;
                }
            }
        }
        List<String> tags = new ArrayList<>();
        for (ScopeBucket bucket : buckets) tags.add(L10n.tr(bucket.key));
        return new BackupInfo(backup, interrupted, true, invalid, manifest.operation, manifest.modVersion,
            manifest.source, originals, additions, invalid ? 0 : bytes, tags, treeNotes(backup, manifest), notice);
    }

    static List<String> treeNotes(Path backup, BackupManifest manifest) {
        List<String> notes = new ArrayList<>();
        for (int i = 0; i < manifest.worldTrees.size(); i++) {
            String status = Files.isRegularFile(backup.resolve("tree-" + i + ".moved"), LinkOption.NOFOLLOW_LINKS)
                ? "moved" : Files.isRegularFile(backup.resolve("tree-" + i + ".starting"), LinkOption.NOFOLLOW_LINKS)
                ? "uncertain" : "pending";
            notes.add(L10n.tr("gtnhclienttweaks.migration.world.tree." + status, manifest.worldTrees.get(i)));
        }
        return notes;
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
