package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.WorldSnapshot;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.*;

/** Reserve native identities across the whole batch, including worlds without external caches. */
final class WorldTargets {
    private final Set<String> folders = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> labels = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> ids = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    final boolean unknownTargetIdentity;
    private final Set<String> reservedIds = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private boolean reusedSourceIdentity;

    WorldTargets(Path root) throws IOException {
        DataSource src = new DataSource.DirDataSource(root, "", "");
        for (String dir : Arrays.asList("saves", "journeymap/data/sp", "TCNodeTracker"))
            folders.addAll(entries(src, dir, false));
        List<String> worlds = entries(src, "saves", true);
        for (String name : worlds) {
            MigrationProgress.checkCancelled();
            String base = "saves/" + name + "/";
            try {
                if (WorldSave.exists(src, base + "level.dat"))
                    labels.add(WorldSave.metadata(src, base + "level.dat").getCompound("Data").getString("LevelName", name));
            } catch (InterruptedIOException cancelled) { throw cancelled; }
            catch (IOException unreadable) { MigrationProgress.checkCancelled(); labels.add(name); }
        }
        unknownTargetIdentity = readIdentities(src, worlds, ids);
    }

    private static boolean readIdentities(DataSource src, List<String> worlds, Set<String> ids) throws IOException {
        boolean unknown = false;
        for (String name : worlds) {
            MigrationProgress.checkCancelled();
            String vp = "saves/" + name + "/data/visualprospecting.dat";
            try {
                if (WorldSave.exists(src, vp)) {
                    String id = WorldSave.prospectingId(src, vp);
                    if (!id.isEmpty()) ids.add(id);
                }
            } catch (InterruptedIOException cancelled) { throw cancelled; }
            catch (IOException | IllegalArgumentException | SecurityException unreadable) {
                MigrationProgress.checkCancelled();
                // This destination is not being imported or modified. Its identity is
                // unknown, not absent: force fresh IDs for new identified worlds instead.
                unknown = true;
            }
        }
        ids.addAll(entries(src, "visualprospecting/server", false));
        for (String player : entries(src, "visualprospecting/client", true))
            ids.addAll(entries(src, "visualprospecting/client/" + player, false));
        return unknown;
    }

    /** Validate only native identities just before any of the staged trees are published. */
    void verifyIdentities(Path root) throws IOException {
        if (reservedIds.isEmpty()) return;
        try (DataSource src = new DataSource.DirDataSource(root, "", "")) {
            Set<String> current = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            boolean unknown = readIdentities(src, entries(src, "saves", true), current);
            if ((unknown && reusedSourceIdentity) || !Collections.disjoint(current, reservedIds))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.targetIdentityChanged"));
        }
    }

    private static List<String> entries(DataSource src, String path, boolean directoriesOnly) throws IOException {
        List<String> errors = new ArrayList<>();
        List<String> result = directoriesOnly ? src.listDirectories(path, errors::add) : src.listChildren(path, errors::add);
        if (!errors.isEmpty()) throw DataSource.ZipDataSource.invalid();
        return result;
    }

    final class Copy {
        final WorldSnapshot save;
        final String folder, label, id;

        Copy(WorldSnapshot save) {
            this.save = save;
            String next = save.folder;
            for (int i = 1; !folders.add(next); i++) next = save.folder + "-import-" + i;
            folder = next;
            String title = save.label;
            for (int i = 1; !labels.add(title); i++) title = save.label + " (" + i + ")";
            label = title;
            String key = save.id;
            if (!key.isEmpty()) {
                if (unknownTargetIdentity) key = folder + "_" + UUID.randomUUID();
                while (!ids.add(key)) key = folder + "_" + UUID.randomUUID();
                reservedIds.add(key);
                reusedSourceIdentity |= key.equals(save.id);
            }
            id = key;
        }

        int stage(DataSource src, BackupTransaction backup, MigrationItem.ProgressListener progress,
                  MigrationProgress.ImportEstimate estimate, List<String> warnings) throws IOException {
            WorldSave.verify(src, save);
            int total = save.payloadSize(), n = 0;
            byte[] buffer = new byte[65536];
            for (String dir : save.roots()) {
                Path dest = backup.newTree(destination(dir));
                for (String file : save.files(dir)) {
                    if (progress != null && n % 32 == 0)
                        progress.onProgress(L10n.tr("gtnhclienttweaks.migration.world.copy", save.folder, n + 1, total), n, total);
                    Path target = dest.resolve(file.substring(dir.length() + 1)).normalize();
                    if (!target.startsWith(dest)) throw DataSource.ZipDataSource.invalid();
                    Files.createDirectories(target.getParent());
                    try (DataSource.OpenedFile source = src.openObserved(file)) {
                        if (!source.matchesStamp(save.fileStamp(file)))
                            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.changed", save.folder));
                        MessageDigest md = source.modified > 0 ? gtnhclienttweaks.common.Sha256.sha256Digest() : null;
                        OutputStream created = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW);
                        try (OutputStream out = md == null ? created : new DigestOutputStream(created, md)) {
                            source.transfer(file, out, buffer, progress);
                        }
                        if (md != null) backup.preserveStagedDate(target, source.modified,
                            Base64.getEncoder().encodeToString(md.digest()), source.size, warnings);
                    }
                    n++;
                    estimate.advance();
                }
                if (dir.equals(save.root)) adjust(dest);
            }
            // Actual openings checked the frozen file stamps. ImportSession revalidates the
            // complete world, companions and session just before the common transaction commit.
            return n;
        }

        String destination(String dir) {
            String key = save.companion(dir) == MigrationItem.Companion.PROSPECTING ? id : folder;
            return dir.substring(0, dir.lastIndexOf('/') + 1) + key;
        }

        void adjust(Path staged) throws IOException {
            if (!label.equals(save.label)) patch(staged.resolve("level.dat"), "Data", "LevelName", label);
            if (!id.equals(save.id)) patch(staged.resolve("data/visualprospecting.dat"), "data", "wId", id);
        }

        private void patch(Path path, String group, String field, String value) throws IOException {
            byte[] raw = gtnhclienttweaks.codec.BoundedInput.read(path);
            NbtIo.Compound root = NbtIo.readAuto(raw);
            root.getCompound(group).putString(field, value);
            Files.write(path, NbtIo.isGzipped(raw) ? NbtIo.writeCompressed(root) : NbtIo.writeUncompressed(root));
        }
    }

    static void space(List<MigrationItem> list, Path destination) throws IOException {
        long needed = 0;
        for (MigrationItem it : list) if (it.selected() && it.world() != null)
            needed = Math.addExact(needed, it.bytes);
        if (needed == 0) return;
        Path existing = destination;
        while (existing != null && Files.notExists(existing)) existing = existing.getParent();
        if (existing == null) throw DataSource.ZipDataSource.invalid();
        if (Files.getFileStore(existing).getUsableSpace() < needed)
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.world.space"));
    }
}
