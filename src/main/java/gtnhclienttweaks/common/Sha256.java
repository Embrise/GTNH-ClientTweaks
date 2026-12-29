package gtnhclienttweaks.common;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

public final class Sha256 {
    private Sha256() {}

    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    public static boolean isValidSha256(String sha256) {
        return sha256 != null && SHA256_PATTERN.matcher(sha256.trim()).matches();
    }

    public static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String computeSha256(Path file) throws IOException {
        return toHex(digestFile(file));
    }

    public static byte[] digestFile(Path file) throws IOException {
        MessageDigest md = sha256Digest();
        byte[] buf = new byte[65536];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
        }
        return md.digest();
    }

    public static String toHex(byte[] bytes) {
        String digits = "0123456789abcdef";
        char[] hex = new char[bytes.length * 2];
        int offset = 0;
        for (byte b : bytes) {
            hex[offset++] = digits.charAt((b & 0xff) >>> 4);
            hex[offset++] = digits.charAt(b & 0xf);
        }
        return new String(hex);
    }
}
