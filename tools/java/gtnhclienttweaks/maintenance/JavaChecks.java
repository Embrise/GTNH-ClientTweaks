package gtnhclienttweaks.maintenance;

import java.nio.file.*;
import tools.Launcher;
import java.util.*;
import java.io.*;

final class JavaChecks {
    public static void main(String[] args) {
        try {System.exit(run(Path.of("").toAbsolutePath().normalize(),args));}
        catch(Exception ex){System.err.println("Maintenance stopped: "+ex.getMessage());System.exit(1);}
    }
    static final List<String> FIXTURES=List.of("VerifyPortableJava.java","VerifyVersionCases.java","VerifyUpdateFileSafety.java","gtnhclienttweaks/testing/LinkFixtures.java","VerifyBackupOwnership.java","VerifyWorldTargetIdentity.java","VerifyTransferGuards.java","VerifyArchiveBoundaries.java","gtnhclienttweaks/migration/transfer/VerifyObservedAddition.java","gtnhclienttweaks/migration/transfer/VerifyStagedDate.java","VerifyNativeBoundaries.java","VerifyInputBudgets.java","VerifyMigrationSelection.java","VerifyModRiskCoverage.java","gtnhclienttweaks/migration/source/VerifyPreviewWalkSafety.java","gtnhclienttweaks/migration/source/VerifyPathObservation.java","VerifyBackupPathPerformance.java","VerifyTransferMetadataPerformance.java","VerifyCommitProgress.java","VerifyImportEstimate.java","VerifyScanCoverage.java","VerifyLegacyDefaults.java","VerifyPersonalPreview.java","VerifyPackOrderCalculation.java","VerifySelectedPaths.java","VerifySettingDiff.java","VerifyGroupSummary.java","VerifyGroupDisplayUnits.java","VerifyExportClassification.java","VerifyModMetadata.java","gtnhclienttweaks/ui/migration/VerifyTreeState.java","gtnhclienttweaks/ui/migration/VerifyDetailConsistency.java","gtnhclienttweaks/ui/migration/VerifySettingPresentation.java","gtnhclienttweaks/ui/migration/VerifyFileSettingView.java","gtnhclienttweaks/ui/migration/VerifyCompareTable.java","gtnhclienttweaks/ui/migration/VerifyExplicitReading.java","gtnhclienttweaks/ui/migration/VerifyObservationHelp.java","gtnhclienttweaks/ui/migration/VerifyModMetadataRows.java","gtnhclienttweaks/ui/migration/VerifyMigrationDetailAdjustments.java","gtnhclienttweaks/ui/migration/VerifyImportReviewLayout.java","gtnhclienttweaks/ui/migration/VerifyBusyProgress.java","gtnhclienttweaks/ui/migration/VerifyImportProgress.java");
    static Path sandbox(Path root,String purpose) throws Exception{
        return sandbox(root,purpose,true);
    }
    static Path sandbox(Path root,String purpose,boolean useCandidate) throws Exception{
        Path base=root.resolve("build/sandbox");
        String selected=System.getenv("CLIENTTWEAKS_TEST_SANDBOX");
        if(useCandidate&&selected!=null){
            Path sandbox=Path.of(selected).toAbsolutePath().normalize();
            Path candidate=sandbox.getParent();
            Launcher.productOutput(root,candidate);
            if(!sandbox.equals(candidate.resolve("sandbox")))
                throw new IOException("Unexpected Gradle verification sandbox");
            base=sandbox;
        }
        for(Path path:List.of(root.resolve("build"),base.getParent(),base)){
            if(Files.exists(path,LinkOption.NOFOLLOW_LINKS)&&!Privacy.ordinary(path))throw new IOException("Redirected verification directory");
            Files.createDirectories(path);
            if(!Privacy.ordinary(path))throw new IOException("Redirected verification directory");
        }
        return Files.createTempDirectory(base,purpose+"-");
    }
    static void cleanup(Path work) throws Exception {
        if(!Privacy.ordinary(work))throw new IOException("Owned verification directory changed");
        Files.walkFileTree(work,new SimpleFileVisitor<Path>(){
            @Override public FileVisitResult preVisitDirectory(Path dir,java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                if(!Privacy.ordinary(dir)){
                    Files.delete(dir);
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path,java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                if(!Files.isSymbolicLink(path)&&attrs.isRegularFile()&&FileSystems.getDefault().supportedFileAttributeViews().contains("dos"))
                    Files.setAttribute(path,"dos:readonly",false,LinkOption.NOFOLLOW_LINKS);
                Files.delete(path);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir,IOException error) throws IOException {
                if(error!=null)throw error;
                Files.delete(dir);return FileVisitResult.CONTINUE;
            }
        });
    }
    static Map<String,String> environment(Path tmp) {
        var result=new HashMap<String,String>(System.getenv());
        result.keySet().removeIf(key->{
            String name=key.toUpperCase(Locale.ROOT);
            return name.startsWith("GTNH_")||List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","APPDATA","PRISMLAUNCHER_DATA_DIR","MULTIMC_DATA_DIR","XDG_DATA_HOME").contains(name);
        });
        for(String key:List.of("TEMP","TMP","TMPDIR"))result.put(key,tmp.toString());
        return result;
    }
    static void execute(Path work,Map<String,String> env,List<String> command) throws Exception{
        var builder=new ProcessBuilder(command).directory(work.toFile()).inheritIO();
        builder.environment().clear();builder.environment().putAll(env);
        if(builder.start().waitFor()!=0)throw new IOException("Verification process failed: "+command.get(0));
    }
    static void verify(Path root,String version,boolean quick) throws Exception{
        Path source=root.resolve("src/gtnhclienttweaks"),tests=root.resolve("test");
        var production=new ArrayList<Path>();
        for(String folder:List.of("migration","codec","common","config","ui/migration"))production.addAll(Checks.javaFiles(source.resolve(folder)));
        for(String name:List.of("update/UpdateManifest.java","update/UpdateFiles.java","update/UpdateApplier.java","ui/shared/UiChrome.java","ui/shared/DesktopActions.java","ui/shared/SingleClickScreen.java"))production.add(source.resolve(name));
        var fixtures=new ArrayList<Path>();
        for(String name:FIXTURES)fixtures.add(tests.resolve(name));
        fixtures.addAll(Checks.javaFiles(tests.resolve("net/minecraft")));
        fixtures.addAll(Checks.javaFiles(tests.resolve("org/lwjgl/input")));
        fixtures.add(tests.resolve("org/lwjgl/opengl/GL11.java"));
        Path work=sandbox(root,"java");
        try{
            Path classes=Files.createDirectory(work.resolve("classes")),tmp=Files.createDirectory(work.resolve("tmp"));
            Path generated=work.resolve("BuildVersion.java");
            Files.writeString(generated,"package gtnhclienttweaks.common; public final class BuildVersion { public static final String VALUE = \""+version+"\"; }\n");
            try(var assets=Files.walk(root.resolve("assets"))){
                for(Path file:assets.filter(p->Files.isRegularFile(p)&&p.toString().matches(".*\\.(json|lang|properties)")).toList()){
                    Path output=classes.resolve(root.relativize(file));Files.createDirectories(output.getParent());Files.copy(file,output);
                }
            }
            var env=environment(tmp);
            for(String key:List.of("HOME","USERPROFILE","LOCALAPPDATA","APPDATA","XDG_DATA_HOME"))env.put(key,work.toString());
            var command=new ArrayList<>(List.of("javac","--release","8","-Xlint:-options","-proc:none","-encoding","UTF-8","-cp",classes.toString(),"-d",classes.toString()));
            for(Path p:production)command.add(p.toString());command.add(generated.toString());for(Path p:fixtures)command.add(p.toString());
            System.out.println("Portable Java: "+production.size()+" production sources, "+fixtures.size()+" test/stub sources; no GTNH dependencies.");
            execute(work,env,command);
            command=new ArrayList<>(List.of("java","-Xverify:all","-Djava.awt.headless=true","-Duser.home="+work,"-Djava.io.tmpdir="+tmp,"-cp",classes.toString(),"VerifyPortableJava",tests.resolve("version-cases.tsv").toString()));
            if(quick)command.add("--quick");
            execute(work,env,command);
        }finally{cleanup(work);}
    }
    static int run(Path root,String[] args) throws Exception{
        if(args.length>1||(args.length==1&&!args[0].equals("--quick")))throw new IllegalArgumentException("java-checks [--quick]");
        String version=Checks.checkedVersion(root);verify(root,version,args.length==1);
        System.out.println("Portable Java core checks passed for "+version);return 0;
    }
}
