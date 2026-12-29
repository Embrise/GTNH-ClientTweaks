package gtnhclienttweaks.maintenance;

import java.nio.file.*;
import java.util.*;

/** Compatibility preserving named maintenance commands; side effects stay in their own owner. */
public final class Main {
    private Main() {}
    public static void main(String[] args) {
        try {
            System.exit(run(Path.of("").toAbsolutePath().normalize(),args));
        } catch(Exception ex) {
            System.err.println("Maintenance stopped: "+ex.getMessage());
            System.exit(1);
        }
    }
    static int run(Path root,String[] args) throws Exception {
        if(args.length==0||args[0].equals("--help")) {
            System.out.println("java tools/Launcher.java <version|gradle|prepare|verify-full|compare-candidate|install|release|privacy|checks|java-checks|packs|pack-checks|test> [options]");
            return args.length==0?2:0;
        }
        String[] rest=Arrays.copyOfRange(args,1,args.length);
        switch(args[0]) {
            case "version": return Version.run(root,rest);
            case "gradle": {
                if(rest.length==0)throw new IllegalArgumentException("gradle assemble|build|check|clean|verifyCore|verifyUpdater|verifyMigration");
                if(!Set.of("assemble","build","check","clean","help","verifyCore","verifyUpdater","verifyMigration","verifyPlugin","verifyMaintenance").containsAll(List.of(rest)))throw new IllegalArgumentException("Use a supported ordinary local Gradle task; install/release own explicit candidate actions");
                Gradle.run(root,List.of(rest),null,false);return 0;
            }
            case "prepare": {
                if(rest.length!=0)throw new IllegalArgumentException("prepare takes no additional arguments");
                Gradle.prepare(root);return 0;
            }
            case "verify-full": {
                if(rest.length!=1)throw new IllegalArgumentException("verify-full <four static official pack directory>");
                Path result=Gradle.newResult(root);
                Gradle.run(root,List.of("fullVerification","-PpackDir="+Path.of(rest[0]).toAbsolutePath().normalize()),result,true);
                System.out.println("Verified result: "+result);
                return 0;
            }
            case "compare-candidate": {
                if(rest.length!=0)throw new IllegalArgumentException("compare-candidate takes no extra arguments");
                Path result=Gradle.newResult(root);
                Gradle.run(root,List.of("compareCandidate"),result,true);
                System.out.println("Comparison result: "+result);
                return 0;
            }
            case "install": return Install.run(root,rest);
            case "release": return Release.run(root,rest);
            case "privacy": return Privacy.run(root,rest);
            case "checks": return Checks.run(root,rest);
            case "java-checks": return JavaChecks.run(root,rest);
            case "packs": return Packs.run(root,rest);
            case "pack-checks": return PackChecks.run(root,rest);
            case "test": return tests(root,rest);
            default: throw new IllegalArgumentException("Unknown maintenance command: "+args[0]);
        }
    }
    // Each suite gets its own Java process and isolated home; child-mode arguments
    // cannot be mistaken for the regular suite invocation.
    private static int tests(Path root,String[] args) throws Exception {
        if(args.length!=0)throw new IllegalArgumentException("test takes no extra arguments");
        // The maintenance suites are independent of the assembled product. Keep
        // their owned scratch shallow: an extra Gradle candidate-directory level
        // caused Git for Windows to reject valid synthetic bare-repository pushes.
        Path workspace=JavaChecks.sandbox(root,"m",false);
        try {
            List<Path> suites;
            try(var files=Files.list(root.resolve("test/gtnhclienttweaks/maintenance"))) {
                suites=files.filter(p->p.getFileName().toString().endsWith("Test.java")).sorted().toList();
            }
            if(suites.isEmpty())throw new IllegalStateException("No maintenance regression suites");
            int suiteIndex=0;
            for(Path file:suites) {
                String name=file.getFileName().toString().replaceFirst("\\.java$","");
                Path home=Files.createDirectory(workspace.resolve("s"+(++suiteIndex)));
                Path tmp=Files.createDirectory(home.resolve("t"));
                boolean windows=System.getProperty("os.name").startsWith("Windows");
                String java=Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java").toString();
                var command=List.of(java,"-Duser.home="+home,"-Djava.io.tmpdir="+tmp,"-cp",System.getProperty("java.class.path"),"gtnhclienttweaks.maintenance."+name,root.toString());
                Map<String,String> env=JavaChecks.environment(tmp);
                Set<String> homes=Set.of("HOME","USERPROFILE","APPDATA","LOCALAPPDATA","XDG_DATA_HOME");
                env.keySet().removeIf(key->homes.contains(key.toUpperCase(Locale.ROOT))||key.toUpperCase(Locale.ROOT).startsWith("GIT_"));
                for(String key:homes)env.put(key,home.toString());
                env.put("GIT_CONFIG_NOSYSTEM","1");
                env.put("GIT_CONFIG_GLOBAL",windows?"NUL":"/dev/null");
                System.out.println("Maintenance suite: "+name);
                var builder=new ProcessBuilder(command).directory(root.toFile()).inheritIO();
                builder.environment().clear();
                builder.environment().putAll(env);
                if(builder.start().waitFor()!=0)throw new IllegalStateException("Maintenance suite failed: "+name);
            }
            return 0;
        } finally {
            JavaChecks.cleanup(workspace);
        }
    }
}