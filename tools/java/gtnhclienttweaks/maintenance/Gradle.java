package gtnhclienttweaks.maintenance;

import tools.Launcher;

import java.nio.file.*;
import java.util.*;

/** Production transaction adapter. Wrapper trust and bootstrap are one owner. */
public final class Gradle {
    private Gradle() {}
    static final String WRAPPER_SHA = Launcher.WRAPPER_SHA;
    static boolean wrapperPropertiesOk(byte[] bytes) { return Launcher.wrapperPropertiesOk(bytes); }
    static String digest(byte[] bytes) throws Exception { return Launcher.digest(bytes); }
    static boolean exists(Path p) { return Launcher.exists(p); }
    static void plain(Path p,boolean directory) throws Exception { Launcher.plain(p,directory); }
    static void directory(Path p) throws Exception { Launcher.directory(p); }
    static boolean empty(Path p) throws Exception { return Launcher.empty(p); }
    static Path workspace(Path root) throws Exception { return Launcher.workspace(root); }
    static void requireCached(Path cache) throws Exception { Launcher.requireCached(cache); }
    static Map<String,String> retainedEnvironment(Map<String,String> source,boolean windows) { return Launcher.retainedEnvironment(source,windows); }
    public static Path newResult(Path root) throws Exception { return Launcher.newResult(root); }
    public static void run(Path root,List<String> tasks,Path result,boolean candidate) throws Exception {
        Launcher.run(root,tasks,result,candidate);
    }
    public static void prepare(Path root) throws Exception {
        Path user=workspace(root).resolve("user-home");
        if(!empty(user))throw new IllegalArgumentException("Use an empty project Gradle cache; preserve interrupted cache by renaming it before retrying.");
        Launcher.invoke(root,List.of("--version"),null,false,true);RfgInputs.prepare(root,user);
        Launcher.invoke(root,List.of("prepareProductionDependencies"),null,false,true);run(root,List.of("help"),null,false);
    }
}
