package gtnhclienttweaks.update;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.codec.MiniJson;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
        if (jarFile == null || !Files.isRegularFile(jarFile)) return false;
        try {
            if (expectedSha256 != null && !expectedSha256.isEmpty()) {
                if (!Sha256.computeSha256(jarFile).equalsIgnoreCase(expectedSha256)) return false;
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
