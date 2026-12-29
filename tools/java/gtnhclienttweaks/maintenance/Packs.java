package gtnhclienttweaks.maintenance;

import tools.Launcher;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import java.io.*;

final class Packs {
    static final List<String> FORGE=List.of("lwjgl3ify.cfg","GregTech/Client.cfg","gtnhlib-number-formatting.cfg","Waila.cfg","Schematica.cfg");
    static final Map<String,List<String>> GAMEPLAY=Map.ofEntries(Map.entry("config/GregTech/Pollution.cfg",List.of("pollution.B:\"Activate Pollution\"","pollution.B:furnacesPollute","pollution.B:railcraftPollutes","pollution.B:rocketsPollute","pollution.B:pollutionBlockRecolor")),
Map.entry("config/GregTech/GregTech.cfg",List.of("gregtech.machines.B:machineExplosions","gregtech.machines.B:machineFireExplosions","gregtech.machines.B:machineRainExplosions","gregtech.machines.B:machineThunderExplosions","gregtech.machines.B:machineNonWrenchExplosions","gregtech.machines.B:machineFlammable","gregtech.machines.B:machineWireFire","gregtech.general.B:enableCleanroom","gregtech.general.B:timber","gregtech.general.B:harderMobSpawner","gregtech.general.B:lowGravProcessing")),
Map.entry("config/AppliedEnergistics2/AppliedEnergistics2.cfg",List.of("features.networkfeatures.B:Channels")),
Map.entry("config/Thaumcraft.cfg",List.of("general.B:wuss_mode","general.B:biome_taint_from_flux","general.I:biome_taint_spread")),
Map.entry("config/WarpTheory.cfg",List.of("general.B:wussMode","general.B:addWarpEffects")),
Map.entry("config/SpiceOfLife.cfg",List.of(" main .B:food.modifier.enabled")),
Map.entry("config/RandomThings.cfg",List.of("settings.D:BloodMoonChance","settings.B:BloodMoonNoSleep")),
Map.entry("config/InfernalMobs.cfg",List.of("general.I:eliteRarity","general.I:ultraRarity","general.I:infernoRarity")));
    static final Map<String,Map<String,String>> REGISTERED=Map.ofEntries(Map.entry("key_key.openCompendium",Map.ofEntries(Map.entry("2.9.0","25"),
Map.entry("2.9.1","0"),
Map.entry("2.9.2","0"),
Map.entry("2.9.3","0"))),
Map.entry("key_key.gt.open_radial_menu",Map.ofEntries(Map.entry("2.9.0","24"),
Map.entry("2.9.1","24"),
Map.entry("2.9.2","24"),
Map.entry("2.9.3","0"))),
Map.entry("key_key.placeItem",Map.ofEntries(Map.entry("2.9.0","47"),
Map.entry("2.9.1","0"),
Map.entry("2.9.2","0"),
Map.entry("2.9.3","0"))));
    static final String OUTPUT="assets/gtnhclienttweaks/packs.json";
    static List<String> versions(Path root) throws Exception{
        var entries=List.of(Files.readString(root.resolve("tools/versions.txt")).strip().split("\\s+"));
        if(entries.isEmpty())throw new IllegalArgumentException("Expected unique ordered pack versions");
        String previous=null;
        for(String version:entries){
            if(!version.matches("\\d+\\.\\d+\\.\\d+"))throw new IllegalArgumentException("Invalid pack version");
            if(previous!=null){
                var a=Arrays.stream(previous.split("\\.")).mapToInt(Integer::parseInt).toArray();
                var b=Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
                if(Arrays.compare(a,b)>=0)throw new IllegalArgumentException("Expected unique ordered pack versions");
            }
            previous=version;
        }
        return entries;
    }
    static Map<String,Object> registered(List<String> supported){
        var result=new TreeMap<String,Object>();
        REGISTERED.forEach((key,values)->{
            var observed=new TreeMap<String,String>();values.forEach((v,val)->{if(supported.contains(v))observed.put(v,val);});
            if(!observed.isEmpty())result.put(key,observed);
        });
        return result;
    }
    static Map<String,String> forgeEntries(String text){
        if(text.startsWith("\ufeff"))text=text.substring(1);
        var sections=new ArrayList<String>();var entries=new TreeMap<String,String>();boolean inList=false;
        Pattern key=Pattern.compile("^([BIDS]:(?:\"[^\"\\r\\n=]+\"|[^\\s=]+))=(.*)$");
        for(String raw:text.split("\\R")){
            String line=raw.strip();
            if(line.isEmpty()||line.startsWith("#"))continue;
            if(inList){inList=!line.equals(">");continue;}
            if(line.endsWith("<")&&!line.contains("=")){inList=true;continue;}
            if(line.endsWith("{")&&!line.contains("=")){
                String sec=line.substring(0,line.length()-1).strip();
                if(sec.length()>=2&&sec.startsWith("\"")&&sec.endsWith("\""))sec=sec.substring(1,sec.length()-1);
                if(sec.isEmpty()||sec.contains(".")||sec.contains("\""))return null;
                sections.add(sec);
            }else if(line.equals("}")){
                if(sections.isEmpty())return null;sections.remove(sections.size()-1);
            }else if(!sections.isEmpty()){
                var matcher=key.matcher(line);if(!matcher.matches())continue;
                String k=matcher.group(1),v=matcher.group(2).strip();
                boolean valid=switch(k.charAt(0)){
                    case 'B' -> Set.of("true","false").contains(v);
                    case 'I' -> v.matches("-?\\d+");
                    case 'D' -> finite(v);
                    default -> v.length()<=4096&&v.chars().allMatch(c->c>=32);
                };
                if(valid)entries.put(String.join(".",sections)+"."+k,v);
            }
        }
        return sections.isEmpty()&&!inList?entries:null;
    }
    private static boolean finite(String v){try{return Double.isFinite(Double.parseDouble(v));}catch(NumberFormatException e){return false;}}
    static Map<String,String> forgeDefaults(String text){
        var parsed=forgeEntries(text);
        if(parsed==null)throw new IllegalArgumentException("Unclosed Forge section");
        var result=new TreeMap<String,String>();
        parsed.forEach((key,val)->{
            if(key.matches("^.+\\.[BIDS]:[\\w.]+$")&&val.matches("true|false|[\\d.]+|[A-Z_]+"))result.put(key,val);
        });return result;
    }
    static void validate(Path root,Map<String,Object> data) throws Exception {
        List<String> supported=versions(root);
        if(!supported.equals(data.get("versions")))throw new IllegalArgumentException("Regenerate pack catalog");
        var defaults=Json.object(data.get("defaults"));
        if(!registered(supported).equals(defaults.get("options.txt")))throw new IllegalArgumentException("Missing or invalid verified registration key defaults");
        for(String version:supported){
            for(String path:List.of("config/lwjgl3ify.cfg","config/GregTech/Client.cfg","config/angelica-options.json"))
                if(Json.object(defaults.get(path)).isEmpty())throw new IllegalArgumentException("Missing default group "+path);
            for(var entry:GAMEPLAY.entrySet())for(String key:entry.getValue()){
                Object value=Json.object(defaults.get(entry.getKey())).get(key);
                if(value instanceof Map<?,?> map){if(!map.containsKey(version))throw new IllegalArgumentException("Missing gameplay default "+key);}
                else if(!(value instanceof String))throw new IllegalArgumentException("Missing gameplay default "+key);
            }
            boolean core=false;
            for(Object raw:Json.object(data.get("mods")).values()){
                var mod=Json.object(raw);
                if(Json.array(mod.get("versions")).contains(version)&&Json.array(mod.get("ids")).contains("dreamcraft"))core=true;
            }
            if(!core)throw new IllegalArgumentException("Missing GTNH core for "+version);
        }
    }
    static byte[] entry(ZipFile zip,String name) throws Exception{
        ZipEntry e=zip.getEntry(name);if(e==null)throw new IOException("Missing archive entry: "+name);
        try(var in=zip.getInputStream(e)){return in.readAllBytes();}
    }
    static Map<String,byte[]> zipEntries(byte[] raw,java.util.function.Predicate<String> selected) throws Exception{
        var result=new HashMap<String,byte[]>();
        try(var archive=new ZipInputStream(new ByteArrayInputStream(raw))){
            for(ZipEntry e;(e=archive.getNextEntry())!=null;)if(selected.test(e.getName()))result.put(e.getName(),archive.readAllBytes());
        }
        return result;
    }
    // Official legacy mcmod.info sometimes embeds literal newlines in strings.
    private static String escapeControlsInStrings(String value) {
        var output=new StringBuilder();boolean quoted=false,escaped=false;
        for(char c:value.toCharArray()){
            if(quoted&&c<32)output.append(String.format("\\u%04x",(int)c));
            else output.append(c);
            if(escaped){escaped=false;continue;}
            if(c=='\\'&&quoted)escaped=true;
            else if(c=='"')quoted=!quoted;
        }
        return output.toString();
    }
    static List<String> identities(byte[] raw) throws Exception {
        byte[] meta=zipEntries(raw,n->n.equals("mcmod.info")).get("mcmod.info");if(meta==null)return List.of();
        try{
            String text=new String(meta,StandardCharsets.UTF_8);if(text.startsWith("\ufeff"))text=text.substring(1);
            Object parsed=Json.parse(escapeControlsInStrings(text));
            if(parsed instanceof Map<?,?> map)parsed=map.get("modList");
            var result=new TreeSet<String>();
            for(Object mod:Json.array(parsed)){Object id=Json.object(mod).get("modid");if(id instanceof String s)result.add(s);}
            return List.copyOf(result);
        }catch(RuntimeException e){return List.of();}
    }
    static Map<String,String> quality(ZipFile pack,String prefix,Path scratch) throws Exception {
        if(pack.getEntry(prefix+"config/angelica-options.json")!=null)throw new IllegalArgumentException("Review explicit Angelica overrides");
        var jars=pack.stream().map(ZipEntry::getName).filter(n->n.startsWith(prefix+"mods/angelica-")&&n.endsWith(".jar")).toList();
        if(jars.size()!=1)throw new IllegalArgumentException("Expected one Angelica JAR");
        String name="me/jellysquid/mods/sodium/client/gui/SodiumGameOptions$QualitySettings.class";
        var classes=zipEntries(entry(pack,jars.get(0)),n->n.equals(name)||n.equals("META-INF/versions/17/"+name));
        Map<String,String> defaults=null;
        for(String path:List.of(name,"META-INF/versions/17/"+name)){
            byte[] raw=classes.get(path);if(raw==null)throw new IOException("Missing Angelica class");
            Path file=scratch.resolve("QualitySettings.class");Files.write(file,raw);
            var process=new ProcessBuilder("javap","-c",file.toString()).redirectErrorStream(true).start();
            String code=Privacy.utf(process.getInputStream().readAllBytes());
            if(process.waitFor()!=0)throw new IOException("javap failed");
            var grass=Pattern.compile("getstatic .*GraphicsQuality\\.(\\w+):.*\\s+\\d+: putfield .*// Field grassQuality:").matcher(code);
            var blend=Pattern.compile("(?:iconst_|bipush\\s+)(\\d+)\\s+\\d+: putfield .*// Field biomeBlendRadius:").matcher(code);
            if(!grass.find()||!blend.find())throw new IllegalArgumentException("Review Angelica defaults");
            String g=grass.group(1),b=blend.group(1);
            if(grass.find()||blend.find()||!Set.of("DEFAULT","FAST","FANCY").contains(g)||Integer.parseInt(b)>7)throw new IllegalArgumentException("Review Angelica defaults");
            var current=Map.of("grass_quality",g,"biome_blend_radius",b);
            if(defaults!=null&&!defaults.equals(current))throw new IllegalArgumentException("Java-specific Angelica defaults");
            defaults=current;
        }
        return defaults;
    }
    static Map<String,Object> generate(Path root,Path directory) throws Exception {
        List<String> supported=versions(root);
        for(String version:supported){
            Path archive=directory.resolve("GT_New_Horizons_"+version+"_Java_17-26.zip");
            if(!Privacy.ordinary(archive)||!Files.isRegularFile(archive))throw new IOException("Missing official client ZIP for "+version);
        }
        var defaults = new TreeMap<String,Map<String,Map<String,String>>>();
        var mods = new TreeMap<String,Map<String,List<String>>>();
        Path scratch=Files.createTempDirectory(root.resolve("build"),"catalog-");
        try{
            for(String version:supported){
                Path archive=directory.resolve("GT_New_Horizons_"+version+"_Java_17-26.zip");
                if(!Privacy.ordinary(archive)||!Files.isRegularFile(archive))throw new IOException("Missing plain official client ZIP for "+version);
                String prefix="GT New Horizons "+version+"/.minecraft/";
                try(var pack=new ZipFile(archive.toFile())){
                    var settings=new TreeMap<String,Map<String,String>>();
                    settings.put("config/angelica-options.json",quality(pack,prefix,scratch));
                    for(String file:FORGE){String path="config/"+file;if(pack.getEntry(prefix+path)!=null)settings.put(path,forgeDefaults(Privacy.utf(entry(pack,prefix+path))));}
                    for(var group:GAMEPLAY.entrySet()){
                        var parsed=forgeEntries(Privacy.utf(entry(pack,prefix+group.getKey())));
                        if(parsed==null)throw new IllegalArgumentException("Malformed Forge config");
                        var selected=new TreeMap<String,String>();
                        for(String key:group.getValue()){
                            if(!parsed.containsKey(key))throw new IllegalArgumentException("Missing gameplay key "+key);
                            selected.put(key,parsed.get(key));
                        }
                        settings.put(group.getKey(),selected);
                    }
                    if(!settings.containsKey("config/lwjgl3ify.cfg")||settings.get("config/lwjgl3ify.cfg").isEmpty()||!settings.containsKey("config/GregTech/Client.cfg"))throw new IllegalArgumentException("Incomplete pack "+version);
                    settings.forEach((path,fields)->fields.forEach((key,value)->defaults.computeIfAbsent(path,p->new TreeMap<>()).computeIfAbsent(key,k->new TreeMap<>()).put(version,value)));
                    int count=0;
                    for(String name:pack.stream().map(ZipEntry::getName).sorted().toList()){
                        if(!name.startsWith(prefix)||!name.substring(prefix.length()).matches("(?i)mods/(?:1\\.7\\.10/)?[^/]+\\.jar(?:\\.disabled)?"))continue;
                        byte[] raw=entry(pack,name);String digest=Privacy.sha(raw);
                        if(!mods.containsKey(digest)){
                            var record = new TreeMap<String,List<String>>();
                            record.put("ids", identities(raw));
                            record.put("versions", new ArrayList<>());
                            mods.put(digest, record);
                        }
                        var mod = mods.get(digest);
                        mod.get("versions").add(version);
                        if (name.toLowerCase(Locale.ROOT).endsWith(".disabled")) {
                            mod.computeIfAbsent("disabled", k -> new ArrayList<>()).add(version);
                        }
                        count++;
                    }
                    if(count==0)throw new IllegalArgumentException("No mods in "+version);
                    System.out.println(version+" "+count+" JARs");
                }
            }
        }finally{Files.deleteIfExists(scratch.resolve("QualitySettings.class"));Files.delete(scratch);}
        var compressed=new TreeMap<String,Object>();
        defaults.forEach((path,fields)->{
            var values=new TreeMap<String,Object>();
            fields.forEach((key,map)->values.put(key,map.size()==supported.size()&&new HashSet<>(map.values()).size()==1?map.values().iterator().next():map));
            compressed.put(path,values);
        });
        compressed.put("options.txt",registered(supported));
        var output = new LinkedHashMap<String,Object>();
        output.put("versions", supported);
        output.put("defaults", compressed);
        output.put("mods", mods);
        return output;
    }
    static String pretty(Object value,int indent){
        String pad=" ".repeat(indent),next=pad+"  ";
        if(value instanceof Map<?,?> map&&!map.isEmpty()){
            var parts=new ArrayList<String>();
            map.forEach((k,v)->parts.add(next+Json.stringify(k)+": "+pretty(v,indent+2)));
            return "{\n"+String.join(",\n",parts)+"\n"+pad+"}";
        }
        if(value instanceof List<?> list&&!list.isEmpty()){
            return "[\n"+String.join(",\n",list.stream().map(item->next+pretty(item,indent+2)).toList())+"\n"+pad+"]";
        }
        return Json.stringify(value);
    }
    private static String compactReadable(Object value){
        if(value instanceof Map<?,?> map){
            var parts=new ArrayList<String>();map.forEach((k,v)->parts.add(Json.stringify(k)+": "+compactReadable(v)));
            return "{"+String.join(", ",parts)+"}";
        }
        if(value instanceof List<?> list)return "["+String.join(", ",list.stream().map(Packs::compactReadable).toList())+"]";
        return Json.stringify(value);
    }
    static String catalogText(Map<String,Object> data){
        var header=new TreeMap<String,Object>();
        header.put("versions",data.get("versions"));header.put("defaults",data.get("defaults"));
        String text=pretty(header,0);
        var mods=new TreeMap<>(Json.object(data.get("mods")));var entries=new ArrayList<String>();
        mods.forEach((digest,mod)->entries.add("    "+Json.stringify(digest)+": "+compactReadable(mod)));
        return text.substring(0,text.length()-2)+",\n  \"mods\": {\n"+String.join(",\n",entries)+"\n  }\n}\n";
    }
    static int run(Path root,String[] args) throws Exception {
        boolean check=args.length==2&&args[0].equals("--check");
        if((!check&&args.length!=1)||(args.length==1&&args[0].startsWith("--")))throw new IllegalArgumentException(Launcher.PACKS_USAGE);
        Path build=root.resolve("build");Files.createDirectories(build);
        if(!Privacy.ordinary(build))throw new IOException("Build root is redirected");
        var data=generate(root,Path.of(args[check?1:0]).toAbsolutePath().normalize());validate(root,data);
        Path dest=root.resolve(OUTPUT);
        if(!Privacy.ordinary(dest))throw new IOException("Catalog path is redirected");
        if(check){
            String expected=Files.readString(dest),generated=catalogText(data);
            if(!generated.equals(expected))throw new IllegalArgumentException("Generated official pack catalog differs from checked-in bytes");
            System.out.println("Four-version official pack catalog matches checked-in bytes.");return 0;
        }
        Path staging=Files.createTempFile(dest.getParent(),"packs-",".tmp");
        try{Files.writeString(staging,catalogText(data));Files.move(staging,dest,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
        finally{Files.deleteIfExists(staging);}return 0;
    }
}
