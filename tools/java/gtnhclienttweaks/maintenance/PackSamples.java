package gtnhclienttweaks.maintenance;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;

/**
 * Compact, locally held real integration inputs. Only the independently
 * reviewed public provenance/digests live in the repository, never mod JARs
 * or Minecraft/third-party class bytes.
 */
final class PackSamples {
    private PackSamples() {}
    private static final String REFERENCE="test/pack-samples.json";
    private static final String MANIFEST="manifest.json";
    // The format also represents the extraction selection contract.
    // Change it and review a new reference if the required classes/files change.
    private static final int FORMAT=1;

    private static String relative(Path base,Path file){
        return base.relativize(file).toString().replace('\\','/');
    }
    private static String digest(Path file) throws Exception{
        var md=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(file)){
            byte[] block=new byte[1024*1024];
            for(int n;(n=in.read(block))!=-1;)md.update(block,0,n);
        }
        return HexFormat.of().formatHex(md.digest());
    }
    private static Path ordinary(Path path) throws Exception{
        Path checked=PackChecks.plain(path);
        if(!Privacy.ordinary(checked))throw new IOException("Missing or redirected sample material");
        return checked;
    }

    static Path create(Path root,Path packDirectory) throws Exception{
        Path packs=ordinary(packDirectory);
        List<String> labels=Packs.versions(root);
        var archives=new LinkedHashMap<String,Path>();
        var archiveIds=new TreeMap<String,Object>();
        for(String label:labels){
            String name="GT_New_Horizons_"+label+"_Java_17-26.zip";
            Path archive=ordinary(packs.resolve(name));
            if(!Files.isRegularFile(archive))throw new IOException("Missing static archive: "+name);
            archives.put(label,archive);
            archiveIds.put(label,Map.of("name",name,"size",Files.size(archive),"sha256",digest(archive)));
        }

        Path build=root.resolve("build");
        Files.createDirectories(build);
        ordinary(build);
        Path result=Files.createTempDirectory(build,"pack-samples-");
        var origins=new TreeMap<String,String>();
        Path first=archives.get(labels.get(0));
        Path scale=Files.createDirectory(result.resolve("scale"));
        PackChecks.collectOfficial(first,scale).forEach((name,source)->
                origins.put("scale/"+name,first.getFileName()+"!"+source));
        for(var item:archives.entrySet()){
            String prefix="fresh/"+item.getKey()+"/.minecraft/";
            PackChecks.extractFresh(item.getValue(),item.getKey(),result.resolve(prefix)).forEach((name,source)->
                    origins.put(prefix+name,item.getValue().getFileName()+"!"+source));
        }

        var records=new TreeMap<String,Object>();
        for(var item:origins.entrySet()){
            Path file=ordinary(result.resolve(item.getKey()));
            records.put(item.getKey(),Map.of("size",Files.size(file),"sha256",digest(file),"source",item.getValue()));
        }
        for(var item:archives.entrySet()){
            var before=Json.object(archiveIds.get(item.getKey()));
            if(!digest(item.getValue()).equals(before.get("sha256"))
                    ||Files.size(item.getValue())!=((Number)before.get("size")).longValue())
                throw new IOException("Source archive changed during extraction: "+item.getKey());
        }
        var manifest=new LinkedHashMap<String,Object>();
        manifest.put("format",FORMAT);
        manifest.put("flavor","Java_17-26");
        manifest.put("versions",labels);
        // Stable ordering for review, independent of unordered Map.of iteration.
        var sourceDescriptors=new TreeMap<String,Object>();
        archiveIds.forEach((label,value)->sourceDescriptors.put(label,new TreeMap<>(Json.object(value))));
        var fileDescriptors=new TreeMap<String,Object>();
        records.forEach((name,value)->fileDescriptors.put(name,new TreeMap<>(Json.object(value))));
        manifest.put("archives",sourceDescriptors);
        manifest.put("files",fileDescriptors);
        byte[] raw=(Packs.pretty(manifest,0)+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(result.resolve(MANIFEST),raw,StandardOpenOption.CREATE_NEW);
        // Creation never changes the repository's independent reference and
        // cannot silently grant trust to newly extracted data.
        System.out.println("Local official sample material: "+result+"\nReference SHA-256: "+Privacy.sha(raw)
                +"\nReview and update "+REFERENCE+" explicitly if the official inputs changed.");
        return result;
    }

    private static Set<String> actualFiles(Path root) throws Exception{
        var seen=new TreeSet<String>();
        Files.walkFileTree(root,new SimpleFileVisitor<Path>(){
            @Override
            public FileVisitResult preVisitDirectory(Path path,BasicFileAttributes attrs) throws IOException{
                if(attrs.isSymbolicLink()||attrs.isOther()||!path.toRealPath().equals(path))
                    throw new IOException("Redirected sample directory");
                return FileVisitResult.CONTINUE;
            }
            @Override
            public FileVisitResult visitFile(Path file,BasicFileAttributes attrs) throws IOException{
                if(!attrs.isRegularFile()||attrs.isSymbolicLink()||attrs.isOther()||!file.toRealPath().equals(file))
                    throw new IOException("Unexpected sample entry");
                seen.add(relative(root,file));
                return FileVisitResult.CONTINUE;
            }
        });
        return seen;
    }
    static List<String> copyVerified(Path root,Path selected,Path work) throws Exception{
        Path samples=ordinary(selected);
        byte[] reference=Files.readAllBytes(ordinary(root.resolve(REFERENCE)));
        Path manifest=ordinary(samples.resolve(MANIFEST));
        if(Files.size(manifest)!=reference.length||!Arrays.equals(reference,Files.readAllBytes(manifest)))
            throw new IOException("Sample manifest does not match the reviewed source reference");
        var data=Json.object(Json.parse(new String(reference,java.nio.charset.StandardCharsets.UTF_8)));
        List<String> labels=Packs.versions(root);
        if(!Long.valueOf(FORMAT).equals(data.get("format"))||!"Java_17-26".equals(data.get("flavor"))
                ||!labels.equals(data.get("versions")))throw new IOException("Unsupported sample reference");
        var archiveIds=Json.object(data.get("archives"));
        if(!archiveIds.keySet().equals(new HashSet<>(labels)))throw new IOException("Incomplete source archive reference");
        var files=Json.object(data.get("files"));
        var expected=new TreeSet<>(files.keySet());
        expected.add(MANIFEST);
        if(!actualFiles(samples).equals(expected))throw new IOException("Missing or unexpected sample files");
        if(files.keySet().stream().noneMatch(name->name.startsWith("scale/")))
            throw new IOException("Missing actual scale samples");
        for(String label:labels)for(String name:PackChecks.FRESH_FILES)
            if(!files.containsKey("fresh/"+label+"/.minecraft/"+name))
                throw new IOException("Missing actual migration sample: "+label);

        for(var item:files.entrySet()){
            String name=item.getKey();
            Path relative=Path.of(name);
            Path source=samples.resolve(relative).normalize();
            if(relative.isAbsolute()||!source.startsWith(samples)||!relative(samples,source).equals(name)
                    ||!(name.startsWith("scale/")||name.startsWith("fresh/")))
                throw new IOException("Invalid sample reference path");
            var record=Json.object(item.getValue());
            long size=((Number)record.get("size")).longValue();
            if(size<0||size>64*1024*1024||Files.size(ordinary(source))!=size)
                throw new IOException("Sample size differs: "+name);
            byte[] raw;
            try(var in=Files.newInputStream(source)){raw=in.readNBytes((int)size+1);}
            if(raw.length!=size||!Privacy.sha(raw).equals(record.get("sha256")))
                throw new IOException("Sample digest differs: "+name);
            Path target=work.resolve(name.startsWith("scale/")?name.substring(6):name);
            Files.createDirectories(target.getParent());
            Files.write(target,raw,StandardOpenOption.CREATE_NEW);
        }
        var result=new ArrayList<String>();
        for(String label:labels){
            result.add(label);
            result.add(work.resolve("fresh/"+label+"/.minecraft").toString());
        }
        return result;
    }
}
