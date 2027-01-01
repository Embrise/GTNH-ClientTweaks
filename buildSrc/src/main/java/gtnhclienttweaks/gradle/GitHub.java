package gtnhclienttweaks.gradle;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.VersionRules;
import java.io.File;
import java.io.IOException;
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
    static final String WEB = "https://" + HOST + "/" + REPOSITORY;
    static final String API = "https://api." + HOST + "/repos/" + REPOSITORY;
    static final List<String> PUSH_URLS = List.of(WEB, "git@" + HOST + ":" + REPOSITORY, "ssh://git@" + HOST + "/" + REPOSITORY);
    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(10)).build();

    static List<String> refs(File directory, String... options) throws IOException, InterruptedException {
        ProcessBuilder git = new ProcessBuilder("git", "-c", "credential.helper=", "-c", "http.extraHeader=",
            "-c", "http.https://github.com/.extraHeader=", "-c", "http.lowSpeedLimit=1", "-c", "http.lowSpeedTime=30",
            "ls-remote").directory(directory).redirectError(ProcessBuilder.Redirect.DISCARD);
        git.command().addAll(List.of(options));
        git.command().add(WEB + ".git");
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
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).build();
        for (int attempt = 0; ; attempt++) {
            var response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var in = response.body()) {
                if (response.statusCode() == 200) {
                    byte[] data = in.readNBytes(limit + 1);
                    if (data.length > limit) throw new IOException("Oversize download: " + url);
                    return data;
                }
                if (attempt == 3 || !List.of(404, 502, 503, 504).contains(response.statusCode()))
                    throw new IOException("HTTP " + response.statusCode() + " from " + url);
            }
            Thread.sleep(1000L << attempt);
        }
    }

    static Map<String, Object> read(String path) throws IOException, InterruptedException {
        byte[] bytes = download(API + path, VersionRules.MAX_MANIFEST_BYTES);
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

    static void workflow(String head, String branch, String name, boolean wait) throws IOException, InterruptedException {
        String path = "/actions/workflows/" + name + ".yml";
        for (int attempt = 0; ; attempt++) {
            Map<String, Object> run;
            try {
                run = runFor(read(path + "/runs?event=push&head_sha=" + head), head, branch);
            } catch (IOException error) {
                if (!wait || attempt >= 24) throw error;
                Thread.sleep(10000);
                continue;
            }
            Object link = run.getOrDefault("html_url", WEB + path);
            if ("completed".equals(run.get("status"))) {
                if ("success".equals(run.get("conclusion"))) return;
                throw new IOException("Check the original run and rerun failed jobs: " + link);
            }
            if (!wait || attempt >= 24 || (run.isEmpty() && attempt >= 4))
                throw new IOException("No completed verification for " + branch + ". Check " + link);
            if (attempt == 0) System.out.println("Waiting for " + branch + " " + link);
            Thread.sleep(10000);
        }
    }
}
