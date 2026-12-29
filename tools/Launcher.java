import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import javax.tools.ToolProvider;

/** Source-file launcher for JDK 17+: no Gradle or game dependencies are needed. */
class Launcher {
    public static void main(String[] args) throws Exception {
        Path root=Path.of("").toAbsolutePath().normalize();
        Path source=root.resolve("tools/java/gtnhclienttweaks/maintenance");
        Path rules=root.resolve("src/gtnhclienttweaks/common/VersionRules.java");
        if(!Files.isDirectory(source)||!Files.isRegularFile(rules)) {
            System.err.println("Run from the ClientTweaks repository root.");
            System.exit(2);
        }
        var compiler=ToolProvider.getSystemJavaCompiler();
        if(compiler==null)throw new IllegalStateException("Use a JDK 17 or newer, not a JRE");
        // An exclusive OS temporary directory; no persistent shared class cache or
        // risk of loading a previous invocation's class files. Only its own files are removed.
        Path classes=Files.createTempDirectory("clienttweaks-maintenance-").toRealPath();
        int status=1;
        try {
            // The version query is a build prerequisite, and the privacy hook
            // must be able to inspect an index while unrelated maintenance code
            // is under construction. Compile those actual dependency closures.
            String entry=args.length==0?"Main":switch(args[0]) {
                case "privacy" -> "Privacy";
                case "version" -> "Version";
                default -> "Main";
            };
            var command=new ArrayList<>(List.of("--release","17","-encoding","UTF-8","-proc:none","-classpath",classes.toString(),"-d",classes.toString(),"-sourcepath",root.resolve("tools/java")+java.io.File.pathSeparator+root.resolve("src")));
            if(entry.equals("Main")) {
                command.add(rules.toString());
                try(var files=Files.list(source)) {
                    files.filter(p->p.getFileName().toString().endsWith(".java")).sorted().forEach(p->command.add(p.toString()));
                }
            } else command.add(source.resolve(entry+".java").toString());
            // Only the explicitly requested test command needs maintenance test sources.
            if(args.length>0&&args[0].equals("test")) {
                Path tests=root.resolve("test/gtnhclienttweaks/maintenance");
                try(var files=Files.list(tests)) {
                    files.filter(p->p.getFileName().toString().endsWith(".java")).sorted().forEach(p->command.add(p.toString()));
                }
            }
            if(compiler.run(null,System.out,System.err,command.toArray(String[]::new))==0) {
                String exe=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
                var launch=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin",exe).toString(),"-cp",classes.toString(),"gtnhclienttweaks.maintenance."+entry));
                launch.addAll(List.of(entry.equals("Main")?args:Arrays.copyOfRange(args,1,args.length)));
                status=new ProcessBuilder(launch).directory(root.toFile()).inheritIO().start().waitFor();
            }
        } finally {
            try(var paths=Files.walk(classes)) {
                for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            } catch(IOException ex) {
                System.err.println("Maintenance compilation scratch cleanup stopped: "+ex.getClass().getSimpleName());
                status=1;
            }
        }
        System.exit(status);
    }
}
