package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.transfer.BackupTransaction.BackupInfo;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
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
    private boolean readable;
    private String operation = "", modVersion = "", sourceLabel = "";
    private int overwritten, added;
    private long bytes;

    BackupInspection(Path backup) {
        this.backup = backup;
    }

    BackupInfo inspect() {
        boolean legacy = BackupTransaction.isLegacy(backup);
        if (legacy) {
            if (Files.isDirectory(backup, LinkOption.NOFOLLOW_LINKS)) readLegacy();
        } else {
            readManifest();
            Path files = backup.resolve("files");
            if (Files.isDirectory(files, LinkOption.NOFOLLOW_LINKS)) bytes = directoryBytes(files);
        }
        List<String> tags = new ArrayList<>();
        for (ScopeBucket bucket : buckets) tags.add(L10n.tr(bucket.key));
        return new BackupInfo(backup, legacy, BackupTransaction.interrupted(backup), readable, operation,
            modVersion, sourceLabel, overwritten, added, bytes, tags, treeNotes);
    }

    private void readManifest() {
        Path manifest = backup.resolve(MANIFEST);
        if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) return;
        Map<String, Object> meta;
        try {
            meta = MiniJson.asObject(MiniJson.parseMetadata(new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8)));
        } catch (IOException | IllegalArgumentException invalid) {
            return;
        }
        if (meta == null) return;
        operation = MiniJson.asString(meta.get("operation"), "");
        modVersion = MiniJson.asString(meta.get("modVersion"), "");
        sourceLabel = MiniJson.asString(meta.get("source"), "");
        readTrees(meta);
        List<Object> rows = MiniJson.asArray(meta.get("changes"));
        if (rows == null) return;
        readable = true;
        for (Object row : rows) {
            List<Object> fields = MiniJson.asArray(row);
            if (fields == null || fields.isEmpty()) continue;
            String relPath = MiniJson.asString(fields.get(0), "");
            String before = fields.size() > 1 ? MiniJson.asString(fields.get(1), "") : "";
            if (ABSENT.equals(before)) added++;
            else overwritten++;
            classifyScope(relPath, buckets);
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
        try (Stream<Path> files = Files.walk(backup, 16)) {
            Iterator<Path> it = files.iterator();
            while (it.hasNext()) {
                Path p = it.next();
                if (Files.isSymbolicLink(p) || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) || p.equals(journal)) {
                    continue;
                }
                overwritten++;
                bytes += Files.size(p);
                classifyScope(backup.relativize(p).toString().replace('\\', '/'), buckets);
            }
        } catch (IOException | UncheckedIOException incomplete) {
            readable = false;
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
        long total = 0L;
        try (Stream<Path> files = Files.walk(dir, 16)) {
            Iterator<Path> it = files.iterator();
            while (it.hasNext()) {
                Path p = it.next();
                if (!Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    total += Files.size(p);
                }
            }
        } catch (IOException | UncheckedIOException ignored) {
        }
        return total;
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
