package gtnhclienttweaks.maintenance;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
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
    static boolean allowed(URI url) {
        return "https".equals(url.getScheme())&&url.getHost()!=null
            &&HOSTS.contains(url.getHost().toLowerCase(Locale.ROOT))
            &&(url.getPort()==-1||url.getPort()==443)&&url.getUserInfo()==null;
    }
    private static byte[] download(String start) throws Exception {
        if(!URLS.contains(start))throw new IllegalArgumentException("Unpinned RFG download source"); URI uri=URI.create(start);
        for(int redirects=0;redirects<=5;redirects++) {
            if(!allowed(uri))throw new IllegalArgumentException("Unexpected RFG download redirect");
            var connection=(HttpURLConnection)uri.toURL().openConnection(Proxy.NO_PROXY);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(60000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent","GTNH-ClientTweaks-build-preparation/1.0");
            try {
                int status=connection.getResponseCode();
                if(Set.of(301,302,303,307,308).contains(status)){
                    String next=connection.getHeaderField("Location");
                    if(next==null)throw new IOException("Missing download redirect");
                    uri=uri.resolve(next);
                    continue;
                }
                if(status!=200)throw new IOException("RFG download HTTP "+status);
                try(var in=connection.getInputStream()){
                    byte[] raw=in.readNBytes(DOWNLOAD_LIMIT+1);
                    if(raw.length==0||raw.length>DOWNLOAD_LIMIT)throw new IOException("Unexpected RFG download size");
                    return raw;
                }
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
    private static Path locate(Path user,Map<String,Object> entry) throws Exception {
        Path relative=Path.of((String)entry.get("path"));
        Path target=user.resolve(relative).normalize();
        if(relative.isAbsolute() || target.equals(user.resolve("caches"))
                || !target.startsWith(user.resolve("caches"))) {
            throw new IllegalArgumentException("Invalid pinned RFG cache path");
        }
        Path cursor=user;
        Gradle.plain(cursor,true);
        for(Path part:user.relativize(target.getParent())) {
            cursor=cursor.resolve(part);
            if(Gradle.exists(cursor))Gradle.plain(cursor,true);
        }
        return target;
    }

    private static boolean matches(byte[] raw,Map<String,Object> entry) throws Exception {
        return raw.length==((Number)entry.get("bytes")).longValue()
                && Gradle.digest(raw).equals(entry.get("sha256"));
    }

    static byte[] verifiedFile(Path path,Map<String,Object> entry) throws Exception {
        Gradle.plain(path,false);
        long size=Files.size(path);
        Map<String,Object> alternative=entry.get("alternative")==null?null:Json.object(entry.get("alternative"));
        if(size!=((Number)entry.get("bytes")).longValue()
                && (alternative==null || size!=((Number)alternative.get("bytes")).longValue())) {
            throw new IllegalArgumentException("Incomplete or conflicting pinned RFG input: "+entry.get("path"));
        }
        byte[] raw;
        try(var in=Files.newInputStream(path)){raw=in.readNBytes(Math.toIntExact(size)+1);}
        if(!matches(raw,entry) && (alternative==null || !matches(raw,alternative))) {
            throw new IllegalArgumentException("Conflicting pinned RFG input: "+entry.get("path"));
        }
        return raw;
    }

    static void verifiedTree(Path path,Map<String,Object> entry) throws Exception {
        Gradle.plain(path,true);
        Map<String,String> records=new TreeMap<>();
        long[] bytes={0L};
        long maximum=((Number)entry.get("bytes")).longValue();
        Files.walkFileTree(path,new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path p,BasicFileAttributes attrs) throws IOException {
                if(attrs.isSymbolicLink() || attrs.isOther() || !p.toRealPath().equals(p))
                    throw new IOException("Redirected pinned RFG tree");
                return FileVisitResult.CONTINUE;
            }
            @Override
            public FileVisitResult visitFile(Path p,BasicFileAttributes attrs) throws IOException {
                if(!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther() || !p.toRealPath().equals(p)
                        || records.size()>=((Number)entry.get("files")).intValue()
                        || (bytes[0]+=attrs.size())>maximum)
                    throw new IOException("Conflicting pinned RFG tree entry");
                try {
                    records.put(path.relativize(p).toString().replace('\\','/'),Gradle.digest(Files.readAllBytes(p)));
                } catch(Exception ex){throw new IOException("Cannot verify pinned RFG tree",ex);}
                return FileVisitResult.CONTINUE;
            }
        });
        var digest=MessageDigest.getInstance("SHA-256");
        for(var item:records.entrySet()) {
            digest.update((item.getKey()+"\0"+item.getValue()+"\n").getBytes(StandardCharsets.UTF_8));
        }
        String hash=HexFormat.of().formatHex(digest.digest());
        if(!treeMatches(records.size(),bytes[0],hash,entry)
                && (entry.get("preparation")==null
                || !treeMatches(records.size(),bytes[0],hash,Json.object(entry.get("preparation"))))) {
            throw new IllegalArgumentException("Incomplete or conflicting pinned RFG tree: "+entry.get("path"));
        }
    }

    private static boolean treeMatches(int count,long bytes,String hash,Map<String,Object> expected) {
        return count==((Number)expected.get("files")).intValue()
                && bytes==((Number)expected.get("bytes")).longValue()
                && hash.equals(expected.get("treeSha256"));
    }

    private static void publishFile(Path destination,byte[] raw) throws Exception {
        Gradle.directory(destination.getParent());
        Path temporary=Files.createTempFile(destination.getParent(),"rfg-input-",".part");
        Files.write(temporary,raw,StandardOpenOption.TRUNCATE_EXISTING);
        if(!Arrays.equals(raw,Files.readAllBytes(temporary)))
            throw new IOException("Prepared RFG input changed before publication");
        // Same filesystem; no replacement. An interrupted scratch file is not
        // a valid target and never authorizes removing an unknown destination.
        Files.move(temporary,destination);
    }

    private static byte[] ensureFile(Path destination,Map<String,Object> entry,String url) throws Exception {
        if(Gradle.exists(destination))return verifiedFile(destination,entry);
        byte[] raw=download(url);
        verify(raw,entry);
        publishFile(destination,raw);
        return raw;
    }

    @FunctionalInterface
    private interface TreePreparation {void run(Path staging) throws Exception;}

    private static void ensureTree(Path destination,Map<String,Object> expected,TreePreparation prepare) throws Exception {
        if(Gradle.exists(destination)){verifiedTree(destination,expected);return;}
        Gradle.directory(destination.getParent());
        Path staging=Files.createTempDirectory(destination.getParent(),"rfg-input-");
        prepare.run(staging);
        verifiedTree(staging,expected);
        // Only a complete verified tree reaches its actual fixed cache name.
        Files.move(staging,destination);
    }

    static void prepare(Path root,Path user) throws Exception {
        var manifest=Json.object(Json.read(root.resolve("gradle/rfg-offline-inputs.json")));
        var files=Json.array(manifest.get("files"));
        var trees=Json.array(manifest.get("trees"));
        if(!Long.valueOf(1).equals(manifest.get("format")) || files.size()!=6 || trees.size()!=2)
            throw new IllegalArgumentException("Unexpected pinned RFG preparation manifest");
        var paths=new ArrayList<Path>();
        int reused=0;
        // Diagnose conflicts before downloading or writing any missing input.
        for(Object item:files) {
            var entry=Json.object(item);
            Path path=locate(user,entry);
            if(Gradle.exists(path)){verifiedFile(path,entry);reused++;}
            paths.add(path);
        }
        var treePaths=new ArrayList<Path>();
        for(Object item:trees) {
            var entry=Json.object(item);
            Path path=locate(user,entry);
            if(Gradle.exists(path)){verifiedTree(path,entry);reused++;}
            treePaths.add(path);
        }

        var first=Json.object(files.get(0));
        verify(INDEX,Json.object(first.get("alternative")));
        if(!Gradle.exists(paths.get(0)))publishFile(paths.get(0),INDEX);
        byte[] raw=ensureFile(paths.get(1),Json.object(files.get(1)),VERSION_URL);
        var version=Json.object(Json.parse(new String(raw,StandardCharsets.UTF_8)));
        var downloads=Json.object(version.get("downloads"));
        if(!"1.7.10".equals(version.get("id"))
                || !CLIENT_URL.equals(Json.object(downloads.get("client")).get("url"))
                || !SERVER_URL.equals(Json.object(downloads.get("server")).get("url")))
            throw new IllegalArgumentException("Unexpected pinned Minecraft version metadata");

        ensureFile(paths.get(2),Json.object(files.get(2)),CLIENT_URL);
        ensureFile(paths.get(3),Json.object(files.get(3)),SERVER_URL);
        byte[] archive=ensureFile(paths.get(4),Json.object(files.get(4)),FERNFLOWER_URL);
        if(!Gradle.exists(paths.get(5))) {
            byte[] ff=unpack(archive,false).get("fernflower.jar");
            if(ff==null)throw new IllegalArgumentException("Missing fernflower JAR");
            verify(ff,Json.object(files.get(5)));
            publishFile(paths.get(5),ff);
        }
        ensureTree(treePaths.get(0),Json.object(trees.get(0)),staging->{
            extract(download(MCP_SRG_URL),staging,false);
            extract(download(MCP_STABLE_URL),staging,false);
        });
        ensureTree(treePaths.get(1),Json.object(trees.get(1)),staging->{
            extract(download(FORGE_URL),staging,true);
            for(String name:List.of("sources","resources")) {
                Path member=staging.resolve(name+".zip");
                if(Gradle.exists(member)) {
                    Gradle.plain(member,false);
                    extract(Files.readAllBytes(member),staging.resolve("src/main/"+(name.equals("sources")?"java":"resources")),false);
                }
            }
        });
        System.out.println("RFG fixed inputs prepared: "+reused+" reused, "+(8-reused)+" newly prepared; Gradle will independently verify them.");
    }
}
