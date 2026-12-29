package gtnhclienttweaks.maintenance;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Synthetic risk tests: no real launcher, game, configuration or process inspection. */
public final class InstallTest {
    static final Install.Hook NONE=(phase,recovery)->{};
    static final Install.Check STOP=()->{};
    static final String OLD="GTNH-ClientTweaks-2.9-0.4.0.jar", NEW="GTNH-ClientTweaks-2.9-0.4.1.jar";
    static int checks;
    static void check(boolean value,String message) { checks++; if(!value) throw new AssertionError(message); }
    interface Throwing { void run() throws Exception; }
    static void fails(Throwing action,String message) throws Exception {
        try { action.run(); } catch(IOException expected) { checks++; return; }
        throw new AssertionError("Should fail: "+message);
    }
    static Path jar(Path path,String version) throws IOException {
        Files.createDirectories(path.getParent());
        try(var out=new ZipOutputStream(Files.newOutputStream(path))) {
            put(out,"META-INF/MANIFEST.MF",("Manifest-Version: 1.0\r\nFMLCorePlugin: gtnhclienttweaks.Plugin\r\nImplementation-Version: "+version+"\r\n").getBytes(StandardCharsets.UTF_8));
            put(out,"mcmod.info",("[{\"modid\":\"gtnhclienttweaks\",\"version\":\""+version+"\"}]").getBytes(StandardCharsets.UTF_8));
            byte[] body={(byte)0xca,(byte)0xfe,(byte)0xba,(byte)0xbe};
            put(out,"gtnhclienttweaks/Plugin.class",body); put(out,"gtnhclienttweaks/ClientTweaks.class",body);
        }
        return path.toAbsolutePath().normalize();
    }
    static void put(ZipOutputStream out,String name,byte[] value) throws IOException { out.putNextEntry(new ZipEntry(name)); out.write(value); out.closeEntry(); }
    static Install.Target target(Path root,String name,String display) throws IOException {
        Path instance=root.resolve(name), mods=instance.resolve(".minecraft/mods"); Files.createDirectories(mods);
        Files.writeString(instance.resolve("instance.cfg"),"name="+display+"\n"); return new Install.Target(instance,mods,display);
    }
    static Install.Artifact incoming(Path root) throws Exception { return Install.artifact(jar(root.resolve(NEW),"2.9-0.4.1")); }
    static Path old(Install.Target t) throws IOException { return jar(t.mods().resolve(OLD),"2.9-0.4.0"); }
    static long count(Path path) throws IOException { try(var files=Files.list(path)) { return files.count(); } }
    static void builtResults(Path base) throws Exception {
        String version = "2.9-0.4.1+dev1.abcdef0";
        Path result = Files.createDirectory(base.resolve("build-result"));
        Path product = jar(result.resolve("GTNH-ClientTweaks-"+version+".jar"),version);
        Path digest = result.resolve("GTNH-ClientTweaks-"+version+".sha256");
        byte[] source = "[{\"modid\":\"gtnhclienttweaks\",\"version\":\"2.9-0.4.1\"}]".getBytes(StandardCharsets.UTF_8);
        Files.writeString(digest,Install.sha(product)+"\n");
        check(Install.builtArtifact(result,source).path().equals(product),"Only this build's explicit product selected");
        Path unknown = result.resolve("keep");
        Files.writeString(unknown,"unknown");
        fails(()->Install.builtArtifact(result,source),"Unknown output must not be ignored");
        check(Files.readString(unknown).equals("unknown"),"Unknown result remains untouched");
        Files.delete(unknown);
        Files.writeString(digest,"wrong");
        fails(()->Install.builtArtifact(result,source),"Result digest mismatch");
        Files.writeString(digest,Install.sha(product)+"\n");
        byte[] wrong = "[{\"modid\":\"gtnhclienttweaks\",\"version\":\"2.10-0.4.1\"}]".getBytes(StandardCharsets.UTF_8);
        fails(()->Install.builtArtifact(result,wrong),"Wrong compatibility identity");
        Path stale = jar(result.resolve(OLD),"2.9-0.4.0");
        fails(()->Install.builtArtifact(result,source),"Old product cannot substitute for current result");
        check(Files.exists(stale),"No stale product deletion");
    }
    public static void main(String[] args) throws Exception {
        if(args.length==2&&args[0].equals("hold")) {
            // JDK Windows provider supports an actual no-delete-sharing handle.
            @SuppressWarnings("unchecked") Class<? extends Enum> type=(Class<? extends Enum>)Class.forName("com.sun.nio.file.ExtendedOpenOption");
            @SuppressWarnings("unchecked") OpenOption denyDelete=(OpenOption)Enum.valueOf(type,"NOSHARE_DELETE");
            try(var handle=java.nio.channels.FileChannel.open(Path.of(args[1]),StandardOpenOption.READ,denyDelete)) {
                System.out.println("ready"); System.out.flush(); System.in.read();
            }
            return;
        }
        if(args.length==3&&args[0].equals("compete")) {
            Path dest=Path.of(args[1]), proof=Path.of(args[2]);
            Files.writeString(dest,"independent competitor",StandardOpenOption.CREATE_NEW); Files.createLink(proof,dest); return;
        }
        if(args.length==2&&args[0].equals("interrupt")) {
            Path root=Path.of(args[1]); var t=new Install.Target(root.resolve("game"),root.resolve("game/.minecraft/mods"),"Game");
            Install.install(Install.artifact(root.resolve(NEW)),t,STOP,(phase,dir)->{if(phase.equals("acquired"))Runtime.getRuntime().halt(73);});
            throw new AssertionError("no interruption");
        }
        Path root=Files.createTempDirectory("ct-install-test-").toRealPath();
        try {
            builtResults(root);
            config(root); normal(root); rejects(root); staging(root); race(root); sameBytes(root); independent(root); retention(root); interruption(root); longPath(root);
            System.out.println("Install synthetic tests passed: "+checks+" checks");
        } finally {
            // Isolated test-owned directory only; don't follow links.
            try(var paths=Files.walk(root)) { for(Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path); }
        }
    }
    static void config(Path root) throws Exception {
        Path base=Files.createDirectories(root.resolve("instances")), other=Files.createDirectories(root.resolve("other"));
        var exact=target(base,"Exact","GTNH293"); var unrelated=target(base,"Other","Exact"); var external=target(other,"External","GTNH293");
        Files.writeString(unrelated.mods().resolve("clienttweaks-unknown.txt"),"keep");
        check(Install.instances(root,"instances",Map.of("GTNH_INSTANCES",other.toString())).equals(base),"explicit overrides polluted config");
        fails(()->Install.instances(root,null,Map.of("GTNH_ASM",other.toString())),"ASM cannot imply instances");
        check(Install.resolve(base,"Exact").equals(exact),"folder wins even if display duplicate");
        check(Install.resolve(base,"2.9.3").equals(exact),"shorthand");
        check(Install.resolve(base,"GTNH293").equals(exact),"exact display");
        fails(()->Install.resolve(base,"GTNH"),"not substring"); fails(()->Install.resolve(base,"../other"),"outside path");
        var a=incoming(root.resolve("config-source"));
        Install.run(root,new String[]{"Exact","--instances-dir",base.toString(),"--jar",a.path().toString()},Map.of("GTNH_INSTANCES",other.toString()),t->{check(t.equals(exact),"only selected running state");},NONE);
        check(Files.readString(unrelated.mods().resolve("clienttweaks-unknown.txt")).equals("keep")&&count(external.mods())==0,"other mods untouched");
        fails(()->Install.run(root,new String[]{"Exact","--instances-dir",root.resolve("missing").toString()},Map.of(),t->{throw new AssertionError();},NONE),"missing artifact before discovering");
        fails(()->Install.run(root,new String[]{"Exact","--instances-dir",base.toString(),"--jar",a.path().toString()},Map.of(),t->{throw new IOException("running");},NONE),"running blocks");
        check(Install.running("java -Djava.library.path="+exact.instance()+"/natives",exact.instance()),"running target matches");
        check(!Install.running("java -Djava.library.path="+exact.instance()+"other/natives",exact.instance()),"different target not match");
    }
    static void normal(Path root) throws Exception {
        var a=incoming(root.resolve("normal-source")); var t=target(root,"normal","normal");
        Path previous=old(t); byte[] before=Files.readAllBytes(previous);
        Files.writeString(t.mods().resolve("OtherMod.jar"),"other");
        Path updater=t.mods().resolve(OLD+".old"); Files.writeString(updater,"independent");
        Path independent=Files.createDirectory(t.mods().resolve(".clienttweaks-install-legacy")); Files.writeString(independent.resolve("unknown.txt"),"legacy");
        var result=Install.install(a,t,STOP,NONE);
        check(Install.active(t.mods()).equals(List.of(result.destination())),"unique active name");
        check(Install.sha(result.destination()).equals(a.sha()),"correct byte digest");
        check(!Files.exists(previous)&&Arrays.equals(before,Files.readAllBytes(result.recovery().resolve(OLD+".bak"))),"independent original backup");
        check(Files.readString(updater).equals("independent")&&Files.readString(independent.resolve("unknown.txt")).equals("legacy")&&Files.readString(t.mods().resolve("OtherMod.jar")).equals("other"),"unrelated resources preserved");
        long n=count(t.mods());
        check(Install.install(a,t,STOP,NONE).unchanged()&&count(t.mods())==n,"repeat has no backup or replacement");
        var fresh=target(root,"fresh","fresh");
        check(Install.install(a,fresh,STOP,NONE).recovery()==null&&count(fresh.mods())==1,"fresh has no backup side effects");
    }
    static void rejects(Path root) throws Exception {
        var a=incoming(root.resolve("reject-source")); var t=target(root,"reject","reject");
        Path old=t.mods().resolve(OLD); Files.writeString(old,"unknown ownership");
        fails(()->Install.install(a,t,STOP,NONE),"invalid old product must not move");
        check(Files.readString(old).equals("unknown ownership")&&count(t.mods())==1,"unknown original preserved");
        Files.delete(old); old(t); jar(t.mods().resolve(NEW),"2.9-0.4.1");
        fails(()->Install.install(a,t,STOP,NONE),"multiple active"); check(count(t.mods())==2,"duplicates untouched");
        Files.delete(t.mods().resolve(NEW)); Files.writeString(t.mods().resolve(NEW+".disabled"),"disabled");
        fails(()->Install.install(a,t,STOP,NONE),"disabled file ambiguous"); check(count(t.mods())==2,"disabled untouched");
        Path wrong=jar(root.resolve("wrong").resolve(NEW),"2.9-0.4.0");
        fails(()->Install.artifact(wrong),"wrong selected name identity");
    }
    static void staging(Path root) throws Exception {
        var a=incoming(root.resolve("stage-source")); var t=target(root,"stage","stage"); Path previous=old(t);
        fails(()->Install.install(a,t,STOP,(phase,dir)->{if(phase.equals("staged"))Files.writeString(previous,"changed");}),"changed original");
        check(Files.readString(previous).equals("changed")&&count(t.mods())==1,"modified original preserved and no staging leftovers");
        Files.delete(previous); old(t);
        int[] called={0};
        fails(()->Install.install(a,t,()->{if(++called[0]>=2)throw new IOException("game started");},NONE),"game started during staging");
        check(count(t.mods())==1,"game-running no side effects");
        fails(()->Install.install(a,t,STOP,(phase,dir)->{if(phase.equals("staged"))Files.writeString(a.path(),"changed");}),"selected artifact changed");
        check(count(t.mods())==1,"changed artifact no side effects");
    }
    static void race(Path root) throws Exception {
        var a=incoming(root.resolve("race-source")); var t=target(root,"race","race"); Path previous=old(t);
        Object identity=Files.readAttributes(previous,java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        byte[] before=Files.readAllBytes(previous);
        fails(()->Install.install(a,t,STOP,(phase,dir)->{if(phase.equals("acquired"))throw new IOException("publish failure");}),"publish failure");
        check(Arrays.equals(before,Files.readAllBytes(previous)),"original restored after publication failure");
        check(Objects.equals(identity,Files.readAttributes(previous,java.nio.file.attribute.BasicFileAttributes.class).fileKey()),"restored original identity");
        fails(()->Install.install(a,t,STOP,(phase,dir)->{if(phase.equals("acquired"))Files.writeString(t.mods().resolve(NEW),"competitor");}),"occupied destination");
        check(Files.readString(t.mods().resolve(NEW)).equals("competitor"),"competitor never overwritten");
        try(var dirs=Files.list(t.mods())) { check(dirs.filter(Files::isDirectory).anyMatch(d->Files.exists(d.resolve("original.held"))),"original held for manual recovery"); }
        var u=target(root,"race-after","race-after"); old(u);
        fails(()->Install.install(a,u,STOP,(phase,dir)->{if(phase.equals("published")){Files.delete(u.mods().resolve(NEW)); Files.writeString(u.mods().resolve(NEW),"foreign after publication");}}),"published name replaced");
        check(Files.readString(u.mods().resolve(NEW)).equals("foreign after publication"),"foreign published name restored");
    }
    static void sameBytes(Path root) throws Exception {
        var a=incoming(root.resolve("same-source")); var t=target(root,"same-stage","same-stage"); old(t);
        Path proof=root.resolve("stage-competitor-proof"); Path[] txn={null};
        fails(()->Install.install(a,t,STOP,(phase,dir)->{if(phase.equals("staged")){
            txn[0]=dir; Path stage=dir.resolve("incoming.tmp"); Files.delete(stage); Files.copy(a.path(),stage); Files.createLink(proof,stage);
        }}),"private staged path replaced with equal bytes");
        check(Files.isSameFile(proof,txn[0].resolve("incoming.tmp")),"same-hash foreign private file is preserved");
        check(Files.exists(t.mods().resolve(OLD))&&!Files.exists(t.mods().resolve(NEW)),"old not displaced by private competitor");
        var u=target(root,"same-published","same-published"); old(u); Path foreign=root.resolve("published-competitor-proof");
        fails(()->Install.install(a,u,STOP,(phase,dir)->{if(phase.equals("published")){
            Path dest=u.mods().resolve(NEW); Files.delete(dest); Files.copy(a.path(),dest); Files.createLink(foreign,dest);
        }}),"public destination replaced with equal bytes");
        check(Files.isSameFile(foreign,u.mods().resolve(NEW)),"same-hash foreign public file identity preserved");
    }
    static Process child(String... args) throws IOException {
        List<String> command=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-cp",System.getProperty("java.class.path"),InstallTest.class.getName()));
        command.addAll(List.of(args)); return new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }
    static void independent(Path root) throws Exception {
        var a=incoming(root.resolve("independent-source")); var t=target(root,"independent","independent"); Path previous=old(t), originalProof=root.resolve("original-proof"); Files.createLink(originalProof,previous);
        if(System.getProperty("os.name").startsWith("Windows")) {
            Process holder=child("hold",previous.toString());
            try {
                check(new BufferedReader(new InputStreamReader(holder.getInputStream())).readLine().equals("ready"),"real Windows no-delete-sharing process ready");
                fails(()->Install.install(a,t,STOP,NONE),"real independently held original prevents rename");
                check(Files.isSameFile(previous,originalProof)&&!Files.exists(t.mods().resolve(NEW)),"locked original identity and no publication");
            } finally { holder.getOutputStream().write('\n'); holder.getOutputStream().close(); check(holder.waitFor()==0,"holder released"); }
            check(Install.sha(Install.install(a,t,STOP,NONE).destination()).equals(a.sha()),"install succeeds after actual holder exits");
        }
        var u=target(root,"second-competitor","second-competitor"); old(u); Path first=root.resolve("first-proof"), second=root.resolve("second-proof"); Path[] recovery={null};
        fails(()->Install.install(a,u,STOP,(phase,dir)->{
            Path dest=u.mods().resolve(NEW);
            if(phase.equals("published")) {
                recovery[0]=dir; Files.delete(dest); check(child("compete",dest.toString(),first.toString()).waitFor()==0,"first independent competitor installed");
            } else if(phase.equals("restoring-foreign")) {
                check(child("compete",dest.toString(),second.toString()).waitFor()==0,"second independent competitor occupies public name");
            }
        }),"second competitor prevents restore");
        check(Files.isSameFile(second,u.mods().resolve(NEW)),"second competitor not overwritten");
        check(Files.isSameFile(first,recovery[0].resolve("rejected.held")),"first competitor retained with original identity");
        check(Files.exists(recovery[0].resolve("original.held"))&&Files.exists(recovery[0].resolve(OLD+".bak")),"actual original and independent backup retained");
    }
    static void retention(Path root) throws Exception {
        var t=target(root,"retention","retention"); old(t);
        Path history=Files.createDirectory(t.mods().resolve(".clienttweaks-install-legacy-archive")); Files.writeString(history.resolve("old.jar.bak"),"legacy");
        List<Path> verified=new ArrayList<>();
        for(int i=1;i<=7;i++) {
            String version="2.9-0.5."+i; var a=Install.artifact(jar(root.resolve("retention-source").resolve("GTNH-ClientTweaks-"+version+".jar"),version));
            var result=Install.install(a,t,STOP,NONE); verified.add(result.recovery());
            if(i==1) {
                Path backup=result.recovery().resolve(OLD+".bak"); byte[] contents=Files.readAllBytes(backup); Files.delete(backup); Files.write(backup,contents);
            } else if(i==2) Files.writeString(result.recovery().resolve("keep"),"unknown");
            Thread.sleep(5);
        }
        check(Files.exists(verified.get(0))&&Files.exists(verified.get(1)),"same-hash replaced and unknown-content backup directories never rotated");
        check(!Files.exists(verified.get(2))&&!Files.exists(verified.get(3)),"only older completed owned backups rotated");
        check(verified.subList(4,7).stream().allMatch(Files::exists)&&Files.readString(history.resolve("old.jar.bak")).equals("legacy"),"three completed backups plus independent history retained");
    }
    static void interruption(Path root) throws Exception {
        Path sub=Files.createDirectories(root.resolve("interruption")); var t=target(sub,"game","game"); var a=incoming(sub); Path previous=old(t); byte[] before=Files.readAllBytes(previous);
        String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        Process child=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),InstallTest.class.getName(),"interrupt",sub.toString()).inheritIO().start();
        check(child.waitFor()==73,"real child interruption"); check(!Files.exists(previous),"acquired before abrupt exit");
        Path transaction; try(var paths=Files.list(t.mods())) { transaction=paths.filter(Files::isDirectory).findFirst().orElseThrow(); }
        check(Arrays.equals(Files.readAllBytes(transaction.resolve(OLD+".bak")),before),"independent backup after process halt");
        check(Arrays.equals(Files.readAllBytes(transaction.resolve("original.held")),before),"actual original retained after halt");
        fails(()->Install.install(a,t,STOP,NONE),"interrupted transaction prevents fresh install");
        Files.createLink(previous,transaction.resolve("original.held"));
        check(Arrays.equals(Files.readAllBytes(previous),before),"manual no-overwrite restoration works");
    }
    static void longPath(Path root) throws Exception {
        var a=incoming(root.resolve("long-source")); Path parent=root.resolve("x".repeat(120)).resolve("y".repeat(120));
        var t=target(parent,"long","long"); Path previous=old(t); byte[] before=Files.readAllBytes(previous);
        Path proof=root.resolve("long-original-proof"); Files.createLink(proof,previous);
        fails(()->Install.install(a,t,STOP,(phase,dir)->{if(phase.equals("acquired"))throw new IOException("long path publish failure");}),"long path failure");
        check(Files.isSameFile(proof,previous)&&Arrays.equals(before,Files.readAllBytes(previous)),"long path rollback keeps actual original");
        var result=Install.install(a,t,STOP,NONE);
        check(Arrays.equals(before,Files.readAllBytes(result.recovery().resolve(OLD+".bak")))&&Install.sha(result.destination()).equals(a.sha()),"actual ordinary long path supported");
    }
}
