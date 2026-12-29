package gtnhclienttweaks.maintenance;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Explicitly selected local installation; never overwrites an active public name. */
final class Install {
    private static final String PREFIX = "GTNH-ClientTweaks-";
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;
    record Artifact(Path path, String sha, long size) {}
    record Target(Path instance, Path mods, String name) {}
    record Result(Path destination, Path recovery, boolean unchanged) {}
    @FunctionalInterface interface Check { void run() throws Exception; }
    @FunctionalInterface interface Hook { void at(String phase, Path recovery) throws Exception; }
    private static final Hook NONE = (phase, recovery) -> {};

    static int run(Path root, String[] args) throws Exception {
        return run(root,args,System.getenv(),Install::ensureStopped,NONE);
    }
    @FunctionalInterface interface StopCheck { void check(Target target) throws Exception; }
    static int run(Path root, String[] args, Map<String,String> env, StopCheck stop, Hook hook) throws Exception {
        String instanceDir=null, jar=null; boolean build=false, list=false;
        List<String> queries=new ArrayList<>();
        for(int i=0;i<args.length;i++) switch(args[i]) {
            case "--instances-dir" -> { if(instanceDir!=null || ++i>=args.length) throw problem("Specify --instances-dir once"); instanceDir=args[i]; }
            case "--jar" -> { if(jar!=null || ++i>=args.length) throw problem("Specify an exact --jar once"); jar=args[i]; }
            case "--build" -> { if(build) throw problem("Specify --build once"); build=true; }
            case "--list" -> list=true;
            case "--help", "-h" -> { System.out.println("install [--instances-dir DIR] (--jar JAR | --build) TARGET... | --list"); return 0; }
            default -> { if(args[i].startsWith("-")) throw problem("Unknown installation option: "+args[i]); queries.add(args[i]); }
        }
        if(list ? build || jar!=null || !queries.isEmpty() : queries.isEmpty() || build==(jar!=null))
            throw problem("Choose --list alone, or exact target(s) and exactly one of --jar or --build");
        Path base=instances(root,instanceDir,env);
        if(list) {
            for(Path dir: entries(base)) {
                if(!plainDirectory(dir)) continue;
                Target target=target(dir,false);
                if(target!=null) {
                    String status="stopped";
                    try { stop.check(target); } catch(Exception ex) { status="not confirmed stopped: "+ex.getMessage(); }
                    System.out.println(target.name()+" | "+dir.getFileName()+" | "+status+" | "+active(target.mods()));
                }
            }
            return 0;
        }
        Set<Target> selected=new LinkedHashSet<>();
        for(String query:queries) selected.add(resolve(base,query));
        for(Target t:selected) stop.check(t);
        Artifact artifact=build ? build(root) : artifact(path(root,jar));
        for(Target t:selected) {
            Result result=install(artifact,t,()->stop.check(t),hook);
            System.out.println((result.unchanged()?"Already installed: ":"Installed: ")+result.destination()+" SHA-256 "+artifact.sha());
            if(result.recovery()!=null) System.out.println("Restore original only after checking game is closed and active names are free: "+result.recovery());
        }
        return 0;
    }

    private static Artifact build(Path root) throws Exception {
        // The build owns version resolution. Capture source identity around the
        // explicit build, but do not repeat its full Git describe/tag query.
        GitRoot.requireGitRoot(root);
        byte[] source = Files.readAllBytes(root.resolve("mcmod.info"));
        String head = GitRoot.git(root, "rev-parse", "HEAD");
        String status = GitRoot.git(root, "status", "--porcelain", "--untracked-files=normal");
        Path result = Gradle.newResult(root);
        Gradle.run(root, List.of("assemble"), result, false);
        if (!Arrays.equals(source, Files.readAllBytes(root.resolve("mcmod.info")))
                || !head.equals(GitRoot.git(root, "rev-parse", "HEAD"))
                || !status.equals(GitRoot.git(root, "status", "--porcelain", "--untracked-files=normal"))) {
            throw problem("Source changed during the build");
        }
        return builtArtifact(result, source);
    }

    static Artifact builtArtifact(Path result, byte[] sourceBytes) throws Exception {
        List<Path> outputs = entries(result);
        List<Path> jars = outputs.stream().filter(p -> p.getFileName().toString().endsWith(".jar")).toList();
        if (outputs.size() != 2 || jars.size() != 1) {
            throw problem("Expected exactly this build's JAR and digest");
        }
        Path jar = jars.get(0);
        Artifact selected = artifact(jar);
        String name = jar.getFileName().toString();
        String expected = name.substring(PREFIX.length(), name.length() - 4);
        Path digest = result.resolve(PREFIX + expected + ".sha256");
        requirePlain(digest, false);
        if (!selected.sha().equalsIgnoreCase(Files.readString(digest).strip())) {
            throw problem("Retained JAR differs from this Gradle result");
        }

        List<Object> source = Json.array(Json.parse(new String(sourceBytes, StandardCharsets.UTF_8)));
        Map<String,Object> product = Json.object(source.get(0));
        var original = Version.parse((String) product.get("version"), false);
        var built = Version.parse(expected, true);
        if (original == null || built == null || !built.channel().equals("dev")
                || !original.track().equals(built.track())) {
            throw problem("This build must have an internal compatible identity");
        }
        product.put("version", expected);
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Object packaged;
            try (var in = zip.getInputStream(zip.getEntry("mcmod.info"))) {
                packaged = Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            try (var in = zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF"))) {
                var mf = new java.util.jar.Manifest(in);
                if (!expected.equals(mf.getMainAttributes().getValue("Implementation-Version"))) {
                    throw problem("Built manifest version differs from expected source");
                }
            }
            if (!source.equals(packaged)) {
                throw problem("Built metadata differs from expected source");
            }
        }
        checkArtifact(jar, selected);
        return selected;
    }
    static Path instances(Path root,String cli,Map<String,String> env) throws Exception {
        String value=cli;
        if(value==null) value=env.get("GTNH_INSTANCES");
        if(value==null || value.isBlank()) {
            Path config=root.resolve("build.local.json");
            if(Files.exists(config,NOFOLLOW)) {
                requirePlain(config,false);
                Object json=Json.parse(Files.readString(config).replaceFirst("^\\uFEFF", ""));
                if(!(json instanceof Map<?,?> map)) throw problem("Invalid build.local.json");
                Object raw=map.get("GTNH_INSTANCES");
                if(raw!=null && !(raw instanceof String)) throw problem("GTNH_INSTANCES must be a path string");
                value=(String)raw;
            }
        }
        if(value==null || value.isBlank()) throw problem("Set GTNH_INSTANCES or pass --instances-dir");
        Path base=path(root,value); requirePlain(base,true); return base;
    }
    private static Path path(Path root,String raw) {
        if(raw.equals("~") || raw.startsWith("~/") || raw.startsWith("~\\")) raw=System.getProperty("user.home")+raw.substring(1);
        return root.resolve(raw).toAbsolutePath().normalize();
    }
    static Target resolve(Path base,String query) throws Exception {
        String q=query.strip();
        if(q.isEmpty() || q.equals(".") || q.equals("..") || q.contains("/") || q.contains("\\") || q.contains(":")) throw problem("Choose an exact instance name or folder");
        Path exact=base.resolve(q);
        if(Files.exists(exact,NOFOLLOW)) return target(exact,true);
        List<Path> matches=new ArrayList<>(), alias=new ArrayList<>();
        String shortName=q.matches("(?i)(?:[0-9]+(?:\\.[0-9]+){2}|[0-9]{3})(?:test)?") ? "GTNH"+q.replace(".","") : "";
        for(Path dir:entries(base)) if(plainDirectory(dir)) {
            String name=instanceName(dir);
            if(name.equalsIgnoreCase(q)||dir.getFileName().toString().equalsIgnoreCase(q)) matches.add(dir);
            if(!shortName.isEmpty() && (name.equalsIgnoreCase(shortName)||dir.getFileName().toString().equalsIgnoreCase(shortName))) alias.add(dir);
        }
        if(matches.isEmpty()) matches=alias;
        if(matches.size()!=1) throw problem("Choose one exact instance name or folder: "+q);
        return target(matches.get(0),true);
    }
    private static Target target(Path dir,boolean required) throws Exception {
        requirePlain(dir,true);
        List<Path> found=new ArrayList<>();
        for(String game:List.of(".minecraft","minecraft")) {
            Path mods=dir.resolve(game).resolve("mods");
            if(Files.exists(mods,NOFOLLOW)) { requirePlain(mods,true); found.add(mods); }
        }
        if(found.size()>1 || required && found.isEmpty()) throw problem("Instance must contain exactly one ordinary mods directory: "+dir);
        return found.isEmpty()?null:new Target(dir,found.get(0),instanceName(dir));
    }
    private static String instanceName(Path dir) throws Exception {
        Path cfg=dir.resolve("instance.cfg");
        if(Files.exists(cfg,NOFOLLOW)) {
            requirePlain(cfg,false);
            for(String line:Files.readAllLines(cfg,StandardCharsets.UTF_8)) if(line.startsWith("name=")&&!line.substring(5).isBlank()) return line.substring(5).strip();
        }
        return dir.getFileName().toString();
    }
    private static List<Path> entries(Path dir) throws IOException {
        requirePlain(dir,true);
        try(var files=Files.list(dir)) { return files.sorted().toList(); }
    }
    private static boolean plainDirectory(Path path) { return Files.isDirectory(path,NOFOLLOW); }
    private static void requirePlain(Path path,boolean directory) throws IOException {
        var attributes=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW);
        if(!(directory?attributes.isDirectory():attributes.isRegularFile()) || attributes.isOther() || !path.toRealPath().equals(path.toAbsolutePath().normalize()))
            throw problem("Linked, redirected or non-ordinary path: "+path);
    }
    static List<Path> active(Path mods) throws IOException {
        List<Path> result=new ArrayList<>();
        for(Path path:entries(mods)) {
            String name=path.getFileName().toString();
            if(!name.toLowerCase(Locale.ROOT).contains("clienttweaks") || name.matches("(?i)GTNH-ClientTweaks-[^/\\\\]+\\.jar(?:\\.old|\\.[0-9a-f]{64}\\.rollback)")
               || name.startsWith(".clienttweaks-install-")) continue;
            if(!name.matches("(?i)GTNH-ClientTweaks-[^/\\\\]+\\.jar")) throw problem("Unexpected ClientTweaks file: "+path);
            requirePlain(path,false); result.add(path);
        }
        if(result.size()>1) throw problem("Multiple ClientTweaks JARs: "+mods);
        return result;
    }
    static Artifact artifact(Path path) throws Exception {
        requirePlain(path,false); validate(path,path.getFileName().toString());
        return new Artifact(path,sha(path),Files.size(path));
    }
    static String sha(Path path) throws IOException {
        requirePlain(path,false);
        try(InputStream in=Files.newInputStream(path)) {
            MessageDigest digest=MessageDigest.getInstance("SHA-256"); byte[] buffer=new byte[65536]; int n;
            while((n=in.read(buffer))!=-1) digest.update(buffer,0,n);
            return HexFormat.of().formatHex(digest.digest());
        } catch(java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    static String validate(Path path,String logicalName) throws Exception {
        requirePlain(path,false);
        if(!logicalName.matches("(?i)GTNH-ClientTweaks-[^/\\\\]+\\.jar")) throw problem("Expected a versioned ClientTweaks JAR: "+logicalName);
        try(ZipFile zip=new ZipFile(path.toFile())) {
            var manifestEntry=zip.getEntry("META-INF/MANIFEST.MF");
            var metadataEntry=zip.getEntry("mcmod.info");
            if(manifestEntry==null || metadataEntry==null) throw problem("Missing ClientTweaks metadata");
            String manifest;
            try(var in=zip.getInputStream(manifestEntry)) { manifest=new String(in.readAllBytes(),StandardCharsets.UTF_8); }
            if(!manifest.lines().anyMatch("FMLCorePlugin: gtnhclienttweaks.Plugin"::equals)) throw problem("Wrong core plugin");
            Object meta;
            try(var in=zip.getInputStream(metadataEntry)) { meta=Json.parse(new String(in.readAllBytes(),StandardCharsets.UTF_8)); }
            if(!(meta instanceof List<?> mods)) throw problem("Invalid mcmod.info");
            List<String> versions=new ArrayList<>();
            for(Object mod:mods) if(mod instanceof Map<?,?> m && "gtnhclienttweaks".equals(m.get("modid")) && m.get("version") instanceof String v) versions.add(v);
            if(versions.size()!=1) throw problem("Missing or ambiguous ClientTweaks version");
            String version=versions.get(0), named=logicalName.substring(PREFIX.length(),logicalName.length()-4);
            if(!named.equals(version)) throw problem("JAR filename and internal version differ: "+logicalName);
            for(String name:List.of("Plugin","ClientTweaks")) {
                var entry=zip.getEntry("gtnhclienttweaks/"+name+".class");
                if(entry==null) throw problem("Missing product class: "+name);
                try(var in=zip.getInputStream(entry)) { if(!Arrays.equals(in.readNBytes(4),new byte[]{(byte)0xca,(byte)0xfe,(byte)0xba,(byte)0xbe})) throw problem("Invalid product class: "+name); }
            }
            Set<String> names=new HashSet<>(); byte[] buffer=new byte[65536];
            for(var it=zip.entries();it.hasMoreElements();) {
                var entry=it.nextElement(); if(!names.add(entry.getName())) throw problem("Duplicate ZIP entry: "+entry.getName());
                CRC32 crc=new CRC32(); long size=0;
                try(var in=zip.getInputStream(entry)) { for(int n;(n=in.read(buffer))!=-1;) { crc.update(buffer,0,n); size+=n; } }
                if(crc.getValue()!=entry.getCrc() || size!=entry.getSize()) throw problem("Damaged ZIP entry: "+entry.getName());
            }
            return version;
        } catch(IllegalArgumentException ex) { throw new IOException("Invalid ClientTweaks JAR: "+path,ex); }
    }

    private static boolean same(Path path,Path proof) throws IOException {
        if(!Files.exists(path,NOFOLLOW)||!Files.exists(proof,NOFOLLOW)) return false;
        requirePlain(path,false); requirePlain(proof,false); return Files.isSameFile(path,proof);
    }
    private static void checkArtifact(Path path,Artifact a) throws IOException {
        if(Files.size(path)!=a.size() || !sha(path).equals(a.sha())) throw problem("Selected artifact changed: "+path);
    }
    private static void checkTarget(Target target) throws IOException {
        requirePlain(target.instance(),true); requirePlain(target.mods(),true);
        Path relative=target.instance().relativize(target.mods());
        if(!Set.of(Path.of(".minecraft","mods"),Path.of("minecraft","mods")).contains(relative)) throw problem("Mods folder is outside selected instance");
    }
    static Result install(Artifact a,Target target,Check stopped,Hook hook) throws Exception {
        checkTarget(target); stopped.run(); checkArtifact(a.path(),a); checkPending(target.mods());
        List<Path> existing=active(target.mods()); Path old=existing.isEmpty()?null:existing.get(0), dest=target.mods().resolve(a.path().getFileName());
        if(old!=null) validate(old,old.getFileName().toString());
        if(dest.equals(old) && sha(old).equals(a.sha())) {
            stopped.run();
            checkArtifact(a.path(),a);
            if(!active(target.mods()).equals(existing)||!sha(old).equals(a.sha()))
                throw problem("Instance changed during verification");
            return new Result(dest,null,true);
        }
        Path recovery=Files.createTempDirectory(target.mods(),".clienttweaks-install-v2-");
        Path stage=recovery.resolve("incoming.tmp"), anchor=recovery.resolve("original.anchor"), held=recovery.resolve("original.held"), rejected=recovery.resolve("rejected.held");
        Path backup=old==null?null:recovery.resolve(old.getFileName()+".bak");
        String prior=null; boolean acquired=false,published=false,retain=false;
        Map<Path,Stamp> owned=new LinkedHashMap<>();
        try {
            if(old!=null) {
                prior=sha(old); Files.createLink(anchor,old); remember(owned,anchor);
                if(!same(old,anchor)||!prior.equals(sha(anchor))) throw problem("Original changed before backup");
                Files.copy(anchor,backup); remember(owned,backup);
                if(!prior.equals(sha(backup))) throw problem("Original backup checksum mismatch");
            }
            Files.copy(a.path(),stage); remember(owned,stage); checkArtifact(stage,a); validate(stage,a.path().getFileName().toString());
            hook.at("staged",recovery);
            stopped.run();
            checkTarget(target);
            checkArtifact(a.path(),a);
            checkArtifact(stage,a);
            if(!same(stage,owned.get(stage).proof())) throw problem("Staged file replaced by another file");
            if(!active(target.mods()).equals(existing)||old!=null && (
                    !same(old,anchor)||!prior.equals(sha(old))||!prior.equals(sha(backup))
                    ||!same(backup,owned.get(backup).proof())))
                throw problem("ClientTweaks files changed during staging");
            if(old!=null) {
                try { Files.move(old,held); acquired=true; retain=true; }
                catch(IOException failure) {
                    // A denied rename need not leave pending material if the
                    // actual original is still present and unchanged.
                    retain=true;
                    if(same(old,anchor)&&prior.equals(sha(old))) retain=false;
                    throw failure;
                }
                if(!same(held,anchor)||!prior.equals(sha(held))) throw problem("Original changed during acquisition");
                remember(owned,held);
            }
            hook.at("acquired",recovery);
            stopped.run();
            checkTarget(target);
            checkArtifact(a.path(),a);
            checkArtifact(stage,a);
            if(!same(stage,owned.get(stage).proof())) throw problem("Staged file replaced by another file");
            if(!active(target.mods()).isEmpty()) throw problem("Active ClientTweaks name occupied during publication");
            Files.createLink(dest,stage); published=true; hook.at("published",recovery);
            if(!active(target.mods()).equals(List.of(dest))||!same(dest,stage)) throw problem("Installed JAR verification failed");
            checkArtifact(dest,a);
            if(backup!=null && (!prior.equals(sha(backup))||!same(backup,owned.get(backup).proof()))) throw problem("Backup changed during installation");
            retain=backup!=null;
        } catch(Exception failure) {
            if(acquired||published) {
                retain=true;
                try {
                    stopped.run(); checkTarget(target);
                    if(published && Files.exists(dest,NOFOLLOW)) {
                        // Acquire the actual name before checking identity; never unlink a competitor's public name.
                        Files.move(dest,rejected);
                        if(!same(rejected,stage)||!a.sha().equals(sha(rejected))) {
                            hook.at("restoring-foreign",recovery); Files.createLink(dest,rejected); throw problem("A different file occupied the installed name");
                        }
                        remember(owned,rejected);
                    }
                    if(acquired) {
                        if(!active(target.mods()).isEmpty()) throw problem("Active name occupied; manual recovery required");
                        Files.createLink(old,held);
                        if(!same(held,anchor)||!prior.equals(sha(held))) throw problem("A different or modified original was acquired");
                    }
                    // Keep independent backup and remove only known transaction files.
                    cleanup(recovery,owned,backup,old); retain=backup!=null || Files.exists(recovery,NOFOLLOW);
                } catch(Exception rollback) {
                    failure.addSuppressed(rollback);
                    throw new IOException("Install failed; automatic recovery stopped. Inspect "+recovery+" before restoring: "+rollback.getMessage(),failure);
                }
            }
            if(retain) throw new IOException("Install failed; recovery materials: "+recovery+": "+failure.getMessage(),failure);
            throw failure;
        } finally {
            if(!retain) cleanup(recovery,owned,null,old);
        }
        if(retain) { cleanup(recovery,owned,backup,old); complete(recovery,backup,prior); }
        return new Result(dest,retain?recovery:null,false);
    }
    private static void checkPending(Path mods) throws IOException {
        for(Path folder:entries(mods)) if(folder.getFileName().toString().startsWith(".clienttweaks-install-")&&plainDirectory(folder)) {
            for(String name:List.of("incoming.tmp","original.anchor","original.held","rejected.held"))
                if(Files.exists(folder.resolve(name),NOFOLLOW)) throw problem("Unresolved installation recovery; inspect "+folder);
        }
    }
    record Completed(Path folder,Path backup,Path proof,Path marker,String sha,long time) {}
    private static Completed completed(Path folder) throws Exception {
        if(!folder.getFileName().toString().matches("\\.clienttweaks-install-v2-[0-9]+") || !plainDirectory(folder)) return null;
        Path marker=folder.resolve("completed.json"); if(!Files.exists(marker,NOFOLLOW)) return null;
        requirePlain(marker,false);
        var map=Json.object(Json.read(marker));
        if(!"ct-install-v2".equals(map.get("format")) || !(map.get("name") instanceof String name) || !(map.get("sha256") instanceof String hash)
           || !name.matches("(?i)GTNH-ClientTweaks-[^/\\\\]+\\.jar\\.bak") || !hash.matches("[0-9a-f]{64}")) return null;
        Path backup=folder.resolve(name);
        Path proof=folder.resolve("backup.proof");
        if(!new HashSet<>(entries(folder)).equals(Set.of(marker,backup,proof))||!same(backup,proof)) return null;
        if(!sha(backup).equals(hash)) return null;
        validate(backup,name.substring(0,name.length()-4));
        return new Completed(folder,backup,proof,marker,hash,Files.getLastModifiedTime(marker,NOFOLLOW).toMillis());
    }
    private static void complete(Path folder,Path backup,String hash) {
        try {
            Path proof=folder.resolve("backup.proof");
            if(!new HashSet<>(entries(folder)).equals(Set.of(backup,proof))||!same(backup,proof)||!sha(backup).equals(hash)) return;
            Path marker=folder.resolve("completed.json");
            Files.writeString(marker,Json.stringify(Map.of("format","ct-install-v2","name",backup.getFileName().toString(),"sha256",hash))+"\n",StandardOpenOption.CREATE_NEW);
            List<Completed> candidates=new ArrayList<>();
            for(Path dir:entries(folder.getParent())) try { Completed candidate=completed(dir); if(candidate!=null) candidates.add(candidate); }
            catch(Exception ignored) { /* Unknown or changed history is never eligible. */ }
            candidates.sort(Comparator.comparingLong(Completed::time).reversed());
            for(int i=3;i<candidates.size();i++) {
                Completed candidate=candidates.get(i);
                if(candidate.time()>=candidates.get(2).time()||candidate.folder().equals(folder)) continue;
                Completed fresh=completed(candidate.folder());
                if(candidate.equals(fresh)) { Files.delete(candidate.backup()); Files.delete(candidate.proof()); Files.delete(candidate.marker()); Files.delete(candidate.folder()); }
            }
        } catch(Exception ex) { System.err.println("Installed successfully; verified backup cleanup skipped: "+ex.getMessage()); }
    }
    record Stamp(Path proof,String hash) {}
    private static void remember(Map<Path,Stamp> owned,Path path) throws IOException {
        requirePlain(path,false);
        Path proof=path.resolveSibling(path.getFileName().toString().endsWith(".bak")?"backup.proof":".proof-"+UUID.randomUUID());
        String hash=sha(path); Files.createLink(proof,path);
        if(!same(path,proof)||!hash.equals(sha(path))) throw problem("Transaction file changed while recording ownership: "+path);
        owned.put(path,new Stamp(proof,hash));
    }
    private static void cleanup(Path recovery,Map<Path,Stamp> owned,Path keep,Path original) {
        for(var e:owned.entrySet()) if(!e.getKey().equals(keep)) try {
            Path file=e.getKey(), proof=e.getValue().proof();
            // Windows can return a null fileKey. Record a second name in our
            // unique transaction directory and compare actual file identity.
            // Equal bytes alone cannot authorize deleting a replacement file.
            if(same(file,proof) && (e.getValue().hash().equals(sha(file)) || file.getFileName().toString().equals("original.anchor")&&original!=null&&same(file,original))) {
                Files.delete(file); Files.delete(proof);
            }
        } catch(IOException ex) { if(Files.exists(e.getKey(),NOFOLLOW)) System.err.println("Recovery cleanup skipped: "+e.getKey()); }
        if(keep==null) try { Files.delete(recovery); } catch(IOException ex) { if(Files.exists(recovery,NOFOLLOW)) System.err.println("Recovery materials retained: "+recovery); }
    }
    static boolean running(String command,Path instance) {
        String cmd=command.replace('\\','/').toLowerCase(Locale.ROOT), path=instance.toString().replace('\\','/').toLowerCase(Locale.ROOT);
        return cmd.contains(path+"/")||cmd.contains(path+"\"")||cmd.endsWith(path)||cmd.contains(path+" ");
    }
    private static boolean installerProcess(long pid,String command) {
        if(pid==ProcessHandle.current().pid()) return true;
        return ProcessHandle.current().parent().map(p->p.pid()==pid).orElse(false)
            && command.replace('\\','/').contains("tools/Launcher.java");
    }
    private static void ensureStopped(Target target) throws Exception {
        if(System.getProperty("os.name").startsWith("Windows")) {
            String script="$ErrorActionPreference='Stop'; [Console]::OutputEncoding=[Text.UTF8Encoding]::new(); Get-CimInstance Win32_Process -Filter \"Name like 'java%'\" | ForEach-Object { if (!$_.CommandLine) { throw ('Unable to inspect Java process '+$_.ProcessId) }; [Console]::WriteLine(($_.ProcessId.ToString()+'|'+$_.CommandLine)) }";
            Process proc=new ProcessBuilder("powershell.exe","-NoProfile","-NonInteractive","-Command",script).redirectErrorStream(true).start();
            String output=new String(proc.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
            if(proc.waitFor()!=0) throw problem("Cannot confirm Java process state; stop installation");
            for(String line:output.lines().toList()) {
                int split=line.indexOf('|'); if(split<1) throw problem("Unrecognized Java process state");
                if(!installerProcess(Long.parseLong(line.substring(0,split)),line.substring(split+1))&&running(line.substring(split+1),target.instance())) throw problem("Target game running (PID "+line.substring(0,split)+")");
            }
        } else {
            try(var all=ProcessHandle.allProcesses()) {
                for(ProcessHandle handle:all.toList()) {
                    var info=handle.info();
                    if(info.command().map(s->Path.of(s).getFileName().toString().startsWith("java")).orElse(false)) {
                        String command=info.commandLine().orElseThrow(()->problem("Cannot confirm Java process state"));
                        if(!installerProcess(handle.pid(),command)&&running(command,target.instance())) throw problem("Target game running (PID "+handle.pid()+")");
                    }
                }
            }
        }
    }
    private static IOException problem(String message) { return new IOException(message); }
}
