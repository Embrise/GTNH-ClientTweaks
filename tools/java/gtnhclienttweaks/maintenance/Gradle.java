package gtnhclienttweaks.maintenance;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.*;

/** The wrapper may download before Gradle settings; gate explicit delivery before starting it. */
public final class Gradle {
    private Gradle() {}
    public static final String WRAPPER_SHA="7a9ce74cff467ca1bf60a4fcd9f05185acceda4d0f382434d393e17864262c5d";
    static final String MARKER="GTNH-ClientTweaks Gradle output v1\n";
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
    static String digest(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    static boolean exists(Path p){return Files.exists(p,LinkOption.NOFOLLOW_LINKS);}
    static void plain(Path p, boolean directory) throws Exception {
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(a.isSymbolicLink()||a.isOther()||!(directory?a.isDirectory():a.isRegularFile())||!p.toRealPath().equals(p))
            throw new IllegalArgumentException("Redirected or nonordinary Gradle path: "+p.getFileName());
    }
    static void directory(Path p) throws Exception {
        if(p.getParent()!=null) directory(p.getParent());
        if(!exists(p)) {try{Files.createDirectory(p);}catch(FileAlreadyExistsException ignored){}}
        plain(p,true);
    }
    static boolean empty(Path p) throws Exception { try(var stream=Files.list(p)){return stream.findAny().isEmpty();} }
    static Path workspace(Path root) throws Exception {
        plain(root,true);Path base=root.resolve("build/gradle");directory(base);
        Path owner=base.resolve("owner");
        if(!exists(owner)) {if(!empty(base))throw new IllegalArgumentException("Unowned Gradle workspace");Files.writeString(owner,MARKER,StandardOpenOption.CREATE_NEW);}
        plain(owner,false);if(!Files.readString(owner).equals(MARKER))throw new IllegalArgumentException("Incorrect Gradle workspace marker");
        for(String name:List.of("user-home","home","tmp","results"))directory(base.resolve(name));
        return base;
    }
    static void requireCached(Path cache) throws Exception {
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
    static void invoke(Path root,List<String> tasks,Path result,boolean candidate,boolean preparing) throws Exception {
        Path base=workspace(root),user=base.resolve("user-home"),wrapper=root.resolve("gradle/wrapper/gradle-wrapper.jar"),properties=wrapper.resolveSibling("gradle-wrapper.properties");
        plain(wrapper,false);plain(properties,false);
        if(!digest(Files.readAllBytes(wrapper)).equals(WRAPPER_SHA)||!wrapperPropertiesOk(Files.readAllBytes(properties)))throw new IllegalArgumentException("Unverified Gradle Wrapper distribution configuration");
        for(String name:List.of("init.gradle","init.gradle.kts","init.d","gradle.properties"))if(exists(user.resolve(name)))throw new IllegalArgumentException("Unexpected Gradle user configuration: "+name);
        if(result!=null) {plain(result,true);if(!result.getParent().equals(base.resolve("results"))||!empty(result))throw new IllegalArgumentException("Expected unique empty Gradle result directory");}
        String jdk=System.getenv("JAVA_HOME"),jdk8=System.getenv("JDK8_HOME");
        if(jdk==null||jdk.isBlank()||jdk8==null||jdk8.isBlank())throw new IllegalArgumentException("Set JAVA_HOME (JDK25) and JDK8_HOME");
        if(!preparing||!tasks.equals(List.of("--version")))requireCached(user.resolve("wrapper/dists/gradle-9.7.1-bin/1w1c7tv4s851m17nbqdsro2tv"));
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        Path executable=Path.of(jdk,"bin",windows?"java.exe":"java");
        var command=new ArrayList<>(List.of(executable.toString(),"-Duser.home="+base.resolve("home"),"-Djava.io.tmpdir="+base.resolve("tmp"),"-Dgradle.user.home="+user,"-classpath",wrapper.toString(),"org.gradle.wrapper.GradleWrapperMain"));
        if(!preparing)command.add("--offline");command.addAll(List.of("--no-scan","--no-configuration-cache","--console=plain"));command.addAll(tasks);
        var p=new ProcessBuilder(command).directory(root.toFile()).inheritIO();var env=p.environment();
        var retained=retainedEnvironment(env,windows);
        env.clear();
        env.putAll(retained);
        env.put("GRADLE_USER_HOME",user.toString());
        env.put("PATH",executable.getParent()+java.io.File.pathSeparator+retained.getOrDefault("PATH",""));
        for(String key:List.of("HOME","USERPROFILE","APPDATA","LOCALAPPDATA","XDG_DATA_HOME"))env.put(key,base.resolve("home").toString());
        for(String key:List.of("TEMP","TMP","TMPDIR"))env.put(key,base.resolve("tmp").toString());
        if(preparing)env.put("CLIENTTWEAKS_GRADLE_PREPARE","1");if(result!=null)env.put("CLIENTTWEAKS_GRADLE_RESULT",result.toString());if(candidate)env.put("CLIENTTWEAKS_RELEASE_CANDIDATE","1");
        if(p.start().waitFor()!=0)throw new IllegalStateException("Gradle stopped: "+String.join(" ",tasks));
    }
    static Map<String,String> retainedEnvironment(Map<String,String> source,boolean windows) {
        Set<String> keys=Set.of("SYSTEMROOT","WINDIR","COMSPEC","PATHEXT","PATH","OS","PROCESSOR_ARCHITECTURE","NUMBER_OF_PROCESSORS","LANG","LC_ALL","JAVA_HOME","JDK8_HOME");
        var retained=new LinkedHashMap<String,String>();
        for(var entry:source.entrySet()) {
            String name=windows?entry.getKey().toUpperCase(Locale.ROOT):entry.getKey();
            if(keys.contains(name))retained.put(name,entry.getValue());
        }
        return retained;
    }
    public static void prepare(Path root) throws Exception {
        Path user=workspace(root).resolve("user-home"); if(!empty(user))throw new IllegalArgumentException("Use an empty project Gradle cache; preserve interrupted cache by renaming it before retrying.");
        invoke(root,List.of("--version"),null,false,true);RfgInputs.prepare(root,user);
        invoke(root,List.of("assemble"),null,false,true);run(root,List.of("help"),null,false);
    }
}
