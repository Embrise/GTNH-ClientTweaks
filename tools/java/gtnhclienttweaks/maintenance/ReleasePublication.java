package gtnhclienttweaks.maintenance;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import static gtnhclienttweaks.maintenance.Release.*;
import static gtnhclienttweaks.maintenance.ReleaseWorkflow.*;

/** Publication protocol: immutable tag, release/asset readback, anonymous download, then Pages. */
class ReleasePublication {
    final ReleaseWorkflow flow;
    interface RemoteFactory {Remote open(ReleaseWorkflow flow)throws Exception;}
    private final RemoteFactory remoteFactory;
    ReleasePublication(ReleaseWorkflow flow){this(flow,HttpRemote::new);}
    ReleasePublication(ReleaseWorkflow flow, RemoteFactory remoteFactory){this.flow=flow;this.remoteFactory=remoteFactory;}
    interface Remote {
        Object request(String path,Object payload,String method) throws Exception;
        byte[] download(String url,int limit) throws Exception;
        default Object get(String path)throws Exception{return request(path,null,"GET");}
        default void pause() throws Exception {Thread.sleep(10000);}
    }
    static final class HttpRemote implements Remote {
        private final String auth;
        private final HttpClient api=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).followRedirects(HttpClient.Redirect.NEVER).build();
        private final HttpClient anonymous=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpRemote(ReleaseWorkflow f)throws Exception {
            String result=utf8(f.git(bytes("protocol=https\nhost=github.com\n\n"),Map.of(),"credential","fill"));
            auth=result.lines().map(s->s.split("=",2))
                .filter(field->field.length==2&&field[0].equals("password"))
                .map(field->field[1]).findFirst().orElseThrow();
            require(!auth.isBlank(),"Missing authorized GitHub authentication");
        }
        public Object request(String path,Object payload,String method)throws Exception {
            require(path.matches("(?:/\\d+(?:/assets\\?name=GTNH-ClientTweaks-[a-z0-9.-]+\\.jar)?|/latest|\\?per_page=100(?:&page=[0-9]+)?|)"),"Unexpected GitHub API path");
            String base="https://"+(payload instanceof byte[]?"uploads":"api")+".github.com/repos/Embrise/GTNH-ClientTweaks/releases";
            var b=HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(60))
              .header("Authorization","Bearer "+auth).header("Accept","application/vnd.github+json")
              .header("X-GitHub-Api-Version","2022-11-28");
            if(payload!=null)b.header("Content-Type",payload instanceof byte[]?"application/java-archive":"application/json");
            byte[] raw=payload instanceof byte[] a?a:payload==null?null:encode(payload);
            var response=api.send(b.method(method,raw==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(raw)).build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var in=response.body()){require(response.statusCode()>=200&&response.statusCode()<300,"GitHub API status "+response.statusCode());byte[] data=in.readNBytes(4*1024*1024+1);require(data.length<=4*1024*1024,"GitHub response too large");return json(data);}
        }
        public byte[] download(String url,int limit)throws Exception {
            require(url.startsWith(ORIGIN+"/releases/download/")||url.startsWith(SITE+"update/"),"Unexpected public verification URL");
            var response=anonymous.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(45)).GET().build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var in=response.body()){if(response.statusCode()!=200)throw new IOException("Anonymous HTTP status "+response.statusCode());
                byte[] raw=in.readNBytes(limit+1);require(raw.length<=limit,"Anonymous response exceeds limit");return raw;}
        }
    }
    static long id(Object value){require(value instanceof Long n&&n>0,"Invalid remote object ID");return (Long)value;}
    static void checkRelease(Map<String,Object> record,long id,ReleaseNotes.Identity identity,String body,boolean preview,boolean draft) {
        require(exactNumber(record.get("id"),id)&&Boolean.valueOf(draft).equals(record.get("draft"))
           &&Boolean.valueOf(preview).equals(record.get("prerelease"))&&identity.tag().equals(record.get("tag_name"))
           &&("GTNH-ClientTweaks "+identity.tag()).equals(record.get("name"))
           &&string(record.getOrDefault("body","")).lines().toList().equals(body.lines().toList()),"Release identity or body conflict");
        if(!draft)require(identity.releaseUrl().equals(record.get("html_url")),"Unexpected public release URL");
    }
    static long checkAsset(List<?> assets,ReleaseNotes.Identity identity,byte[] jar)throws Exception {
        require(assets.size()==1,"Expected one release asset");var a=map(assets.get(0));
        require(identity.fileName().equals(a.get("name"))&&exactNumber(a.get("size"),jar.length)
           &&"uploaded".equals(a.get("state"))&&("sha256:"+sha(jar)).equals(a.get("digest")),"Asset differs from approved bytes");
        return id(a.get("id"));
    }
    static void publicJar(Remote remote,Map<String,Object> item,String body,byte[] jar,boolean preview)throws Exception {
        var identity=ReleaseNotes.existing(item);require(identity.equals(ReleaseNotes.identity(identity.version())),"Historical tags are read-only");
        var matches=new ArrayList<Map<String,Object>>();
        for(int page=1;;page++){
            var all=list(remote.get(page==1?"?per_page=100":"?per_page=100&page="+page));
            for(Object o:all)if(identity.tag().equals(map(o).get("tag_name")))matches.add(map(o));
            if(all.size()<100)break;require(page<100,"Release history retrieval limit");
        }
        require(matches.size()<=1,"Duplicate release");
        var release=matches.isEmpty()?map(remote.request("",obj("tag_name",identity.tag(),"name","GTNH-ClientTweaks "+identity.tag(),
             "draft",true,"prerelease",preview,"body",body,"make_latest","false"),"POST")):matches.get(0);
        long releaseId=id(release.get("id"));String path="/"+releaseId;Long assetId=null;
        if(Boolean.TRUE.equals(release.get("draft"))){
            checkRelease(release,releaseId,identity,body,preview,true);
            if(list(release.get("assets")).isEmpty()){
                assetId=checkAsset(List.of(remote.request(path+"/assets?name="+identity.fileName(),jar,"POST")),identity,jar);
                release=map(remote.get(path));checkRelease(release,releaseId,identity,body,preview,true);
            }
            long current=checkAsset(list(release.get("assets")),identity,jar);
            require(assetId==null||assetId==current,"Asset ID changed before public release");assetId=current;
            remote.request(path,obj("draft",false,"prerelease",preview,"make_latest",preview?"false":"true"),"PATCH");
            release=map(remote.get(path));
        }
        checkRelease(release,releaseId,identity,body,preview,false);
        long current=checkAsset(list(release.get("assets")),identity,jar);
        require(assetId==null||assetId==current,"Published asset ID changed");
        require(identity.downloadUrl().equals(map(list(release.get("assets")).get(0)).get("browser_download_url")),"Unexpected public asset URL");
        for(int i=0;i<4;i++){
            try{if(eq(remote.download(identity.downloadUrl(),jar.length),jar))return;}catch(IOException e){if(i==3)throw e;}
            if(i<3)remote.pause();
        }
        throw new IllegalArgumentException("Anonymous JAR bytes differ; retry same reviewed batch");
    }
    record Refs(String source,String pages,String tag) {}
    void checkTarget() throws Exception {
        for(String[] args:new String[][]{{"remote","get-url","--all","origin"},{"remote","get-url","--push","--all","origin"}}){
            String url=flow.g(args);require(url.equals(ORIGIN)||url.equals(ORIGIN+".git"),"Unexpected effective origin URL");
        }
        for(String key:List.of("push.followTags","remote.origin.mirror"))
            require(flow.g("config","--type=bool","--default=false","--get",key).equals("false"),"Unsafe effective "+key);
    }
    Refs refs(Names n)throws Exception {
        String source="refs/heads/"+n.track(),pages="refs/heads/gh-pages",tag="refs/tags/"+n.tag();
        var values=new HashMap<String,String>();
        for(String row:flow.g("ls-remote","--refs","origin",source,pages,tag,tag+"/*","refs/tags/v"+n.version()).lines().toList()){
            String[] fields=row.split("\\t",-1);require(fields.length==2&&commit(fields[0])&&Set.of(source,pages,tag).contains(fields[1])
               &&values.put(fields[1],fields[0])==null,"Remote tag/reference conflict");
        }
        require(values.containsKey(source)&&values.containsKey(pages),"Missing remote branch");
        return new Refs(values.get(source),values.get(pages),values.get(tag));
    }
    void push(String object,String ref,Names n)throws Exception {
        require(commit(object)&&(ref.equals("refs/heads/gh-pages")||ref.equals("refs/tags/"+n.tag())),"Unexpected publication push scope");
        checkTarget();flow.git("push","--no-follow-tags","--no-mirror","origin",object+":"+ref);
    }
    void pages(String parent,Candidate c)throws Exception {
        Path tmp=Files.createTempDirectory(flow.root.resolve("build"),"release-index-");
        Path index=tmp.resolve("index");var env=Map.of("GIT_INDEX_FILE",index.toString());
        try{
            flow.git(null,env,"read-tree",parent);
            for(var item:Map.of(c.names().publicPath(),c.update(),"index.html",c.index()).entrySet()){
                String blob=utf8(flow.git(item.getValue(),env,"hash-object","-w","--stdin")).strip();
                flow.git(null,env,"update-index","--add","--cacheinfo","100644",blob,item.getKey());
            }
            String tree=utf8(flow.git(null,env,"write-tree")).strip();
            String commit=utf8(flow.git(null,env,"commit-tree",tree,"-p",parent,"-m","chore(pages): 同步 "+c.names().version())).strip();
            push(commit,"refs/heads/gh-pages",c.names());
        }finally{Files.deleteIfExists(index);Files.deleteIfExists(tmp);}
    }
    record Snapshot(Map<String,Object> manifest,byte[] index){
        boolean matches(Snapshot other){return manifest.equals(other.manifest)&&eq(index,other.index);}
    }
    Snapshot snap(Names n,String commit)throws Exception{
        flow.exact(commit);return new Snapshot(manifest(flow.git("show",commit+":"+n.publicPath())),flow.git("show",commit+":index.html"));
    }
    String workspace(Names n)throws Exception {
        require(flow.g("branch","--show-current").equals(n.track())&&flow.g("status","--porcelain","-uall").isEmpty(),"Release requires clean mainline");
        return flow.g("rev-parse","HEAD");
    }
    void firstSource(Names n,Candidate c,String local,Refs remote)throws Exception{
        require(c.head().equals(local)&&c.head().equals(remote.source())&&n.version().equals(sourceVersion(read(flow.root.resolve("mcmod.info")))),"Approved mainline changed");
        for(String name:n.sources())same(c.files().get(name),read(flow.root.resolve(name)),"Approved checkout changed");
    }
    static Map<String,Object> marker(String sha,String parent,Candidate c)throws Exception{
        return obj("contract","exact-v1","approval",sha.toLowerCase(Locale.ROOT),"parent",parent,"verified",
           List.of(c.head(),sha(c.jar()),sha(c.body()),sha(c.update()),sha(c.index())));
    }
    void publish(Names n,Path approved,String approval)throws Exception {
        // Only called after explicit exact tag and network authorization in CLI.
        Candidate c=flow.approved(n,approved,approval);String local=workspace(n);checkTarget();
        boolean tagged=flow.localTag(n);String localTag=tagged?flow.g("rev-parse","refs/tags/"+n.tag()):null;
        flow.git("fetch","--quiet","origin","--tags");
        Refs initial=refs(n);require(flow.g("rev-parse","origin/"+n.track()).equals(initial.source)
             &&flow.g("rev-parse","origin/gh-pages").equals(initial.pages)&&flow.localTag(n)==tagged,"Remote refs changed during fetch");
        boolean pushed=tagged&&Objects.equals(localTag,initial.tag);
        require(pushed||initial.tag==null,"Remote tag conflicts with batch");
        if(!pushed)firstSource(n,c,local,initial);else flow.git("merge-base","--is-ancestor",c.head(),initial.source);
        Snapshot base=snap(n,c.pages()), current=snap(n,initial.pages), desired=new Snapshot(c.manifest(),c.index());
        boolean published=pushed&&current.matches(desired);
        require(published||base.matches(current),"Approved Pages baseline changed");
        if(!published&& !c.pages().equals(initial.pages)){
            require(flow.history(n,initial.pages).history().equals(item(c.manifest(),n.preview()).get("history")),"Published history changed");
        }
        Path marker=flow.root.resolve("build/"+n.stem()+"-verified.json");
        String stagedParent=initial.pages;
        if(tagged){
            var old=map(json(read(marker)));stagedParent=string(old.get("parent"));
            require(old.equals(marker(approval,stagedParent,c))&&snap(n,stagedParent).matches(base)
                &&flow.g("rev-parse","refs/tags/"+n.tag()+"^{commit}").equals(c.head()),"Tag without matching verified batch");
        }
        Remote remote=remoteFactory.open(flow);
        if(!pushed)require(manifest(remote.download(SITE+n.publicPath()+"?check="+System.nanoTime(),MANIFEST_LIMIT)).equals(current.manifest),"Anonymous Pages differs from remote ref");
        if(!tagged){
            Path built=flow.build(n,null,true,true);
            var files=flow.generate(n,c.head(),flow.history(n,c.pages()),built);
            flow.compare(c,flow.validate(n,c.head(),c.tree(),c.pages(),files),false);
        }
        flow.unchanged(c,approved,approval);require(workspace(n).equals(local)&&refs(n).equals(initial)&&flow.localTag(n)==tagged,"Publication state changed during verification");
        checkTarget();
        var record=marker(approval,stagedParent,c);
        if(!tagged){
            if(!Files.exists(marker,LinkOption.NOFOLLOW_LINKS))writeNew(marker,encode(record));
            require(map(json(read(marker))).equals(record),"Existing verified marker differs");
            flow.git("tag",n.tag(),c.head());localTag=flow.g("rev-parse","refs/tags/"+n.tag());
        }else require(map(json(read(marker))).equals(record),"Verified batch changed");
        require(flow.g("rev-parse",localTag+"^{commit}").equals(c.head())&&workspace(n).equals(local)&&refs(n).equals(initial)
            &&flow.g("rev-parse","refs/tags/"+n.tag()).equals(localTag),"Tag or source moved before push");
        flow.unchanged(c,approved,approval);
        if(!pushed)push(localTag,"refs/tags/"+n.tag(),n);
        var expected=new Refs(initial.source,initial.pages,localTag);
        require(refs(n).equals(expected),"Remote refs changed after tag");
        publicJar(remote,item(c.manifest(),n.preview()),utf8(c.body()),c.jar(),n.preview());
        if(!published){require(refs(n).equals(expected),"Remote refs changed before Pages");pages(initial.pages,c);}
        boolean verified=false;
        for(int i=0;i<12;i++){try{if(manifest(remote.download(SITE+n.publicPath()+"?check="+System.nanoTime(),MANIFEST_LIMIT)).equals(c.manifest())){verified=true;break;}}catch(IOException e){if(i==11)throw e;}if(i<11)remote.pause();}
        require(verified,"Public Pages did not confirm; retry same authorized batch");
        require(ReleaseNotes.existing(c.manifest()).tag().equals(map(remote.get("/latest")).get("tag_name")),"Actual GitHub Latest differs");
        System.out.println("OK public JAR and Pages "+n.tag());
    }
}
