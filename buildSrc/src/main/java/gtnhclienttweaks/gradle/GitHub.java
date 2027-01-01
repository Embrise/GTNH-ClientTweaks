package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import java.io.File;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Public reads shared by the local Gradle tasks and the release job. */
final class GitHub {
    static final String REPOSITORY = "Embrise/GTNH-ClientTweaks";
    private static final String HOST = "github.com";
    private static final int READ_RETRIES = 3;
    static final String WEB = "https://" + HOST + "/" + REPOSITORY;
    static final String API = "https://api." + HOST + "/repos/" + REPOSITORY;
    static final List<String> PUSH_URLS = List.of(WEB, "git@" + HOST + ":" + REPOSITORY, "ssh://git@" + HOST + "/" + REPOSITORY);
    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(10)).build();

    static List<String> refs(File directory, String... patterns) throws IOException, InterruptedException {
        ProcessBuilder git = new ProcessBuilder("git", "-c", "credential.helper=", "-c", "http.extraHeader=",
            "-c", "http.https://github.com/.extraHeader=", "-c", "http.lowSpeedLimit=1", "-c", "http.lowSpeedTime=30",
            "ls-remote", WEB + ".git").directory(directory).redirectError(ProcessBuilder.Redirect.DISCARD);
        git.command().addAll(List.of(patterns));
        git.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = git.start();
        try (var output = process.inputReader(StandardCharsets.UTF_8)) {
            List<String> refs = output.lines().toList();
            if (process.waitFor() != 0) throw new IOException("Cannot read public refs from " + WEB);
            return refs;
        } finally {
            process.destroy();
        }
    }

    static byte[] download(String url, int limit) throws IOException, InterruptedException {
        if (!url.startsWith("https://")) throw new IOException("Expected HTTPS");
        return get(URI.create(url), limit, READ_RETRIES);
    }

    // Retry only public GETs. A broken stream must never be combined with the next response.
    static byte[] get(URI url, int limit, int retries) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(60)).build();
        for (int attempt = 0; ; attempt++) {
            if (attempt > 0) Thread.sleep(1000L << (attempt - 1));
            int status;
            byte[] data;
            try {
                var response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
                status = response.statusCode();
                try (var in = response.body()) {
                    data = status == 200 ? in.readNBytes(limit + 1) : null;
                }
            } catch (IOException error) {
                if (attempt >= retries) throw error;
                continue;
            }
            if (data != null) {
                if (data.length > limit) throw new ProtocolException("Oversize download: " + url);
                return data;
            }
            String message = "HTTP " + status + " from " + url;
            if (!List.of(404, 502, 503, 504).contains(status)) throw new ProtocolException(message);
            if (attempt >= retries) throw new IOException(message);
        }
    }

    static Map<String, Object> read(String path) throws IOException, InterruptedException {
        return read(path, READ_RETRIES);
    }

    private static Map<String, Object> read(String path, int retries) throws IOException, InterruptedException {
        byte[] bytes = get(URI.create(API + path), VersionRules.MAX_MANIFEST_BYTES, retries);
        return MiniJson.asObject(MiniJson.parseMetadata(new String(bytes, StandardCharsets.UTF_8)));
    }

    static Map<String, Object> runFor(Map<String, Object> response, String head, String branch) {
        for (Object row : MiniJson.asArray(response.get("workflow_runs"))) {
            var run = MiniJson.asObject(row);
            if (head.equals(run.get("head_sha")) && branch.equals(run.get("head_branch"))
                    && "push".equals(run.get("event"))) return run;
        }
        return Map.of();
    }

    static boolean passed(Map<String, Object> run, String link) throws IOException {
        if (!"completed".equals(run.get("status"))) return false;
        if ("success".equals(run.get("conclusion"))) return true;
        throw new IOException("Check the original run and rerun failed jobs: " + link);
    }

    static long workflow(String head, String branch, String name, boolean wait) throws IOException, InterruptedException {
        String path = "/actions/workflows/" + name + ".yml";
        String link = WEB + path;
        for (int attempt = 0; ; attempt++) {
            if (attempt > 0) Thread.sleep(10000);
            Map<String, Object> run;
            try {
                // A waiting caller already retries on the next poll.
                run = runFor(read(path + "/runs?event=push&head_sha=" + head, wait ? 0 : READ_RETRIES), head, branch);
            } catch (IOException error) {
                if (!wait || attempt >= 24 || error instanceof ProtocolException) throw error;
                System.out.println("Retrying workflow lookup: " + link);
                continue;
            }
            String current = run.get("html_url") instanceof String url ? url : link;
            if (passed(run, current)) return ((Number) run.get("id")).longValue();
            if (!wait || attempt >= 24 || (run.isEmpty() && attempt >= 4))
                throw new IOException("No completed verification for " + branch + ". Check " + current);
            if (attempt == 0 || !current.equals(link)) System.out.println("Waiting for " + branch + " " + current);
            link = current;
        }
    }
}
