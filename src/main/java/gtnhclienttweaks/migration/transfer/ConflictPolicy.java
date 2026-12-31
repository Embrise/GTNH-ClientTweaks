package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.ObjLongConsumer;

/** Plan and recheck the same native paths. A display name is never a destination. */
final class ConflictPolicy {
    private ConflictPolicy() {}

    static void prepare(DataSource src, List<MigrationItem> items, Path target, String player) {
        boolean export = src.isSameRoot(target);
        DataSource.PathObservation observed = null;
        if (!export) {
            try { observed = new DataSource.PathObservation(target, src.localRoot() != null); }
            catch (IOException unreadable) { /* Relevant categories report READ_ERROR below. */ }
        }
        NativeFeature.Check check = new NativeFeature.Check(src, target, player, observed, null);
        for (MigrationItem it : items) {
            try {
                it.assessRisk(export ? null : risk(check, it));
            } catch (IOException ex) {
                it.assessRisk(Risk.READ_ERROR);
            }
        }
    }

    static Set<String> verify(DataSource src, List<MigrationItem> items, Path target, String player) throws IOException {
        Set<String> identicalFiles = new HashSet<>();
        DataSource.PathObservation observed = new DataSource.PathObservation(target, src.localRoot() != null);
        NativeFeature.Check check = new NativeFeature.Check(src, target, player, observed, identicalFiles);
        for (MigrationItem it : items) {
            if (!it.selected()) continue;
            if (!it.approvedRisk(risk(check, it)))
                throw new IOException(L10n.tr("gtnhclienttweaks.migration.policy.needsConfirm", it.category.tag()));
        }
        observed.finish();
        return identicalFiles;
    }

    private static Risk risk(NativeFeature.Check check, MigrationItem item) throws IOException {
        NativeFeature feature = NativeFeature.forCategory(item.category);
        return feature == null ? null : feature.risk(check, item);
    }

    static Risk compareExisting(NativeFeature.Check check, MigrationItem it, Risk conflict,
                                boolean requireExisting, ObjLongConsumer<String> onMatch) throws IOException {
        var observed = check.observed();
        if (observed == null) throw DataSource.invalid();
        var src = check.src();
        var target = check.target();
        byte[] bufA = new byte[8192];
        byte[] bufB = new byte[8192];
        for (String path : it.files()) {
            MigrationProgress.checkCancelled();
            Path file = target.resolve(path);
            java.nio.file.attribute.BasicFileAttributes attrs = observed.attributes(file);
            if (!requireExisting && (attrs == null || attrs.size() == 0)) continue;
            if (attrs != null && attrs.isRegularFile()) {
                try (DataSource.OpenedFile opened = src.openObserved(path)) {
                    // A metadata sweep cannot authorize a later actual content read.
                    if (attrs.size() == opened.size && streamsEqual(observed.checkForRead(file), opened.input, bufA, bufB)) {
                        if (onMatch != null) onMatch.accept(path, opened.size);
                        continue;
                    }
                }
            }
            return conflict;
        }
        return null;
    }

    private static boolean streamsEqual(Path targetFile, java.io.InputStream inB, byte[] bufA, byte[] bufB)
            throws IOException {
        try (java.io.InputStream inA = Files.newInputStream(targetFile, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            while (true) {
                MigrationProgress.checkCancelled();
                int lenA = readChunk(inA, bufA);
                int lenB = readChunk(inB, bufB);
                if (lenA != lenB) return false;
                if (lenA == 0) return true;
                for (int i = 0; i < lenA; i++) {
                    if (bufA[i] != bufB[i]) return false;
                }
            }
        }
    }

    private static int readChunk(java.io.InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) break;
            off += n;
        }
        return off;
    }
}
