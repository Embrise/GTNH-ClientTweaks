package gtnhclienttweaks.maintenance;

import tools.Launcher;

import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

final class Privacy {
    public static void main(String[] args) {
        try { System.exit(run(Path.of("").toAbsolutePath().normalize(),args)); }
        catch(Exception failure) {
            System.err.println("Privacy check stopped: "+failure.getMessage());
            System.exit(1);
        }
    }
    private static final String WRAPPER = "gradle/wrapper/gradle-wrapper.jar";
    private static final String PROPERTIES = "gradle/wrapper/gradle-wrapper.properties";
    private static final String SCHEME = "https://";
    private static final Pattern BLOCKED=Pattern.compile("(?i)(?:^|/)(?:\\.env(?:\\..*)?|build\\.local\\.json|id_(?:rsa|ed25519)|servers\\.dat.*|options.*\\.txt|launcher_accounts.*\\.json|usercache\\.json|server\\.properties|ops\\.json|whitelist\\.json|credentials\\.json|secrets\\.json|.*\\.(?:key|pem|pfx|p12|jks|keystore|log|mca|dat|jar|zip|7z|bundle))$|(?:^|/)(?:saves|playerdata|logs|backups|journeymap/data|visualprospecting/client|gtnh-migration-(?:exports|backups)|crash-reports)/",Pattern.UNICODE_CHARACTER_CLASS), IP=Pattern.compile("(?<![\\d.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\d.])",Pattern.UNICODE_CHARACTER_CLASS), UUID=Pattern.compile("(?i)(?<![a-f0-9])[a-f0-9]{8}(?:[-~]?[a-f0-9]{4}){3}[-~]?[a-f0-9]{12}(?![a-f0-9])",Pattern.UNICODE_CHARACTER_CLASS);
    private static final Map<String,Pattern> RULES=Map.ofEntries(Map.entry("credential",Pattern.compile("gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[\\w]{30,}|AKIA[A-Z0-9]{16}|sk-[\\w-]{24,}|xox[baprs]-[\\w-]{15,}|-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----|(?i:discord(?:app)?\\.com/api/webhooks/|bearer\\s+[\\w.-]{15,}|(?:password|passwd|api[_-]?key|access[_-]?token|client[_-]?secret|secret|token)[\"']?\\s*[:=]\\s*[\"']?[^\\s\"'<>]{8,})",Pattern.UNICODE_CHARACTER_CLASS)),Map.entry("local path",Pattern.compile("(?i)(?<![\\w])(?:[a-z]:[\\\\/]+(?!/)[\\w.]|/(?:users|home|root)/[\\w.-]+/)",Pattern.UNICODE_CHARACTER_CLASS)),Map.entry("email",Pattern.compile("(?i)[\\w.+-]+@(?!example\\.(?:com|org|invalid)\\b)[\\w.-]+\\.[a-z]{2,}",Pattern.UNICODE_CHARACTER_CLASS)),Map.entry("server",Pattern.compile("(?i)(?:https?://|(?<![\\w.-])(?=[\\w.-]+:\\d{2,5}\\b))(?!(?:github\\.com|embrise\\.github\\.io|localhost|(?:[\\w-]+\\.)*example\\.(?:com|net|org))(?=[:/?#\\s]|$))(?:[\\w-]+\\.)+[a-z]{2,}\\b",Pattern.UNICODE_CHARACTER_CLASS)));
    static final Map<String,Map<String,List<String>>> PUBLIC=Map.ofEntries(Map.entry("README.md",Map.ofEntries(Map.entry("[![Release](https://"+"img.shields.io/github/v/release/Embrise/GTNH-ClientTweaks?label=Release&color=2ea44f)](https://"+"github.com/Embrise/GTNH-ClientTweaks/releases/latest)",List.of("https://"+"img.shields.io/github/v/release/Embrise/GTNH-ClientTweaks?label=Release&color=2ea44f")),
Map.entry("[![Downloads](https://"+"img.shields.io/github/downloads/Embrise/GTNH-ClientTweaks/total?label=Downloads&color=007ec6)](https://"+"github.com/Embrise/GTNH-ClientTweaks/releases)",List.of("https://"+"img.shields.io/github/downloads/Embrise/GTNH-ClientTweaks/total?label=Downloads&color=007ec6")),
Map.entry("[![GTNH 2.9.0–2.9.3](https://"+"img.shields.io/badge/GTNH-2.9.0--2.9.3-8a6e38)](docs/user-guide.md)",List.of("https://"+"img.shields.io/badge/GTNH-2.9.0--2.9.3-8a6e38")))),
Map.entry("tools/gradle_bootstrap.py",Map.ofEntries(Map.entry("VERSION_URL = \"https://"+"piston-meta.mojang.com/v1/packages/ed5d8789ed29872ea2ef1c348302b0c55e3f3468/1.7.10.json\"",List.of("https://"+"piston-meta.mojang.com/v1/packages/ed5d8789ed29872ea2ef1c348302b0c55e3f3468/1.7.10.json")),
Map.entry("CLIENT_URL = \"https://"+"launcher.mojang.com/v1/objects/e80d9b3bf5085002218d4be59e668bac718abbc6/client.jar\"",List.of("https://"+"launcher.mojang.com/v1/objects/e80d9b3bf5085002218d4be59e668bac718abbc6/client.jar")),
Map.entry("SERVER_URL = \"https://"+"launcher.mojang.com/v1/objects/952438ac4e01b4d115c5fc38f891710c4941df29/server.jar\"",List.of("https://"+"launcher.mojang.com/v1/objects/952438ac4e01b4d115c5fc38f891710c4941df29/server.jar")),
Map.entry("FERNFLOWER_URL = \"https://"+"files.minecraftforge.net/fernflower-fix-1.0.zip\"",List.of("https://"+"files.minecraftforge.net/fernflower-fix-1.0.zip")),
Map.entry("MCP_SRG_URL = \"https://"+"maven.minecraftforge.net/de/oceanlabs/mcp/mcp/1.7.10/mcp-1.7.10-srg.zip\"",List.of("https://"+"maven.minecraftforge.net/de/oceanlabs/mcp/mcp/1.7.10/mcp-1.7.10-srg.zip")),
Map.entry("MCP_STABLE_URL = \"https://"+"maven.minecraftforge.net/de/oceanlabs/mcp/mcp_stable/12-1.7.10/mcp_stable-12-1.7.10.zip\"",List.of("https://"+"maven.minecraftforge.net/de/oceanlabs/mcp/mcp_stable/12-1.7.10/mcp_stable-12-1.7.10.zip")),
Map.entry("FORGE_URL = \"https://"+"maven.minecraftforge.net/net/minecraftforge/forge/1.7.10-10.13.4.1614-1.7.10/forge-1.7.10-10.13.4.1614-1.7.10-userdev.jar\"",List.of("https://"+"maven.minecraftforge.net/net/minecraftforge/forge/1.7.10-10.13.4.1614-1.7.10/forge-1.7.10-10.13.4.1614-1.7.10-userdev.jar")))),
Map.entry("build.gradle",Map.ofEntries(Map.entry("maven { url = uri('https://"+"maven.minecraftforge.net/'); metadataSources { mavenPom(); artifact() } }",List.of("https://"+"maven.minecraftforge.net/")),
Map.entry("maven { url = uri('https://"+"libraries.minecraft.net/'); metadataSources { mavenPom(); artifact() } }",List.of("https://"+"libraries.minecraft.net/")),
Map.entry("maven { url = uri('https://"+"nexus.gtnewhorizons.com/repository/public/') }",List.of("https://"+"nexus.gtnewhorizons.com/repository/public/")))),
Map.entry("settings.gradle",Map.ofEntries(Map.entry("maven { name = \"GTNH\"; url = uri(\"https://"+"nexus.gtnewhorizons.com/repository/public/\") }",List.of("https://"+"nexus.gtnewhorizons.com/repository/public/")))),
Map.entry("gradlew",Map.ofEntries(Map.entry("#      https://"+"www.apache.org/licenses/LICENSE-2.0",List.of("https://"+"www.apache.org/licenses/LICENSE-2.0")))),
Map.entry("gradlew.bat",Map.ofEntries(Map.entry("@rem      https://"+"www.apache.org/licenses/LICENSE-2.0",List.of("https://"+"www.apache.org/licenses/LICENSE-2.0")))),
Map.entry("gradle/verification-metadata.xml",Map.ofEntries(Map.entry("<verification-metadata xmlns=\"https://"+"schema.gradle.org/dependency-verification\" xmlns:xsi=\"http://"+"www.w3.org/2001/XMLSchema-instance\" xsi:schemaLocation=\"https://"+"schema.gradle.org/dependency-verification https://"+"schema.gradle.org/dependency-verification/dependency-verification-1.3.xsd\">",List.of("https://"+"schema.gradle.org/dependency-verification/dependency-verification-1.3.xsd","https://"+"schema.gradle.org/dependency-verification","https://"+"schema.gradle.org/dependency-verification","http://"+"www.w3.org/2001/XMLSchema-instance")))),
Map.entry("gradle/wrapper/gradle-wrapper.properties",Map.ofEntries(Map.entry("distributionUrl=https\\://services.gradle.org/distributions/gradle-9.7.1-bin.zip",List.of("https\\://services.gradle.org/distributions/gradle-9.7.1-bin.zip")))));
    static byte[] git(Path root, String... arguments) throws Exception {
        return git(root,null,arguments);
    }
    static byte[] git(Path root, byte[] input, String... arguments) throws Exception {
        var command = new ArrayList<String>(); command.add("git"); command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).directory(root.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        GitRoot.removeRepositoryOverrides(builder.environment());
        builder.environment().put("GIT_NO_LAZY_FETCH","1");
        builder.environment().put("GIT_TERMINAL_PROMPT","0");
        builder.environment().put("GIT_OPTIONAL_LOCKS","0");
        var process = builder.start();
        // cat-file batch simultaneously consumes input and emits output.
        var writer = new Thread(() -> {
            try(var out=process.getOutputStream()){if(input!=null)out.write(input);}
            catch(IOException e){process.destroyForcibly();}
        });
        writer.start();
        byte[] result=process.getInputStream().readAllBytes(); writer.join();
        if(process.waitFor()!=0)throw new IOException("Local Git query failed: "+arguments[0]);
        return result;
    }
    static String utf(byte[] bytes){return new String(bytes,StandardCharsets.UTF_8);}
    static String sha(byte[] raw) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));}
    static boolean ordinary(Path path) throws IOException {
        Path full=path.toAbsolutePath().normalize();
        return Files.exists(full,LinkOption.NOFOLLOW_LINKS) && full.toRealPath().equals(full)
            && !Files.isSymbolicLink(full);
    }
    static boolean properties(byte[] raw) { return Launcher.wrapperPropertiesOk(raw); }
    static Set<String> issues(String text){
        var found=new LinkedHashSet<String>();
        RULES.forEach((label,pattern)->{if(pattern.matcher(text).find())found.add(label);});
        Matcher ip=IP.matcher(text);
        while(ip.find()){
            String a=ip.group();
            if(Arrays.stream(a.split("\\.")).mapToInt(Integer::parseInt).anyMatch(n->n>255))continue;
            if(!a.equals("127.0.0.1")&&!a.equals("0.0.0.0")&&!a.startsWith("192.0.2.")&&!a.startsWith("198.51.100.")&&!a.startsWith("203.0.113.")){found.add("IPv4");break;}
        }
        Matcher uuid=UUID.matcher(text);
        while(uuid.find()){
            String a=uuid.group().replace("-","").replace("~","");
            boolean example=false;
            for(String c:List.of("1","2","3"))if(a.equals(c.repeat(12)+"4"+c.repeat(3)+"8"+c.repeat(15)))example=true;
            if(!example){found.add("UUID");break;}
        }
        return found;
    }
    static Set<String> textIssues(String name,String line){
        var found=issues(line);
        // The pinned public JEP 322 version is not a network address.
        // Exact path, key and value only; all other privacy rules still run.
        if (name.equals(".github/workflows/ci.yml") && line.strip().equals("java-version: '25.0.5."+"1+2'"))
            found.remove("IPv4");
        String check=line;
        var allowed=PUBLIC.getOrDefault(name,Map.of()).getOrDefault(line.strip(),List.of());
        for(String address:allowed){
            int at=check.indexOf(address);
            if(at>=0)check=check.substring(0,at)+check.substring(at+address.length());
        }
        check=check.replace("https\\://",SCHEME).replace("http\\://","http"+"://");
        if(RULES.get("server").matcher(check).find())found.add("server");else found.remove("server");
        return found;
    }
    static boolean scan(String name,byte[] raw,String rev,boolean regular) throws Exception {
        if(name.equals(WRAPPER)){
            if(regular&&sha(raw).equals(Launcher.WRAPPER_SHA))return true;
            System.err.println(rev+" [restricted wrapper] requires audited SHA-256 and regular file");return false;
        }
        boolean okay=true;
        if(name.equals(PROPERTIES)&&(!regular||!properties(raw))){
            System.err.println(rev+" [restricted wrapper configuration] requires audited distribution and regular file");okay=false;
        }
        var unsafe=issues(name);
        if(!unsafe.isEmpty()||BLOCKED.matcher(name).find()){
            System.err.println(rev+" [restricted filename] "+(unsafe.isEmpty()?"private file":unsafe));
            return false;
        }
        String content;
        if(raw.length>=2&&((raw[0]==(byte)255&&raw[1]==(byte)254)||(raw[0]==(byte)254&&raw[1]==(byte)255)))content=new String(raw,StandardCharsets.UTF_16);
        else {
            for(byte b:raw)if(b==0)return okay;
            content=utf(raw);
        }
        int n=0;
        for(String line:content.split("\\R",-1)){
            n++;
            var found=textIssues(name,line);
            if(!found.isEmpty()){
                System.err.println(rev+" "+name+":"+n+" "+found);
                okay=false;
            }
        }
        return okay;
    }
    static String resolve(Path root,String ref) throws Exception{
        String object;
        if(ref.equals("HEAD"))object=ref;
        else if(ref.matches("[a-fA-F0-9]{7,64}")){
            String[] matches=utf(git(root,"rev-parse","--disambiguate="+ref.toLowerCase(Locale.ROOT))).strip().split("\\R");
            if(matches.length!=1||matches[0].isEmpty())throw new IOException("Missing or ambiguous Git object");
            object=matches[0];
        }else if(ref.startsWith("refs/heads/")||ref.startsWith("refs/tags/")||ref.startsWith("refs/remotes/")){
            git(root,"check-ref-format",ref);
            object=utf(git(root,"show-ref","--verify","--hash",ref)).strip();
        }else throw new IOException("Use a unique Git object ID or a full reference");
        String oid=utf(git(root,"rev-parse","--verify","--end-of-options",object+"^{commit}")).strip();
        if(!oid.matches("[a-f0-9]{40}|[a-f0-9]{64}"))throw new IOException("Invalid resolved commit ID");
        return oid;
    }
    // Every reachable tree entry starts in a root or differs from at least one
    // parent. Include every merge parent, and report the commit where the
    // path/blob/mode appears or changes. Deletions are already covered in parents.
    static Map<String,List<String[]>> historyChanges(Path root,List<String> revisions) throws Exception {
        byte[] request=(String.join("\n",revisions)+"\n").getBytes(StandardCharsets.UTF_8);
        String[] fields=utf(git(root,request,"diff-tree","--stdin","--root","-m","-r",
            "--no-renames","--raw","-z","--no-abbrev","--ignore-submodules=none")).split("\\x00",-1);
        if(!fields[fields.length-1].isEmpty())throw new IOException("Truncated Git history change listing");
        var expected=new HashSet<>(revisions);
        var changes=new LinkedHashMap<String,List<String[]>>();
        String revision=null;
        for(int i=0;i<fields.length;i++){
            String field=fields[i];
            if(i==fields.length-1&&field.isEmpty())break;
            if(expected.contains(field)){revision=field;continue;}
            String[] meta=field.split(" ");
            if(revision==null||meta.length!=5||!meta[0].matches(":[0-7]{6}")||
                !meta[1].matches("[0-7]{6}")||!meta[2].matches("[0-9a-f]{40}|[0-9a-f]{64}")||
                !meta[3].matches("[0-9a-f]{40}|[0-9a-f]{64}")||!meta[4].matches("[AMDT]")||
                ++i>=fields.length||fields[i].isEmpty())
                throw new IOException("Malformed Git history change listing");
            if(!meta[1].equals("000000"))
                changes.computeIfAbsent(revision,key->new ArrayList<>()).add(new String[]{fields[i],meta[3],meta[1]});
        }
        return changes;
    }
    static List<String[]> indexEntries(Path root) throws Exception {
        var entries=new ArrayList<String[]>();
        for(String line:utf(git(root,"ls-files","-sz")).split("\\x00")){
            if(line.isEmpty())continue;
            int tab=line.indexOf('\t');
            String[] meta=line.substring(0,tab).split(" ");
            entries.add(new String[]{line.substring(tab+1),meta[1],meta[0]});
        }
        return entries;
    }
    static boolean history(Path root,String mode,String ref) throws Exception{
        GitRoot.requireGitRoot(root);
        if(mode.equals("history")&&!utf(git(root,"rev-parse","--is-shallow-repository")).strip().equals("false"))
            throw new IOException("History check requires a complete local Git repository.");
        List<String> revisions=mode.equals("history")?Arrays.asList(utf(git(root,"rev-list",resolve(root,ref))).strip().split("\\R")):List.of("");
        if(mode.equals("history"))
            System.out.println("Scanning file content and paths reachable from the selected revision (not a full author/committer, binary or submodule privacy review).");
        var changes=mode.equals("history")?historyChanges(root,revisions):Map.<String,List<String[]>>of();
        var seen=new HashSet<String>();
        boolean okay=true;
        for(String rev:revisions){
            var entries=new ArrayList<String[]>();
            var input=new StringBuilder();
            for(String[] entry:rev.isEmpty()?indexEntries(root):changes.getOrDefault(rev,List.of())){
                String name=entry[0],oid=entry[1],kind=entry[2];
                boolean audited=name.equals(WRAPPER)||name.equals(PROPERTIES);
                if(kind.equals("160000")&&!audited)continue;
                if(!seen.add(name+"\0"+oid+"\0"+kind))continue;
                boolean ordinary=kind.equals("100644")||kind.equals("100755");
                if(audited&&!ordinary){
                    okay &= scan(name,new byte[0],rev,false);
                    continue;
                }
                entries.add(new String[]{name,oid,kind});input.append(oid).append('\n');
            }
            if(entries.isEmpty())continue;
            try(var data=new ByteArrayInputStream(git(root,input.toString().getBytes(StandardCharsets.UTF_8),"cat-file","--batch"))){
                for(String[] entry:entries){
                    var header=new ByteArrayOutputStream();int b;
                    while((b=data.read())!=-1&&b!='\n')header.write(b);
                    String[] parts=utf(header.toByteArray()).split(" ");
                    if(parts.length!=3||!parts[0].equals(entry[1])||!parts[1].equals("blob"))throw new IOException("Missing or malformed Git blob");
                    int size=Integer.parseInt(parts[2]);byte[] raw=data.readNBytes(size);
                    if(raw.length!=size||data.read()!='\n')throw new IOException("Truncated Git blob");
                    okay &= scan(entry[0],raw,rev.substring(0,Math.min(8,rev.length())),entry[2].equals("100644")||entry[2].equals("100755"));
                }
                if(data.available()!=0)throw new IOException("Unexpected batch output");
            }
        }
        return okay;
    }
    static int run(Path root,String[] args) throws Exception{
        if(args.length!=1&&!(args.length==3&&args[0].equals("history")&&args[1].equals("--ref")))throw new IllegalArgumentException("privacy index|worktree|history [--ref REF]");
        boolean okay=true;
        if(args[0].equals("worktree")){
            List<String> names;
            if(Files.exists(root.resolve(".git"),LinkOption.NOFOLLOW_LINKS)) {
                GitRoot.requireGitRoot(root);
                names=Arrays.asList(utf(git(root,"ls-files","-z","--cached","--others","--exclude-standard")).split("\\x00"));
            }
            else try(var paths=Files.walk(root)){names=paths.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)).map(p->root.relativize(p).toString().replace('\\','/')).toList();}
            for(String name:names){
                if(name.isEmpty()||name.equals("build.local.json")||List.of("build/","deps/","out/",".git/","__pycache__/").stream().anyMatch(name::startsWith))continue;
                Path path=root.resolve(name);boolean regular=Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&ordinary(path);
                if(regular||name.equals(WRAPPER)||name.equals(PROPERTIES))okay &= scan(name,regular?Files.readAllBytes(path):new byte[0],"",regular);
            }
        }else if(List.of("history","index").contains(args[0]))okay=history(root,args[0],args.length==3?args[2]:"HEAD");
        else throw new IllegalArgumentException("Unknown privacy mode");
        if(!okay){System.err.println("Privacy check failed. Replace private data with synthetic fixtures.");return 1;}
        System.out.println("Privacy check passed.");return 0;
    }
}
