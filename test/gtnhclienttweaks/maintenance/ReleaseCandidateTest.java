package gtnhclienttweaks.maintenance;

import java.nio.file.*;
import java.util.*;
import static gtnhclienttweaks.maintenance.Release.*;
import static gtnhclienttweaks.maintenance.ReleaseWorkflow.*;

public final class ReleaseCandidateTest {
    static void check(boolean value,String context){if(!value)throw new AssertionError(context);}
    static void reject(ReleaseTest.Action a,String context)throws Exception{try{a.run();}catch(Exception e){return;}throw new AssertionError(context);}
    static void put(Path p,byte[] raw)throws Exception{Files.createDirectories(p.getParent());Files.write(p,raw);}
    static void git(ReleaseWorkflow flow,String... args)throws Exception{flow.git(args);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("release-synthetic-");var flow=new ReleaseWorkflow(root);
        // Isolated Git object database and local config; no origin network operations.
        git(flow,"init","-q","-b","2.9");git(flow,"config","user.name","Fixture");git(flow,"config","user.email","fixture@example.com");
        git(flow,"config","commit.gpgsign","false");git(flow,"config","core.autocrlf","false");
        String version="2.9-0.4.2";var n=Names.of(version);byte[] mcmod=bytes("[{\"version\":\""+version+"\"}]");
        put(root.resolve("mcmod.info"),mcmod);put(root.resolve(n.note()),bytes("### Topic\n- New feature\n"));put(root.resolve("README.md"),bytes("README"));
        put(root.resolve("tools/versions.txt"),bytes("2.9.0\n2.9.1\n2.9.2\n2.9.3\n"));put(root.resolve(".gitignore"),bytes("build/\n"));
        git(flow,"add",".");git(flow,"commit","-qm","Source");String head=flow.g("rev-parse","HEAD"),tree=flow.g("rev-parse","HEAD^{tree}");
        git(flow,"update-ref","refs/remotes/origin/2.9",head);
        git(flow,"switch","-qc","gh-pages");
        byte[] jar=ReleaseTest.jar(mcmod,1000000000000L);
        var before=ReleaseTest.item("2.9-0.4.1",jar,true);
        put(root.resolve(n.publicPath()),encode(before));put(root.resolve("index.html"),bytes("Old index"));
        git(flow,"add",".");git(flow,"commit","-qm","Pages");String pages=flow.g("rev-parse","HEAD");
        git(flow,"update-ref","refs/remotes/origin/gh-pages",pages);git(flow,"switch","-q","2.9");
        var start=flow.state(n);check(start.head().equals(head)&&start.pages().equals(pages),"Cached exact mainline and Pages");
        Path output=root.resolve("build/out");Files.createDirectories(output);
        put(output.resolve(n.jar()),jar);put(output.resolve(n.stem()+"-preview.html"),bytes("Index"));put(output.resolve("pages/index.html"),bytes("Index"));
        var input=obj("name","jvm","size",100L,"sha256",sha(bytes("input")));
        put(output.resolve(n.inputs()),encode(obj("artifactSha256",sha(jar),"inputs",obj("target",8L,"javacVersion","fixture","compiler",List.of(input),"classpath",List.of(input)))));
        var h=flow.history(n,pages);check(h.history().keySet().equals(Set.of("2.9-0.4.1")),"Actual history from cached Git object");
        var files=flow.generate(n,head,h,output);var c=flow.validate(n,head,tree,pages,files);
        check(c.manifest().get("gtnhRange").equals("2.9.0–2.9.3"),"Public pack range");
        Path candidate=root.resolve("build/reviewed");Files.createDirectories(candidate);var records=new TreeMap<String,Object>();
        for(var e:files.entrySet()){writeNew(candidate.resolve(e.getKey()),e.getValue());records.put(e.getKey(),obj("size",(long)e.getValue().length,"sha256",sha(e.getValue())));}
        Path review=candidate.resolve("metadata.json");var meta=obj("artifactContract","exact-v1","sourceCommit",head,"sourceTree",tree,"cachedPagesCommit",pages,"version",version,"files",records);
        byte[] raw=encode(meta);writeNew(review,raw);var reviewed=flow.approved(n,review,sha(raw));check(eq(c.jar(),reviewed.jar()),"Approval reads actual original");
        check(flow.sourceNames().equals(n) && approvedNames(review,sha(raw)).equals(n),"Derived committed and approved identities");
        reject(()->approvedNames(review,sha(bytes("wrong"))),"Do not derive identity from unapproved metadata");
        reject(()->flow.approved(n,review,sha(bytes("wrong"))),"Wrong approval digest accepted");
        put(candidate.resolve(n.body()),bytes("Tampered"));
        reject(()->flow.approved(n,review,sha(raw)),"Tampered approved material");
        reject(()->flow.unchanged(reviewed,review,sha(raw)),"Changed approved bytes must be rechecked before side effect");
        put(candidate.resolve(n.body()),c.body());flow.unchanged(c,review,sha(raw));
        var bad=new TreeMap<>(files);bad.put("mcmod.info",bytes("[]"));reject(()->flow.validate(n,head,tree,pages,bad),"Source detached from commit");
        var badInputs=new TreeMap<>(files);badInputs.put(n.inputs(),bytes("{}"));reject(()->flow.validate(n,head,tree,pages,badInputs),"Candidate inputs detached");
        put(root.resolve(n.note()),bytes("Dirty"));reject(()->flow.state(n),"Dirty source accepted");
        git(flow,"checkout","--",n.note());git(flow,"tag","v"+version,head);reject(()->flow.state(n),"Historical same-version tag conflict");
        Path shared=root.resolve("build/shared.md");
        Files.createLink(shared,candidate.resolve(n.body()));
        reject(()->flow.approved(n,review,sha(raw)),"Arbitrary extra hardlink must invalidate reviewed file");
        reject(()->flow.unchanged(reviewed,review,sha(raw)),"Reused semantic proof must still reject changed link ownership");
        Files.delete(shared);flow.unchanged(c,review,sha(raw));
        // Production effective URL/config check is entirely local, not a remote query.
        flow.git("remote","add","origin",ORIGIN);
        var realTarget=new ReleasePublication(flow);realTarget.checkTarget();
        for(String key:List.of("push.followTags","remote.origin.mirror")){
            flow.git("config",key,"true");reject(realTarget::checkTarget,"Unsafe effective push option accepted");flow.git("config","--unset-all",key);
        }
        flow.git("config","--add","remote.origin.pushurl",ORIGIN);
        flow.git("config","--add","remote.origin.pushurl","https://unexpected.example.com/");
        reject(realTarget::checkTarget,"Multiple effective push URLs accepted");
        System.out.println("Release candidate synthetic Git, immutable approval, source, history and conflict checks passed.");
    }
}
