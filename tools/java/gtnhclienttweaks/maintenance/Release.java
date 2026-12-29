package gtnhclienttweaks.maintenance;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/** Release state is derived from immutable reviewed bytes, not a moving checkout. */
final class Release {
    static final String ORIGIN="https://github.com/Embrise/GTNH-ClientTweaks";
    static final String SITE="https://embrise.github.io/GTNH-ClientTweaks/";
    static final int MANIFEST_LIMIT=2*1024*1024, JAR_LIMIT=20*1024*1024;
    static void require(boolean ok,String message) { if(!ok) throw new IllegalArgumentException(message); }
    static String string(Object o) { require(o instanceof String,"Expected string"); return (String)o; }
    @SuppressWarnings("unchecked")
    static Map<String,Object> map(Object o) { require(o instanceof Map,"Expected JSON object"); return (Map<String,Object>)o; }
    static List<?> list(Object o) { require(o instanceof List,"Expected JSON array"); return (List<?>)o; }
    static Version.Parsed parsed(String v) { var p=Version.parse(v,false); require(p!=null,"Expected non-dev release version"); return p; }
    static Map<String,Object> obj(Object... pairs) {
        var map=new LinkedHashMap<String,Object>(); for(int i=0;i<pairs.length;i+=2) map.put((String)pairs[i],pairs[i+1]); return map;
    }
    static Object json(byte[] raw) { return Json.parse(utf8(raw)); }
    static String utf8(byte[] raw) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(raw)).toString();
        } catch(java.nio.charset.CharacterCodingException invalid) {
            throw new IllegalArgumentException("Invalid UTF-8 release material",invalid);
        }
    }
    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static byte[] encode(Object o) { return bytes(Json.stringify(o)+"\n"); }
    static String sha(byte[] raw) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)); }
    static boolean eq(byte[] a,byte[] b) { return Arrays.equals(a,b); }
    static boolean exactNumber(Object n,long expected) { return n instanceof Long && ((Long)n)==expected; }
    static boolean validSha(Object s) { return s instanceof String v && v.matches("[a-fA-F0-9]{64}"); }
    static boolean commit(String s) { return s.matches("[a-f0-9]{40}|[a-f0-9]{64}"); }
    static void same(byte[] a, byte[] b,String message) { require(eq(a,b),message); }
    static String sourceVersion(byte[] mcmod) { return string(map(list(json(mcmod)).get(0)).get("version")); }
    static Path ordinary(Path input,boolean directory,boolean exists) throws Exception {
        Path p=input.toAbsolutePath().normalize();
        for(Path a=p;a!=null;a=a.getParent()) {
            if(!Files.exists(a,LinkOption.NOFOLLOW_LINKS)) { require(!exists||!a.equals(p),"Missing file or directory"); continue; }
            require(!Files.isSymbolicLink(a) && a.toRealPath().equals(a),"Redirected release path");
            require(a.equals(p)&&!directory?Files.isRegularFile(a,LinkOption.NOFOLLOW_LINKS):Files.isDirectory(a,LinkOption.NOFOLLOW_LINKS),"Invalid release path");
            if(a.equals(p)&&!directory&&System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")){
                // The standard Windows Java provider exposes a file key, not its link count.
                // Query exactly this verified regular pathname; never enumerate another directory.
                String systemRoot=System.getenv("SystemRoot");
                require(systemRoot!=null&&!systemRoot.isBlank(),"Windows hardlink check unavailable");
                Path fsutil=Path.of(systemRoot,"System32","fsutil.exe");
                var proc=new ProcessBuilder(fsutil.toString(),"hardlink","list",a.toString()).redirectErrorStream(true).start();
                byte[] output=proc.getInputStream().readAllBytes();
                require(proc.waitFor()==0&&new String(output,java.nio.charset.Charset.defaultCharset()).lines().filter(line->!line.isBlank()).count()==1,"Shared or unverifiable release file");
            }else if(a.equals(p)&&!directory&&Files.getFileStore(a).supportsFileAttributeView("unix"))
                require(((Number)Files.getAttribute(a,"unix:nlink",LinkOption.NOFOLLOW_LINKS)).longValue()==1,"Shared release file");
        }
        return p;
    }
    static byte[] read(Path p) throws Exception { return Files.readAllBytes(ordinary(p,false,true)); }
    static void writeNew(Path p,byte[] data) throws Exception {
        ordinary(p,false,false); Files.createDirectories(p.toAbsolutePath().normalize().getParent());
        Files.write(ordinary(p,false,false),data,StandardOpenOption.CREATE_NEW);
    }
    static Map<String,Object> manifest(byte[] raw) { require(raw.length<=MANIFEST_LIMIT,"Manifest exceeds v1 limit"); return map(json(raw)); }
    static Map<String,Object> item(Map<String,Object> manifest,boolean preview) { return preview?map(manifest.get("prerelease")):manifest; }
    static void baseline(String version,Map<String,Object> before) {
        var target=parsed(version); var prior=parsed(string(before.get("version")));
        ReleaseNotes.existing(before);
        require(prior.track().equals(target.track())&&target.track().equals(before.get("track"))
          &&prior.channel().equals("stable")&&exactNumber(before.get("schemaVersion"),1)
          &&Arrays.compare(prior.order(),target.order())<0&&validSha(before.get("sha256"))
          &&before.get("size") instanceof Long size&&size>0&&size<=JAR_LIMIT,"Wrong or non-advancing stable baseline");
        if(!target.channel().equals("stable")&&before.get("prerelease")!=null){
            var entry=map(before.get("prerelease")); var prev=parsed(string(entry.get("version")));
            ReleaseNotes.existing(entry);
            require(prev.track().equals(target.track())&&!prev.channel().equals("stable")&&
              Arrays.compare(prior.order(),prev.order())<0&&Arrays.compare(prev.order(),target.order())<0,
              "Non-advancing preview baseline");
        }
    }
    static Map<String,Object> verifyManifest(String version,Map<String,Object> before,Map<String,Object> manifest,byte[] jar) throws Exception {
        var p=parsed(version); boolean preview=!p.channel().equals("stable"); var entry=item(manifest,preview);
        var id=ReleaseNotes.identity(version);
        require(id.equals(ReleaseNotes.existing(entry))&&exactNumber(manifest.get("schemaVersion"),1)
          &&exactNumber(entry.get("schemaVersion"),1)&&p.track().equals(entry.get("track"))
          &&jar.length>0&&jar.length<=JAR_LIMIT&&exactNumber(entry.get("size"),jar.length)
          &&sha(jar).equals(entry.get("sha256"))&&!string(entry.get("summary")).isBlank(),"Invalid release metadata");
        if(preview){var expected=new LinkedHashMap<>(before);expected.put("prerelease",entry);
            require(expected.equals(manifest),"Stable metadata changed");}
        else require(!manifest.containsKey("prerelease"),"Stable manifest includes preview");
        return entry;
    }
    static Map<String,Object> effective(Map<String,Object> manifest,boolean preview) {
        var result=new LinkedHashMap<>(manifest);
        var entry=preview?new LinkedHashMap<>(item(manifest,true)):result;
        entry.remove("sha256");entry.remove("size");if(preview) result.put("prerelease",entry);return result;
    }
    record JarEntry(String name,long size,String sha) {}
    static Map<String,JarEntry> jarEntries(byte[] raw,byte[] mcmod,String version) throws Exception {
        require(raw.length>0&&raw.length<=JAR_LIMIT,"Invalid JAR size");
        // ZipFile checks the central directory; CRC is independently verified while reading all members.
        var f=Files.createTempFile("ct-reviewed-",".jar");
        try {
            Files.write(f,raw);
            var entries=new TreeMap<String,JarEntry>();
            try(ZipFile zip=new ZipFile(f.toFile())){
                var members=zip.entries();
                while(members.hasMoreElements()){
                    var member=members.nextElement(); String name=member.getName(), key=name.replaceFirst("/$","");
                    require(!name.isEmpty()&&!name.startsWith("/")&&!name.endsWith("//")&&!name.contains("\\")
                        &&!name.contains(":")&&name.chars().noneMatch(c->c<32)
                        &&Arrays.stream(key.split("/",-1)).noneMatch(s->s.isEmpty()||s.equals(".")||s.equals(".."))
                        &&!entries.containsKey(key),"Duplicate or unsafe JAR member");
                    require(member.getMethod()==ZipEntry.STORED||member.getMethod()==ZipEntry.DEFLATED,"Unsupported JAR compression");
                    var digest=MessageDigest.getInstance("SHA-256");var crc=new CRC32();long size=0;
                    try(var in=zip.getInputStream(member)){byte[] buffer=new byte[65536];int count;
                        while((count=in.read(buffer))!=-1){size+=count;digest.update(buffer,0,count);crc.update(buffer,0,count);}}
                    require(size==member.getSize()&&crc.getValue()==member.getCrc()&&(!member.isDirectory()||size==0),"Invalid JAR CRC or size");
                    entries.put(key,new JarEntry(name,size,HexFormat.of().formatHex(digest.digest())));
                }
            }
            require(new JarEntry("mcmod.info",mcmod.length,sha(mcmod)).equals(entries.get("mcmod.info"))&&version.equals(sourceVersion(mcmod)),
                "JAR metadata differs from reviewed source");
            return entries;
        } finally { Files.delete(f); }
    }
    static Map<String,Object> inputs(byte[] raw,byte[] jar) throws Exception {
        var record=map(json(raw));var value=map(record.get("inputs"));
        require(sha(jar).equals(record.get("artifactSha256"))&&exactNumber(value.get("target"),8)
          &&!string(value.get("javacVersion")).isBlank(),"Input record does not identify JAR/compiler");
        for(String key:List.of("compiler","classpath")){
            var entries=list(value.get(key));require(!entries.isEmpty(),"Missing input records");
            for(Object o:entries){var e=map(o);String name=string(e.get("name"));
                require(e.keySet().equals(Set.of("name","size","sha256"))&&!name.isEmpty()&&!name.matches(".*[/\\\\:].*")
                    &&e.get("size") instanceof Long size&&size>0&&string(e.get("sha256")).matches("[a-f0-9]{64}"),"Invalid production input");
            }
        }
        return value;
    }
    static int run(Path root,String[] args) throws Exception { return ReleaseWorkflow.run(root,args); }
}
