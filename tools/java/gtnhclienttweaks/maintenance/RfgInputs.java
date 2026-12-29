package gtnhclienttweaks.maintenance;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** The inputs RFG fetches outside the normal Gradle dependency graph. */
final class RfgInputs {
    private RfgInputs() {}
    private static final String HTTPS="https://";
    static final String VERSION_URL=HTTPS+"piston-meta.mojang.com/v1/packages/ed5d8789ed29872ea2ef1c348302b0c55e3f3468/1.7.10.json";
    static final String CLIENT_URL=HTTPS+"launcher.mojang.com/v1/objects/e80d9b3bf5085002218d4be59e668bac718abbc6/client.jar";
    static final String SERVER_URL=HTTPS+"launcher.mojang.com/v1/objects/952438ac4e01b4d115c5fc38f891710c4941df29/server.jar";
    static final String FERNFLOWER_URL=HTTPS+"files.minecraftforge.net/fernflower-fix-1.0.zip";
    static final String MCP_SRG_URL=HTTPS+"maven.minecraftforge.net/de/oceanlabs/mcp/mcp/1.7.10/mcp-1.7.10-srg.zip";
    static final String MCP_STABLE_URL=HTTPS+"maven.minecraftforge.net/de/oceanlabs/mcp/mcp_stable/12-1.7.10/mcp_stable-12-1.7.10.zip";
    static final String FORGE_URL=HTTPS+"maven.minecraftforge.net/net/minecraftforge/forge/1.7.10-10.13.4.1614-1.7.10/forge-1.7.10-10.13.4.1614-1.7.10-userdev.jar";
    static final Set<String> HOSTS=Set.of("piston-meta.mojang.com","launcher.mojang.com","piston-data.mojang.com","files.minecraftforge.net","maven.minecraftforge.net");
    static final Set<String> URLS=Set.of(VERSION_URL,CLIENT_URL,SERVER_URL,FERNFLOWER_URL,MCP_SRG_URL,MCP_STABLE_URL,FORGE_URL);
    static final byte[] INDEX=("{\"latest\":{\"release\":\"1.7.10\",\"snapshot\":\"1.7.10\"},\"versions\":[{\"id\":\"1.7.10\",\"releaseTime\":\"2014-05-14T17:29:23+00:00\",\"time\":\"2021-12-15T15:44:05+00:00\",\"type\":\"release\",\"url\":\""+VERSION_URL+"\"}]}").getBytes(StandardCharsets.UTF_8);
    private static final int DOWNLOAD_LIMIT=64*1024*1024, EXTRACT_LIMIT=128*1024*1024;
    private static final String FORGE_SHA="6ed364c0defdb481a41ef2d99c02d382f16fc42a6ea0ea1c2b849848d8466e91";
    static boolean allowed(URI url) {return "https".equals(url.getScheme())&&url.getHost()!=null&&HOSTS.contains(url.getHost().toLowerCase(Locale.ROOT))&&(url.getPort()==-1||url.getPort()==443)&&url.getUserInfo()==null;}
    private static byte[] download(String start) throws Exception {
        if(!URLS.contains(start))throw new IllegalArgumentException("Unpinned RFG download source"); URI uri=URI.create(start);
        for(int redirects=0;redirects<=5;redirects++) {
            if(!allowed(uri))throw new IllegalArgumentException("Unexpected RFG download redirect");
            var connection=(HttpURLConnection)uri.toURL().openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(60000);connection.setReadTimeout(60000);connection.setRequestProperty("User-Agent","GTNH-ClientTweaks-build-preparation/1.0");
            try {int status=connection.getResponseCode();if(Set.of(301,302,303,307,308).contains(status)){String next=connection.getHeaderField("Location");if(next==null)throw new IOException("Missing download redirect");uri=uri.resolve(next);continue;}
                if(status!=200)throw new IOException("RFG download HTTP "+status);
                try(var in=connection.getInputStream()){byte[] raw=in.readNBytes(DOWNLOAD_LIMIT+1);if(raw.length==0||raw.length>DOWNLOAD_LIMIT)throw new IOException("Unexpected RFG download size");return raw;}
            } finally{connection.disconnect();}
        }throw new IOException("Too many RFG download redirects");
    }
    static void verify(byte[] raw,Map<String,Object> entry) throws Exception {
        if(raw.length!=((Number)entry.get("bytes")).longValue()||!Gradle.digest(raw).equals(entry.get("sha256")))throw new IllegalArgumentException("Pinned RFG input differs: "+entry.get("path"));
    }
    private static void write(Path path,byte[] raw) throws Exception {Gradle.directory(path.getParent());Files.write(path,raw,StandardOpenOption.CREATE_NEW);}
    private record Member(String name,int position,int size,int mode,long crc) {}
    private static int u16(ByteBuffer b,int offset){return Short.toUnsignedInt(b.getShort(offset));}
    private static int checkedU32(ByteBuffer b,int offset){int i=b.getInt(offset);if(i<0)throw new IllegalArgumentException("Unsupported large ZIP field");return i;}
    private static List<Member> members(byte[] raw) throws Exception {
        ByteBuffer b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);int end=-1;
        for(int at=raw.length-22;at>=Math.max(0,raw.length-65557);at--)if(b.getInt(at)==0x06054b50&&at+22+u16(b,at+20)==raw.length){end=at;break;}
        if(end<0||u16(b,end+4)!=0||u16(b,end+6)!=0||u16(b,end+8)!=u16(b,end+10))throw new IllegalArgumentException("Unsupported ZIP directory");
        int count=u16(b,end+10),size=checkedU32(b,end+12),offset=checkedU32(b,end+16);
        if(count>10000||offset>end||size!=end-offset)throw new IllegalArgumentException("Invalid ZIP directory size");
        List<Member> result=new ArrayList<>();long total=0;int at=offset;
        for(int i=0;i<count;i++) {
            if(at>end-46||b.getInt(at)!=0x02014b50)throw new IllegalArgumentException("Invalid ZIP member directory");
            int nameLen=u16(b,at+28),extra=u16(b,at+30),comment=u16(b,at+32),next=at+46+nameLen+extra+comment;
            if(next>end||u16(b,at+34)!=0)throw new IllegalArgumentException("Invalid ZIP member size");
            Charset cs=(u16(b,at+8)&2048)!=0?StandardCharsets.UTF_8:Charset.forName("IBM437");
            String name=cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw,at+46,nameLen)).toString();
            int length=checkedU32(b,at+24),local=checkedU32(b,at+42);total+=length;
            if(total>EXTRACT_LIMIT||local>=offset)throw new IllegalArgumentException("ZIP extraction budget exceeded");
            result.add(new Member(name,local,length,(b.getInt(at+38)>>>16)&0170000,Integer.toUnsignedLong(b.getInt(at+16))));at=next;
        }
        if(at!=end)throw new IllegalArgumentException("Trailing ZIP directory data");
        result.sort(Comparator.comparingInt(Member::position));return result;
    }
    private static boolean ordinaryName(String name) {
        String value=name.endsWith("/")?name.substring(0,name.length()-1):name;
        for(String part:value.split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals("..")||part.matches(".*[\\\\:\"<>|?*\\x00-\\x1f].*")||part.endsWith(".")||part.endsWith(" ")||part.split("\\.",2)[0].matches("(?i)CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]"))return false;
        return true;
    }
    static Map<String,byte[]> unpack(byte[] raw,boolean allowPinnedDuplicates) throws Exception {
        if(allowPinnedDuplicates&&(raw.length!=4353213||!Gradle.digest(raw).equals(FORGE_SHA)))throw new IllegalArgumentException("Pinned Forge userdev archive differs");
        var members=members(raw);var result=new LinkedHashMap<String,byte[]>();var names=new HashMap<String,String>();
        try(var in=new ZipInputStream(new ByteArrayInputStream(raw),Charset.forName("IBM437"))) {
            for(Member member:members){ZipEntry entry=in.getNextEntry();String name=member.name();boolean dir=name.endsWith("/");
                if(entry==null||!entry.getName().equals(name)||!ordinaryName(name)||(member.mode()!=0&&member.mode()!=(dir?0040000:0100000)))throw new IllegalArgumentException("Unsafe ZIP entry");
                String folded=(dir?name.substring(0,name.length()-1):name).toLowerCase(Locale.ROOT);String previous=names.putIfAbsent(folded,name);
                if(previous!=null&&(!allowPinnedDuplicates||!previous.equals(name)||dir))throw new IllegalArgumentException("Duplicate ZIP entry");
                byte[] content=in.readNBytes(member.size()+1);CRC32 crc=new CRC32();crc.update(content);
                if(content.length!=member.size()||crc.getValue()!=member.crc()||(dir&&content.length!=0))throw new IllegalArgumentException("ZIP member bytes differ from directory");
                in.closeEntry();result.put(name,content);
            }if(in.getNextEntry()!=null)throw new IllegalArgumentException("Unexpected ZIP member");
        }return result;
    }
    static void extract(byte[] raw,Path destination,boolean duplicates) throws Exception {
        Map<String,byte[]> data=unpack(raw,duplicates);Gradle.directory(destination);
        for(var entry:data.entrySet()) {String name=entry.getKey();Path out=destination.resolve(name);
            if(name.endsWith("/")){Gradle.directory(out);continue;}Gradle.directory(out.getParent());
            if(Gradle.exists(out)){Gradle.plain(out,false);if(!Arrays.equals(Files.readAllBytes(out),entry.getValue()))throw new IllegalArgumentException("Conflicting RFG archive member");}
            else write(out,entry.getValue());
        }
    }
    static void prepare(Path root,Path user) throws Exception {
        var manifest=Json.object(Json.read(root.resolve("gradle/rfg-offline-inputs.json")));var files=Json.array(manifest.get("files"));var trees=Json.array(manifest.get("trees"));
        var first=Json.object(files.get(0));verify(INDEX,Json.object(first.get("alternative")));
        byte[] raw=download(VERSION_URL);var second=Json.object(files.get(1));verify(raw,second);
        var version=Json.object(Json.parse(new String(raw,StandardCharsets.UTF_8)));var downloads=Json.object(version.get("downloads"));
        if(!"1.7.10".equals(version.get("id"))||!CLIENT_URL.equals(Json.object(downloads.get("client")).get("url"))||!SERVER_URL.equals(Json.object(downloads.get("server")).get("url")))throw new IllegalArgumentException("Unexpected pinned Minecraft version metadata");
        write(user.resolve((String)first.get("path")),INDEX);write(user.resolve((String)second.get("path")),raw);
        String[] urls={CLIENT_URL,SERVER_URL,FERNFLOWER_URL};for(int i=0;i<urls.length;i++){raw=download(urls[i]);var entry=Json.object(files.get(i+2));verify(raw,entry);write(user.resolve((String)entry.get("path")),raw);}
        byte[] ff=unpack(raw,false).get("fernflower.jar");var ffEntry=Json.object(files.get(5));if(ff==null)throw new IllegalArgumentException("Missing fernflower JAR");verify(ff,ffEntry);write(user.resolve((String)ffEntry.get("path")),ff);
        Path mcp=user.resolve((String)Json.object(trees.get(0)).get("path"));extract(download(MCP_SRG_URL),mcp,false);extract(download(MCP_STABLE_URL),mcp,false);
        Path forge=user.resolve((String)Json.object(trees.get(1)).get("path"));extract(download(FORGE_URL),forge,true);
        for(String name:List.of("sources","resources")){Path archive=forge.resolve(name+".zip");if(Gradle.exists(archive)){Gradle.plain(archive,false);extract(Files.readAllBytes(archive),forge.resolve("src/main/"+(name.equals("sources")?"java":"resources")),false);}}
        System.out.println("RFG direct inputs prepared; Gradle will verify the pinned inputs.");
    }
}
