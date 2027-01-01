package gtnhclienttweaks.gradle;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Run directly with the JDK in pre-push and CI, without loading the mod build. Never print matched data. */
public final class Privacy {
    private static final Pattern PRIVATE_FILE = Pattern.compile(
        "(?i)(?:^|/)(?:\\.env(?:\\..*)?|build\\.local\\.json|id_(?:rsa|ed25519)|"
        + "servers\\.dat.*|options.*\\.txt|(?:launcher_)?accounts.*\\.json|launcher_profiles.*\\.json|"
        + "usercache\\.json|server\\.properties|ops\\.json|whitelist\\.json|credentials\\.json|secrets\\.json|"
        + ".*\\.(?:key|pem|pfx|p12|jks|keystore|log(?:\\..*)?|mca|dat|jar|zip|7z|bundle))$"
        + "|^(?:config|clienttweaks|screenshots|journeymap|visualprospecting|TCNodeTracker)/"
        + "|(?:^|/)(?:test-client|\\.minecraft|saves|playerdata|logs|backups|journeymap/data|visualprospecting/client|"
        + "clienttweaks/(?:exports|restore-points)|gtnh-migration-(?:exports|backups)|crash-reports)/");

    private static final Map<String, Pattern> RULES = Map.of(
        "credential", Pattern.compile("gh[pousr]_[A-Za-z0-9]{30,}|github_pat_\\w{30,}|AKIA[A-Z0-9]{16}|sk-[\\w-]{24,}|"
            + "xox[baprs]-[\\w-]{15,}|-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----|"
            + "(?i:discord(?:app)?\\.com/api/webhooks/|bearer[ \\t]+[\\w.-]{15,}|"
            + "\\b(?:password|passwd|api[_-]?key|access[_-]?token|client[_-]?secret|secret|token)[\"']?[ \\t]*[:=][ \\t]*[\"']?[^\\s\"'<>]{8,})"),
        "local path", Pattern.compile("(?i)(?<![\\w.-])(?:[a-z]:[\\\\/]+(?:users|documents and settings|dev)[\\\\/]+|/(?:users|home|root)/[^/\\s]+/)"),
        "email", Pattern.compile("(?i)\\b[\\w.+-]++@(?!example\\.(?:com|org|invalid)\\b)[\\w.-]+\\.[a-z]{2,}"),
        "player ID", Pattern.compile("(?i)\\b(?!(?:1{8}-1{4}-41{3}-81{3}-1{12}|3{8}-3{4}-43{3}-83{3}-3{12})\\b)"
            + "[a-f0-9]{8}-[a-f0-9]{4}-[34][a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}\\b"),
        "server address", Pattern.compile("(?i)(?<![\\w.-])(?=[\\w.-]+:\\d{2,5}\\b)(?!(?:[\\w-]+\\.)*example\\.(?:com|net|org):)"
            + "(?:[\\w-]+\\.)+[a-z]{2,}:\\d{2,5}\\b|(?<![\\d.])(?!(?:127\\.|192\\.0\\.2\\.|198\\.51\\.100\\.|203\\.0\\.113\\.|0\\.0\\.0\\.0:))"
            + "(?:\\d{1,3}\\.){3}\\d{1,3}:\\d{2,5}\\b"),
        "private IP", Pattern.compile("(?<![\\d.])(?:10\\.\\d{1,3}|192\\.168|172\\.(?:1[6-9]|2\\d|3[01]))(?:\\.\\d{1,3}){2}(?![\\d.])")
    );

    static void check(String text, String location) {
        for (var rule : RULES.entrySet()) {
            if (rule.getKey().equals("email") && !text.contains("@")) continue;
            if (rule.getKey().equals("server address") && !text.contains(":")) continue;
            var match = rule.getValue().matcher(text);
            if (match.find()) {
                long line = 1 + text.substring(0, match.start()).chars().filter(c -> c == '\n').count();
                throw new IllegalArgumentException("Privacy check blocked " + location + ", line " + line + " (" + rule.getKey() + ").");
            }
        }
    }

    private static Process start(List<String> args) throws IOException {
        var command = new ArrayList<>(List.of("git", "--no-replace-objects"));
        command.addAll(args);
        return new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }

    private static String git(String... args) throws Exception {
        Process process = start(List.of(args));
        byte[] output = process.getInputStream().readAllBytes();
        if (process.waitFor() != 0) throw new IOException();
        return new String(output, StandardCharsets.UTF_8);
    }

    private record ObjectData(String type, byte[] bytes) {
        String text() {
            boolean wide = bytes.length >= 2 && (bytes[0] == -1 && bytes[1] == -2 || bytes[0] == -2 && bytes[1] == -1);
            if (!wide) for (byte b : bytes) if (b == 0) return "";
            return new String(bytes, wide ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8);
        }
    }

    private static ObjectData read(Process batch, String oid) throws IOException {
        var out = batch.getOutputStream();
        out.write((oid + "\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        var in = batch.getInputStream();
        var header = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) throw new EOFException();
            header.append((char) c);
        }
        String[] fields = header.toString().split(" ");
        if (fields.length != 3 || !fields[0].equals(oid)) throw new IOException();
        byte[] data = in.readNBytes(Integer.parseInt(fields[2]));
        if (in.read() != '\n') throw new IOException();
        return new ObjectData(fields[1], data);
    }

    private static String commit(Process batch, String oid) throws IOException {
        ObjectData obj = read(batch, oid);
        while (obj.type.equals("tag")) {
            String[] parts = obj.text().split("\n\n", 2);
            String[] header = parts[0].split("\n");
            check(header[2], "tag name");
            check(parts[1], "tag message");
            oid = header[0].substring("object ".length());
            obj = read(batch, oid);
        }
        if (!obj.type.equals("commit")) throw new IOException();
        return oid;
    }

    private static void scan(Process batch, String base, String tip, boolean knownRemote) throws Exception {
        String head = commit(batch, tip);
        if (!git("rev-parse", "--is-shallow-repository").strip().equals("false")) throw new IOException();
        var args = new ArrayList<>(List.of("log", "--root", "--diff-merges=first-parent", "--no-renames",
            "--no-abbrev", "--no-notes", "--format=%H%x00%B", "--raw", "-z", head));
        if (!base.matches("0+")) args.add("^" + base);
        else if (knownRemote) args.addAll(List.of("--not", "--remotes=origin"));
        args.add("--");
        String log = git(args.toArray(String[]::new));
        if (log.isEmpty()) return;
        String[] rows = log.split("\0", -1);
        Set<String> seen = new HashSet<>();
        String id = "";
        for (int i = 0; i < rows.length - 1; i += 2) {
            String header = rows[i].stripLeading(), value = rows[i + 1];
            if (!header.startsWith(":")) {
                id = header.substring(0, 10);
                check(value, id + " commit message");
                continue;
            }
            String[] fields = header.split(" ");
            if (fields[4].equals("D")) continue;
            check(value, id + " path");
            if (PRIVATE_FILE.matcher(value).find() && !value.equals("gradle/wrapper/gradle-wrapper.jar"))
                throw new IllegalArgumentException("Privacy check blocked " + id + " (private file).");
            String oid = fields[3];
            if (fields[1].equals("160000") || !seen.add(oid)) continue;
            ObjectData obj = read(batch, oid);
            if (!obj.type.equals("blob")) throw new IOException();
            check(obj.text(), id + " blob " + oid.substring(0, 10));
        }
    }

    public static void main(String[] args) {
        try {
            Process batch = start(List.of("cat-file", "--batch"));
            try (var requests = batch.getOutputStream()) {
                if (args[0].equals("--pre-push")) {
                    var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                    for (String row; (row = input.readLine()) != null;) {
                        String[] ref = row.split(" ");
                        if (ref[1].matches("0+")) continue;
                        check(ref[2], "ref name");
                        scan(batch, ref[3], ref[1], args[1].equals("origin"));
                    }
                } else {
                    String tip = git("rev-parse", "--verify", "--end-of-options", args[1]).strip();
                    scan(batch, args[0], tip, args[1].startsWith("refs/tags/"));
                }
            }
            if (batch.waitFor() != 0) throw new IOException();
        } catch (IllegalArgumentException blocked) {
            System.err.println(blocked.getMessage());
            System.exit(1);
        } catch (Exception failure) {
            System.err.println("Privacy check could not read the complete outgoing history.");
            System.exit(1);
        }
    }
}
