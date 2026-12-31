package gtnhclienttweaks.update;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import java.io.IOException;
import java.io.StringReader;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Properties;

/** Both processes derive the same staged path from a checked version. No path is read from disk. */
final class PendingRecord {
    static final String SIDECAR_NAME = ".clienttweaks.ct-update.properties";
    static final String SUFFIX = ".ct-update";
    static final int MAX_BYTES = VersionRules.MAX_MANIFEST_BYTES;
    final byte[] bytes;
    final Path file;
    final String version, sha, release, requiredMods;

    private PendingRecord(Path sidecar, byte[] bytes, VersionRules.Parsed target, String sha, String release, String mods) {
        this.bytes = bytes;
        this.file = sidecar.resolveSibling(target.jarFileName() + SUFFIX);
        this.version = target.value();
        this.sha = sha;
        this.release = release;
        this.requiredMods = mods;
    }

    static PendingRecord create(Path sidecar, Path proof, String version, String sha, String release, String mods)
            throws IOException {
        Properties p = new Properties();
        p.setProperty("version", version);
        p.setProperty("sha256", sha);
        p.setProperty("releaseUrl", release);
        p.setProperty("requiredMods", mods);
        try (Writer writer = Files.newBufferedWriter(proof, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)) {
            p.store(writer, "GTNH-ClientTweaks");
        }
        return read(sidecar, proof);
    }

    static PendingRecord read(Path sidecar, Path input) throws IOException {
        PendingRecord record = parse(sidecar, UpdateApplier.recordBytes(input, MAX_BYTES));
        if (record == null) throw new IOException("Invalid update recovery record");
        return record;
    }

    static PendingRecord parse(Path sidecar, byte[] bytes) throws IOException {
        if (bytes == null || !SIDECAR_NAME.equals(sidecar.getFileName().toString())) return null;
        Properties p = new Properties();
        p.load(new StringReader(new String(bytes, StandardCharsets.UTF_8)));
        VersionRules.Parsed target = VersionRules.parse(p.getProperty("version"));
        String sha = p.getProperty("sha256"), mods = p.getProperty("requiredMods");
        URI release = URI.create(p.getProperty("releaseUrl", ""));
        if (p.size() != 4 || target == null || !target.isTrackedRelease() || !Sha256.isValidSha256(sha) || sha.length() != 64
                || mods == null || mods.trim().isEmpty() || !"https".equalsIgnoreCase(release.getScheme())
                || release.getHost() == null || release.getUserInfo() != null) return null;
        return new PendingRecord(sidecar, bytes, target, sha, release.toString(), mods);
    }

    boolean unchanged(Path sidecar) throws IOException {
        return Arrays.equals(bytes, UpdateApplier.recordBytes(sidecar, bytes.length));
    }
}
