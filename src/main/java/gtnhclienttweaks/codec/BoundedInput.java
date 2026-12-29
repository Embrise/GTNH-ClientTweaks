package gtnhclienttweaks.codec;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Bounds in-memory native payloads; streaming copies use their own length verification. */
public final class BoundedInput {
    public static final int MAX_BYTES = 64 * 1024 * 1024;

    private BoundedInput() {}

    public static byte[] read(Path path) throws IOException {
        long length = Files.size(path);
        if (length < 0 || length > MAX_BYTES) throw tooLarge();
        try (InputStream in = Files.newInputStream(path)) {
            return read(in, length);
        }
    }

    public static byte[] read(InputStream in, long expected) throws IOException {
        if (expected < 0 || expected > MAX_BYTES) throw tooLarge();
        byte[] data = new byte[(int) expected];
        int offset = 0;
        while (offset < data.length) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            int n = in.read(data, offset, Math.min(8192, data.length - offset));
            if (n <= 0) throw new IOException("File length differs from its declared size");
            offset += n;
        }
        if (in.read() >= 0) throw new IOException("File length differs from its declared size");
        return data;
    }

    private static IOException tooLarge() { return new IOException("In-memory migration payload exceeds 64 MiB or has unknown size"); }
}
