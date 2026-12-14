package gtnhclienttweaks.update;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Pure stateless version comparison, checksum, URL/filename validation, and JAR inspection helpers.
 */
public final class UpdateVersion {
    private static final Pattern VERSION_PATTERN = Pattern.compile(
        "^(?:(\\d+\\.\\d+(?:\\.\\d+)?)-)?(\\d+)\\.(\\d+)\\.(\\d+)(?:-(beta|rc)([1-9]\\d*))?(?:-dev([1-9]\\d*))?$"
    );
    private static final Pattern SAFE_FILE_PATTERN = Pattern.compile("^GTNH-ClientTweaks-[A-Za-z0-9._-]+\\.jar$");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    private UpdateVersion() {}

    public static String extractTrack(String raw) {
        if (raw == null) return "";
        Matcher m = VERSION_PATTERN.matcher(raw.trim());
        if (!m.matches()) return "";
        String track = m.group(1);
        return track != null ? track : "";
    }

    public static String displayVersion(String raw) {
        String track = extractTrack(raw);
        return track.isEmpty() ? raw : raw.trim().substring(track.length() + 1);
    }

    public static int compareVersion(String a, String b) {
        int[] pa = parseSemVer(a);
        int[] pb = parseSemVer(b);
        if (pa != null && pb != null) {
            for (int i = 0; i < pa.length; i++) {
                if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
            }
            return 0;
        }
        return compareNumericVersion(a, b);
    }

    private static int[] parseSemVer(String raw) {
        if (raw == null) return null;
        Matcher m = VERSION_PATTERN.matcher(raw.trim());
        if (!m.matches()) return null;
        int major = Integer.parseInt(m.group(2));
        int minor = Integer.parseInt(m.group(3));
        int patch = Integer.parseInt(m.group(4));
        String stage = m.group(5);
        int rank = "beta".equals(stage) ? 1 : "rc".equals(stage) ? 2 : m.group(7) == null ? 3 : 0;
        int number = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
        int dev = m.group(7) == null ? Integer.MAX_VALUE : Integer.parseInt(m.group(7));
        return new int[]{major, minor, patch, rank, number, dev};
    }

    public static String stageName(String version) {
        Matcher m = VERSION_PATTERN.matcher(version);
        if (!m.matches()) return "";
        if (m.group(7) != null) return L10n.tr("gtnhclienttweaks.update.stage.dev");
        if ("beta".equals(m.group(5))) return L10n.tr("gtnhclienttweaks.update.stage.beta");
        if ("rc".equals(m.group(5))) return L10n.tr("gtnhclienttweaks.update.stage.rc");
        return L10n.tr("gtnhclienttweaks.update.stage.stable");
    }

    public static boolean isPrerelease(String version) {
        Matcher m = VERSION_PATTERN.matcher(version);
        return m.matches() && m.group(5) != null && m.group(7) == null;
    }

    public static boolean isStable(String version) {
        Matcher m = VERSION_PATTERN.matcher(version);
        return m.matches() && m.group(5) == null && m.group(7) == null;
    }

    public static int compareNumericVersion(String a, String b) {
        List<Integer> va = extractNumericParts(a);
        List<Integer> vb = extractNumericParts(b);
        int len = Math.max(va.size(), vb.size());
        for (int i = 0; i < len; i++) {
            int na = i < va.size() ? va.get(i).intValue() : 0;
            int nb = i < vb.size() ? vb.get(i).intValue() : 0;
            if (na != nb) return Integer.compare(na, nb);
        }
        return 0;
    }

    private static List<Integer> extractNumericParts(String raw) {
        if (raw == null) return Collections.emptyList();
        List<Integer> parts = new ArrayList<>();
        String trimmed = raw.trim();
        int i = 0;
        while (i < trimmed.length()) {
            int start = i;
            while (i < trimmed.length() && Character.isDigit(trimmed.charAt(i))) i++;
            if (i == start) break;
            try {
                parts.add(Integer.parseInt(trimmed.substring(start, i)));
            } catch (NumberFormatException e) {
                break;
            }
            if (i < trimmed.length() && trimmed.charAt(i) == '.') i++;
            else break;
        }
        return parts;
    }

    public static boolean isSafeJarName(String name) {
        return name != null && name.length() <= 128 && SAFE_FILE_PATTERN.matcher(name).matches() && !name.contains("..");
    }

    public static boolean isValidSha256(String sha256) {
        return sha256 != null && SHA256_PATTERN.matcher(sha256.trim()).matches();
    }

    public static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    public static boolean verifyJar(Path jarFile, String expectedVersion, String expectedSha256) {
        if (jarFile == null || !Files.isRegularFile(jarFile)) return false;
        try {
            if (expectedSha256 != null && !expectedSha256.isEmpty()) {
                if (!computeSha256(jarFile).equalsIgnoreCase(expectedSha256)) return false;
            }
            try (ZipFile zf = new ZipFile(jarFile.toFile(), StandardCharsets.UTF_8)) {
                ZipEntry entry = zf.getEntry("mcmod.info");
                if (entry == null) return false;
                try (InputStream in = zf.getInputStream(entry)) {
                    String text = new String(readStream(in, 64 * 1024L), StandardCharsets.UTF_8);
                    List<Object> arr = MiniJson.asArray(MiniJson.parse(text));
                    if (arr == null || arr.isEmpty()) return false;
                    Map<String, Object> info = MiniJson.asObject(arr.get(0));
                    if (info == null) return false;
                    return "gtnhclienttweaks".equals(MiniJson.asString(info.get("modid"), ""))
                        && (expectedVersion == null || expectedVersion.equals(MiniJson.asString(info.get("version"), "")));
                }
            }
        } catch (Exception e) {
            return false;
        }
    }

    public static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String computeSha256(Path file) throws IOException {
        MessageDigest md = sha256Digest();
        byte[] buf = new byte[8192];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
        }
        return toHex(md.digest());
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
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
