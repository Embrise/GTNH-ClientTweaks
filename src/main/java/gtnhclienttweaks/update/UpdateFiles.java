package gtnhclienttweaks.update;

import gtnhclienttweaks.common.ModVersion;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Validates update artifacts and bounds reads of remote metadata. */
public final class UpdateFiles {
    private UpdateFiles() {}

    private static final Pattern SAFE_FILE_PATTERN = Pattern.compile("^GTNH-ClientTweaks-[A-Za-z0-9._-]+\\.jar$");

    public static boolean isSafeJarName(String name) {
        return name != null && name.length() <= 128 && SAFE_FILE_PATTERN.matcher(name).matches() && !name.contains("..");
    }

    public static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    public static boolean verifyJar(Path jarFile, String expectedVersion, String expectedSha256) {
        String version = verifiedVersion(jarFile, expectedSha256);
        return version != null && (expectedVersion == null || expectedVersion.equals(version));
    }

    private static String verifiedVersion(Path jarFile, String expectedSha256) {
        if (jarFile == null || !Files.isRegularFile(jarFile, LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            if (expectedSha256 != null && !expectedSha256.isEmpty()) {
                if (!Sha256.computeSha256(jarFile).equalsIgnoreCase(expectedSha256)) return null;
            }
            try (ZipFile zf = new ZipFile(jarFile.toFile(), StandardCharsets.UTF_8)) {
                ZipEntry entry = zf.getEntry("mcmod.info");
                if (entry == null) return null;
                try (InputStream in = zf.getInputStream(entry)) {
                    String text = new String(readStream(in, 64 * 1024L), StandardCharsets.UTF_8);
                    List<Object> arr = MiniJson.asArray(MiniJson.parseForgeMetadata(text));
                    if (arr == null || arr.isEmpty()) return null;
                    Map<String, Object> info = MiniJson.asObject(arr.get(0));
                    if (info == null || !"gtnhclienttweaks".equals(MiniJson.asString(info.get("modid"), ""))) return null;
                    return MiniJson.asString(info.get("version"), null);
                }
            }
        } catch (Exception e) {
            return null;
        }
    }

    static Path standardJar(Path mods, String version) {
        return mods.resolve("GTNH-ClientTweaks-" + version + ".jar");
    }

    private static final Pattern ROLLBACK = Pattern.compile("(GTNH-ClientTweaks-.+\\.jar)\\.([0-9a-f]{64})\\.rollback");
    private static final int BACKUP_LIMIT = 3;

    // Old updaters reused a filename across versions. Check the embedded track independently.
    static void pruneRollbacks(Path mods, String version) {
        String track = ModVersion.extractTrack(version);
        if (mods == null || track.isEmpty()) return;
        Path standard = standardJar(mods, version);
        Map<Path, Long> times = new HashMap<>();
        long now = System.currentTimeMillis();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(mods, "*.rollback")) {
            for (Path path : files) {
                java.util.regex.Matcher match = ROLLBACK.matcher(path.getFileName().toString());
                if (match.matches() && UpdateApplier.standardNames(mods.resolve(match.group(1)), standard)
                        && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    long time = Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis();
                    if (time <= now) times.put(path, time);
                }
            }
        } catch (IOException | RuntimeException ignored) {
            return;
        }
        if (times.size() <= BACKUP_LIMIT) return;
        List<Path> ordered = new ArrayList<>(times.keySet());
        ordered.sort(Comparator.comparingLong((Path p) -> times.get(p)).reversed());
        int kept = 0;
        long cutoff = Long.MIN_VALUE;
        for (Path path : ordered) {
            java.util.regex.Matcher match = ROLLBACK.matcher(path.getFileName().toString());
            if (!match.matches() || !track.equals(ModVersion.extractTrack(verifiedVersion(path, match.group(2))))) continue;
            if (++kept <= BACKUP_LIMIT) {
                cutoff = times.get(path);
            } else if (times.get(path) < cutoff) {
                try {
                    if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                            && Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis() == times.get(path))
                        Files.deleteIfExists(path);
                } catch (IOException | SecurityException ignored) {}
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
