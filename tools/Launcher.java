package tools;

import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;

/** The wrapper may download before Gradle settings; gate explicit delivery before starting it. */
public final class Launcher {
    private Launcher() {}
    public static final String WRAPPER_SHA="7a9ce74cff467ca1bf60a4fcd9f05185acceda4d0f382434d393e17864262c5d";
    public static final String MARKER="GTNH-ClientTweaks Gradle output v1\n";
    public static final String PACKS_USAGE="packs [--check] <official static ZIP directory> | packs --prepare-samples <official static ZIP directory> (compact samples: use verify-full --samples)";
    private static final String DIST="gradle-9.7.1";
    private static final Map<String,String> PROPERTIES=Map.of(
        "distributionBase","GRADLE_USER_HOME","distributionPath","wrapper/dists",
        "distributionSha256Sum","acd53f1edaf02f1a8ff99879f8a34b302661a057d9b063ae9e35b552f804d20a",
        "distributionUrl","https\\://"+"services.gradle.org/distributions/gradle-9.7.1-bin.zip",
        "networkTimeout","10000","retries","0","retryBackOffMs","500","validateDistributionUrl","true",
        "zipStoreBase","GRADLE_USER_HOME","zipStorePath","wrapper/dists");
    public static boolean wrapperPropertiesOk(byte[] bytes) {
        var found=new HashMap<String,String>();
        for(String line:new String(bytes,StandardCharsets.UTF_8).split("\\R")) {
            if(line.isEmpty())continue; int at=line.indexOf('=');
            if(at<1 || found.put(line.substring(0,at),line.substring(at+1))!=null)return false;
        } return found.equals(PROPERTIES);
    }
    public static String digest(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    public static boolean exists(Path p){return Files.exists(p,LinkOption.NOFOLLOW_LINKS);}
    public static void plain(Path p, boolean directory) throws Exception {
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(a.isSymbolicLink()||a.isOther()||!(directory?a.isDirectory():a.isRegularFile())||!p.toRealPath().equals(p))
            throw new IllegalArgumentException("Redirected or nonordinary Gradle path: "+p.getFileName());
    }
    public static void directory(Path p) throws Exception {
        if(p.getParent()!=null) directory(p.getParent());
        if(!exists(p)) {try{Files.createDirectory(p);}catch(FileAlreadyExistsException ignored){}}
        plain(p,true);
    }
    public static boolean empty(Path p) throws Exception { try(var stream=Files.list(p)){return stream.findAny().isEmpty();} }
    public static Path workspace(Path root) throws Exception {
        plain(root,true);Path base=root.resolve("build/gradle");directory(base);
        Path owner=base.resolve("owner");
        if(!exists(owner)) {if(!empty(base))throw new IllegalArgumentException("Unowned Gradle workspace");Files.writeString(owner,MARKER,StandardOpenOption.CREATE_NEW);}
        plain(owner,false);if(!Files.readString(owner).equals(MARKER))throw new IllegalArgumentException("Incorrect Gradle workspace marker");
        for(String name:List.of("user-home","home","tmp","results"))directory(base.resolve(name));
        return base;
    }
    /** Validate only a designated, owned production result domain. */
    public static void productOutput(Path root,Path output) throws Exception {
        Path base=root.resolve("build/gradle");
        plain(root,true);
        plain(base,true);
        Path owner=base.resolve("owner");
        plain(owner,false);
        if(!Files.readString(owner).equals(MARKER)
                || !base.equals(output.getParent())
                || !output.getFileName().toString().matches("project-25-[a-f0-9]{12}"))
            throw new IllegalArgumentException("Unexpected production output domain");
        plain(output,true);
        Path marker=output.resolve(".owner");
        plain(marker,false);
        if(!Files.readString(marker).equals(MARKER))
            throw new IllegalArgumentException("Unowned production output");
    }

    public static String currentProductDomain() throws Exception {
        if(Runtime.version().feature()!=25)
            throw new IllegalArgumentException("Production identity uses the selected JDK25");
        return "project-25-"+digest(Files.readAllBytes(Path.of(System.getProperty("java.home"),"release"))).substring(0,12);
    }

    public static void requireCached(Path cache) throws Exception {
        for(Path p:List.of(cache.getParent().getParent().getParent(),cache.getParent().getParent(),cache.getParent(),cache))plain(p,true);
        plain(cache.resolve(DIST+"-bin.zip.ok"),false); Path distribution=cache.resolve(DIST);
        try(var dirs=Files.list(cache)) {if(!dirs.filter(p->Files.isDirectory(p)).toList().equals(List.of(distribution)))throw new IllegalArgumentException("Incomplete cached Gradle distribution");}
        plain(distribution,true);plain(distribution.resolve("lib"),true);plain(distribution.resolve("lib/gradle-launcher-9.7.1.jar"),false);
    }
    public static Path newResult(Path root) throws Exception {
        return Files.createTempDirectory(workspace(root).resolve("results"),"verified-");
    }
    public static void run(Path root,List<String> tasks,Path result,boolean candidate) throws Exception {
        invoke(root,tasks,result,candidate,false);
    }
    public static void invoke(Path root,List<String> tasks,Path result,boolean candidate,boolean preparing) throws Exception {
        Path base=workspace(root),user=base.resolve("user-home"),wrapper=root.resolve("gradle/wrapper/gradle-wrapper.jar");
        checkWrapper(root,user);
        if(result!=null) {plain(result,true);if(!result.getParent().equals(base.resolve("results"))||!empty(result))throw new IllegalArgumentException("Expected unique empty Gradle result directory");}
        String jdk=System.getenv("JAVA_HOME"),jdk17=System.getenv("JDK17_HOME");
        if ((jdk==null||jdk.isBlank()) && Runtime.version().feature()==25)jdk=System.getProperty("java.home");
        if ((jdk17==null||jdk17.isBlank()) && Runtime.version().feature()==17)jdk17=System.getProperty("java.home");
        if(jdk==null||jdk.isBlank())
            throw new IllegalArgumentException("Use JDK25 for production (JAVA_HOME or the current JDK25 launcher)");
        if(!preparing||!tasks.equals(List.of("--version"))) { try { requireCached(dist(user)); } catch(Exception ex) { throw new IllegalArgumentException("Production Gradle distribution missing or incomplete. Run prepare explicitly; preserve interrupted caches.",ex); } }
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        Path executable=Path.of(jdk,"bin",windows?"java.exe":"java");
        var command=new ArrayList<>(List.of(executable.toString(),"-Duser.home="+base.resolve("home"),"-Djava.io.tmpdir="+base.resolve("tmp"),"-Dgradle.user.home="+user,"-classpath",wrapper.toString(),"org.gradle.wrapper.GradleWrapperMain"));
        // Explicit CI/toolchain selection is deterministic; otherwise let
        // standard Gradle discover installed optional runtime JDKs (no auto-download).
        String paths=System.getProperty("org.gradle.java.installations.paths");
        if (paths!=null&&!paths.isBlank())command.add("-Dorg.gradle.java.installations.paths="+paths);
        String discovery=System.getProperty("org.gradle.java.installations.auto-detect");
        if ((jdk17!=null&&!jdk17.isBlank()) || (paths!=null&&!paths.isBlank()) || "false".equals(discovery))
            command.add("-Dorg.gradle.java.installations.auto-detect=false");
        if(!preparing)command.add("--offline");
        command.addAll(List.of("--no-scan","--no-configuration-cache","--console=plain"));
        command.addAll(tasks);
        var p=new ProcessBuilder(command).directory(root.toFile()).inheritIO();var env=p.environment();
        var retained=retainedEnvironment(env,windows);
        env.clear();
        env.putAll(retained);
        env.put("GRADLE_USER_HOME",user.toString());
        env.put("JAVA_HOME",jdk);
        if(jdk17!=null&&!jdk17.isBlank())env.put("JDK17_HOME",jdk17);
        env.put("PATH",executable.getParent()+java.io.File.pathSeparator+retained.getOrDefault("PATH",""));
        for(String key:List.of("HOME","USERPROFILE","APPDATA","LOCALAPPDATA","XDG_DATA_HOME"))env.put(key,base.resolve("home").toString());
        for(String key:List.of("TEMP","TMP","TMPDIR"))env.put(key,base.resolve("tmp").toString());
        if(preparing)env.put("CLIENTTWEAKS_GRADLE_PREPARE","1");if(result!=null)env.put("CLIENTTWEAKS_GRADLE_RESULT",result.toString());if(candidate)env.put("CLIENTTWEAKS_RELEASE_CANDIDATE","1");
        if(p.start().waitFor()!=0)throw new IllegalStateException("Gradle stopped: "+String.join(" ",tasks));
    }
    public static Map<String,String> retainedEnvironment(Map<String,String> source,boolean windows) {
        Set<String> keys=Set.of("SYSTEMROOT","WINDIR","COMSPEC","PATHEXT","PATH","OS","PROCESSOR_ARCHITECTURE","NUMBER_OF_PROCESSORS","LANG","LC_ALL","JAVA_HOME","JDK8_HOME","JDK17_HOME");
        var retained=new LinkedHashMap<String,String>();
        for(var entry:source.entrySet()) {
            String name=windows?entry.getKey().toUpperCase(Locale.ROOT):entry.getKey();
            if(keys.contains(name))retained.put(name,entry.getValue());
        }
        return retained;
    }
    public static final List<String> PRODUCTION_TASKS=List.of("assemble","build","check","clean","help","verifyCore","verifyUpdater","verifyMigration","verifyPlugin","verifyMaintenance","verifyProductCI","verifyArtifactIdentity","prepareProductionDependencies","verifyRuntimeCompatibility");
    public static Path userHome(Path root) throws Exception {
        return workspace(root).resolve("user-home");
    }
    public static Path dist(Path user) {
        return user.resolve("wrapper/dists/gradle-9.7.1-bin/1w1c7tv4s851m17nbqdsro2tv");
    }
    public static void checkWrapper(Path root,Path user) throws Exception {
        Path wrapper=root.resolve("gradle/wrapper/gradle-wrapper.jar"),props=wrapper.resolveSibling("gradle-wrapper.properties");
        plain(wrapper,false);plain(props,false);
        if(!digest(Files.readAllBytes(wrapper)).equals(WRAPPER_SHA)||!wrapperPropertiesOk(Files.readAllBytes(props)))
            throw new IllegalArgumentException("Unverified Gradle Wrapper distribution configuration");
        for(String name:List.of("init.gradle","init.gradle.kts","init.d","gradle.properties"))
            if(exists(user.resolve(name)))throw new IllegalArgumentException("Unexpected Gradle user configuration: "+name);
    }
    public static void prepareTools(Path root) throws Exception {
        Path user=userHome(root);
        checkWrapper(root,user);
        Path distribution=dist(user);
        // Neither ordinary light work nor an explicit first preparation needs
        // a second identical wrapper distribution. Check existing parent paths
        // before allowing the fixed Wrapper to create any missing directories.
        for(Path path:List.of(distribution.getParent().getParent().getParent(),
                distribution.getParent().getParent(),distribution.getParent())) {
            if(exists(path))plain(path,true);
        }
        if(exists(distribution)) {
            try {requireCached(distribution);}
            catch(Exception ex) {
                throw new IllegalArgumentException("Incomplete fixed Gradle distribution; preserve its specific cache subtree before retrying",ex);
            }
            System.out.println("Verified Gradle distribution already prepared");
            return;
        }
        tools(root,List.of("--version"),true);
        requireCached(distribution);
    }

    public static void tools(Path root,List<String> tasks,boolean prepare) throws Exception {
        Path base=workspace(root),user=userHome(root);checkWrapper(root,user);
        if(!prepare) {
            try {requireCached(dist(user));}
            catch(Exception ex){throw new IllegalArgumentException("Maintenance Gradle distribution missing or incomplete. Run java tools/Launcher.java prepare-tools explicitly; preserve the incomplete distribution subtree.",ex);}
        }
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        Path executable=Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java");
        var command=new ArrayList<>(List.of(executable.toString(),"-Duser.home="+base.resolve("home"),"-Djava.io.tmpdir="+base.resolve("tmp"),"-Dgradle.user.home="+user,"-classpath",root.resolve("gradle/wrapper/gradle-wrapper.jar").toString(),"org.gradle.wrapper.GradleWrapperMain"));
        if(!prepare)command.add("--offline");
        command.addAll(List.of("--no-scan","--no-configuration-cache","--console=plain","-p","tools"));command.addAll(tasks);
        var process=new ProcessBuilder(command).directory(root.toFile()).inheritIO();
        var env=process.environment();var retained=retainedEnvironment(env,windows);env.clear();env.putAll(retained);
        env.put("GRADLE_USER_HOME",user.toString());env.put("JAVA_HOME",executable.getParent().getParent().toString());
        env.put("CLIENTTWEAKS_TOOL_LOCK_OWNER",ownerIdentity());
        env.put("PATH",executable.getParent()+java.io.File.pathSeparator+retained.getOrDefault("PATH",""));
        for(String key:List.of("HOME","USERPROFILE","APPDATA","LOCALAPPDATA","XDG_DATA_HOME"))env.put(key,base.resolve("home").toString());
        for(String key:List.of("TEMP","TMP","TMPDIR"))env.put(key,base.resolve("tmp").toString());
        if(process.start().waitFor()!=0)throw new IllegalStateException("Maintenance Gradle stopped: "+String.join(" ",tasks));
    }
    public static int launch(Path root,String entry,List<String> sets,List<String> args) throws Exception {
        Path classes=workspace(root).resolve("maintenance-local/classes/java");
        var paths=new ArrayList<String>();
        for(String set:sets){Path p=classes.resolve(set);plain(p,true);paths.add(p.toString());}
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        var command=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java").toString(),"-cp",String.join(java.io.File.pathSeparator,paths),"tools.Launcher","--compiled-consumer",entry));
        String toolchainPaths=System.getProperty("org.gradle.java.installations.paths");
        if(toolchainPaths!=null&&!toolchainPaths.isBlank())command.add(1,"-Dorg.gradle.java.installations.paths="+toolchainPaths);
        if("false".equals(System.getProperty("org.gradle.java.installations.auto-detect")))
            command.add(1,"-Dorg.gradle.java.installations.auto-detect=false");
        command.addAll(args);
        // Preserve the caller's real Git index and explicitly selected transaction
        // environment. Production Gradle itself has its separate isolated guard.
        var consumer=new ProcessBuilder(command).directory(root.toFile()).inheritIO();
        consumer.environment().put("CLIENTTWEAKS_TOOL_LOCK_OWNER",ownerIdentity());
        return consumer.start().waitFor();
    }
    static String ownerIdentity() {
        var owner=ProcessHandle.current();
        return owner.pid()+":"+owner.info().startInstant().orElseThrow(()->new IllegalStateException("Cannot determine maintenance parent start time")).toEpochMilli();
    }
    static boolean liveOwner(String identity) {
        if(identity==null||!identity.matches("[1-9][0-9]*:[1-9][0-9]*"))return false;
        try {
            String[] fields=identity.split(":");
            return ProcessHandle.of(Long.parseLong(fields[0])).filter(ProcessHandle::isAlive)
                .flatMap(p->p.info().startInstant()).map(t->t.toEpochMilli()==Long.parseLong(fields[1])).orElse(false);
        } catch(RuntimeException unavailable){return false;}
    }
    static FileChannel childChannel(Path root) throws Exception {
        Path path=workspace(root).resolve("maintenance.child.lock");
        if(exists(path))plain(path,false);
        return FileChannel.open(path,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
    }
    static FileLock awaitChild(FileChannel channel) throws Exception {
        FileLock held=channel.tryLock();
        if(held==null) {
            System.out.println("Waiting for an active maintenance child to finish...");
            held=channel.lock();
        }
        return held;
    }
    private static int compiledConsumer(Path root,List<String> args) throws Exception {
        if(args.size()<2||!List.of("Privacy","Version","Checks","JavaChecks","Main").contains(args.get(1)))
            throw new IllegalArgumentException("Unknown compiled maintenance consumer");
        String owner=System.getenv("CLIENTTWEAKS_TOOL_LOCK_OWNER");
        if(!liveOwner(owner))throw new IllegalStateException("Maintenance parent ended before child startup; retry");
        try(var channel=childChannel(root); var held=awaitChild(channel)) {
            // A late child from an ended parent must not enter a newer operation output domain.
            if(!liveOwner(owner))throw new IllegalStateException("Maintenance parent ended before child startup; retry");
            var method=Class.forName("gtnhclienttweaks.maintenance."+args.get(1)).getDeclaredMethod("main",String[].class);
            method.setAccessible(true);
            method.invoke(null,(Object)args.subList(2,args.size()).toArray(String[]::new));
            return 0;
        }
    }
    public static int dispatch(Path root,List<String> args) throws Exception {
        String action=args.get(0);
        var rest=args.subList(1,args.size());
        if(action.equals("prepare-tools")) {
            if(!rest.isEmpty())throw new IllegalArgumentException("prepare-tools takes no arguments");
            prepareTools(root);
            return 0;
        }
        if(action.equals("prepare")) {
            if(!rest.isEmpty())throw new IllegalArgumentException("prepare takes no arguments");
            prepareTools(root);
        }
        if(action.equals("test")) {
            if(rest.size()>1 || (!rest.isEmpty()&&!rest.get(0).matches("[A-Za-z][A-Za-z0-9]*Test")))
                throw new IllegalArgumentException("test [SuiteTest]");
            tools(root,List.of(rest.isEmpty()?"maintenanceTest":"run"+rest.get(0)),false);
            return 0;
        }
        if(action.equals("privacy")) {
            tools(root,List.of("privacyClasses"),false);
            return launch(root,"Privacy",List.of("bootstrap","privacy"),rest);
        }
        if(action.equals("version")) {
            tools(root,List.of("identityClasses"),false);
            return launch(root,"Version",List.of("bootstrap","identity"),rest);
        }
        if(action.equals("checks")||action.equals("java-checks")) {
            tools(root,List.of("checksClasses"),false);
            return launch(root,action.equals("checks")?"Checks":"JavaChecks",
                    List.of("bootstrap","identity","privacy","checks"),rest);
        }
        tools(root,List.of("classes"),false);
        return launch(root,"Main",List.of("bootstrap","identity","privacy","checks","transactions"),args);
    }

    public static void main(String[] argv) {
        int status = 1;
        try {
            Path root=Path.of("").toAbsolutePath().normalize();
            if(!Files.isRegularFile(root.resolve("tools/Launcher.java"))||!Files.isRegularFile(root.resolve("tools/settings.gradle")))
                throw new IllegalArgumentException("Run from the ClientTweaks repository root");
            var args=List.of(argv);
            if(!args.isEmpty()&&args.get(0).equals("--compiled-consumer")) {
                status=compiledConsumer(root,args);
            } else if(args.isEmpty()||args.get(0).equals("--help")) {
                System.out.println("java tools/Launcher.java <prepare-tools|prepare|gradle|version|privacy|checks|java-checks|test|install|release|verify-full|compare-candidate|packs> [options]");
                status=args.isEmpty()?2:0;
            } else if(args.equals(List.of("packs","--help"))) {
                System.out.println("java tools/Launcher.java "+PACKS_USAGE);
                status=0;
            } else if(args.get(0).equals("gradle")) {
                var tasks=args.subList(1,args.size());
                if(tasks.isEmpty()||!PRODUCTION_TASKS.containsAll(tasks))
                    throw new IllegalArgumentException("Choose an ordinary production task");
                run(root,tasks,null,false);
                status=0;
            } else {
                // A second daemon/JDK can otherwise replace standalone classes
                // between compile and consumption, including inside a running
                // test. Hold one local OS lock through the whole CLI operation.
                // Production composite outputs are separate; never lock them here.
                Path path=workspace(root).resolve("maintenance.execution.lock");
                if(exists(path))plain(path,false);
                try(var channel=FileChannel.open(path,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {
                    FileLock held=channel.tryLock();
                    if(held==null) {
                        System.out.println("Waiting for another standalone maintenance operation to finish...");
                        held=channel.lock();
                    }
                    try(FileLock ignored=held) {
                        // Drain a child that survived termination of its former parent.
                        try(var child=childChannel(root); var drained=awaitChild(child)) {}
                        status=dispatch(root,args);
                    }
                }
            }
        } catch(Exception ex) {
            System.err.println("Maintenance stopped: "+ex.getMessage());
        }
        System.exit(status);
    }
}
