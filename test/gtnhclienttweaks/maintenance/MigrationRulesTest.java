package gtnhclienttweaks.maintenance;

import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Existing migration boundary assumptions are checked without loading the game. */
public final class MigrationRulesTest {
    private static final Pattern NON_CODE=Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|//[^\\n]*|/\\*.*?\\*/",Pattern.DOTALL);
    private static final Pattern IMPORT=Pattern.compile("\\bgtnhclienttweaks\\.migration(?:\\.[a-z]\\w*)*\\.(?:[A-Z]\\w*|\\*)");
    private static void reject(String code,String expression,Path file) {
        if(Pattern.compile(expression).matcher(code).find())throw new AssertionError("Boundary violation: "+file.getFileName()+" "+expression);
    }
    private static String code(Path path) throws Exception {return NON_CODE.matcher(Files.readString(path)).replaceAll("");}
    private static String name(Path root,Path path) {return root.relativize(path).toString().replace('\\','.').replace('/','.');}
    private static void visit(String node,Map<String,Set<String>> edges,Set<String> active,Set<String> checked) {
        if(checked.contains(node))return;
        if(!active.add(node))throw new AssertionError("Migration package dependency cycle: "+node);
        for(String next:edges.getOrDefault(node,Set.of()))visit(next,edges,active,checked);
        active.remove(node);checked.add(node);
    }
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args[0]).toAbsolutePath().normalize().resolve("src");
        Path product=root.resolve("gtnhclienttweaks"),migration=product.resolve("migration");
        List<Path> files=Checks.javaFiles(migration);
        if(files.isEmpty())throw new AssertionError("No migration sources");
        var owners=new HashMap<String,String>();
        var edges=new HashMap<String,Set<String>>();
        for(Path p:files)owners.put(name(root,p).replaceFirst("\\.java$",""),name(root,p.getParent()));
        for(Path p:files) {
            String source=code(p),pkg=name(root,p.getParent());
            if(!source.contains("package "+pkg+";"))throw new AssertionError("Migration package path mismatch: "+p.getFileName());
            reject(source,"\\b(?:gtnhclienttweaks\\.ui|net\\.minecraft\\.client|org\\.lwjgl)\\.",p);
            var matcher=IMPORT.matcher(source);
            while(matcher.find()) {String target=matcher.group();String owner=target.endsWith(".*")?target.substring(0,target.length()-2):owners.get(target);
                if(owner!=null&&!owner.equals(pkg))edges.computeIfAbsent(pkg,unused->new LinkedHashSet<>()).add(owner);
            }
        }
        var checked=new HashSet<String>();for(String pkg:edges.keySet())visit(pkg,edges,new HashSet<>(),checked);
        for(Path p:Checks.javaFiles(product.resolve("ui/migration"))) {
            String source=code(p);
            reject(source,"\\b(?:DataSource|Files|ArchiveWriter|ImportSession)\\.",p);
            reject(source,"\\bMigrationEngine\\.execute(?:Import|Export)\\b",p);
            reject(source,"\\bgtnhclienttweaks\\.ui\\.(?!shared\\b|migration\\b)",p);
        }
        for(Path p:Checks.javaFiles(product.resolve("ui/shared")))reject(code(p),"\\bgtnhclienttweaks\\.ui\\.(?!shared\\b)",p);
        for(Path p:Checks.javaFiles(product.resolve("common")))reject(code(p),"\\bimport (?:static )?gtnhclienttweaks\\.(?!common\\b)",p);
        // A mutation representative of a missing protected edge must fail.
        try {visit("one",Map.of("one",Set.of("two"),"two",Set.of("one")),new HashSet<>(),new HashSet<>());}
        catch(AssertionError expected){System.out.println("Migration dependency, UI payload and shared-layer boundaries passed");return;}
        throw new AssertionError("Cycle detection did not reject representative mutation");
    }
}