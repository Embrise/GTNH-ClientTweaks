package gtnhclienttweaks;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.management.ManagementFactory;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraft.client.Minecraft;

/**
 * Checks GitHub Pages update.json, verifies mod compatibility, downloads & verifies release JARs
 * into a non-.jar .pending file, and coordinates UpdateApplier on exit.
 */
public final class UpdateManager {
    public static final String MANIFEST_URL = "https://embrise.github.io/GTNH-ClientTweaks/update.json";
    public static final String FALLBACK_RELEASE_URL = "https://github.com/Embrise/GTNH-ClientTweaks/releases/latest";
    public static final String TMP_NAME = ".gtnh-clienttweaks-update.tmp";
    public static final String SIDECAR_NAME = ".gtnh-clienttweaks-pending.properties";
    private static final long MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L;
    private static final Pattern VERSION_PATTERN = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)(?:-dev(\\d+))?$");
    private static final Pattern SAFE_FILE_PATTERN = Pattern.compile("^GTNH-ClientTweaks-[A-Za-z0-9._-]+\\.jar$");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    public enum State {
        IDLE,
        CHECKING,
        UP_TO_DATE,
        NO_MANIFEST,
        UPDATE_AVAILABLE,
        INCOMPATIBLE_UPDATE,
        DOWNLOADING,
        READY_TO_APPLY,
        ERROR
    }

    public static final class UpdateManifest {
        public final String version;
        public final String releaseUrl;
        public final String downloadUrl;
        public final String fileName;
        public final String sha256;
        public final long size;
        public final String gtnhRange;
        public final String summary;
        public final Map<String, String[]> requiredMods;

        public UpdateManifest(
            String version,
            String releaseUrl,
            String downloadUrl,
            String fileName,
            String sha256,
            long size,
            String gtnhRange,
            String summary,
            Map<String, String[]> requiredMods
        ) {
            this.version = version;
            this.releaseUrl = releaseUrl;
            this.downloadUrl = downloadUrl;
            this.fileName = fileName;
            this.sha256 = sha256;
            this.size = size;
            this.gtnhRange = gtnhRange;
            this.summary = summary;
            this.requiredMods = requiredMods;
        }
    }

    private static final AtomicBoolean applierLaunched = new AtomicBoolean(false);
    private static volatile boolean shutdownHookRegistered = false;

    private static volatile State state = State.IDLE;
    private static volatile UpdateManifest latestManifest;
    private static volatile String statusDetail = "";
    private static volatile String incompatibilityReason = "";
    private static volatile long downloadedBytes = 0L;
    private static volatile long totalBytes = 0L;

    private static volatile Path activeModsDir;
    private static volatile Path activeRunningJar;
    private static volatile String currentVersion = BuildVersion.VALUE;
    private static volatile Map<String, String> installedModsSnapshot = Collections.emptyMap();

    private static volatile Path pendingJarPath;
    private static volatile String pendingVersion = "";
    private static volatile String pendingSha256 = "";
    private static volatile String pendingReleaseUrl = FALLBACK_RELEASE_URL;

    private UpdateManager() {}

    public static State getState() { return state; }
    public static UpdateManifest getLatestManifest() { return latestManifest; }
    public static String getStatusDetail() { return statusDetail; }
    public static String getIncompatibilityReason() { return incompatibilityReason; }
    public static long getDownloadedBytes() { return downloadedBytes; }
    public static long getTotalBytes() { return totalBytes; }
    public static Path getActiveRunningJar() { return activeRunningJar; }
    public static String getPendingVersion() { return pendingVersion; }

    public static String getEffectiveTargetVersion() {
        if (state == State.READY_TO_APPLY && !pendingVersion.isEmpty()) return pendingVersion;
        return latestManifest != null ? latestManifest.version : "";
    }

    public static String getEffectiveReleaseUrl() {
        if (state == State.READY_TO_APPLY && pendingReleaseUrl != null && !pendingReleaseUrl.isEmpty()) {
            return pendingReleaseUrl;
        }
        if (latestManifest != null && latestManifest.releaseUrl != null && !latestManifest.releaseUrl.isEmpty()) {
            return latestManifest.releaseUrl;
        }
        return FALLBACK_RELEASE_URL;
    }

    public static void initClient() {
        Path runningJar = locateRunningJar();
        Path modsDir = null;
        if (runningJar != null && runningJar.getParent() != null) {
            modsDir = runningJar.getParent();
        } else {
            try {
                Minecraft mc = Minecraft.func_71410_x();
                if (mc != null && mc.field_71412_D != null) {
                    modsDir = mc.field_71412_D.toPath().toAbsolutePath().normalize().resolve("mods");
                }
            } catch (RuntimeException ignored) {
            }
        }
        Map<String, String> mods = loadInstalledModVersions();
        initializeOnStartup(modsDir, runningJar, BuildVersion.VALUE, mods);

        boolean autoCheck = true;
        try {
            autoCheck = ConfigStore.checkUpdatesEnabled(ConfigStore.load());
        } catch (IOException | IllegalArgumentException ignored) {
        }
        if (autoCheck && state != State.READY_TO_APPLY) {
            checkAsync(false);
        }
    }

    static void initializeOnStartup(
        Path modsDir,
        Path runningJar,
        String curVer,
        Map<String, String> installedMods
    ) {
        activeModsDir = modsDir != null ? modsDir.toAbsolutePath().normalize() : null;
        activeRunningJar = runningJar != null ? runningJar.toAbsolutePath().normalize() : null;
        currentVersion = curVer != null ? curVer : BuildVersion.VALUE;
        installedModsSnapshot = installedMods != null ? installedMods : Collections.<String, String>emptyMap();

        applierLaunched.set(false);
        latestManifest = null;
        incompatibilityReason = "";
        downloadedBytes = 0L;
        totalBytes = 0L;
        pendingJarPath = null;
        pendingVersion = "";
        pendingSha256 = "";
        pendingReleaseUrl = FALLBACK_RELEASE_URL;
        state = State.IDLE;
        statusDetail = "";

        if (activeModsDir == null || !Files.isDirectory(activeModsDir)) {
            return;
        }

        try {
            Files.deleteIfExists(activeModsDir.resolve(TMP_NAME));
        } catch (IOException ignored) {
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(activeModsDir, "GTNH-ClientTweaks-*.jar.old")) {
            for (Path old : ds) {
                try { Files.deleteIfExists(old); } catch (IOException ignored) {}
            }
        } catch (IOException ignored) {
        }

        Path sidecar = activeModsDir.resolve(SIDECAR_NAME);
        if (!Files.isRegularFile(sidecar)) {
            return;
        }

        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(sidecar, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException | IllegalArgumentException e) {
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
            return;
        }

        String pVer = p.getProperty("version", "").trim();
        String pFile = p.getProperty("fileName", "").trim();
        String pSha = p.getProperty("sha256", "").trim();
        String pUrl = p.getProperty("releaseUrl", FALLBACK_RELEASE_URL).trim();

        if (pVer.isEmpty() || !isSafeJarName(pFile) || !SHA256_PATTERN.matcher(pSha).matches()) {
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
            return;
        }

        Path pending = activeModsDir.resolve(pFile + ".pending");
        if (compareVersion(pVer, currentVersion) <= 0) {
            try { Files.deleteIfExists(pending); } catch (IOException ignored) {}
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
            return;
        }

        if (Files.isRegularFile(pending) && verifyJar(pending, pVer, pSha)) {
            pendingJarPath = pending;
            pendingVersion = pVer;
            pendingSha256 = pSha.toLowerCase(Locale.ROOT);
            pendingReleaseUrl = pUrl.isEmpty() ? FALLBACK_RELEASE_URL : pUrl;
            state = State.READY_TO_APPLY;
            statusDetail = "新版本 v" + pVer + " 已就绪，退出游戏后将自动完成替换";
            ensureShutdownHook();
        } else {
            try { Files.deleteIfExists(pending); } catch (IOException ignored) {}
            try { Files.deleteIfExists(sidecar); } catch (IOException ignored) {}
        }
    }

    public static void checkAsync(final boolean manual) {
        if (state == State.DOWNLOADING || state == State.READY_TO_APPLY) return;
        if (!manual && state == State.CHECKING) return;
        Thread t = new Thread(() -> checkSync(MANIFEST_URL, currentVersion, installedModsSnapshot, manual), "GTNH-Update-Checker");
        t.setDaemon(true);
        t.start();
    }

    static void checkSync(
        String manifestUrl,
        String curVer,
        Map<String, String> installedMods,
        boolean manual
    ) {
        if (state == State.DOWNLOADING || state == State.READY_TO_APPLY) return;
        if (!manual && state == State.CHECKING) return;
        state = State.CHECKING;
        statusDetail = "正在检查更新...";
        incompatibilityReason = "";

        try {
            HttpResult res = fetchUrl(manifestUrl, 5000, 10000, 2 * 1024 * 1024L);
            if (res.code == 404) {
                state = State.NO_MANIFEST;
                statusDetail = manual ? "线上尚未发布更新清单 (404)" : "";
                return;
            }
            if (res.code < 200 || res.code >= 300) {
                state = State.ERROR;
                statusDetail = "检查更新失败 (HTTP " + res.code + ")";
                return;
            }
            UpdateManifest m = parseManifest(new String(res.body, StandardCharsets.UTF_8));
            latestManifest = m;
            if (compareVersion(m.version, curVer) <= 0) {
                state = State.UP_TO_DATE;
                statusDetail = "当前已是最新版本 (v" + curVer + ")";
                return;
            }
            String incompat = checkCompatibility(m, installedMods);
            if (incompat != null) {
                incompatibilityReason = incompat;
                state = State.INCOMPATIBLE_UPDATE;
                statusDetail = incompat;
                return;
            }
            state = State.UPDATE_AVAILABLE;
            statusDetail = "发现新版本 v" + m.version;
        } catch (Exception e) {
            state = State.ERROR;
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            statusDetail = "检查更新失败: " + msg;
        }
    }

    public static void downloadAsync() {
        final UpdateManifest m = latestManifest;
        if (m == null || state != State.UPDATE_AVAILABLE) return;
        Thread t = new Thread(() -> {
            try {
                downloadSync(m, activeModsDir, activeRunningJar);
            } catch (Exception e) {
                state = State.ERROR;
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                statusDetail = "下载失败: " + msg;
            }
        }, "GTNH-Update-Downloader");
        t.setDaemon(true);
        t.start();
    }

    static void downloadSync(UpdateManifest m, Path modsDir, Path runningJar) throws IOException {
        if (m == null) throw new IllegalArgumentException("没有可下载的更新清单");
        if (modsDir == null) throw new IOException("无法确定 mods 目录");
        if (!isSafeJarName(m.fileName)) throw new IOException("非法更新文件名: " + m.fileName);
        if (m.sha256 == null || !SHA256_PATTERN.matcher(m.sha256).matches()) {
            throw new IOException("更新清单缺少有效的 SHA-256 校验值");
        }
        if (!isHttpUrl(m.downloadUrl)) {
            throw new IOException("非法下载地址协议");
        }

        Files.createDirectories(modsDir);
        Path tmp = modsDir.resolve(TMP_NAME);
        Files.deleteIfExists(tmp);

        state = State.DOWNLOADING;
        downloadedBytes = 0L;
        totalBytes = Math.max(0L, m.size);
        statusDetail = "正在下载 v" + m.version + "...";

        boolean success = false;
        try {
            HttpURLConnection conn = openWithRedirects(m.downloadUrl, 5000, 15000);
            try {
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("下载服务器返回 HTTP " + code);
                }
                long contentLen = conn.getContentLengthLong();
                if (contentLen > MAX_DOWNLOAD_BYTES) {
                    throw new IOException("更新文件大小超出安全上限");
                }
                if (contentLen > 0L && totalBytes <= 0L) {
                    totalBytes = contentLen;
                }

                MessageDigest md = sha256Digest();
                byte[] buf = new byte[8192];
                try (InputStream in = conn.getInputStream();
                     OutputStream out = Files.newOutputStream(tmp)) {
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        downloadedBytes += n;
                        if (downloadedBytes > MAX_DOWNLOAD_BYTES) {
                            throw new IOException("下载内容超出 20MB 安全上限");
                        }
                        md.update(buf, 0, n);
                        out.write(buf, 0, n);
                    }
                }
                String actualSha = toHex(md.digest());
                if (!actualSha.equalsIgnoreCase(m.sha256)) {
                    throw new IOException("SHA-256 校验失败");
                }
                if (!verifyJar(tmp, m.version, m.sha256)) {
                    throw new IOException("更新包完整性或 mcmod.info 校验失败");
                }
            } finally {
                conn.disconnect();
            }

            Path pending = modsDir.resolve(m.fileName + ".pending");
            Files.move(tmp, pending, StandardCopyOption.REPLACE_EXISTING);

            Path sidecar = modsDir.resolve(SIDECAR_NAME);
            Properties sidecarProps = new Properties();
            sidecarProps.setProperty("version", m.version);
            sidecarProps.setProperty("fileName", m.fileName);
            sidecarProps.setProperty("sha256", m.sha256.toLowerCase(Locale.ROOT));
            sidecarProps.setProperty("releaseUrl", m.releaseUrl != null ? m.releaseUrl : FALLBACK_RELEASE_URL);
            writePropertiesAtomic(sidecar, sidecarProps);

            if (runningJar != null) {
                activeRunningJar = runningJar.toAbsolutePath().normalize();
            }
            pendingJarPath = pending;
            pendingVersion = m.version;
            pendingSha256 = m.sha256.toLowerCase(Locale.ROOT);
            pendingReleaseUrl = m.releaseUrl != null && !m.releaseUrl.isEmpty() ? m.releaseUrl : FALLBACK_RELEASE_URL;
            ensureShutdownHook();
            state = State.READY_TO_APPLY;
            statusDetail = "v" + m.version + " 已校验就绪，退出游戏后将自动完成替换";
            success = true;
        } finally {
            if (!success) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            }
        }
    }

    public static boolean launchApplierOnce() {
        if (state != State.READY_TO_APPLY || pendingJarPath == null || !Files.isRegularFile(pendingJarPath)) {
            return false;
        }
        if (activeModsDir == null) return false;
        if (!applierLaunched.compareAndSet(false, true)) {
            return true;
        }
        try {
            Path tempDir = extractApplierToTemp();
            String javaBin = resolveJavaExecutable();
            long pid = currentPid();
            String pendName = pendingJarPath.getFileName().toString();
            String finalName = pendName.endsWith(".pending")
                ? pendName.substring(0, pendName.length() - ".pending".length())
                : pendName;
            Path newJar = activeModsDir.resolve(finalName);
            Path oldJar = activeRunningJar != null ? activeRunningJar : newJar;
            Path sidecar = activeModsDir.resolve(SIDECAR_NAME);

            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);
            cmd.add("-cp");
            cmd.add(tempDir.toString());
            cmd.add("gtnhclienttweaks.UpdateApplier");
            cmd.add(Long.toString(pid));
            cmd.add(oldJar.toString());
            cmd.add(pendingJarPath.toString());
            cmd.add(newJar.toString());
            cmd.add(pendingSha256);
            cmd.add(sidecar.toString());
            cmd.add(tempDir.toString());
            new ProcessBuilder(cmd).start();
            return true;
        } catch (IOException e) {
            applierLaunched.set(false);
            statusDetail = "启动更新程序失败: " + e.getMessage();
            return false;
        }
    }

    public static boolean applyAndShutdownMinecraft() {
        if (!launchApplierOnce()) return false;
        Minecraft.func_71410_x().func_71400_g();
        return true;
    }

    static Path extractApplierToTemp() throws IOException {
        Path tempDir = Files.createTempDirectory("gtnh-ct-updater");
        Path pkgDir = tempDir.resolve("gtnhclienttweaks");
        Files.createDirectories(pkgDir);
        try (InputStream in = UpdateManager.class.getResourceAsStream("/gtnhclienttweaks/UpdateApplier.class")) {
            if (in == null) {
                throw new IOException("缺少 UpdateApplier.class 资源");
            }
            Files.copy(in, pkgDir.resolve("UpdateApplier.class"), StandardCopyOption.REPLACE_EXISTING);
        }
        return tempDir;
    }

    private static void ensureShutdownHook() {
        if (shutdownHookRegistered) return;
        synchronized (UpdateManager.class) {
            if (shutdownHookRegistered) return;
            shutdownHookRegistered = true;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> launchApplierOnce(), "GTNH-Update-ShutdownHook"));
        }
    }

    static UpdateManifest parseManifest(String jsonText) throws IOException {
        Object parsed;
        try {
            parsed = MiniJson.parse(jsonText);
        } catch (RuntimeException e) {
            throw new IOException("更新清单 JSON 解析失败", e);
        }
        Map<String, Object> root = MiniJson.asObject(parsed);
        if (root == null) throw new IOException("更新清单根节点必须是对象");
        String version = MiniJson.asString(root.get("version"), "").trim();
        String releaseUrl = MiniJson.asString(root.get("releaseUrl"), FALLBACK_RELEASE_URL).trim();
        String downloadUrl = MiniJson.asString(root.get("downloadUrl"), "").trim();
        String fileName = MiniJson.asString(root.get("fileName"), "").trim();
        String sha256 = MiniJson.asString(root.get("sha256"), "").trim();
        long size = root.get("size") instanceof Number ? ((Number) root.get("size")).longValue() : 0L;
        String gtnhRange = MiniJson.asString(root.get("gtnhRange"), "").trim();
        String summary = MiniJson.asString(root.get("summary"), "").trim();
        if (version.isEmpty() || downloadUrl.isEmpty() || fileName.isEmpty() || sha256.isEmpty()) {
            throw new IOException("更新清单缺少必填字段");
        }

        Map<String, String[]> reqMods = new LinkedHashMap<>();
        Map<String, Object> rawMods = MiniJson.asObject(root.get("requiredMods"));
        if (rawMods != null) {
            for (Map.Entry<String, Object> e : rawMods.entrySet()) {
                Map<String, Object> bounds = MiniJson.asObject(e.getValue());
                if (bounds == null) continue;
                String min = MiniJson.asString(bounds.get("min"), "").trim();
                String max = MiniJson.asString(bounds.get("max"), "").trim();
                reqMods.put(e.getKey(), new String[]{min, max});
            }
        }
        return new UpdateManifest(version, releaseUrl, downloadUrl, fileName, sha256, size, gtnhRange, summary, reqMods);
    }

    public static int compareVersion(String a, String b) {
        int[] pa = parseSemVer(a);
        int[] pb = parseSemVer(b);
        if (pa != null && pb != null) {
            for (int i = 0; i < 4; i++) {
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
        int major = Integer.parseInt(m.group(1));
        int minor = Integer.parseInt(m.group(2));
        int patch = Integer.parseInt(m.group(3));
        int dev = m.group(4) != null ? Integer.parseInt(m.group(4)) : Integer.MAX_VALUE;
        return new int[]{major, minor, patch, dev};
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
            while (i < trimmed.length() && Character.isDigit(trimmed.charAt(i))) {
                i++;
            }
            if (i == start) break;
            try {
                parts.add(Integer.parseInt(trimmed.substring(start, i)));
            } catch (NumberFormatException e) {
                break;
            }
            if (i < trimmed.length() && trimmed.charAt(i) == '.') {
                i++;
            } else {
                break;
            }
        }
        return parts;
    }

    public static String checkCompatibility(UpdateManifest m, Map<String, String> installedMods) {
        if (m == null || m.requiredMods == null || m.requiredMods.isEmpty()) return null;
        Map<String, String> lowerLookup = new LinkedHashMap<>();
        if (installedMods != null) {
            for (Map.Entry<String, String> e : installedMods.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    lowerLookup.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
                }
            }
        }
        for (Map.Entry<String, String[]> e : m.requiredMods.entrySet()) {
            String modId = e.getKey();
            String[] bounds = e.getValue();
            String min = bounds != null && bounds.length > 0 ? bounds[0] : "";
            String max = bounds != null && bounds.length > 1 ? bounds[1] : "";
            String actual = lowerLookup.get(modId.toLowerCase(Locale.ROOT));
            if (actual == null || actual.isEmpty()) {
                return "当前整合包缺少依赖模组: " + modId;
            }
            if (!min.isEmpty() && compareNumericVersion(actual, min) < 0) {
                return "模组 " + modId + " 版本过低 (" + actual + "，需要 >= " + min + ")";
            }
            if (!max.isEmpty() && compareNumericVersion(actual, max) > 0) {
                return "模组 " + modId + " 版本过新 (" + actual + "，仅支持 <= " + max + ")";
            }
        }
        return null;
    }

    static boolean verifyJar(Path jarFile, String expectedVersion, String expectedSha256) {
        if (jarFile == null || !Files.isRegularFile(jarFile)) return false;
        try {
            if (expectedSha256 != null && !expectedSha256.isEmpty()) {
                String actualSha = computeSha256(jarFile);
                if (!actualSha.equalsIgnoreCase(expectedSha256)) return false;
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
                    String modid = MiniJson.asString(info.get("modid"), "");
                    String ver = MiniJson.asString(info.get("version"), "");
                    return "gtnhclienttweaks".equals(modid)
                        && (expectedVersion == null || expectedVersion.equals(ver));
                }
            }
        } catch (Exception e) {
            return false;
        }
    }

    static Path locateRunningJar() {
        try {
            URL url = Plugin.class.getProtectionDomain().getCodeSource().getLocation();
            if (url == null) return null;
            String s = url.toString();
            if (s.startsWith("jar:file:")) {
                int bang = s.indexOf("!/");
                s = bang > 0 ? s.substring(4, bang) : s.substring(4);
            }
            if (s.startsWith("file:")) {
                Path p = Paths.get(new URI(s)).toAbsolutePath().normalize();
                if (Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    return p;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Map<String, String> loadInstalledModVersions() {
        Map<String, String> map = new LinkedHashMap<>();
        try {
            Map<String, ModContainer> indexed = Loader.instance().getIndexedModList();
            if (indexed != null) {
                for (Map.Entry<String, ModContainer> e : indexed.entrySet()) {
                    if (e.getValue() != null) {
                        map.put(e.getKey(), e.getValue().getVersion());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return map;
    }

    private static final class HttpResult {
        final int code;
        final byte[] body;
        HttpResult(int code, byte[] body) {
            this.code = code;
            this.body = body;
        }
    }

    private static HttpResult fetchUrl(String url, int connectTimeoutMs, int readTimeoutMs, long maxBytes) throws IOException {
        HttpURLConnection conn = openWithRedirects(url, connectTimeoutMs, readTimeoutMs);
        try {
            int code = conn.getResponseCode();
            if (code == 404) return new HttpResult(404, new byte[0]);
            if (code < 200 || code >= 300) return new HttpResult(code, new byte[0]);
            try (InputStream in = conn.getInputStream()) {
                return new HttpResult(code, readStream(in, maxBytes));
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String rawUrl, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String current = rawUrl;
        for (int i = 0; i <= 5; i++) {
            if (!isHttpUrl(current)) throw new IOException("不支持的协议: " + current);
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("User-Agent", "GTNH-ClientTweaks/" + currentVersion);
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("重定向缺少 Location 头");
                }
                current = new URL(new URL(current), location.trim()).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("重定向次数过多");
    }

    private static boolean isHttpUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    private static boolean isSafeJarName(String name) {
        return name != null && name.length() <= 128 && SAFE_FILE_PATTERN.matcher(name).matches() && !name.contains("..");
    }

    private static byte[] readStream(InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0L;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > maxBytes) throw new IOException("响应内容超出长度限制");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void writePropertiesAtomic(Path target, Properties props) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, "gtnh-pending", ".tmp");
        try {
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                props.store(w, "GTNH-ClientTweaks pending update");
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static String resolveJavaExecutable() {
        String javaHome = System.getProperty("java.home");
        if (javaHome != null && !javaHome.isEmpty()) {
            Path bin = Paths.get(javaHome, "bin");
            for (String candidate : new String[]{"javaw.exe", "java.exe", "java"}) {
                Path p = bin.resolve(candidate);
                if (Files.isRegularFile(p)) return p.toString();
            }
        }
        return "java";
    }

    private static long currentPid() {
        try {
            String runtimeName = ManagementFactory.getRuntimeMXBean().getName();
            int at = runtimeName.indexOf('@');
            if (at > 0) return Long.parseLong(runtimeName.substring(0, at));
        } catch (RuntimeException ignored) {
        }
        return -1L;
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String computeSha256(Path file) throws IOException {
        MessageDigest md = sha256Digest();
        byte[] buf = new byte[8192];
        try (InputStream in = Files.newInputStream(file)) {
            int n;
            while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
        }
        return toHex(md.digest());
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return sb.toString();
    }
}
