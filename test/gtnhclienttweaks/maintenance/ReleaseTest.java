package gtnhclienttweaks.maintenance;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import static gtnhclienttweaks.maintenance.Release.*;

public final class ReleaseTest {
    static int count;
    static void check(boolean pass,String name){if(!pass)throw new AssertionError(name);count++;}
    interface Action {void run()throws Exception;}
    static void reject(Action action,String name)throws Exception{try{action.run();}catch(Exception e){count++;return;}throw new AssertionError(name);}
    static byte[] jar(byte[] mcmod,long time)throws Exception {
        var out=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(out)){
            for(var name:List.of("mcmod.info","a.txt")){var entry=new ZipEntry(name);entry.setTime(time);zip.putNextEntry(entry);zip.write(name.equals("mcmod.info")?mcmod:bytes("fixture"));zip.closeEntry();}
        }return out.toByteArray();
    }
    static Map<String,Object> item(String version,byte[] jar,boolean legacy)throws Exception {
        var i=legacy?new ReleaseNotes.Identity(version,"v"+version):ReleaseNotes.identity(version);
        return obj("schemaVersion",1L,"track","2.9","version",version,"releaseUrl",i.releaseUrl(),"downloadUrl",i.downloadUrl(),"fileName",i.fileName(),
            "sha256",sha(jar),"size",(long)jar.length,"summary","Text");
    }
    static final class Fake implements ReleasePublication.Remote {
        final Map<String,Object> entry;final byte[] jar;Map<String,Object> release, asset;int create,upload,publish,download;
        boolean failUpload,failPatch,wrongDigest,wrongUrl,wrongBytes,wrongId,extraAsset;
        Fake(Map<String,Object> entry,byte[] jar){this.entry=entry;this.jar=jar;}
        public void pause(){}
        public byte[] download(String url,int limit){download++;check(url.equals(entry.get("downloadUrl")),"Only formal download URL");return wrongBytes?bytes("other"):jar;}
        public Object request(String path,Object payload,String method)throws Exception{
            if(path.startsWith("?"))return release==null?List.of():List.of(release);
            if(path.isEmpty()){
                create++;release=new LinkedHashMap<>(map(payload));release.put("id",1L);
                release.put("assets",new ArrayList<>());release.put("html_url","opaque draft");return release;
            }
            if(path.contains("/assets?")){
                upload++;same(jar,(byte[])payload,"Must upload approved original");
                asset=obj("id",2L,"name",entry.get("fileName"),"state","uploaded","size",(long)jar.length,
                     "digest","sha256:"+(wrongDigest?"invalid":sha(jar)),"browser_download_url","opaque draft");
                release.put("assets",List.of(asset));
                if(failUpload){failUpload=false;throw new IOException("synthetic upload timeout");}return asset;
            }
            if(method.equals("PATCH")){
                publish++;release.putAll(map(payload));release.put("html_url",wrongUrl?"bad":entry.get("releaseUrl"));
                asset.put("browser_download_url",entry.get("downloadUrl"));
                if(wrongId)asset.put("id",3L);
                if(extraAsset)release.put("assets",List.of(asset,asset));
                if(failPatch){failPatch=false;throw new IOException("synthetic publish timeout");}return release;
            }
            return release;
        }
    }
    static void go(Fake f)throws Exception{ReleasePublication.publicJar(f,f.entry,"Body\n",f.jar,false);}
    public static void main(String[] args)throws Exception{
        byte[] metadata=bytes("[{\"version\":\"2.9-0.4.2\"}]"), raw=jar(metadata,1000000000000L), other=jar(metadata,1100000000000L);
        check(!eq(raw,other)&&jarEntries(raw,metadata,"2.9-0.4.2").equals(jarEntries(other,metadata,"2.9-0.4.2")),"Container time independent; entries same");
        reject(()->jarEntries(raw,metadata,"2.9-0.4.3"),"Wrong jar version");
        byte[] crc=raw.clone();for(int i=0;i<crc.length-16;i++)if(crc[i]==0x50&&crc[i+1]==0x4b&&crc[i+2]==1&&crc[i+3]==2){crc[i+16]^=1;break;}
        reject(()->jarEntries(crc,metadata,"2.9-0.4.2"),"Wrong ZIP CRC");
        var current=item("2.9-0.4.2",raw,false);var historical=item("2.9-0.4.1",raw,true);
        check(ReleaseNotes.existing(historical).tag().equals("v2.9-0.4.1"),"Historical exact legacy tag");
        check(ReleaseNotes.identity("2.9-0.4.2").tag().equals("2.9-v0.4.2"),"Flat modern tag");
        check(ReleaseNotes.announcement("2.9-0.4.2-preview10").equals("releases/2.9/v0.4.2/preview10.md"),"Correct stage");
        reject(()->ReleaseNotes.identity("2.9-0.4.2+dev0.1234567"),"Dev not public");
        var bad=new LinkedHashMap<>(current);bad.put("downloadUrl",historical.get("downloadUrl"));reject(()->ReleaseNotes.existing(bad),"Wrong download identity");
        var notes=ReleaseNotes.notes("<!-- release-date: 2026-01-01 -->\r\n### Topic\r\n* **Bold** [Label](https://example.com/) `code`\r\n> No tag");
        check(notes.summary().equals("【Topic】\n- Bold Label code\nNo tag")&&!notes.body().contains("release-date"),"One body/summary; historical date hidden");
        reject(()->ReleaseNotes.notes("### Heading"),"Missing player content");
        var p2=item("2.9-0.4.2-preview2",raw,false);var p10=item("2.9-0.4.2-preview10",raw,false);
        var old=new LinkedHashMap<>(historical);old.put("prerelease",p2);old.put("history",Map.of("2.9-0.1.0","invented"));
        var withdrawn=new LinkedHashMap<>(historical);
        var newest=new LinkedHashMap<>(historical);newest.put("prerelease",p10);
        var history=ReleaseNotes.history("2.9-0.4.2-beta1",List.of(withdrawn,newest,old));
        check(new ArrayList<>(history.keySet()).equals(List.of("2.9-0.4.2-preview10","2.9-0.4.2-preview2","2.9-0.4.1")),"Actual prior withdrawn history and numeric order");
        reject(()->ReleaseNotes.history("2.9-0.4.2-preview3",List.of(withdrawn,newest,old)),"Hidden higher preview conflicts");
        check(ReleaseNotes.history("2.9-0.4.2",List.of(newest,old)).keySet().equals(Set.of("2.9-0.4.1")),"Stable excludes preview history");
        baseline("2.9-0.4.2",historical);verifyManifest("2.9-0.4.2",historical,current,raw);
        var drift=new LinkedHashMap<>(current);drift.put("size",new java.math.BigDecimal(raw.length));reject(()->verifyManifest("2.9-0.4.2",historical,drift,raw),"Scalar type drift");
        reject(()->json(bytes("{\"a\":1,\"a\":1}")),"Duplicate JSON");
        var preview=new LinkedHashMap<>(historical);preview.put("prerelease",p10);
        verifyManifest("2.9-0.4.2-preview10",historical,preview,raw);
        preview.put("summary","changed");reject(()->verifyManifest("2.9-0.4.2-preview10",historical,preview,raw),"Stable root changed");
        var f=new Fake(current,raw);f.failUpload=true;final Fake uploaded=f;reject(()->go(uploaded),"Upload timeout");go(f);
        check(f.create==1&&f.upload==1&&f.publish==1&&f.download==1,"Recover upload by remote readback without duplicate");
        go(f);check(f.publish==1&&f.upload==1&&f.download==2,"Already public stays immutable");
        f=new Fake(current,raw);f.failPatch=true;final Fake patch=f;reject(()->go(patch),"Publish timeout");go(f);check(f.publish==1&&f.upload==1,"Recover actual published state");
        var digest=new Fake(current,raw);digest.wrongDigest=true;reject(()->go(digest),"Digest conflict");check(digest.publish==0&&digest.download==0,"Digest conflict stops before public");
        var url=new Fake(current,raw);url.wrongUrl=true;reject(()->go(url),"Bad formal URL");check(url.download==0,"URL conflict stops before download");
        var id=new Fake(current,raw);id.wrongId=true;reject(()->go(id),"Asset ID changed");
        var extra=new Fake(current,raw);extra.extraAsset=true;reject(()->go(extra),"Extra asset conflict");
        var mismatch=new Fake(current,raw);mismatch.wrongBytes=true;reject(()->go(mismatch),"Anonymous verification fails");check(mismatch.download==4,"Four bounded verification attempts");
        var legacy=new Fake(historical,raw);reject(()->go(legacy),"Do not publish legacy identity");check(legacy.create==0,"Legacy stopped before mutation");
        System.out.println("Release synthetic assertions: "+count+" passed; no real remote.");
    }
}
