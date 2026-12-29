package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.source.ZipDataSource;
import gtnhclienttweaks.migration.source.DirDataSource;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.source.SourceInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Stage, verify and publish a native migration archive. */
final class ArchiveWriter {
    private ArchiveWriter() {}

    static MigrationReport write(Path sourceGameDir, List<MigrationItem> items,
            Path outputZip, String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationItem.ProgressListener progress, boolean includeMods, SettingsSnapshot snapshot) throws IOException {
        return write(sourceGameDir, items, outputZip, instanceLabel, modpackVersion, note, overwrite, progress, includeMods, snapshot, s -> {});
    }

    static MigrationReport write(Path sourceGameDir, List<MigrationItem> items,
            Path outputZip, String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationItem.ProgressListener progress, boolean includeMods, SettingsSnapshot snapshot,
            MigrationPreview.SourceCheck sourceCheck) throws IOException {
        Path srcRoot = sourceGameDir.toAbsolutePath().normalize();
        Path zipTarget = outputZip.toAbsolutePath().normalize();
        ExportDestination.checkWrite(srcRoot, zipTarget, overwrite);
        WorldTargets.space(items, zipTarget.getParent());
        boolean managed = zipTarget.getParent().equals(ClientTweaksPaths.packages(srcRoot));
        if (managed) StagingArea.managed(srcRoot, zipTarget.getParent());
        else Files.createDirectories(zipTarget.getParent());
        ExportDestination.checkWrite(srcRoot, zipTarget, overwrite);
        String resolvedPackVersion = (modpackVersion == null || modpackVersion.trim().isEmpty())
            ? SourceInfo.detectModpackVersion(srcRoot, null) : modpackVersion.trim();
        String cleanedNote = SourceInfo.normalizeNote(note);
        try (StagingArea work = managed ? new StagingArea(srcRoot) : null) {
            Path parent = managed ? work.dir : zipTarget.getParent();
            Path tmpZip = Files.createTempFile(parent, "gtnh-mig-", ".tmp");
            try {
                return pack(srcRoot, items, zipTarget, instanceLabel, resolvedPackVersion, cleanedNote, overwrite, progress, tmpZip, includeMods, snapshot, sourceCheck);
            } finally {
                Files.deleteIfExists(tmpZip);
            }
        }
    }

    private static MigrationReport pack(Path srcRoot, List<MigrationItem> items, Path zipTarget,
            String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationItem.ProgressListener progress, Path tmpZip, boolean includeMods, SettingsSnapshot snapshot, MigrationPreview.SourceCheck sourceCheck) throws IOException {
        Set<MigrationItem.Category> chosen = MigrationPlan.categories(items);
        Set<String> personal = new HashSet<>();
        Map<String, MigrationItem> customCfg = new LinkedHashMap<>();

        Set<String> relFiles = new LinkedHashSet<>();
        List<Map<String, Object>> manifestItems = new ArrayList<>();
        int itemsProcessed = 0;

        try (DirDataSource src = new DirDataSource(srcRoot, instanceLabel, srcRoot.toString())) {
            for (MigrationItem item : items) {
                if (!item.selected()) continue;
                boolean settings = item.category.personal() || item.category == MigrationItem.Category.PACK_ORDER;
                boolean rules = item.category == MigrationItem.Category.CUSTOM_CFG;
                List<String> paths = settings || rules ? item.selectedFiles() : item.files;
                if ((settings || rules) && paths.isEmpty()) continue;
                itemsProcessed++;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("category", item.category.name());
                String key = item.category.personal() && !paths.contains(item.sourceKey) ? paths.get(0) : item.sourceKey;
                m.put("key", key);
                m.put("summary", item.category == MigrationItem.Category.CUSTOM_CFG
                    ? L10n.tr("gtnhclienttweaks.migration.customCfg.summary", item.selectedRuleCount())
                    : item.partial() ? L10n.tr("gtnhclienttweaks.migration.diff.chosen", item.selectedSettingCount(),
                        item.settingCount()) : item.detailSummary);
                manifestItems.add(m);

                if (item.world() != null) {
                    WorldSave.verify(src, item.world());
                    relFiles.addAll(item.world().payload());
                } else if (settings) {
                    relFiles.addAll(paths);
                    personal.addAll(paths);
                } else {
                    relFiles.addAll(paths);
                    if (rules) customCfg.put(item.sourceRelDir, item);
                }
            }

            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("formatVersion", 1);
            manifest.put("modVersion", BuildVersion.VALUE);
            Map<String, String> hashes = new LinkedHashMap<>();
            manifest.put("sha256", hashes);
            manifest.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()));
            manifest.put("sourceInstance", instanceLabel != null ? instanceLabel : "");
            if (modpackVersion != null && !modpackVersion.isEmpty()) manifest.put("modpackVersion", modpackVersion);
            if (note != null && !note.isEmpty()) manifest.put("note", note);
            manifest.put("items", manifestItems);
            if (includeMods) manifest.put("extraMods",
                gtnhclienttweaks.migration.pack.ModCheck.snapshot(srcRoot, modpackVersion, progress));

            int count = 0;
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tmpZip), StandardCharsets.UTF_8)) {
                DigestOutputStream payload = new DigestOutputStream(zos, Sha256.sha256Digest());
                byte[] buffer = new byte[65536];
                for (String rel : relFiles) {
                    count++;
                    if (count == 1 || count % 40 == 0 || count == relFiles.size()) {
                        MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.pack", count, relFiles.size()),
                            count - 1, relFiles.size());
                    }
                    ZipEntry entry = new ZipEntry(rel);
                    if (rel.equals("servers.dat") || personal.contains(rel) || customCfg.containsKey(rel)) {
                        long modified = src.lastModified(rel);
                        if (modified > 0) entry.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(modified));
                        zos.putNextEntry(entry);
                        if (rel.equals("servers.dat")) {
                            payload.write(ConflictPolicy.servers(snapshot.source(src, rel), items));
                        } else if (personal.contains(rel)) {
                            payload.write(PersonalSettings.filter(rel, snapshot.source(src, rel), chosen, modpackVersion, items));
                        } else {
                            payload.write(CustomConfigs.filter(customCfg.get(rel), snapshot.source(src, rel), modpackVersion));
                        }
                    } else {
                        try (DataSource.OpenedFile file = src.openObserved(rel)) {
                            if (file.modified > 0) entry.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(file.modified));
                            zos.putNextEntry(entry);
                            file.transfer(rel, payload, buffer, progress);
                        }
                    }
                    zos.closeEntry();
                    hashes.put(rel, Sha256.toHex(payload.getMessageDigest().digest()));
                }
                if (count > 0) MigrationProgress.report(progress,
                    L10n.tr("gtnhclienttweaks.migration.progress.pack", count, count), count, count);
                byte[] metadata = (MiniJson.toJson(manifest, false) + "\n").getBytes(StandardCharsets.UTF_8);
                if (metadata.length > ZipDataSource.MAX_MANIFEST) throw DataSource.invalid();
                zos.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
                zos.write(metadata);
                zos.closeEntry();
            }
            try (ZipDataSource validated = new ZipDataSource(tmpZip)) {
                validated.verifyContents(progress);
            }
            for (MigrationItem item : items) if (item.selected() && item.world() != null) WorldSave.verify(src, item.world());
            for (String rel : relFiles) if (snapshot.contains(rel)) snapshot.verify(src, srcRoot, rel, false);
            sourceCheck.verify(src);
            ExportDestination.checkWrite(srcRoot, zipTarget, overwrite);
            if (overwrite) Files.move(tmpZip, zipTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            else Files.move(tmpZip, zipTarget);
            return new MigrationReport(
                itemsProcessed, count, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                null, zipTarget, Collections.emptyList(), Collections.emptyList()
            );
        }
    }
}
