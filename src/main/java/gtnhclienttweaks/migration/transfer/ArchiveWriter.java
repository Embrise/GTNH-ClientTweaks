package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.source.TransferManifest;
import gtnhclienttweaks.migration.source.TransferManifest.FileInfo;
import gtnhclienttweaks.migration.source.ZipDataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Stage, verify and publish a native migration archive. */
final class ArchiveWriter {
    private ArchiveWriter() {}

    record Destination(Path file, ExportDestination.Replacement approved, String instance, String pack, String note) {}

    static DiscoveredSource write(DataSource source, MigrationPlan plan, Destination destination,
            PreviewFiles files, MigrationProgress.Listener progress) throws IOException {
        List<MigrationItem> items = plan.selection();
        Path srcRoot = files.game;
        Path zipTarget = destination.file().toAbsolutePath().normalize();
        ExportDestination.checkWrite(srcRoot, zipTarget, destination.approved());
        WorldTargets.space(items, zipTarget.getParent());
        boolean managed = zipTarget.getParent().equals(ClientTweaksPaths.packages(srcRoot));
        if (managed) StagingArea.managed(srcRoot, zipTarget.getParent());
        else Files.createDirectories(zipTarget.getParent());
        ExportDestination.checkWrite(srcRoot, zipTarget, destination.approved());
        String pack = destination.pack();
        if (pack == null || pack.trim().isEmpty()) pack = SourceInfo.detectModpackVersion(srcRoot, null);
        var mods = plan.shareMods ? ModCheck.snapshot(srcRoot, pack, progress) : null;
        try (StagingArea work = managed ? new StagingArea(srcRoot) : null) {
            Path parent = managed ? work.dir : zipTarget.getParent();
            Path tmpZip = Files.createTempFile(parent, "gtnh-mig-", ".tmp");
            try {
                Map<String, MigrationItem> payload = payload(source, items);
                if (destination.approved() != null) {
                    Path target = destination.approved().realPath(), root = srcRoot.toRealPath();
                    if (target.startsWith(root) && payload.containsKey(DataSource.normalizeRel(root.relativize(target).toString())))
                        throw DataSource.invalid();
                }
                try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(tmpZip), StandardCharsets.UTF_8)) {
                    var index = writeFiles(zip, source, items, payload, files, progress);
                    TransferManifest.write(zip, destination.instance(), pack, destination.note(), items, index, mods);
                }
                DiscoveredSource receipt;
                try (ZipDataSource validated = new ZipDataSource(tmpZip)) {
                    validated.verifyContents(progress);
                    receipt = validated.description().publishedAt(zipTarget);
                }
                for (MigrationItem item : items) if (item.world() != null) WorldSave.verify(source, item.world());
                files.verify(source, items);
                ExportDestination.checkWrite(srcRoot, zipTarget, destination.approved());
                if (destination.approved() != null) Files.move(tmpZip, zipTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                else Files.move(tmpZip, zipTarget);
                return receipt;
            } finally {
                Files.deleteIfExists(tmpZip);
            }
        }
    }

    /** Each native path is emitted once, even when several choices share options.txt or servers.dat. */
    private static Map<String, MigrationItem> payload(DataSource source, List<MigrationItem> items) throws IOException {
        Map<String, MigrationItem> paths = new LinkedHashMap<>();
        for (MigrationItem item : items) {
            if (item.world() != null) WorldSave.verify(source, item.world());
            for (String path : item.selectedFiles()) {
                MigrationItem previous = paths.putIfAbsent(path, item);
                if (previous != null && (previous.category != item.category)
                        && !(isPreference(previous) && isPreference(item))) throw DataSource.invalid();
            }
        }
        return paths;
    }

    private static boolean isPreference(MigrationItem item) {
        return item.category.personal() || item.category == MigrationItem.Category.PACK_ORDER;
    }

    private static Map<String, FileInfo> writeFiles(ZipOutputStream zip, DataSource source, List<MigrationItem> items,
            Map<String, MigrationItem> paths, PreviewFiles files, MigrationProgress.Listener progress) throws IOException {
        Map<String, FileInfo> index = new LinkedHashMap<>();
        DigestOutputStream stream = new DigestOutputStream(zip, Sha256.sha256Digest());
        byte[] buffer = new byte[65536];
        int count = 0, total = paths.size();
        for (var entry : paths.entrySet()) {
            count++;
            if (count == 1 || count % 40 == 0 || count == total)
                MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.pack", count, total),
                    count - 1, total);
            String path = entry.getKey();
            MigrationItem item = entry.getValue();
            try (var file = source.openObserved(path)) {
                ZipEntry output = new ZipEntry(path);
                if (file.modified > 0) output.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(file.modified));
                zip.putNextEntry(output);
                if (isPreference(item)) stream.write(PersonalSettings.filter(path, items));
                else if (item.category == MigrationItem.Category.CUSTOM_CFG) stream.write(CustomConfigs.filter(item));
                else if (item.category == MigrationItem.Category.SERVERS_DAT)
                    stream.write(ServerMigration.selectedBytes(files.settings.source(source, path), items));
                else file.transfer(path, stream, buffer, progress);
                zip.closeEntry();
                index.put(path, new FileInfo(output.getSize(), Sha256.toHex(stream.getMessageDigest().digest())));
            }
        }
        if (count > 0) MigrationProgress.report(progress,
            L10n.tr("gtnhclienttweaks.migration.progress.pack", count, count), count, count);
        return index;
    }
}
