package gtnhclienttweaks.migration.discovery;

import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.pack.JarMetadata;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

final class GtnhCoreIdentity {
    enum State { MATCH, NO_MATCH, UNVERIFIED }
    static final long MAX_ARCHIVE_BYTES = JarMetadata.MAX_ARCHIVE_BYTES;

    static State probe(Path file) {
        try {
            return identify(JarMetadata.read(file));
        } catch (IOException | IllegalArgumentException | SecurityException failure) {
            return State.UNVERIFIED;
        }
    }

    private static State identify(List<Object> mods) {
        if (mods == null) return State.UNVERIFIED;
        State identity = State.NO_MATCH;
        boolean seenCore = false;
        for (Object mod : mods) {
            MigrationProgress.checkCancelled();
            Map<String, Object> fields = MiniJson.asObject(mod);
            if (fields == null || !(fields.get("modid") instanceof String)) return State.UNVERIFIED;
            if (!"dreamcraft".equals(fields.get("modid"))) continue;
            if (seenCore || !(fields.get("name") instanceof String)) return State.UNVERIFIED;
            seenCore = true;
            if ("GT: New Horizons".equals(fields.get("name"))) identity = State.MATCH;
        }
        return identity;
    }
}
