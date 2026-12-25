package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.source.DataSource;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.transfer.BackupTransaction.BackupInfo;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import static gtnhclienttweaks.migration.transfer.BackupTransaction.ABSENT;
import static gtnhclienttweaks.migration.transfer.BackupTransaction.JOURNAL;
import static gtnhclienttweaks.migration.transfer.BackupTransaction.MANIFEST;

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

    private final Path backup;
    private final List<String> treeNotes = new ArrayList<>();
    private final EnumSet<ScopeBucket> buckets = EnumSet.noneOf(ScopeBucket.class);
    private boolean readable, invalid;
    private String operation = "", modVersion = "", sourceLabel = "";
    private int overwritten, added;
    private long bytes;

    BackupInspection(Path backup) {
        this.backup = backup.toAbsolutePath().normalize();
    }

    BackupInfo inspect() {
        boolean legacy = BackupTransaction.isLegacy(backup);
        try {
            DataSource.checkedPath(backup.getParent(), backup);
            if (legacy) {
                if (Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)) readLegacy();
            } else {
                readManifest();
                Path files = DataSource.checkedPath(backup.getParent(), backup.resolve("files"));
                if (Files.isDirectory(files, LinkOption.NOFOLLOW_LINKS)) bytes = directoryBytes(files);
            }
        } catch (IOException | SecurityException unavailable) { readable = false; }
        List<String> tags = new ArrayList<>();
        for (ScopeBucket bucket : buckets) tags.add(L10n.tr(bucket.key));
        return new BackupInfo(backup, legacy, BackupTransaction.interrupted(backup), readable, invalid, operation,
            modVersion, sourceLabel, overwritten, added, bytes, tags, treeNotes);
    }

    private void readManifest() {
        Path manifest = backup.resolve(MANIFEST);
        Path hash = backup.resolve("manifest.sha256");
        Map<String, Object> meta;
        try {
            // Only classify facts the summary can prove; the original restore path still checks the payload.
            DataSource.checkedPath(backup.getParent(), manifest);
            DataSource.checkedPath(backup.getParent(), hash);
            BasicFileAttributes manifestAttrs = Files.readAttributes(manifest, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            BasicFileAttributes hashAttrs = Files.readAttributes(hash, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!manifestAttrs.isRegularFile() || !hashAttrs.isRegularFile() || hashAttrs.size() != 44) {
                invalid = true;
                return;
            }
            byte[] bytes = gtnhclienttweaks.codec.BoundedInput.read(manifest);
            String actual = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!actual.equals(new String(gtnhclienttweaks.codec.BoundedInput.read(hash), StandardCharsets.US_ASCII))) {
                invalid = true;
                return;
            }
            meta = MiniJson.asObject(MiniJson.parseMetadata(new String(bytes, StandardCharsets.UTF_8)));
        } catch (NoSuchFileException | IllegalArgumentException malformed) {
            invalid = true;
            return;
        } catch (IOException | SecurityException unreadable) {
            return;
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        List<BackupTransaction.Change> changes;
        try { changes = BackupTransaction.parseManifestChanges(meta); }
        catch (IOException | IllegalArgumentException malformed) {
            invalid = true;
            return;
        }
        operation = MiniJson.asString(meta.get("operation"), "");
        modVersion = MiniJson.asString(meta.get("modVersion"), "");
        sourceLabel = MiniJson.asString(meta.get("source"), "");
        readTrees(meta);
        readable = true;
        for (BackupTransaction.Change change : changes) {
            if (ABSENT.equals(change.before)) added++;
            else overwritten++;
            classifyScope(change.rel.toString().replace('\\', '/'), buckets);
        }
    }

    private void readTrees(Map<String, Object> meta) {
        List<Object> planned = MiniJson.asArray(meta.get("worldTrees"));
        if (planned != null) {
            for (int i = 0; i < planned.size(); i++) {
                String path = MiniJson.asString(planned.get(i), "");
                if (path.isEmpty()) continue;
                String status = Files.isRegularFile(backup.resolve("tree-" + i + ".moved"), LinkOption.NOFOLLOW_LINKS)
                    ? "moved" : Files.isRegularFile(backup.resolve("tree-" + i + ".starting"), LinkOption.NOFOLLOW_LINKS)
                    ? "uncertain" : "pending";
                treeNotes.add(L10n.tr("gtnhclienttweaks.migration.world.tree." + status, path));
            }
        }
    }

    private void readLegacy() {
        readable = true;
        Path journal = backup.resolve(JOURNAL);
        try {
            BackupTransaction.walkOwnedFiles(backup.getParent(), backup, 16, (p, attrs) -> {
                if (p.equals(journal)) return;
                overwritten++;
                bytes += attrs.size();
                classifyScope(backup.relativize(p).toString().replace((char) 92, '/'), buckets);
            });
            DataSource.checkedPath(backup.getParent(), journal);
        } catch (IOException | UncheckedIOException incomplete) {
            readable = false;
            return;
        }
        if (Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
            try (BufferedReader reader = Files.newBufferedReader(journal, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int sep = line.indexOf('\t');
                    if (sep < 1) continue;
                    added++;
                    classifyScope(line.substring(sep + 1).replace('\\', '/'), buckets);
                }
            } catch (IOException incomplete) {
                readable = false;
            }
        }
    }

    private static long directoryBytes(Path dir) {
        long[] total = {0L};
        try {
            BackupTransaction.walkOwnedFiles(dir.getParent().getParent(), dir, 16,
                (p, attrs) -> total[0] += attrs.size());
        } catch (IOException | UncheckedIOException ignored) {
            // Partial directory totals must never be advertised as the complete backup size.
            return 0L;
        }
        return total[0];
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
