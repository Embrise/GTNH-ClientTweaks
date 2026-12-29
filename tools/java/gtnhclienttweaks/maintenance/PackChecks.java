package gtnhclienttweaks.maintenance;

import java.nio.file.*;
import tools.Launcher;
import java.util.*;
import java.util.zip.*;
import java.io.*;

final class PackChecks {
    static Path plain(Path path) throws Exception{
        Path absolute=path.toAbsolutePath().normalize();
        for(Path p=absolute;p!=null;p=p.getParent())if(Files.exists(p,LinkOption.NOFOLLOW_LINKS)&&!Privacy.ordinary(p))
            throw new IOException("Verification path is redirected");
        return absolute;
    }
    static final List<String> FRESH_FILES=List.of("config/GTNewHorizons/dreamcraft.cfg","config/DreamCoreMod.properties","mods/sample.jar");
    record ModJar(String path,byte[] bytes) {}

    static List<ModJar> modJars(Path archive,List<String> prefixes) throws Exception {
        var result=new ArrayList<ModJar>();
        try(var zip=new ZipFile(archive.toFile())) {
            for(String name:zip.stream().map(ZipEntry::getName).sorted().toList()) {
                String leaf=name.substring(name.lastIndexOf('/')+1);
                if((name.startsWith("mods/")||name.contains("/mods/"))
                        && prefixes.stream().anyMatch(leaf::startsWith)&&name.endsWith(".jar")) {
                    result.add(new ModJar(name,Packs.entry(zip,name)));
                }
            }
        }
        return result;
    }

    static void collectSrg(Path srg,Path work) throws Exception {
        try(var zip=new ZipFile(srg.toFile())) {
            for(String path:List.of("gui/ScaledResolution","LoadingScreenRenderer","renderer/EntityRenderer")) {
                Files.write(work.resolve(Path.of(path).getFileName()+".class"),
                        Packs.entry(zip,"net/minecraft/client/"+path+".class"));
            }
        }
    }

    // This exact extraction is shared by direct official-pack integration
    // and the independently reviewed, compact static regression materials.
    static Map<String,String> collectOfficial(Path pack,Path work) throws Exception {
        var source=new TreeMap<String,String>();
        var names=Set.of("GuiHelper.class","RenderUtils.class","AbstractFrame.class","HUDCaching.class",
                "SodiumGameOptionPages.class","ControlValueFormatter.class","GuiUtil.class",
                "SlicedTexture.class","DefaultCompat.class");
        for(ModJar jar:modJars(pack,List.of("bogosorter-","angelica-","NotEnoughItems-","BetterQuesting-","modularui-1."))) {
            var selected=new TreeMap<>(Packs.zipEntries(jar.bytes(),n->names.contains(n.substring(n.lastIndexOf('/')+1))));
            for(var item:selected.entrySet()) {
                String name=item.getKey().replace('/','_').replace('\\','_');
                Files.write(work.resolve(name),item.getValue());
                source.put(name,jar.path()+"!"+item.getKey());
            }
        }
        Path clips=Files.createDirectory(work.resolve("clips"));
        for(ModJar jar:modJars(pack,List.of("ServerUtilities-","appliedenergistics2-","endercore-","structurelib-",
                "littletiles-","UniLib-","gregtech-","journeymap-","RandomThings-","Opis-","Waila-","MrTJPCore-",
                "malisisdoors-","IC2NuclearControl-","guidenh-"))) {
            var selected=new TreeMap<>(Packs.zipEntries(jar.bytes(),n->n.endsWith(".class")&&!n.contains("/shadow/")));
            for(var item:selected.entrySet()) {
                if(Privacy.utf(item.getValue()).contains("glScissor")||item.getKey().endsWith("/DisplayScale.class")) {
                    String name=Privacy.sha(item.getValue())+".class";
                    Files.write(clips.resolve(name),item.getValue());
                    source.put("clips/"+name,jar.path()+"!"+item.getKey());
                }
            }
        }
        return source;
    }

    static Map<String,String> extractFresh(Path archive,String label,Path game) throws Exception {
        String prefix="GT New Horizons "+label+"/.minecraft/";
        var source=new TreeMap<String,String>();
        try(var zip=new ZipFile(archive.toFile())) {
            String sample=zip.stream().map(ZipEntry::getName)
                    .filter(n->n.startsWith(prefix+"mods/AFSU-")&&n.endsWith(".jar")).findFirst().orElseThrow();
            for(String rel:FRESH_FILES) {
                String entry=rel.startsWith("mods/")?sample:prefix+rel;
                Path dest=game.resolve(rel);
                Files.createDirectories(dest.getParent());
                Files.write(dest,Packs.entry(zip,entry),StandardOpenOption.CREATE_NEW);
                source.put(rel,entry);
            }
        }
        return source;
    }

    static List<String> fresh(Path root,List<Path> packs,Path work) throws Exception {
        var labels=Packs.versions(root);
        var result=new ArrayList<String>();
        for(int i=0;i<packs.size();i++) {
            String label=labels.get(i);
            Path game=Files.createTempDirectory(work,"fresh-client-").resolve(".minecraft");
            extractFresh(packs.get(i),label,game);
            result.add(label);
            result.add(game.toString());
        }
        return result;
    }

    static void verify(Path work,Path tmp,Map<String,String> env,String java,String cp,String... args) throws Exception{
        var command=new ArrayList<>(List.of(java,"-Xverify:all","-Duser.home="+work,"-Djava.io.tmpdir="+tmp,"-cp",cp));
        command.addAll(List.of(args));JavaChecks.execute(work,env,command);
    }
    @SuppressWarnings("unchecked")
    static void preview(Path root,Path work,Path out,Path pages,String version) throws Exception{
        var layouts=new LinkedHashMap<String,Object>();var pool=new ArrayList<List<Integer>>();var ids=new HashMap<List<Integer>,Integer>();var metrics=new LinkedHashMap<String,Object>();
        for(String row:Files.readAllLines(work.resolve("layouts.csv"))){
            String[] values=row.split(","),key=values[0].split("/");
            var scales=(Map<String,Object>)layouts.computeIfAbsent(key[0],k->new LinkedHashMap<>());
            var headers=(Map<String,Object>)scales.computeIfAbsent(key[1],k->new LinkedHashMap<>());
            var runs=(List<List<Integer>>)headers.computeIfAbsent(key[2],k->new ArrayList<>());
            var entry=Arrays.stream(values).skip(2).map(Integer::parseInt).toList();
            int id=ids.computeIfAbsent(entry,k->{pool.add(k);return pool.size()-1;});
            int count=Integer.parseInt(values[1]);
            if(!runs.isEmpty()&&runs.get(runs.size()-1).get(1)==id)runs.get(runs.size()-1).set(0,count);
            else runs.add(new ArrayList<>(List.of(count,id)));
        }
        for(String row:Files.readAllLines(work.resolve("metrics.csv"))){
            String[] values=row.split(",");metrics.put(values[0],Arrays.stream(values).skip(1).map(Integer::parseInt).toList());
        }
        if(metrics.isEmpty())throw new IllegalArgumentException("Incomplete preview data");
        for(var scale:layouts.values())for(var header:((Map<String,Object>)scale).values())for(String h:List.of("0","10")){
            var runs=(List<List<Integer>>)((Map<String,Object>)header).get(h);
            if(runs==null||runs.isEmpty()||runs.get(runs.size()-1).get(0)!=1024)throw new IllegalArgumentException("Incomplete preview data");
        }
        String html=Files.readString(root.resolve("template/preview.html")).replace("@VERSION@",Version.fullDisplayVersion(version))
            .replace("@DATA@",Json.stringify(layouts)).replace("@POOL@",Json.stringify(pool)).replace("@METRICS@",Json.stringify(metrics)).replace("\r\n","\n");
        String stem=out.getFileName().toString().replaceFirst("\\.jar$","");
        Path preview=out.resolveSibling(stem+"-preview.html");
        Files.writeString(preview,html,StandardOpenOption.CREATE_NEW);Files.createDirectories(pages);
        Files.writeString(pages.resolve("index.html"),html,StandardOpenOption.CREATE_NEW);
        System.out.println("Preview generated: "+(metrics.size()*2*1024)+" layouts");
    }
    static int run(Path root,String[] args) throws Exception {
        Map<String,String> options=new HashMap<>();Set<String> flags=new HashSet<>();
        for(int i=0;i<args.length;i++){
            String option=args[i];
            if(Set.of("--compare","--after-core").contains(option)){if(!flags.add(option))throw new IllegalArgumentException("Duplicate flag");}
            else if(Set.of("--jar","--classes","--srg","--classpath","--java","--work-root","--result-dir","--pack-dir","--sample-dir").contains(option)&&i+1<args.length){
                if(options.put(option,args[++i])!=null)throw new IllegalArgumentException("Duplicate option");
            }else throw new IllegalArgumentException("Unknown or incomplete verification option");
        }
        for(String key:List.of("--jar","--classes","--srg","--classpath","--java","--work-root","--result-dir"))
            if(!options.containsKey(key))throw new IllegalArgumentException("Missing "+key);
        boolean compare=flags.contains("--compare");
        boolean direct=options.containsKey("--pack-dir"),sample=options.containsKey("--sample-dir");
        if((compare?1:0)+(direct?1:0)+(sample?1:0)!=1)
            throw new IllegalArgumentException("Choose exactly one --compare, --pack-dir or --sample-dir");
        Path owner=plain(Path.of(options.get("--work-root"))),expected=plain(root.resolve("build/gradle")),result=plain(Path.of(options.get("--result-dir")));
        Launcher.productOutput(root,owner);
        if(!owner.getFileName().toString().equals(Launcher.currentProductDomain())
            ||!result.getParent().equals(expected.resolve("results"))||!Files.isDirectory(result))
            throw new IOException("Use dedicated fresh Gradle verification directories");
        try(var contents=Files.list(result)){if(contents.findAny().isPresent())throw new IOException("Result directory not empty");}
        Path jar=plain(Path.of(options.get("--jar"))),classes=plain(Path.of(options.get("--classes"))),srg=plain(Path.of(options.get("--srg")));
        if(!Files.isRegularFile(jar)||!jar.startsWith(owner)||!classes.startsWith(owner)||!Files.isRegularFile(srg)||!Files.isRegularFile(classes.resolve("VerifyScale.class")))throw new IOException("Missing candidate, SRG or compatibility test classes");
        var cp=new ArrayList<String>(List.of(jar.toString(),classes.toString()));
        for(String value:options.get("--classpath").split(java.util.regex.Pattern.quote(File.pathSeparator),-1)){
            Path path=Path.of(value);
            if(!path.isAbsolute()||!Files.isRegularFile(path)||!Privacy.ordinary(path)||path.toRealPath().equals(jar))throw new IOException("Runtime classpath requires explicit existing files, candidate only once");
            cp.add(value);
        }
        var selected=new ArrayList<Path>();
        if(direct){
            Path dir=plain(Path.of(options.get("--pack-dir")));
            for(String label:Packs.versions(root)){
                Path archive=plain(dir.resolve("GT_New_Horizons_"+label+"_Java_17-26.zip"));
                if(!Files.isRegularFile(archive))throw new IOException("Missing required static official archive: "+archive.getFileName());
                selected.add(archive);
            }
        }
        byte[] raw=Files.readAllBytes(jar);String sha=Privacy.sha(raw),version=jar.getFileName().toString().replaceFirst("^GTNH-ClientTweaks-","").replaceFirst("\\.jar$","");
        Path work=Files.createTempDirectory(owner,"verify-");
        try{
            Path tmp=Files.createDirectory(work.resolve("tmp"));var env=JavaChecks.environment(tmp);
            for(String key:List.of("HOME","USERPROFILE","LOCALAPPDATA","APPDATA","XDG_DATA_HOME"))env.put(key,work.toString());
            env.put("CLIENTTWEAKS_LARGE_WORLD_TEST","1");
            String path=String.join(File.pathSeparator,cp),java=options.get("--java");
            if(compare)verify(work,tmp,env,java,path,"VerifyStation","--preview-only");
            else{
                collectSrg(srg,work);
                List<String> freshInputs;
                if(direct){collectOfficial(selected.get(0),work);freshInputs=fresh(root,selected,work);}
                else freshInputs=PackSamples.copyVerified(root,Path.of(options.get("--sample-dir")),work);
                verify(work,tmp,env,java,path,"VerifyScale","test");
                verify(work,tmp,env,java,path,"VerifyScale","restart");
                verify(work,tmp,env,java,path,"VerifyStation");
                var migration=new ArrayList<String>(List.of("VerifyMigration"));if(flags.contains("--after-core"))migration.add("--after-core");
                migration.addAll(freshInputs);verify(work,tmp,env,java,path,migration.toArray(String[]::new));
                System.out.println("Official pack samples actually tested: "+String.join(", ",Packs.versions(root))+(direct?" (direct archives)":" (verified compact samples)"));
            }
            Path target=result.resolve(jar.getFileName());
            preview(root,work,target,result.resolve("pages"),version);
            if(!compare)JavaChecks.execute(work,env,List.of("node",root.resolve("test/preview.js").toString(),result.resolve("pages/index.html").toString()));
            Files.write(target,raw,StandardOpenOption.CREATE_NEW);
            byte[] page=Files.readAllBytes(result.resolve("pages/index.html"));
            if(page.length==0||!Arrays.equals(page,Files.readAllBytes(result.resolve(jar.getFileName().toString().replaceFirst("\\.jar$","")+"-preview.html")))||!Arrays.equals(raw,Files.readAllBytes(jar))||!Arrays.equals(raw,Files.readAllBytes(target)))
                throw new IOException("Tested JAR or generated page changed");
        }finally{JavaChecks.cleanup(work);}
        System.out.println((compare?"Candidate comparison outputs generated":"Official pack verification passed")+": SHA-256 "+sha);
        return 0;
    }
}
