package gtnhclienttweaks.maintenance;

import java.nio.file.*;
import java.util.*;
import static gtnhclienttweaks.maintenance.Release.*;
import static gtnhclienttweaks.maintenance.ReleaseWorkflow.*;

/** The actual publish() orchestration with local bare Git and an in-memory API. */
public final class ReleaseOrchestrationTest {
    static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    static void reject(ReleaseTest.Action a,String context)throws Exception{try{a.run();}catch(Exception e){return;}throw new AssertionError(context);}
    static void put(Path p,byte[] raw)throws Exception{Files.createDirectories(p.getParent());Files.write(p,raw);}
    static final class Fixture {
        final Path root,origin,output,approval;final Names n;final ReleaseWorkflow flow;final ReleasePublication pub;
        final ReleaseTest.Fake api; final String digest,head,pages;
        boolean breakAfterTag,changeDuringBuild,wrongAnonymous,changeAfterTag,changeBeforePages,changeReviewDuringBuild,interruptBeforeTagPush;int tagPush,pagesPush,builds;
        Fixture() throws Exception{
            Path temp=Files.createTempDirectory("release-orchestration-");root=temp.resolve("work");origin=temp.resolve("remote.git");
            Files.createDirectory(root);Files.createDirectory(origin);n=Names.of("2.9-0.4.2");output=root.resolve("build/out");
            flow=new ReleaseWorkflow(root){
                @Override Path build(Names names,Path packs,boolean compare,boolean candidate)throws Exception{
                    check(compare&&candidate,"Only lightweight candidate rebuild");builds++;
                                        if(changeDuringBuild){new ReleaseWorkflow(origin).git("update-ref","refs/heads/2.9",pages);}
                    if(changeReviewDuringBuild)put(approval,bytes("{}"));
                    return output;
                }
            };
            flow.git("init","-q","-b","2.9");flow.git("config","user.name","Fixture");flow.git("config","user.email","fixture@example.com");
            flow.git("config","commit.gpgsign","false");flow.git("config","core.autocrlf","false");
            byte[] mcmod=bytes("[{\"version\":\""+n.version()+"\"}]");put(root.resolve("mcmod.info"),mcmod);
            put(root.resolve(n.note()),bytes("### Topic\n- New\n"));put(root.resolve("README.md"),bytes("README"));
            put(root.resolve("tools/versions.txt"),bytes("2.9.0\n2.9.3\n"));put(root.resolve(".gitignore"),bytes("build/\n"));
            flow.git("add",".");flow.git("commit","-qm","Source");head=flow.g("rev-parse","HEAD");String tree=flow.g("rev-parse","HEAD^{tree}");
            flow.git("switch","-qc","gh-pages");byte[] jar=ReleaseTest.jar(mcmod,1000000000000L);
            var before=ReleaseTest.item("2.9-0.4.1",jar,true);
            put(root.resolve(n.publicPath()),encode(before));put(root.resolve("index.html"),bytes("Old index"));
            flow.git("add",".");flow.git("commit","-qm","Pages");pages=flow.g("rev-parse","HEAD");flow.git("switch","-q","2.9");
            var bare=new ReleaseWorkflow(origin);bare.git("init","--bare","-q");flow.git("remote","add","origin",origin.toString());
            flow.git("push","-q","origin","refs/heads/2.9","refs/heads/gh-pages");flow.git("fetch","-q","origin");
            put(output.resolve(n.jar()),jar);put(output.resolve(n.stem()+"-preview.html"),bytes("Index"));
            put(output.resolve("pages/index.html"),bytes("Index"));var input=obj("name","jvm","size",100L,"sha256",sha(bytes("input")));
            put(output.resolve(n.inputs()),encode(obj("artifactSha256",sha(jar),"inputs",obj("target",8L,"javacVersion","fixture","compiler",List.of(input),"classpath",List.of(input)))));
            var h=flow.history(n,pages);var files=flow.generate(n,head,h,output);
            var c=flow.validate(n,head,tree,pages,files);api=new ReleaseTest.Fake(item(c.manifest(),false),jar);
            Path candidate=root.resolve("build/reviewed");Files.createDirectories(candidate);var records=new TreeMap<String,Object>();
            for(var e:files.entrySet()){writeNew(candidate.resolve(e.getKey()),e.getValue());records.put(e.getKey(),obj("size",(long)e.getValue().length,"sha256",sha(e.getValue())));}
            approval=candidate.resolve("metadata.json");var meta=obj("artifactContract","exact-v1","sourceCommit",head,"sourceTree",tree,"cachedPagesCommit",pages,"version",n.version(),"files",records);
            byte[] raw=encode(meta);writeNew(approval,raw);digest=sha(raw);
            pub=new ReleasePublication(flow,ignored->new ReleasePublication.Remote(){
                public Object request(String path,Object payload,String method)throws Exception{
                    if(path.equals("/latest"))return obj("tag_name",n.tag());return api.request(path,payload,method);
                }
                public byte[] download(String url,int limit)throws Exception{
                    if(url.startsWith(SITE))return bare.git("show","refs/heads/gh-pages:"+n.publicPath());
                                        if(changeBeforePages){changeBeforePages=false;bare.git("update-ref","refs/heads/gh-pages",head);}
                    if(wrongAnonymous)return bytes("Wrong");return api.download(url,limit);
                }
                public void pause(){}
            }){
                @Override void checkTarget()throws Exception{
                    // Test-only target is the isolated bare repo, with the real ref/config/push methods.
                    check(flow.g("remote","get-url","origin").equals(origin.toString()),"Isolated remote only");
                    for(String key:List.of("push.followTags","remote.origin.mirror"))
                        require(flow.g("config","--type=bool","--default=false","--get",key).equals("false"),"Unsafe test push config");
                }
                @Override void push(String object,String ref,Names names)throws Exception{
                    if(interruptBeforeTagPush&&ref.startsWith("refs/tags/")){interruptBeforeTagPush=false;throw new java.io.IOException("synthetic local tag before push");}
                    super.push(object,ref,names);
                    if(ref.equals("refs/heads/gh-pages"))pagesPush++;else{tagPush++;if(changeAfterTag){changeAfterTag=false;bare.git("update-ref","refs/heads/2.9",pages);}
                        if(breakAfterTag){breakAfterTag=false;throw new java.io.IOException("synthetic tag push timeout");}}
                }
            };
        }
        void run()throws Exception{pub.publish(n,approval,digest);}
        String remotePages()throws Exception{return new ReleaseWorkflow(origin).g("rev-parse","refs/heads/gh-pages");}
        void advanceSource()throws Exception{
            put(root.resolve("README.md"),bytes("Later legitimate work"));flow.git("add","README.md");flow.git("commit","-qm","Later");flow.git("push","-q","origin","refs/heads/2.9");
        }
    }
    public static void main(String[] args)throws Exception{
        var a=new Fixture();
        reject(()->ReleaseWorkflow.run(a.root,new String[]{"--publish",a.n.version(),"--approved",a.approval.toString(),"--approved-sha256",a.digest}),"No explicit authorization");
        reject(()->ReleaseWorkflow.run(a.root,new String[]{"--publish","--approved",a.approval.toString(),"--approved-sha256",a.digest,"--authorize-tag",a.n.tag()}),"Derived identity still requires online scope");
        check(a.tagPush==0&&a.pagesPush==0&&a.builds==0,"No authorization means no side effects");
        reject(()->a.pub.publish(a.n,a.approval,sha(bytes("Wrong digest"))),"Wrong approval accepted");
        check(a.tagPush==0&&a.pagesPush==0,"Wrong approval must stop");
        a.run();check(a.tagPush==1&&a.pagesPush==1&&a.api.upload==1&&a.api.publish==1&&a.builds==1,"Ordered successful publish");
                check(!a.remotePages().equals(a.pages),"Pages really advanced");
        var bare=new ReleaseWorkflow(a.origin);
        check(new HashSet<>(bare.g("diff-tree","--no-commit-id","--name-only","-r",a.pages,a.remotePages()).lines().toList()).equals(Set.of("index.html",a.n.publicPath())),"Pages tree changes exactly two approved paths");
        a.advanceSource();a.run();check(a.tagPush==1&&a.pagesPush==1&&a.api.upload==1&&a.api.publish==1&&a.builds==1,"Mainline advances, completed batch resumes without mutations");
        var b=new Fixture();b.wrongAnonymous=true;reject(b::run,"Bad anonymous bytes accepted");
        check(b.tagPush==1&&b.pagesPush==0&&b.remotePages().equals(b.pages),"Anonymous bytes gate Pages");
        b.wrongAnonymous=false;b.run();check(b.tagPush==1&&b.pagesPush==1&&b.api.upload==1,"Anonymous retry no repeat push or upload");
        var c=new Fixture();c.breakAfterTag=true;reject(c::run,"Expected interruption");
        check(c.tagPush==1&&c.pagesPush==0,"Tag pushed but publication interrupted");
        c.advanceSource();c.run();check(c.tagPush==1&&c.pagesPush==1&&c.builds==1,"Verified exact tag resumes after real source advancement");
        var d=new Fixture();d.changeDuringBuild=true;reject(d::run,"Remote change during rebuild accepted");
        check(d.tagPush==0&&d.pagesPush==0,"Remote ref race stopped before tag");
        var e=new Fixture();e.flow.git("config","push.followTags","true");reject(e::run,"Unsafe push config accepted");check(e.tagPush==0,"Scope conflict stopped");
        var f=new Fixture();new ReleaseWorkflow(f.origin).git("update-ref","refs/tags/v"+f.n.version(),f.head);reject(f::run,"Legacy same-version remote tag accepted");check(f.tagPush==0,"Conflicting remote tag stopped");
        var g=new Fixture();g.changeAfterTag=true;reject(g::run,"Remote changed after actual tag push");
        check(g.tagPush==1&&g.api.create==0&&g.pagesPush==0,"Changed source stops before public Release");
        var h=new Fixture();h.changeBeforePages=true;reject(h::run,"Pages changed after verified public JAR");
        check(h.tagPush==1&&h.api.publish==1&&h.pagesPush==0,"Changed remote Pages prevents overwrite");
        var i=new Fixture();i.changeReviewDuringBuild=true;reject(i::run,"Approval changed during build");
        check(i.tagPush==0&&i.api.create==0,"Recheck approval before tag");
        var j=new Fixture();j.interruptBeforeTagPush=true;reject(j::run,"Tag creation then interruption");
        check(j.tagPush==0&&j.flow.localTag(j.n),"Only local tag exists");
        j.advanceSource();reject(j::run,"Unpushed local tag cannot authorize old source after mainline advances");
        check(j.tagPush==0&&j.pagesPush==0,"Local tag alone is not publication proof");
        System.out.println("Release orchestration: isolated Git + fake API, approval, race, anonymous gate, resume and conflict checks passed.");
    }
}
