package gtnhclienttweaks.maintenance;

import gtnhclienttweaks.common.VersionRules;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class CommonTest {
    private static int assertions;
    private static void yes(boolean condition,String detail) {
        assertions++;
        if(!condition)throw new AssertionError(detail);
    }
    interface Checked {void run() throws Exception;}
    private static void rejects(Checked action,String detail) throws Exception {
        try {action.run();} catch(IllegalArgumentException|IOException|IllegalStateException expected) {assertions++; return;}
        throw new AssertionError("Expected rejection: "+detail);
    }
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args.length==0?"":args[0]).toAbsolutePath().normalize();
        versions(root);json();
        Path work=JavaChecks.sandbox(root,"common");
        try {gitVersions(work);bootstrap(root,work);environment(work);privacyScope(root,work);}finally{JavaChecks.cleanup(work);}
        System.out.println("Shared rules, JSON, Gradle/bootstrap and environment: "+assertions+" assertions passed");
    }
    private static void versions(Path root) throws Exception {
        int[] prior=null;
        for(String row:Files.readAllLines(root.resolve("test/version-cases.tsv"))) {
            if(row.isBlank()||row.startsWith("#"))continue;
            String[] c=row.split("\\t");var parsed=Version.parse(c[2],true);
            if(c[0].equals("invalid")) {yes(parsed==null,c[2]);continue;}
            yes(parsed!=null&&parsed.channel().equals(c[1]),c[2]);
            yes(parsed.track().equals(c[2].split("-")[0]),"track");
            yes((Version.parse(c[2],false)==null)==c[1].equals("dev"),"public gate");
            if(c[0].equals("order")){if(prior!=null)yes(Arrays.compare(prior,parsed.order())<0,"ordering");prior=parsed.order();}
        }
        yes(VersionRules.parse("0.0.1")!=null&&Version.parse("0.0.1",true)==null,"historic game-only identity");
        yes(Version.parse("2.9-0.4.1 ",true)==null,"strict whitespace");
        yes(Version.parse("2.9-0.4.1-RC1",true)==null,"strict phase");
        yes(Arrays.equals(Version.parse("2.9.3-01.02.003",false).order(),new int[]{1,2,3,4,0,0}),"numeric leading zero");
        yes(Version.releaseTag("2.9-0.4.1").equals("2.9-v0.4.1"),"new tag");
        yes(Version.releaseVersionFromTag("v2.9-0.4.1").equals("2.9-0.4.1"),"actual historic tag");
        yes(Version.releaseVersionFromTag("v0.0.1")==null,"no invented compatibility track");
        yes(Version.releaseVersionFromTag("2.9/v0.4.1/stable")==null,"not historical public identity");
        rejects(()->Version.releaseTag("2.9-0.4.1+stage1"),"internal tag gate");
    }
    private static void json() throws Exception {
        String raw="{\"text\":\"中文\\n\\uD83D\\uDE00\",\"integer\":12,\"fraction\":1.25,\"nested\":[null,true,false]}";
        rejects(()->Release.utf8(new byte[]{(byte)0xc3,(byte)0x28}),"malformed UTF-8 release bytes");
        Object data=Json.parse(raw);yes(data.equals(Json.parse(Json.stringify(data))),"round-trip");
        yes(Json.object(data).get("integer").equals(12L),"integer identity");
        for(String bad:List.of("{\"a\":null,\"a\":1}","{\"a\":2,}","[01]","[1e]","false x","\"bad\\u000z\"","[".repeat(257)+"]".repeat(257)))rejects(()->Json.parse(bad),"invalid JSON");
    }
    private static String git(Path root,String... args) throws Exception {
        var command=new ArrayList<>(List.of("git"));command.addAll(List.of(args));
        var process=new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
        var env=process.environment();env.keySet().removeIf(k->k.toUpperCase(Locale.ROOT).startsWith("GIT_"));
        env.put("GIT_CONFIG_NOSYSTEM","1");env.put("GIT_CONFIG_GLOBAL",System.getProperty("os.name").startsWith("Windows")?"NUL":"/dev/null");
        var p=process.start();String result=new String(p.getInputStream().readAllBytes(),StandardCharsets.UTF_8).strip();
        if(p.waitFor()!=0)throw new IOException("Synthetic Git failed: "+args[0]);return result;
    }
    private static String commit(Path fixture) throws Exception {
        git(fixture,"-c","user.name=Fixture","-c","user.email=fixture@example.invalid","commit","--no-gpg-sign","--allow-empty","-qm","synthetic");
        return git(fixture,"rev-parse","--short=7","HEAD");
    }
    private static void gitVersions(Path work) throws Exception {
        Path fixture=Files.createDirectory(work.resolve("git"));git(fixture,"init","-q","-b","dev/2.9");git(fixture,"config","core.hooksPath","unused");
        String base="2.9-0.4.1-beta2",source="2.9-0.4.1";
        String first=commit(fixture);rejects(()->Version.internalVersion(source,fixture),"no public tag");
        git(fixture,"tag","v"+base);yes(Version.internalVersion(source,fixture).equals(base+"+dev0."+first),"historic tag");
        String second=commit(fixture);for(String tag:List.of("archive/old","v2.10-1.0.0","v2.9-0.4.1-dev5","2.9/v0.4.1/stable"))git(fixture,"tag",tag);
        yes(Version.internalVersion(source,fixture).equals(base+"+dev1."+second),"unrelated tags excluded");
        git(fixture,"switch","-qc","dev/2.9-ui2");yes(Version.internalVersion(source,fixture).equals(base+"+dev.ui2.1."+second),"task version");
        git(fixture,"switch","-q","dev/2.9");git(fixture,"tag",Version.releaseTag(base)+"+stage1");
        yes(Version.internalVersion(source,fixture).equals(base+"+stage1"),"exact stage");
        git(fixture,"switch","-q","dev/2.9-ui2");yes(Version.internalVersion(source,fixture).equals(base+"+stage1+dev.ui2.0."+second),"task from stage");
        git(fixture,"switch","-q","dev/2.9");Path draft=fixture.resolve("draft");Files.writeString(draft,"synthetic");
        yes(Version.internalVersion(source,fixture).equals(base+"+stage1+dev0."+second+".dirty"),"dirty state");Files.delete(draft);
        String third=commit(fixture);yes(Version.internalVersion(source,fixture).equals(base+"+stage1+dev1."+third),"stage count");
        git(fixture,"switch","-qc","dev/2.9-config-editor");yes(Version.internalVersion(source,fixture).equals(base+"+stage1+dev.config-editor.1."+third),"named task");
        git(fixture,"checkout","-q","--detach");git(fixture,"tag",Version.releaseTag(base)+"+stage2");yes(Version.internalVersion(source,fixture).equals(base+"+stage2"),"detached stage");
        String last=commit(fixture);git(fixture,"tag",Version.releaseTag(source));yes(Version.internalVersion(source,fixture).equals(source+"+dev0."+last),"new release reset");
        git(fixture,"checkout","-q",first);yes(Version.internalVersion(source,fixture).equals(base+"+dev0."+first),"older point");
        var output=new ByteArrayOutputStream();PrintStream previous=System.out;
        try {System.setOut(new PrintStream(output,true,StandardCharsets.UTF_8));
            yes(Privacy.history(fixture,"history","HEAD"),"ordinary Git history valid");
        } finally {System.setOut(previous);}
        yes(output.toString(StandardCharsets.UTF_8).contains("not a full author/committer, binary or submodule privacy review"),"history coverage boundary visible");
        Path exported=Files.createDirectory(fixture.resolve("archive-export"));
        Files.writeString(exported.resolve("README.md"),"[example](missing.md)");
        rejects(()->Version.internalVersion(source,exported),"nested source export cannot derive parent Git identity");
        rejects(()->Privacy.history(exported,"history","HEAD"),"nested source export cannot scan parent history");
        rejects(()->Privacy.history(exported,"index","HEAD"),"nested source export cannot scan parent index");
        rejects(()->ReleaseWorkflow.run(exported,new String[]{"--pack-dir",exported.toString()}),"nested export cannot prepare release from parent repository");
        Checks.checkDocs(exported);assertions++;
        yes(Privacy.run(exported,new String[]{"worktree"})==0,"source export may inspect only its own files");
        var override=new HashMap<>(Map.of("GIT_DIR","synthetic-parent","git_work_tree","synthetic-parent","GIT_COMMON_DIR","synthetic-parent","GIT_INDEX_FILE","selected-index"));
        Version.removeRepositoryOverrides(override);
        yes(override.equals(Map.of("GIT_INDEX_FILE","selected-index")),"repository overrides removed, selected index preserved");
        Path shallow=work.resolve("shallow");git(work,"clone","-q","--depth","1",fixture.toUri().toString(),shallow.toString());rejects(()->Version.internalVersion(source,shallow),"shallow repo");
    }
    private static byte[] archive(String... names) throws Exception {
        var bytes=new ByteArrayOutputStream();try(var out=new ZipOutputStream(bytes)){for(String name:names){out.putNextEntry(new ZipEntry(name));out.write("fixture".getBytes(StandardCharsets.UTF_8));out.closeEntry();}}return bytes.toByteArray();
    }
    private static byte[] linkArchive() throws Exception {
        byte[] raw=archive("link");var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<raw.length-46;i++)if(b.getInt(i)==0x02014b50){b.putInt(i+38,0120777<<16);return raw;}
        throw new AssertionError("fixture lacks central ZIP directory");
    }
    private static void bootstrap(Path root,Path work) throws Exception {
        var data=Json.object(Json.read(root.resolve("gradle/rfg-offline-inputs.json")));
        var first=Json.object(Json.array(data.get("files")).get(0));RfgInputs.verify(RfgInputs.INDEX,Json.object(first.get("alternative")));assertions++;
        byte[] changed=Arrays.copyOf(RfgInputs.INDEX,RfgInputs.INDEX.length+1);rejects(()->RfgInputs.verify(changed,Json.object(first.get("alternative"))),"changed pinned projection");
        for(String url:RfgInputs.URLS)yes(RfgInputs.allowed(java.net.URI.create(url)),"pinned URL");
        for(String url:List.of("http://example.com/file","https://example.com/file"))yes(!RfgInputs.allowed(java.net.URI.create(url)),"foreign URL");
        yes(!RfgInputs.allowed(new java.net.URI("https","example.com","piston-meta.mojang.com",-1,"/file",null,null)),"URL user information forbidden");
        Path target=work.resolve("tree");RfgInputs.extract(archive("x.txt","dir/y"),target,false);RfgInputs.extract(archive("x.txt"),target,false);
        yes(Files.readString(target.resolve("x.txt")).equals("fixture"),"same member unchanged");
        for(String name:List.of("../outside","/outside","a/../outside","back\\slash","a:escape","NUL.txt","COM1/file","a/CON","a/ctrl"+((char)1)))rejects(()->RfgInputs.extract(archive(name),target,false),"unsafe ZIP name");
        rejects(()->RfgInputs.extract(linkArchive(),target,false),"link ZIP mode");rejects(()->RfgInputs.extract(archive("dupe","DUPE"),target,false),"case collision");
        rejects(()->RfgInputs.extract(archive("x.txt"),target,true),"unapproved duplicate exception");
        Files.writeString(target.resolve("x.txt"),"other");rejects(()->RfgInputs.extract(archive("x.txt"),target,false),"conflicting existing member");yes(Files.readString(target.resolve("x.txt")).equals("other"),"original preserved");
        yes(!Files.exists(work.resolve("outside")),"no escaping file");
        // Explicit preparation can reuse a verified input, but must not accept
        // a conflicting file or a partial/extra-member tree.
        Path fixed=work.resolve("fixed-input");byte[] fixedBytes="fixture".getBytes(StandardCharsets.UTF_8);
        Files.write(fixed,fixedBytes);
        var fixedEntry=new HashMap<String,Object>(Map.of("path","synthetic","bytes",fixedBytes.length,"sha256",Gradle.digest(fixedBytes)));
        yes(Arrays.equals(RfgInputs.verifiedFile(fixed,fixedEntry),fixedBytes),"Reuse exact prepared file");
        Files.writeString(fixed,"changed");rejects(()->RfgInputs.verifiedFile(fixed,fixedEntry),"Conflicting fixed input retained");
        yes(Files.readString(fixed).equals("changed"),"No overwrite of fixed input");
        Path fixedTree=Files.createDirectory(work.resolve("fixed-tree"));Files.write(fixedTree.resolve("member"),fixedBytes);
        String treeHash=Gradle.digest(("member\0"+Gradle.digest(fixedBytes)+"\n").getBytes(StandardCharsets.UTF_8));
        var treeEntry=new HashMap<String,Object>(Map.of("path","synthetic-tree","files",1,"bytes",fixedBytes.length,"treeSha256",treeHash));
        RfgInputs.verifiedTree(fixedTree,treeEntry);assertions++;
        Files.writeString(fixedTree.resolve("unknown"),"keep");
        rejects(()->RfgInputs.verifiedTree(fixedTree,treeEntry),"Unknown tree member cannot count as prepared");
        yes(Files.readString(fixedTree.resolve("unknown")).equals("keep"),"Unknown tree member retained");
        Path foreign=Files.createDirectory(work.resolve("foreign"));Path base=foreign.resolve("build/gradle");Files.createDirectories(base);Files.writeString(base.resolve("keep"),"unknown");
        rejects(()->Gradle.workspace(foreign),"unowned workspace");yes(Files.readString(base.resolve("keep")).equals("unknown"),"unknown preserved");
        Path clean=Files.createDirectory(work.resolve("owned"));Path owned=Gradle.workspace(clean);Path cache=owned.resolve("user-home/wrapper/dists/gradle-9.7.1-bin/1w1c7tv4s851m17nbqdsro2tv");Path lib=cache.resolve("gradle-9.7.1/lib");Files.createDirectories(lib);
        rejects(()->Gradle.requireCached(cache),"missing wrapper marker");Files.writeString(cache.resolve("gradle-9.7.1-bin.zip.ok"),"");rejects(()->Gradle.requireCached(cache),"missing launcher");Files.writeString(lib.resolve("gradle-launcher-9.7.1.jar"),"synthetic");
        Files.createDirectory(cache.resolve("unexpected"));rejects(()->Gradle.requireCached(cache),"multiple distribution dirs");Files.delete(cache.resolve("unexpected"));Gradle.requireCached(cache);assertions++;
        Path result=Gradle.newResult(clean);yes(result.getParent().equals(owned.resolve("results"))&&Gradle.empty(result),"unique result");
        rejects(()->Gradle.prepare(clean),"interrupted cache requires explicit rename");yes(Files.exists(lib.resolve("gradle-launcher-9.7.1.jar")),"interrupted cache preserved");
        byte[] props=Files.readAllBytes(root.resolve("gradle/wrapper/gradle-wrapper.properties"));yes(Gradle.wrapperPropertiesOk(props),"approved props");yes(!Gradle.wrapperPropertiesOk("distributionUrl=invalid".getBytes(StandardCharsets.UTF_8)),"bad props");
    }
    private static void environment(Path work) throws Exception {
        Path standalone=JavaChecks.sandbox(Path.of("").toAbsolutePath().normalize(),"m-proof",false);
        yes(standalone.getParent().endsWith(Path.of("build/sandbox")),"maintenance scratch avoids candidate nesting");
        JavaChecks.cleanup(standalone);
        Path other=Files.createDirectory(work.resolve("previous"));Files.writeString(other.resolve("keep"),"synthetic");
        Path scratch=Files.createDirectory(work.resolve("owned-scratch"));JavaChecks.cleanup(scratch);yes(!Files.exists(scratch)&&Files.exists(other.resolve("keep")),"only owned scratch cleaned");
        Map<String,String> original=Map.of("Path","synthetic-bin","GTNH_INSTANCES","foreign","JDK8_HOME","jdk8","JDK17_HOME","jdk17","JAVA_HOME","jdk25");
        var retained=Gradle.retainedEnvironment(original,true);
        yes(retained.get("PATH").equals("synthetic-bin")&&!retained.containsKey("Path")&&!retained.containsKey("GTNH_INSTANCES"),"Windows PATH case preserved and normalized");
        yes(!Gradle.retainedEnvironment(original,false).containsKey("Path"),"POSIX exact environment key");
        yes(retained.get("JDK17_HOME").equals("jdk17"),"Required cold RFG decompiler toolchain retained");
        Map<String,String> env=JavaChecks.environment(work);
        yes(env.keySet().stream().noneMatch(key->key.toUpperCase(Locale.ROOT).startsWith("GTNH_")||List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","APPDATA","PRISMLAUNCHER_DATA_DIR","MULTIMC_DATA_DIR","XDG_DATA_HOME").contains(key.toUpperCase(Locale.ROOT))),"isolated env");
        yes(env.get("TEMP").equals(work.toString()),"isolated temp");
    }
    private static void privacyScope(Path root,Path work) throws Exception {
        Path exported=Files.createDirectory(work.resolve("source-export"));
        Files.writeString(exported.resolve("README.md"),"[example](missing.md)");
        Checks.checkDocs(exported);assertions++;
        byte[] wrapper=Files.readAllBytes(root.resolve("gradle/wrapper/gradle-wrapper.jar"));
        yes(!Privacy.scan("other.jar",wrapper,"",true),"audited wrapper hash does not authorize another path");
        String pinnedJdk="java-version: '25.0.5."+"1+2'";
        yes(Privacy.textIssues(".github/workflows/ci.yml",pinnedJdk).isEmpty(),"Pinned JEP 322 version is not an IP");
        yes(Privacy.textIssues("unrelated.txt",pinnedJdk).contains("IPv4"),"Exact path exemption only");
        yes(Privacy.textIssues(".github/workflows/ci.yml",pinnedJdk+" # extra").contains("IPv4"),"Exact line exemption only");
        for(var byFile:Privacy.PUBLIC.entrySet())for(String line:byFile.getValue().keySet()) {
            yes(Privacy.textIssues(byFile.getKey(),line).isEmpty(),"approved exact source address");
            yes(Privacy.textIssues("other/"+byFile.getKey(),line).contains("server"),"address exception bound to actual path");
            yes(Privacy.textIssues(byFile.getKey(),line+" # extra").contains("server"),"address exception bound to exact line");
            yes(Privacy.textIssues(byFile.getKey(),line+" password="+"x".repeat(12)).contains("credential"),"address exception does not waive credentials");
        }
    }
}
