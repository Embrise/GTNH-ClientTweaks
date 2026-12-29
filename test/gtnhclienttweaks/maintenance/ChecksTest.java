package gtnhclienttweaks.maintenance;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public final class ChecksTest {
    static void yes(boolean condition){if(!condition)throw new AssertionError();}
    interface Checked{void run() throws Exception;}
    static void rejects(Checked action) throws Exception {
        try{action.run();}catch(IllegalArgumentException|IOException e){return;}throw new AssertionError("Expected rejection");
    }
    static void git(Path root,String... args) throws Exception{
        var command=new ArrayList<>(List.of("git"));command.addAll(List.of(args));
        var process=new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true);
        var env=process.environment();env.keySet().removeIf(k->k.startsWith("GIT_"));
        env.put("GIT_CONFIG_NOSYSTEM","1");env.put("GIT_CONFIG_GLOBAL",System.getProperty("os.name").startsWith("Windows")?"NUL":"/dev/null");
        var p=process.start();p.getInputStream().readAllBytes();if(p.waitFor()!=0)throw new IOException("Fixture Git failed");
    }
    static void init(Path root) throws Exception{
        git(root,"init","-q");git(root,"config","user.name","Fixture");git(root,"config","user.email","fixture@example.invalid");
        git(root,"config","commit.gpgsign","false");git(root,"config","core.hooksPath","unused");
    }
    static void docs(Path temp) throws Exception {
        Path root=Files.createDirectory(temp.resolve("docs-fixture"));init(root);
        Path docs=Files.createDirectory(root.resolve("docs"));
        Path target=docs.resolve("使用 guide.md");Files.writeString(target,"# 中文 标题！\n## 说明\n## 说明\n");
        Path image=docs.resolve("image.png");Files.writeString(image,"fixture");
        Path readme=root.resolve("README.md");Files.writeString(readme,"# Start\n");git(root,"add","README.md","docs");
        Files.writeString(root.resolve("scratch.md"),"[ignored](missing.md)");
        String good="# Start\n[home](#start) [dir](docs/) ![image](docs/image.png)\n"
            +"[title](docs/使用%20guide.md#中文-标题) [duplicate](docs/使用%20guide.md#说明-1)\n"
            +"[remote](https://github.com/Embrise/GTNH-ClientTweaks)\n[remote](//example.com/path)\n"
            +"`[literal](missing.md)`\n```markdown\n[example](missing.md)\n```\n~~~\n# not a heading\n~~~\n";
        Files.writeString(readme,good);Checks.checkDocs(root);
        for(String bad:List.of("[missing](docs/no.md)","[outside](../README.md)","[untracked](scratch.md)","[anchor](docs/使用%20guide.md#bad)","[fenced](#not-a-heading)")){
            Files.writeString(readme,good+bad);rejects(()->Checks.checkDocs(root));
        }
        Files.writeString(readme,good);Files.delete(image);rejects(()->Checks.checkDocs(root));
        Path tests=Files.createDirectories(root.resolve("test/example/nested"));
        Files.writeString(root.resolve("test/Default.java"),"// package bogus;\nclass Default {}");
        Path source=tests.resolve("Packaged.java");Files.writeString(source,"package example.nested;\nclass Packaged {}");
        Checks.checkTestPackages(root);Files.move(source,root.resolve("test/Packaged.java"));rejects(()->Checks.checkTestPackages(root));
    }
    static void privacy(Path root,Path temp) throws Exception{
        for(String sample:List.of("ghp_"+"x".repeat(36),"password="+"x".repeat(12),"C:"+"/"+"Users/example/code","10."+"0.0.8:25565","test"+"@mail.invalid","play."+"private.invalid"+":25565","abcd".repeat(8),"https://"+"private.invalid/path"))
            yes(!Privacy.issues(sample).isEmpty());
        for(String sample:List.of("192.0.2.1:25565","5.09.54.265","play.example.com:25565","11111111-1111-4111-8111-111111111111"))
            yes(Privacy.issues(sample).isEmpty());
        byte[] properties=Files.readAllBytes(root.resolve("gradle/wrapper/gradle-wrapper.properties"));
        yes(Privacy.properties(properties));
        yes(!Privacy.properties((Privacy.utf(properties)+"distributionUrl=another\n").getBytes(StandardCharsets.UTF_8)));
        String approved="maven { url = uri('https://"+"maven.minecraftforge.net/'); metadataSources { mavenPom(); artifact() } }";
        yes(Privacy.textIssues("build.gradle",approved).isEmpty());
        yes(Privacy.textIssues("other/build.gradle",approved).contains("server"));
        yes(Privacy.textIssues("build.gradle",approved+" # extra").contains("server"));
        Path repo=Files.createDirectory(temp.resolve("privacy-fixture"));init(repo);
        Path sample=repo.resolve("sample.txt");
        String synthetic="ghp_"+"x".repeat(36);Files.writeString(sample,synthetic);
        git(repo,"add","sample.txt");git(repo,"commit","-qm","fixture");
        String deleted=Privacy.utf(Privacy.git(repo,"rev-parse","HEAD")).strip();
        Files.writeString(sample,"clean");git(repo,"add","sample.txt");git(repo,"commit","-qm","clean");
        PrintStream original=System.err;var capture=new ByteArrayOutputStream();
        try{
            System.setErr(new PrintStream(capture));
            yes(Privacy.run(repo,new String[]{"index"})==0);
            yes(Privacy.run(repo,new String[]{"history"})==1);
            yes(Privacy.run(repo,new String[]{"history","--ref",deleted})==1);
            Files.writeString(sample,synthetic);
            yes(Privacy.run(repo,new String[]{"index"})==0);
            yes(Privacy.run(repo,new String[]{"worktree"})==1);
            git(repo,"add","sample.txt");Files.writeString(sample,"clean");
            yes(Privacy.run(repo,new String[]{"index"})==1);
            yes(Privacy.run(repo,new String[]{"worktree"})==0);
            git(repo,"add","sample.txt");
        }finally{System.setErr(original);}
        String output=Privacy.utf(capture.toByteArray());yes(output.contains("credential")&&!output.contains(synthetic));
        Files.writeString(repo.resolve(".git/shallow"),deleted+"\n");
        rejects(()->Privacy.run(repo,new String[]{"history"}));
        rejects(()->Privacy.resolve(repo,"HEAD~1"));
        byte[] wrapper=Files.readAllBytes(root.resolve("gradle/wrapper/gradle-wrapper.jar"));
        yes(Privacy.scan("gradle/wrapper/gradle-wrapper.jar",wrapper,"",true));
        wrapper[wrapper.length-1]^=1;
        yes(!Privacy.scan("gradle/wrapper/gradle-wrapper.jar",wrapper,"",true));
        yes(!Privacy.scan("gradle/wrapper/gradle-wrapper.jar",new byte[0],"",false));
        Files.delete(repo.resolve(".git/shallow"));
        Path wrapperDir=Files.createDirectories(repo.resolve("gradle/wrapper"));
        Path jar=wrapperDir.resolve("gradle-wrapper.jar"),props=wrapperDir.resolve("gradle-wrapper.properties");
        Files.copy(root.resolve("gradle/wrapper/gradle-wrapper.jar"),jar);
        Files.write(props,properties);
        git(repo,"add","gradle");git(repo,"commit","-qm","valid static wrapper");
        yes(Privacy.run(repo,new String[]{"worktree"})==0);yes(Privacy.run(repo,new String[]{"index"})==0);
        Files.write(jar,wrapper);yes(Privacy.run(repo,new String[]{"worktree"})==1);yes(Privacy.run(repo,new String[]{"index"})==0);
        git(repo,"add","gradle");git(repo,"commit","-qm","changed fixture wrapper");
        Files.copy(root.resolve("gradle/wrapper/gradle-wrapper.jar"),jar,StandardCopyOption.REPLACE_EXISTING);
        git(repo,"add","gradle");git(repo,"commit","-qm","restored fixture wrapper");
        yes(Privacy.run(repo,new String[]{"index"})==0);yes(Privacy.run(repo,new String[]{"history"})==1);
        Files.writeString(props,Privacy.utf(properties)+"distributionUrl=another\n");
        yes(Privacy.run(repo,new String[]{"worktree"})==1);
    }
    static void historyCoverage(Path temp) throws Exception {
        Path repo=Files.createDirectory(temp.resolve("history-fixture"));init(repo);
        Path first=repo.resolve("first.txt");
        Files.writeString(first,"root");git(repo,"add","first.txt");git(repo,"commit","-qm","root");
        String base=Privacy.utf(Privacy.git(repo,"rev-parse","HEAD")).strip();
        String blob=Privacy.utf(Privacy.git(repo,"rev-parse","HEAD:first.txt")).strip();
        git(repo,"checkout","-qb","left");
        git(repo,"mv","first.txt","renamed.txt");git(repo,"commit","-qm","rename");
        git(repo,"update-index","--chmod=+x","renamed.txt");git(repo,"commit","-qm","mode");
        git(repo,"checkout","-qb","right",base);
        Files.writeString(repo.resolve("right.txt"),"right");git(repo,"add","right.txt");git(repo,"commit","-qm","right");
        git(repo,"merge","--no-ff","--no-commit","left");
        Path mergeFile=repo.resolve("merge-only.txt");
        Files.writeString(mergeFile,"ghp_"+"x".repeat(36));git(repo,"add","merge-only.txt");git(repo,"commit","-qm","merge");
        String merge=Privacy.utf(Privacy.git(repo,"rev-parse","HEAD")).strip();
        git(repo,"rm","merge-only.txt");git(repo,"commit","-qm","remove merge-only value");
        git(repo,"update-index","--add","--cacheinfo","120000,"+blob+",gradle/wrapper/gradle-wrapper.jar");
        git(repo,"commit","-qm","audited link mode");
        String link=Privacy.utf(Privacy.git(repo,"rev-parse","HEAD")).strip();
        git(repo,"update-index","--add","--cacheinfo","160000,"+base+",gradle/wrapper/gradle-wrapper.jar");
        git(repo,"update-index","--add","--cacheinfo","160000,"+base+",ordinary-gitlink");
        git(repo,"commit","-qm","gitlink modes");
        git(repo,"update-index","--force-remove","gradle/wrapper/gradle-wrapper.jar","ordinary-gitlink");
        git(repo,"commit","-qm","remove gitlinks");

        var revisions=Arrays.asList(Privacy.utf(Privacy.git(repo,"rev-list","HEAD")).strip().split("\\R"));
        var old=new HashSet<String>();
        for(String rev:revisions){
            for(String line:Privacy.utf(Privacy.git(repo,"ls-tree","-rz",rev)).split("\\x00")){
                if(line.isEmpty())continue;
                int tab=line.indexOf('\t');String[] meta=line.substring(0,tab).split(" ");
                old.add(line.substring(tab+1)+"\0"+meta[2]+"\0"+meta[0]);
            }
        }
        var batch=new HashSet<String>();
        for(var entries:Privacy.historyChanges(repo,revisions).values())
            for(String[] entry:entries)batch.add(String.join("\0",entry));
        yes(old.equals(batch));
        PrintStream original=System.err;var capture=new ByteArrayOutputStream();
        try{
            System.setErr(new PrintStream(capture));
            yes(Privacy.run(repo,new String[]{"index"})==0);
            yes(Privacy.run(repo,new String[]{"history"})==1);
        }finally{System.setErr(original);}
        String report=Privacy.utf(capture.toByteArray());
        yes(report.contains(merge.substring(0,8)+" merge-only.txt:1")&&report.contains("credential"));
        yes(report.contains(link+" [restricted wrapper]"));
        System.out.println("History batch and full trees match for roots, merge, rename, mode, deletion and gitlinks");
    }
    static void packs(Path root,Path temp) throws Exception{
        var catalog=Json.object(Json.read(root.resolve(Packs.OUTPUT)));Packs.validate(root,catalog);
        yes(Json.parse(Packs.catalogText(catalog)).equals(catalog));
        yes(Packs.catalogText(catalog).equals(Files.readString(root.resolve(Packs.OUTPUT))));
        yes(Packs.registered(List.of("2.9.0","2.9.3","2.9.999")).get("key_key.openCompendium").equals(Map.of("2.9.0","25","2.9.3","0")));
        yes(Packs.registered(List.of("2.9.999")).isEmpty());
        Json.object(Json.object(catalog.get("defaults")).get("options.txt")).put("key_key.openCompendium","25");
        rejects(()->Packs.validate(root,catalog));
        Path folder=Files.createDirectory(temp.resolve("packs-fixture"));
        Files.createFile(folder.resolve("GT_New_Horizons_"+Packs.versions(root).get(0)+"_Java_17-26.zip"));
        rejects(()->Packs.generate(root,folder));
        yes(Packs.forgeDefaults("client {\n a {\n S:skip <\n B:hidden=true\n >\n B:flag=false\n }\n}").equals(Map.of("client.a.B:flag","false")));
        yes(Packs.forgeEntries("\ufeff# header\npollution {\n B:\"Activate Pollution\"=true\n}\n\" main \" {\n B:food.modifier.enabled=true\n S:skip <\n entry\n >\n}").equals(Map.of("pollution.B:\"Activate Pollution\"","true"," main .B:food.modifier.enabled","true")));
        yes(Packs.forgeEntries("general {\n B:open=true\n")==null);
        var raw=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(raw)){zip.putNextEntry(new ZipEntry("mcmod.info"));zip.write("[{\"modid\":\"IronChest\",\"description\":\"line1\n\tline2\"}]".getBytes(StandardCharsets.UTF_8));}
        yes(Packs.identities(raw.toByteArray()).equals(List.of("IronChest")));
    }
    static void preview(Path root,Path temp) throws Exception {
        Path work=Files.createDirectory(temp.resolve("preview-fixture"));
        Path result=Files.createDirectory(work.resolve("result"));
        Files.writeString(work.resolve("layouts.csv"),"2560x1440/7/0,512,1,2,3\n2560x1440/7/0,1024,1,2,3\n2560x1440/7/10,1024,4,5,6\n");
        Files.writeString(work.resolve("metrics.csv"),"2560x1440/7,1,2,3\n");
        Path candidate=result.resolve("GTNH-ClientTweaks-2.9-0.4.1.jar");
        PackChecks.preview(root,work,candidate,result.resolve("pages"),"2.9-0.4.1");
        Path preview=result.resolve("GTNH-ClientTweaks-2.9-0.4.1-preview.html");
        String html=Files.readString(preview);
        yes(html.equals(Files.readString(result.resolve("pages/index.html"))));
        yes(!html.contains("@VERSION@")&&!html.contains("@DATA@")&&!html.contains("@POOL@")&&!html.contains("@METRICS@"));
        yes(html.contains("2.9-v0.4.1")&&html.contains("[1024,0]"));
        Files.writeString(work.resolve("layouts.csv"),"2560x1440/7/0,512,1,2,3\n2560x1440/7/10,1024,4,5,6\n");
        rejects(()->PackChecks.preview(root,work,result.resolve("bad.jar"),result.resolve("bad-pages"),"2.9-0.4.1"));
        yes(!Files.exists(result.resolve("bad-preview.html")));
    }
    public static void main(String[] args) throws Exception{
        Path root=Path.of(args[0]).toAbsolutePath().normalize();
        Path temp=JavaChecks.sandbox(root,"maintenance-checks");
        try{docs(temp);privacy(root,temp);historyCoverage(temp);packs(root,temp);preview(root,temp);System.out.println("Checks regression fixtures passed");}
        finally{JavaChecks.cleanup(temp);}
    }
}
