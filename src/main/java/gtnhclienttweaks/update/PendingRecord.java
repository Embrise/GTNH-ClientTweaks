package gtnhclienttweaks.update;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

/** The pending record's identity, shared by the client and standalone updater. */
final class PendingRecord {
    static final String SIDECAR_NAME = ".gtnh-clienttweaks-pending.properties";
    static final int MAX_BYTES = 2 * 1024 * 1024;
    final byte[] bytes;
    final Properties props;
    final Path file;
    final String version, sha;

    private PendingRecord(byte[] bytes, Properties props, Path file, String version, String sha) {
        this.bytes = bytes;
        this.props = props;
        this.file = file;
        this.version = version;
        this.sha = sha;
    }

    static PendingRecord read(Path sidecar, Path input) throws IOException {
        byte[] bytes = UpdateApplier.recordBytes(input, MAX_BYTES);
        if (bytes == null) throw new IOException("Invalid update recovery record");
        PendingRecord record = parse(sidecar, bytes);
        if (record == null) throw new IOException("Invalid update recovery identity");
        return record;
    }

    static PendingRecord parse(Path sidecar, byte[] bytes) throws IOException {
        if (bytes == null) return null;
        Properties p = new Properties();
        p.load(new StringReader(new String(bytes, StandardCharsets.UTF_8)));
        String version = p.getProperty("version", "").trim();
        String name = p.getProperty("fileName", "").trim();
        String sha = p.getProperty("sha256", "").trim();
        if (!VersionRules.matchesReleaseJarName(version, name) || !Sha256.isValidSha256(sha)) return null;
        return new PendingRecord(bytes, p, sidecar.resolveSibling(name + ".pending"), version, sha);
    }

    boolean unchanged(Path sidecar) throws IOException {
        return Arrays.equals(bytes, UpdateApplier.recordBytes(sidecar, bytes.length));
    }
}
