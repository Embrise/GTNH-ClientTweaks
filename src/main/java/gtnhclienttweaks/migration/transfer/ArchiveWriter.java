package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.migration.source.ZipDataSource;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Stage, verify and publish a native migration archive. */
final class ArchiveWriter {
    private ArchiveWriter() {}

    static MigrationReport write(DataSource source, Path sourceGameDir, List<MigrationItem> items,
            Path outputZip, String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationProgress.Listener progress, boolean includeMods, SettingsSnapshot snapshot,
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
                return pack(source, srcRoot, items, zipTarget, instanceLabel, resolvedPackVersion, cleanedNote, overwrite, progress, tmpZip, includeMods, snapshot, sourceCheck);
            } finally {
                Files.deleteIfExists(tmpZip);
            }
        }
    }

    private enum Transform { COPY, RULES, SETTINGS, SERVERS }

    private static final class Payload {
        private static final Payload COPY = new Payload(Transform.COPY, null);
        private static final Payload SETTINGS = new Payload(Transform.SETTINGS, null);
        private static final Payload SERVERS = new Payload(Transform.SERVERS, null);
        final Transform transform;
        final MigrationItem rules;

        Payload(Transform transform, MigrationItem rules) {
            this.transform = transform;
            this.rules = rules;
        }
    }

    /**
     * One ordered payload entry per path. Shared native settings are filtered once using the
     * entire confirmed selection; ordinary files keep their original bytes.
     */
    private static final class Contents {
        final Map<String, Payload> payload = new LinkedHashMap<>();
        final List<Map<String, Object>> manifestItems = new ArrayList<>();

        Contents(DataSource source, List<MigrationItem> items) throws IOException {
            for (MigrationItem item : items) {
                boolean settings = item.category.personal() || item.category == MigrationItem.Category.PACK_ORDER;
                boolean rules = item.category == MigrationItem.Category.CUSTOM_CFG;
                List<String> paths = settings || rules ? item.selectedFiles() : item.files();
                if ((settings || rules) && paths.isEmpty()) continue;
                if (item.world() != null) WorldSave.verify(source, item.world());

                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("category", item.category.name());
                entry.put("key", item.category.personal() && !paths.contains(item.sourceKey) ? paths.get(0) : item.sourceKey);
                entry.put("summary", rules
                    ? L10n.tr("gtnhclienttweaks.migration.customCfg.summary", item.settings().selectedCount(item.sourceRelDir))
                    : item.partial() ? L10n.tr("gtnhclienttweaks.migration.diff.chosen", item.settings().selectedSettingCount(),
                        item.settings().settingCount()) : item.detailSummary);
                manifestItems.add(entry);

                for (String path : paths) {
                    Transform transform = path.equals("servers.dat") ? Transform.SERVERS
                        : settings ? Transform.SETTINGS : rules ? Transform.RULES : Transform.COPY;
                    Payload prior = payload.get(path);
                    // Preserve native precedence for overlapping categories at a shared file.
                    if (prior == null || transform.ordinal() >= prior.transform.ordinal())
                        payload.put(path, switch (transform) {
                            case COPY -> Payload.COPY;
                            case SETTINGS -> Payload.SETTINGS;
                            case SERVERS -> Payload.SERVERS;
                            case RULES -> new Payload(transform, item);
                        });
                }
            }
        }
    }

    private static MigrationReport pack(DataSource src, Path srcRoot, List<MigrationItem> items, Path zipTarget,
            String instanceLabel, String modpackVersion, String note, boolean overwrite,
            MigrationProgress.Listener progress, Path tmpZip, boolean includeMods,
            SettingsSnapshot snapshot, MigrationPreview.SourceCheck sourceCheck) throws IOException {
        Contents contents = new Contents(src, items);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("formatVersion", 1);
        manifest.put("modVersion", BuildVersion.VALUE);
        Map<String, String> hashes = new LinkedHashMap<>();
        manifest.put("sha256", hashes);
        manifest.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date()));
        manifest.put("sourceInstance", instanceLabel != null ? instanceLabel : "");
        if (modpackVersion != null && !modpackVersion.isEmpty()) manifest.put("modpackVersion", modpackVersion);
        if (note != null && !note.isEmpty()) manifest.put("note", note);
        manifest.put("items", contents.manifestItems);
        if (includeMods) manifest.put("extraMods",
            gtnhclienttweaks.migration.pack.ModCheck.snapshot(srcRoot, modpackVersion, progress));

        int count = 0, total = contents.payload.size();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(tmpZip), StandardCharsets.UTF_8)) {
            DigestOutputStream stream = new DigestOutputStream(zip, Sha256.sha256Digest());
            byte[] buffer = new byte[65536];
            for (Map.Entry<String, Payload> entry : contents.payload.entrySet()) {
                count++;
                if (count == 1 || count % 40 == 0 || count == total)
                    MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.pack", count, total),
                        count - 1, total);
                String path = entry.getKey();
                Payload payload = entry.getValue();
                ZipEntry zipEntry = new ZipEntry(path);
                if (payload.transform == Transform.COPY) {
                    try (DataSource.OpenedFile file = src.openObserved(path)) {
                        if (file.modified > 0) zipEntry.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(file.modified));
                        zip.putNextEntry(zipEntry);
                        file.transfer(path, stream, buffer, progress);
                    }
                } else {
                    long modified = src.fileStamp(path).get(1);
                    if (modified > 0) zipEntry.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(modified));
                    zip.putNextEntry(zipEntry);
                    byte[] result = switch (payload.transform) {
                        case SERVERS -> ServerMigration.selectedBytes(snapshot.source(src, path), items);
                        case SETTINGS -> PersonalSettings.filter(path, items);
                        case RULES -> CustomConfigs.filter(payload.rules);
                        case COPY -> throw new IllegalStateException("Raw data must be streamed");
                    };
                    stream.write(result);
                }
                zip.closeEntry();
                hashes.put(path, Sha256.toHex(stream.getMessageDigest().digest()));
            }
            if (count > 0)
                MigrationProgress.report(progress, L10n.tr("gtnhclienttweaks.migration.progress.pack", count, count), count, count);
            byte[] metadata = (MiniJson.toJson(manifest, false) + "\n").getBytes(StandardCharsets.UTF_8);
            if (metadata.length > ZipDataSource.MAX_MANIFEST) throw DataSource.invalid();
            zip.putNextEntry(new ZipEntry(SourceInfo.MANIFEST_ENTRY));
            zip.write(metadata);
            zip.closeEntry();
        }

        // Keep archive integrity, fresh source observations and destination authorization separate.
        try (ZipDataSource validated = new ZipDataSource(tmpZip)) {
            validated.verifyContents(progress);
        }
        for (MigrationItem item : items) if (item.world() != null) WorldSave.verify(src, item.world());
        for (String path : contents.payload.keySet()) if (snapshot.contains(path)) snapshot.verify(src, srcRoot, path, false);
        sourceCheck.verify(src);
        ExportDestination.checkWrite(srcRoot, zipTarget, overwrite);
        if (overwrite) Files.move(tmpZip, zipTarget, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        else Files.move(tmpZip, zipTarget);
        return new MigrationReport(contents.manifestItems.size(), count, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            null, zipTarget, Collections.emptyList(), Collections.emptyList());
    }
}