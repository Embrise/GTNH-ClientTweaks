package gtnhclienttweaks.maintenance;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static gtnhclienttweaks.maintenance.Release.*;

/** Local candidate preparation and immutable approval binding. */
class ReleaseWorkflow {
    final Path root;
    ReleaseWorkflow(Path root) { this.root=root; }
    record State(String head,String tree,String pages) {}
    record Names(String version,String tag,String track,boolean preview,String note,String stem) {
        static Names of(String version){
            var p=parsed(version);return new Names(version,Version.releaseTag(version),p.track(),!p.channel().equals("stable"),
                ReleaseNotes.announcement(version),"GTNH-ClientTweaks-"+version);
        }
        String jar(){return stem+".jar";} String body(){return stem+"-release.md";}
        String inputs(){return stem+"-inputs.json";} String manifest(){return "pages/"+publicPath();}
        String publicPath(){return "update/"+track+"/v1.json";}
        Set<String> sources(){return preview?Set.of("mcmod.info",note):Set.of("mcmod.info",note,"README.md");}
        Set<String> outputs(){return Set.of(jar(),body(),inputs(),manifest(),"pages/index.html");}
        Set<String> all(){var all=new TreeSet<>(sources());all.addAll(outputs());return all;}
    }
    record History(Map<String,Object> baseline,Map<String,Object> history,byte[] index) {}
    record Candidate(Names names,String head,String tree,String pages,Map<String,byte[]> files,
                     Map<String,Object> manifest,Map<String,Object> inputs,Map<String,JarEntry> entries) {
        byte[] jar(){return files.get(names.jar());}
        byte[] body(){return files.get(names.body());}
        byte[] update(){return files.get(names.manifest());}
        byte[] index(){return files.get("pages/index.html");}
    }
    byte[] git(byte[] input,Map<String,String> env,String... args) throws Exception {
        var cmd=new ArrayList<String>();cmd.add("git");cmd.addAll(List.of(args));
        var builder=new ProcessBuilder(cmd).directory(root.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT);
        Version.removeRepositoryOverrides(builder.environment());
        builder.environment().putAll(Map.of("GIT_NO_LAZY_FETCH","1","GIT_TERMINAL_PROMPT","0","GIT_OPTIONAL_LOCKS","0"));
        builder.environment().putAll(env);
        var p=builder.start(); try(var out=p.getOutputStream()){if(input!=null)out.write(input);}
        byte[] raw=p.getInputStream().readAllBytes();require(p.waitFor()==0,"Git operation failed: "+args[0]);return raw;
    }
    byte[] git(String... args) throws Exception {return git(null,Map.of(),args);}
    String g(String... args) throws Exception {return utf8(git(args)).strip();}
    String exact(String value) throws Exception {
        require(commit(value)&&g("rev-parse","--verify","--end-of-options",value+"^{commit}").equals(value),"Not an exact commit");return value;
    }
    byte[] source(String head,String path) throws Exception {
        String value=utf8(git("ls-tree","-z",head,"--",path));
        require(value.matches("100644 blob [a-f0-9]{40,64}\\t"+java.util.regex.Pattern.quote(path)+"\\x00"),"Expected ordinary committed source: "+path);
        return git("show",head+":"+path);
    }
    boolean localTag(Names n) throws Exception {
        String value=g("tag","--list",n.tag,n.tag+"/*","v"+n.version);
        require(value.isEmpty()||value.equals(n.tag),"Release tag conflict");return !value.isEmpty();
    }
    State state(Names n) throws Exception {
        require(g("branch","--show-current").equals(n.track)&&g("status","--porcelain","-uall").isEmpty(),"Release requires clean compatibility mainline");
        String head=g("rev-parse","HEAD"),tree=g("rev-parse","HEAD^{tree}"),cached=g("rev-parse","refs/remotes/origin/"+n.track+"^{commit}");
        require(head.equals(cached)&&head.equals(g("rev-parse","refs/heads/"+n.track))&&!localTag(n),"Mainline or tag differs from preparation baseline");
        require(sourceVersion(read(root.resolve("mcmod.info"))).equals(n.version),"Wrong release source version");
        for(String name:n.sources())same(source(head,name),read(root.resolve(name)),"Source differs from commit");
        return new State(head,tree,g("rev-parse","refs/remotes/origin/gh-pages^{commit}"));
    }
    History history(Names n,String pages) throws Exception {
        exact(pages);require(g("rev-parse","--is-shallow-repository").equals("false"),"Published history is incomplete");
        var revisions=new LinkedHashSet<String>();revisions.add(pages);
        revisions.addAll(g("log","--first-parent","--format=%H","--diff-filter=AM",pages,"--",n.publicPath()).lines().toList());
        var snapshots=new ArrayList<Map<String,Object>>();
        for(String rev:revisions){require(commit(rev),"Malformed history revision");snapshots.add(manifest(git("show",rev+":"+n.publicPath())));}
        return new History(snapshots.get(0),ReleaseNotes.history(n.version,snapshots),git("show",pages+":index.html"));
    }
    Path build(Names n,Path packs,boolean compare,boolean candidate) throws Exception {
        return buildInput(n,packs,null,compare,candidate);
    }
    Path buildSamples(Names n,Path samples,boolean candidate) throws Exception {
        return buildInput(n,null,samples,false,candidate);
    }
    private Path buildInput(Names n,Path packs,Path samples,boolean compare,boolean candidate) throws Exception {
        Path result=Gradle.newResult(root);
        var tasks=new ArrayList<String>(List.of(compare?"compareCandidate":"fullVerification"));
        if(!compare){
            require((packs!=null)!=(samples!=null),"Choose exactly one full verification input");
            tasks.add(packs!=null?"-PpackDir="+ordinary(packs,true,true):"-PsampleDir="+ordinary(samples,true,true));
        }
        if(candidate)require(Privacy.run(root,new String[]{"worktree"})==0,"Worktree privacy check failed");
        byte[] sourceBefore=read(root.resolve("mcmod.info"));
        String version=candidate?n.version:Version.internalVersion(n.version,root);
        Gradle.run(root,tasks,result,candidate);
        same(sourceBefore,read(root.resolve("mcmod.info")),"Source metadata changed during verification");
        Path jar=result.resolve("GTNH-ClientTweaks-"+version+".jar");byte[] raw=read(jar);
        inputs(read(result.resolve("GTNH-ClientTweaks-"+version+"-inputs.json")),raw);
        if(!candidate){
            byte[] meta;try(var zip=new java.util.zip.ZipFile(jar.toFile())){try(var in=zip.getInputStream(zip.getEntry("mcmod.info"))){meta=in.readAllBytes();}}
            Object expected=json(read(root.resolve("mcmod.info")));map(list(expected).get(0)).put("version",version);
            require(expected.equals(json(meta)),"Internal metadata differs");jarEntries(raw,meta,version);
        }
        same(raw,read(jar),"Verified JAR changed during validation");
        return result;
    }
    Map<String,byte[]> generate(Names n,String head,History h,Path folder) throws Exception {
        var files=new TreeMap<String,byte[]>();
        for(String s:n.sources())files.put(s,source(head,s));
        for(String s:List.of(n.jar(),n.inputs(),"pages/index.html"))files.put(s,read(folder.resolve(s)));
        same(files.get("pages/index.html"),read(folder.resolve(n.stem+"-preview.html")),"Preview and index differ");
        byte[] jar=files.get(n.jar());
        var notes=ReleaseNotes.notes(utf8(files.get(n.note)));var id=ReleaseNotes.identity(n.version);
        var versions=Files.readAllLines(root.resolve("tools/versions.txt")).stream().filter(v->!v.isBlank()).toList();
        var entry=obj("schemaVersion",1L,"track",n.track,"version",n.version,"releaseUrl",id.releaseUrl(),"downloadUrl",id.downloadUrl(),
           "fileName",id.fileName(),"sha256",sha(jar),"size",(long)jar.length,"mcVersion","1.7.10","gtnhRange",versions.get(0)+"–"+versions.get(versions.size()-1),
           "summary",notes.summary(),"requiredMods",obj("TConstruct",obj("min","1.14.123"),"angelica",obj("min","2.2.43"),
                "betterquesting",obj("min","3.8.92"),"bogosorter",obj("min","1.3.55")),"history",h.history);
        var manifest=n.preview?new LinkedHashMap<>(h.baseline):entry;if(n.preview)manifest.put("prerelease",entry);
        files.put(n.manifest(),encode(manifest));files.put(n.body(),bytes(notes.body()));return files;
    }
    Candidate validate(Names n,String head,String tree,String pages,Map<String,byte[]> files) throws Exception {
        require(files.keySet().equals(n.all()),"Unexpected candidate material");
        for(String name:n.sources())same(source(head,name),files.get(name),"Reviewed source differs from committed bytes");
        var h=history(n,pages);baseline(n.version,h.baseline);
        var manifest=manifest(files.get(n.manifest()));var entry=verifyManifest(n.version,h.baseline,manifest,files.get(n.jar()));
        var notes=ReleaseNotes.notes(utf8(files.get(n.note)));
        require(entry.get("summary").equals(notes.summary())&&utf8(files.get(n.body())).equals(notes.body())
            &&h.history.equals(entry.get("history")),"Notes or history differ from source");
        for(String name:List.of(n.manifest(),"pages/index.html",n.body()))
            require(Privacy.issues(utf8(files.get(name))).isEmpty(),"Privacy check failed: "+name);
        return new Candidate(n,head,tree,pages,files,manifest,inputs(files.get(n.inputs()),files.get(n.jar())),
            jarEntries(files.get(n.jar()),files.get("mcmod.info"),n.version));
    }
    record ApprovalFiles(String head, String tree, String pages, Map<String,byte[]> files) {}

    static Map<String,Object> approvalMetadata(Path file, String digest) throws Exception {
        require(validSha(digest), "Requires exact approval digest");
        byte[] raw = read(file);
        require(sha(raw).equalsIgnoreCase(digest), "Approved metadata digest differs");
        var review = map(json(raw));
        require("exact-v1".equals(review.get("artifactContract")), "Invalid approval contract");
        return review;
    }

    static Names approvedNames(Path file, String digest) throws Exception {
        return Names.of(string(approvalMetadata(file, digest).get("version")));
    }

    Names sourceNames() throws Exception {
        return Names.of(sourceVersion(source(g("rev-parse", "HEAD"), "mcmod.info")));
    }

    private ApprovalFiles readApproval(Names n, Path file, String digest) throws Exception {
        var review = approvalMetadata(file, digest);
        require(n.version.equals(review.get("version")), "Invalid approval identity");
        String head = exact(string(review.get("sourceCommit")));
        String tree = g("rev-parse", head + "^{tree}");
        String pages = exact(string(review.get("cachedPagesCommit")));
        require(tree.equals(review.get("sourceTree")), "Wrong approved tree");
        var records = map(review.get("files"));
        require(records.keySet().equals(n.all()), "Wrong approval file set");

        var files = new TreeMap<String,byte[]>();
        for (String name : n.all()) {
            Path p = ordinary(file.toAbsolutePath().getParent().resolve(name), false, true);
            Path live = root.resolve(n.sources().contains(name) ? name : "build/" + name);
            require(!p.equals(live.toAbsolutePath().normalize())
                    && (!Files.exists(live) || !Files.isSameFile(p, live)),
                    "Approval must be independent of outputs");
            var record = map(records.get(name));
            byte[] data = read(p);
            require(exactNumber(record.get("size"), data.length)
                    && sha(data).equals(record.get("sha256")), "Approval file changed: " + name);
            files.put(name, data);
        }
        return new ApprovalFiles(head, tree, pages, files);
    }

    Candidate approved(Names n, Path file, String digest) throws Exception {
        var current = readApproval(n, file, digest);
        return validate(n, current.head, current.tree, current.pages, current.files);
    }

    void unchanged(Candidate c, Path approved, String digest) throws Exception {
        // Recheck the exact digest, independent ordinary paths, file identities,
        // bytes and Git objects before each sensitive action. The original
        // candidate already passed semantic validation of these very bytes;
        // reparsing its historical commits and decompressing its JAR would not
        // establish any additional fact if the inputs are still identical.
        var current = readApproval(c.names, approved, digest);
        require(c.head.equals(current.head) && c.tree.equals(current.tree)
                && c.pages.equals(current.pages), "Review identity changed");
        for (String name : c.names.all()) {
            same(c.files.get(name), current.files.get(name), "Review bytes changed: " + name);
        }
    }
    void compare(Candidate a,Candidate b,boolean exactJar) {
        require(a.inputs.equals(b.inputs)&&a.entries.equals(b.entries)&&eq(a.index(),b.index()),"Rebuilt product differs");
        if(exactJar)require(eq(a.jar(),b.jar()),"Tested JAR bytes changed");
        else require(eq(a.body(),b.body())&&effective(a.manifest,a.names.preview).equals(effective(b.manifest,b.names.preview)),"Release material changed");
    }
    void prepare(Names n,Path packs,Path reuse,String reuseSha) throws Exception {
        prepare(n,packs,null,reuse,reuseSha);
    }
    void prepare(Names n,Path packs,Path samples,Path reuse,String reuseSha) throws Exception {
        State start=state(n);History h=history(n,start.pages);baseline(n.version,h.baseline);
        ReleaseNotes.notes(utf8(source(start.head,n.note)));
        Path target=root.resolve("build/"+n.version+"-prepared");
        if(reuse!=null||Files.exists(target,LinkOption.NOFOLLOW_LINKS)){
            if(reuse==null){var previous=map(json(read(target.resolve("metadata.json"))));
                require(!start.head.equals(previous.get("sourceCommit")),"Candidate already exists");}
            target=root.resolve("build/"+n.version+"-prepared-"+start.head);
        }
        require(!Files.exists(target,LinkOption.NOFOLLOW_LINKS),"Candidate directory exists");
        Candidate prior=null;
        if(reuse!=null){prior=approved(n,reuse,reuseSha);git("merge-base","--is-ancestor",prior.head,start.head);
            var diff=new HashSet<>(Arrays.asList(utf8(git("diff-tree","-r","--no-renames","--no-commit-id","--name-only","-z",prior.head,start.head)).split("\\x00")));
            diff.remove("");require(!diff.isEmpty()&&Set.of("README.md",n.note).containsAll(diff),"Only text changes may reuse approval");}
        Path result=samples!=null?buildSamples(n,samples,true):build(n,packs,prior!=null,true);
        var files=generate(n,start.head,h,result);var c=validate(n,start.head,start.tree,start.pages,files);
        if(prior!=null)compare(prior,c,true);
        require(start.equals(state(n)),"Source or cached baseline changed during build");
        Files.createDirectory(ordinary(target,true,false));
        var records=new TreeMap<String,Object>();
        for(var e:files.entrySet()){writeNew(target.resolve(e.getKey()),e.getValue());records.put(e.getKey(),obj("size",(long)e.getValue().length,"sha256",sha(e.getValue())));}
        for(var e:files.entrySet())same(e.getValue(),read(target.resolve(e.getKey())),"Prepared bytes changed");
        require(start.equals(state(n)),"Source changed during preparation");
        for(String name:List.of(n.jar(),n.inputs(),"pages/index.html"))same(files.get(name),read(result.resolve(name)),"Verified output changed during preparation");
        var metadata=obj("artifactContract","exact-v1","sourceCommit",start.head,"sourceTree",start.tree,"version",n.version,
            "cachedPagesCommit",start.pages,"files",records);
        if(reuse!=null)metadata.put("reusedMetadataSha256",reuseSha.toLowerCase(Locale.ROOT));
        byte[] data=encode(metadata);writeNew(target.resolve("metadata.json"),data);
        System.out.println("Local candidate: "+target+"\nReview metadata SHA256: "+sha(data)+"\nNo remote publication. Independent review and actual game acceptance remain.");
    }
    static int run(Path root, String[] args) throws Exception {
        var options = new LinkedHashMap<String,String>();
        var keys = Set.of("--prepare", "--publish", "--pack-dir", "--sample-dir", "--reuse", "--reuse-sha256",
                "--approved", "--approved-sha256", "--authorize-tag", "--authorize-online");
        if (args.length == 1 && args[0].equals("--help")) {
            System.out.println("java tools/Launcher.java release [--pack-dir DIRECTORY | --sample-dir REVIEWED | "
                    + "--prepare --pack-dir DIRECTORY | --prepare --sample-dir REVIEWED | --prepare --reuse METADATA --reuse-sha256 SHA | "
                    + "--publish --approved METADATA --approved-sha256 SHA --authorize-tag TAG --authorize-online TAG]");
            return 0;
        }
        for (int i = 0; i < args.length;) {
            String key = args[i++];
            require(keys.contains(key) && !options.containsKey(key), "Unknown or duplicate release option");
            boolean mode = key.equals("--prepare") || key.equals("--publish");
            // Keep the historical explicit VERSION form as a checked override.
            if (mode && (i == args.length || keys.contains(args[i]))) {
                options.put(key, "");
            } else {
                require(i < args.length && !keys.contains(args[i]), "Missing release option value: " + key);
                options.put(key, args[i++]);
            }
        }

        Version.requireGitRoot(root);
        String prep = options.get("--prepare");
        String pub = options.get("--publish");
        var flow = new ReleaseWorkflow(root);
        require(prep == null || pub == null, "Select one mode");
        Path packs = path(options, "--pack-dir");
        Path samples = path(options, "--sample-dir");
        Path reuse = path(options, "--reuse");
        if (pub != null) {
            require(options.keySet().equals(Set.of("--publish", "--approved", "--approved-sha256",
                    "--authorize-tag", "--authorize-online")), "Publication requires both exact authorizations");
            Path approved = path(options, "--approved");
            String digest = options.get("--approved-sha256");
            var n = approvedNames(approved, digest);
            require(pub.isEmpty() || n.version.equals(pub), "Explicit publish version differs from approval");
            require(n.tag.equals(options.get("--authorize-tag"))
                    && n.tag.equals(options.get("--authorize-online")),
                    "Publication requires separately authorized exact tag and online scope");
            System.out.println("Selected approved identity: " + n.tag);
            new ReleasePublication(flow).publish(n, approved, digest);
            return 0;
        }
        require(!options.containsKey("--approved") && !options.containsKey("--approved-sha256")
                && !options.containsKey("--authorize-tag") && !options.containsKey("--authorize-online"),
                "Publication options require --publish");
        require((reuse == null) == !options.containsKey("--reuse-sha256")
                && (reuse == null || prep != null && packs == null && samples == null), "Invalid reuse options");
        if (prep != null) {
            require((packs!=null?1:0)+(samples!=null?1:0)+(reuse!=null?1:0)==1,
                    "Choose official ZIP verification, reviewed samples, or text-only candidate reuse");
            var n = flow.sourceNames();
            require(prep.isEmpty() || n.version.equals(prep), "Explicit version differs from committed source");
            System.out.println("Selected committed candidate identity: " + n.tag);
            flow.prepare(n, packs, samples, reuse, options.get("--reuse-sha256"));
        } else {
            require(reuse == null && ((packs!=null)!=(samples!=null)), "Choose --pack-dir or --sample-dir");
            var n=Names.of(sourceVersion(read(root.resolve("mcmod.info"))));
            if(samples!=null)flow.buildSamples(n,samples,false);else flow.build(n,packs,false,false);
        }
        return 0;
    }
    static Path path(Map<String,String> options,String key){return options.containsKey(key)?Path.of(options.get(key)):null;}
}
