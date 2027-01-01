package gtnhclienttweaks.update;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Validates update artifacts and bounds reads of remote metadata. */
public final class UpdateFiles {
    private UpdateFiles() {}

    public static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    public static boolean verifyJar(Path jarFile, String expectedVersion, String expectedSha256) {
        if (jarFile == null || !Files.isRegularFile(jarFile, LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            if (expectedSha256 != null && !expectedSha256.isEmpty()
                    && !Sha256.computeSha256(jarFile).equalsIgnoreCase(expectedSha256)) return false;
            try (ZipFile zf = new ZipFile(jarFile.toFile(), StandardCharsets.UTF_8)) {
                ZipEntry entry = zf.getEntry("mcmod.info");
                if (entry == null) return false;
                try (InputStream in = zf.getInputStream(entry)) {
                    String text = new String(readStream(in, 64 * 1024L), StandardCharsets.UTF_8);
                    List<Object> arr = MiniJson.asArray(MiniJson.parseForgeMetadata(text));
                    if (arr == null || arr.isEmpty()) return false;
                    Map<String, Object> info = MiniJson.asObject(arr.get(0));
                    if (info == null || !"gtnhclienttweaks".equals(info.get("modid"))) return false;
                    String version = MiniJson.asString(info.get("version"), null);
                    return version != null && (expectedVersion == null || expectedVersion.equals(version));
                }
            }
        } catch (Exception e) {
            return false;
        }
    }

    private static final Pattern ROLLBACK = Pattern.compile("(.+)\\.([0-9a-f]{64})" + Pattern.quote(UpdateApplier.ROLLBACK_SUFFIX));
    private static final int BACKUP_LIMIT = 3;
    private record Rollback(Path file, long time, VersionRules.Parsed version, String sha) {}

    // Only retire verified backups from our own update transactions.
    static void pruneRollbacks(Path mods, String version) {
        VersionRules.Parsed release = VersionRules.parse(version);
        if (mods == null || release == null || !release.isTrackedRelease()) return;
        List<Rollback> backups = new ArrayList<>();
        long now = System.currentTimeMillis();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(mods, "*" + UpdateApplier.ROLLBACK_SUFFIX)) {
            for (Path path : files) {
                java.util.regex.Matcher match = ROLLBACK.matcher(path.getFileName().toString());
                if (!match.matches() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                VersionRules.Parsed installed = VersionRules.parseInstalledJarName(match.group(1));
                if (!VersionRules.sameInstallTrack(installed, release)) continue;
                long time = Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis();
                if (time <= now) backups.add(new Rollback(path, time, installed, match.group(2)));
            }
        } catch (IOException | RuntimeException ignored) {
            return;
        }
        if (backups.size() <= BACKUP_LIMIT) return;
        backups.sort(Comparator.comparingLong(Rollback::time).reversed());
        int kept = 0;
        long cutoff = Long.MIN_VALUE;
        for (Rollback backup : backups) {
            boolean prune = kept == BACKUP_LIMIT;
            if (prune && backup.time >= cutoff) continue;
            // Timestamps order backups but cannot identify the file we are about to remove.
            Path proof = prune ? UpdateApplier.captureRecord(backup.file) : null;
            try {
                Path file = prune ? proof : backup.file;
                if (file == null || Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toMillis() != backup.time) continue;
                if (!verifyJar(file, backup.version.value(), backup.sha)
                        || UpdateApplier.updateBase(backup.version, file) == null) continue;
                if (prune) UpdateApplier.retireVerifiedFile(backup.file, proof, backup.sha);
                else {
                    kept++;
                    cutoff = backup.time;
                }
            } catch (IOException | SecurityException ignored) {
            } finally {
                UpdateApplier.releaseRecord(proof);
            }
        }
    }

    public static byte[] readStream(InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0L;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > maxBytes) throw new IOException(L10n.tr("gtnhclienttweaks.update.streamTooLarge"));
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
