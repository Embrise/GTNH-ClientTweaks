package gtnhclienttweaks.update;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Bounded HTTP transport. Only the manager publishes state to the client. */
final class UpdateHttp {
    private UpdateHttp() {}

    static final class HttpResult {
        final int code;
        final byte[] body;
        HttpResult(int code, byte[] body) { this.code = code; this.body = body; }
    }

    static HttpResult manifest(String url, String currentVersion) throws IOException {
        HttpURLConnection conn = openWithRedirects(url, currentVersion, 5000, 10000);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return new HttpResult(code, new byte[0]);
            try (InputStream in = conn.getInputStream()) {
                return new HttpResult(code, UpdateFiles.readStream(in, VersionRules.MAX_MANIFEST_BYTES));
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String rawUrl, String currentVersion, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String current = rawUrl;
        String userAgent = "GTNH-ClientTweaks/" + currentVersion.split("[+]", 2)[0];
        for (int i = 0; i <= 5; i++) {
            if (!UpdateFeed.acceptsUrl(current)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.unsupportedProtocol", current));
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("User-Agent", userAgent);
            boolean handoff = false;
            try {
                int code = conn.getResponseCode();
                if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308) {
                    handoff = true;
                    return conn;
                }
                String location = conn.getHeaderField("Location");
                if (location == null || location.trim().isEmpty())
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.missingRedirect"));
                current = new URL(conn.getURL(), location.trim()).toString();
            } finally {
                if (!handoff) conn.disconnect();
            }
        }
        throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.tooManyRedirects"));
    }

    static void download(UpdateOffer m, String currentVersion, OutputStream out, Progress progress) throws IOException {
        HttpURLConnection conn = openWithRedirects(m.downloadUrl, currentVersion, 5000, 15000);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.downloadHttpError", code));
            long contentLen = conn.getContentLengthLong();
            if (contentLen > VersionRules.MAX_DOWNLOAD_BYTES) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.tooLarge"));
            long received = 0;
            progress.accept(0, m.size);

            MessageDigest md = Sha256.sha256Digest();
            byte[] buf = new byte[8192];
            try (InputStream in = conn.getInputStream()) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    received += n;
                    if (received > m.size) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.tooLargeLimit"));
                    progress.accept(received, m.size);
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            if (received != m.size)
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));
            if (!Sha256.toHex(md.digest()).equalsIgnoreCase(m.sha256)) {
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.shaMismatch"));
            }
        } finally {
            conn.disconnect();
        }
    }

    interface Progress {
        void accept(long received, long length);
    }
}
