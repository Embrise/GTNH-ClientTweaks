package gtnhclienttweaks.maintenance;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Only synthetic inputs for reference/ownership rejection tests, not pack integration. */
public final class PackSamplesTest {
    private static int checks;
    private static void yes(boolean value,String message){
        if(!value)throw new AssertionError(message);
        checks++;
    }
    @FunctionalInterface interface Checked {void run()throws Exception;}
    private static void reject(Checked action,String message)throws Exception{
        try{action.run();}catch(java.io.IOException|IllegalArgumentException expected){checks++;return;}
        throw new AssertionError(message);
    }
    private static void write(Path path,byte[] bytes)throws Exception{
        Files.createDirectories(path.getParent());Files.write(path,bytes);
    }

    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]).toAbsolutePath().normalize();
        Path work=JavaChecks.sandbox(root,"pack-samples");
        try{
            Path fixture=Files.createDirectory(work.resolve("reference"));
            Path samples=Files.createDirectory(work.resolve("samples"));
            Files.createDirectories(fixture.resolve("tools"));
            Files.writeString(fixture.resolve("tools/versions.txt"),"2.9.0\n");
            byte[] material="fixture only".getBytes(StandardCharsets.UTF_8);
            var files=new TreeMap<String,Object>();
            for(String name:List.of("scale/Test.class","fresh/2.9.0/.minecraft/config/DreamCoreMod.properties",
                    "fresh/2.9.0/.minecraft/config/GTNewHorizons/dreamcraft.cfg","fresh/2.9.0/.minecraft/mods/sample.jar")){
                write(samples.resolve(name),material);
                files.put(name,Map.of("size",material.length,"sha256",Privacy.sha(material),"source","synthetic"));
            }
            var reference=Map.of("format",1,"flavor","Java_17-26","versions",List.of("2.9.0"),
                    "archives",Map.of("2.9.0",Map.of("name","synthetic","size",0,"sha256",Privacy.sha(new byte[0]))),
                    "files",files);
            byte[] manifest=(Json.stringify(reference)+"\n").getBytes(StandardCharsets.UTF_8);
            write(fixture.resolve("test/pack-samples.json"),manifest);
            write(samples.resolve("manifest.json"),manifest);
            Path selected=Files.createDirectory(work.resolve("selected"));
            List<String> migration=PackSamples.copyVerified(fixture,samples,selected);
            yes(migration.equals(List.of("2.9.0",selected.resolve("fresh/2.9.0/.minecraft").toString())),
                    "Verified sample supplies the exact test target");
            yes(Arrays.equals(material,Files.readAllBytes(selected.resolve("Test.class"))),"Scale sample unchanged");

            Path payload=samples.resolve("scale/Test.class");
            write(payload,"tampered!!!!".getBytes(StandardCharsets.UTF_8));
            reject(()->PackSamples.copyVerified(fixture,samples,Files.createDirectory(work.resolve("tampered"))),
                    "Tampered sample accepted");
            yes(Files.readString(payload).equals("tampered!!!!"),"Tampered sample was not overwritten");
            write(payload,material);

            Path unknown=samples.resolve("extra.dat");Files.writeString(unknown,"keep");
            reject(()->PackSamples.copyVerified(fixture,samples,Files.createDirectory(work.resolve("extra"))),
                    "Unknown file accepted");
            yes(Files.readString(unknown).equals("keep"),"Unknown file remains untouched");Files.delete(unknown);

            write(samples.resolve("manifest.json"),"{}".getBytes(StandardCharsets.UTF_8));
            reject(()->PackSamples.copyVerified(fixture,samples,Files.createDirectory(work.resolve("changed-reference"))),
                    "Sample cannot choose its own reference");
            yes(Arrays.equals(manifest,Files.readAllBytes(fixture.resolve("test/pack-samples.json"))),
                    "Independent reference unchanged");
        }finally{JavaChecks.cleanup(work);}
        System.out.println("Reviewed pack sample guards: "+checks+" assertions passed");
    }
}
