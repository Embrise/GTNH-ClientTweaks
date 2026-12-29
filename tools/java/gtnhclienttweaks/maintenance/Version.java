package gtnhclienttweaks.maintenance;

import gtnhclienttweaks.common.VersionRules;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;


/** Strict maintainer identity layered over the product version grammar. */
public final class Version {
    private Version() {}
    public static void main(String[] args) {
        try { System.exit(run(Path.of("").toAbsolutePath().normalize(),args)); }
        catch(Exception failure) {
            System.err.println("Version resolution stopped: "+failure.getMessage());
            System.exit(1);
        }
    }
    static int run(Path root,String[] args) throws Exception {
        if((args.length!=1 && (args.length!=3 || !args[1].equals("--output"))) || !Set.of("candidate","internal").contains(args[0]))throw new IllegalArgumentException("version candidate|internal [--output file]");
        var metadata=Json.object(Json.array(Json.read(root.resolve("mcmod.info"))).get(0));
        String version=(String)metadata.get("version");
        if(parse(version,false)==null)throw new IllegalArgumentException("Invalid public source version");
        String resolved=args[0].equals("candidate")?version:internalVersion(version,root);
        if(args.length==1) System.out.println(resolved);
        else {
            Path output=Path.of(args[2]).toAbsolutePath().normalize();
            Path allowed=root.resolve("build/gradle/project/generated/identity/version.txt");
            if (!output.equals(allowed)) throw new IllegalArgumentException("Unexpected version output");
            Gradle.directory(output.getParent());
            if(Gradle.exists(output)) Gradle.plain(output,false);
            Files.writeString(output,resolved+"\n",StandardCharsets.UTF_8);
        }
        return 0;
    }
    public record Parsed(String track, String base, String channel, int[] order) {}
    public static Parsed parse(String value, boolean allowDev) {
        VersionRules.Parsed parsed = VersionRules.parse(value);
        if (parsed == null || parsed.track() == null || (!allowDev && parsed.channel().equals("dev"))) return null;
        return new Parsed(parsed.track(), parsed.base(), parsed.channel(), parsed.order());
    }
    public static String releaseTag(String version) {
        if (parse(version, false) == null) throw new IllegalArgumentException("Expected a non-dev version for release identity");
        return version.replaceFirst("-", "-v");
    }
    public static String releaseVersionFromTag(String tag) {
        String version;
        if (tag.startsWith("v")) version = tag.substring(1);
        else if (tag.contains("-v")) version = tag.replaceFirst("-v", "-");
        else return null;
        return parse(version, false) == null ? null : version;
    }
    static void requireGitRoot(Path root) throws Exception {
        Path marker=root.resolve(".git");
        // Git normally discovers an enclosing repository. A source export is
        // not a checkout and must never derive identity from that parent.
        if(!(Files.isDirectory(marker,LinkOption.NOFOLLOW_LINKS)||Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)))
            throw new IllegalArgumentException("This project root has no local Git repository");
        if(!Path.of(git(root,"rev-parse","--show-toplevel")).toRealPath().equals(root.toRealPath()))
            throw new IllegalArgumentException("Git repository root differs from the selected project root");
    }
    static void removeRepositoryOverrides(Map<String,String> environment) {
        environment.keySet().removeIf(key->Set.of("GIT_DIR","GIT_WORK_TREE","GIT_COMMON_DIR").contains(key.toUpperCase(Locale.ROOT)));
    }
    static String git(Path root, String... args) throws Exception {
        var command = new ArrayList<String>(); command.add("git"); command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).directory(root.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT);
        removeRepositoryOverrides(builder.environment());
        builder.environment().put("GIT_NO_LAZY_FETCH","1");
        builder.environment().put("GIT_TERMINAL_PROMPT","0");
        builder.environment().put("GIT_OPTIONAL_LOCKS","0");
        var process = builder.start();
        String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (process.waitFor() != 0) throw new IllegalStateException("Git version query failed: " + args[0]);
        return result;
    }
    private static String[] describe(Path root, Collection<String> tags) throws Exception {
        var args = new ArrayList<>(List.of("describe", "--tags", "--long", "--abbrev=7", "--candidates="+tags.size()));
        for (String tag : tags) args.addAll(List.of("--match", tag));
        args.add("HEAD");
        String value = git(root, args.toArray(String[]::new));
        int last = value.lastIndexOf('-'), previous = value.lastIndexOf('-', last-1);
        return new String[]{value.substring(0,previous), value.substring(previous+1,last), value.substring(last+1)};
    }
    public static String internalVersion(String version, Path root) throws Exception {
        Parsed source = parse(version,false);
        if (source == null) throw new IllegalArgumentException("Expected a public source version in mcmod.info");
        requireGitRoot(root);
        String track = source.track();
        if (!git(root,"rev-parse","--is-shallow-repository").equals("false")) throw new IllegalArgumentException("Internal builds require full Git history and release tags");
        var releases = new LinkedHashMap<String,String>();
        for (String tag : git(root,"tag","--merged=HEAD","--list","v"+track+"-*",track+"-v*").split("\\R")) {
            String base = releaseVersionFromTag(tag);
            if (base != null && parse(base,false).track().equals(track)) releases.put(tag,base);
        }
        if (releases.isEmpty()) throw new IllegalArgumentException("No reachable public release tag for " + track);
        String[] identity = describe(root,releases.keySet());
        String base = releases.get(identity[0]);
        String prefix = releaseTag(base)+"+stage";
        var stages = new ArrayList<String>();
        for (String tag : git(root,"tag","--merged=HEAD","--contains="+identity[0],"--list",prefix+"*").split("\\R"))
            if (tag.startsWith(prefix) && tag.substring(prefix.length()).matches("[1-9][0-9]*")) stages.add(tag);
        String stage = "";
        if (!stages.isEmpty()) { identity=describe(root,stages); stage="stage"+identity[0].substring(prefix.length()); }
        String branch = git(root,"branch","--show-current"), task="";
        if (branch.startsWith("dev/"+track+"-")) {
            String name=branch.substring(("dev/"+track+"-").length());
            if (!name.matches("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")) throw new IllegalArgumentException("Use a lowercase task name");
            task="."+name+".";
        }
        boolean dirty=!git(root,"status","--porcelain","--untracked-files=normal").isEmpty();
        String suffix=stage;
        if (stage.isEmpty() || !identity[1].equals("0") || dirty || !task.isEmpty())
            suffix+=(stage.isEmpty()?"":"+")+"dev"+task+identity[1]+"."+identity[2].substring(1)+(dirty?".dirty":"");
        String result=base+"+"+suffix;
        if (parse(result,true)==null) throw new IllegalArgumentException("Invalid or oversized Git version");
        return result;
    }
    public static String fullDisplayVersion(String value) { return parse(value,true)==null ? value : value.replaceFirst("-","-v"); }
}