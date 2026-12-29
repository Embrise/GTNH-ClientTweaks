package gtnhclienttweaks.maintenance;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.net.URLDecoder;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

final class Checks {
    public static void main(String[] args) {
        try {System.exit(run(Path.of("").toAbsolutePath().normalize(),args));}
        catch(Exception ex){System.err.println("Maintenance stopped: "+ex.getMessage());System.exit(1);}
    }
    static Map<String,String> lang(Path path) throws Exception {
        var values=new LinkedHashMap<String,String>();int line=0;
        for(String raw:Files.readAllLines(path)){
            line++;
            if(raw.isEmpty()||raw.startsWith("#"))continue;
            int eq=raw.indexOf('=');
            if(eq<=0||eq==raw.length()-1||values.put(raw.substring(0,eq),raw.substring(eq+1))!=null)
                throw new IllegalArgumentException("Invalid or duplicate lang entry: "+path.getFileName()+":"+line);
        }
        return values;
    }
    static List<Path> javaFiles(Path root) throws Exception {
        try(var stream=Files.walk(root)){return stream.filter(p->p.toString().endsWith(".java")&&Files.isRegularFile(p)).sorted().toList();}
    }
    static List<String> matches(Pattern pattern,String value){return pattern.matcher(value).results().map(MatchResult::group).toList();}
    static void checkLang(Path root) throws Exception {
        var en=lang(root.resolve("assets/gtnhclienttweaks/lang/en_US.lang"));
        var zh=lang(root.resolve("assets/gtnhclienttweaks/lang/zh_CN.lang"));
        if(!en.keySet().equals(zh.keySet()))throw new IllegalArgumentException("Lang key mismatch");
        Pattern format=Pattern.compile("%(?:\\d+\\$)?[-#+ 0,(]*(?:\\d+)?(?:\\.\\d+)?[a-zA-Z%]");
        for(String key:en.keySet())if(!matches(format,en.get(key)).equals(matches(format,zh.get(key))))
            throw new IllegalArgumentException("Format specifier mismatch for lang key "+key);
        Pattern literals=Pattern.compile("/\\*.*?\\*/|//[^\\n]*|\"((?:\\\\.|[^\"\\\\])*)\"",Pattern.DOTALL);
        var classes=Set.of("gtnhclienttweaks.scale.ScalePatch","gtnhclienttweaks.station.StationPatch","gtnhclienttweaks.ui.SettingsFactory","gtnhclienttweaks.update.UpdateApplier");
        for(Path source:javaFiles(root.resolve("src"))){
            Matcher m=literals.matcher(Files.readString(source));
            while(m.find()){
                String value=m.group(1);if(value==null)continue;
                if(Pattern.compile("[\\u4e00-\\u9fff]").matcher(value).find())throw new IllegalArgumentException("Hardcoded Chinese string in "+root.relativize(source));
                if(value.matches("(?:key\\.)?gtnhclienttweaks\\.[A-Za-z0-9_.]+[A-Za-z0-9_]")&&!classes.contains(value)&&!en.containsKey(value))
                    throw new IllegalArgumentException("Missing lang key in "+root.relativize(source)+": "+value);
            }
        }
    }
    record Line(int number,String text){}
    static List<Line> markdown(String text){
        var lines=new ArrayList<Line>();String fence=null;int n=0;
        Pattern marker=Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
        for(String raw:text.split("\\R")){
            n++;Matcher m=marker.matcher(raw);
            if(fence!=null){
                if(m.matches()&&m.group(1).charAt(0)==fence.charAt(0)&&m.group(1).length()>=fence.length()&&m.group(2).isBlank())fence=null;
                continue;
            }
            if(m.matches()){fence=m.group(1);continue;}
            lines.add(new Line(n,raw));
        }
        return lines;
    }
    static Set<String> anchors(List<Line> lines){
        var result=new HashSet<String>();Pattern heading=Pattern.compile("^ {0,3}#{1,6}\\s+(.+?)\\s*#*\\s*$");
        for(var line:lines){
            Matcher m=heading.matcher(line.text());if(!m.matches())continue;
            var slug=new StringBuilder();
            m.group(1).toLowerCase(Locale.ROOT).codePoints().forEach(c->{
                if(Character.isLetterOrDigit(c)||c=='_'||c=='-')slug.appendCodePoint(c);
                else if(Character.isWhitespace(c))slug.append('-');
            });
            String base=slug.toString(),anchor=base;int n=0;
            while(!result.add(anchor))anchor=base+"-"+(++n);
        }
        return result;
    }
    static String decode(String value){return URLDecoder.decode(value.replace("+","%2B"),StandardCharsets.UTF_8);}
    static void checkDocs(Path root) throws Exception {
        if(!Files.exists(root.resolve(".git"),LinkOption.NOFOLLOW_LINKS))return;
        Version.requireGitRoot(root);
        var tracked=new TreeSet<>(Arrays.asList(Privacy.utf(Privacy.git(root,"ls-files","-z")).split("\\x00")));
        tracked.remove("");
        var dirs=new HashSet<String>();dirs.add("");
        for(String name:tracked){Path p=Path.of(name).getParent();while(p!=null){dirs.add(p.toString().replace('\\','/'));p=p.getParent();}}
        var docs=new TreeMap<String,List<Line>>();var allAnchors=new HashMap<String,Set<String>>();
        for(String name:tracked)if(name.toLowerCase(Locale.ROOT).endsWith(".md")){
            Path path=root.resolve(name);
            if(!Privacy.ordinary(path)||!Files.isRegularFile(path))throw new IllegalArgumentException("Missing or redirected tracked Markdown: "+name);
            var lines=markdown(Files.readString(path));docs.put(name,lines);allAnchors.put(name,anchors(lines));
        }
        Pattern link=Pattern.compile("(?<!\\\\)\\[[^\\]\\n]+\\]\\(([^<>()\\s]+)\\)");
        Pattern code=Pattern.compile("(`+)(?!`)[^\\n]*?(?<!`)\\1(?!`)");
        for(var entry:docs.entrySet())for(Line line:entry.getValue()){
            var ranges=code.matcher(line.text()).results().toList();Matcher m=link.matcher(line.text());
            while(m.find()){
                int start=m.start();if(ranges.stream().anyMatch(r->r.start()<=start&&r.end()>start))continue;
                String url=m.group(1);if(url.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")||url.startsWith("//"))continue;
                String[] parts=url.split("#",2);String name=parts[0];if(name.contains("?"))continue;
                Path source=Path.of(entry.getKey());Path base=source.getParent()==null?Path.of(""):source.getParent();
                String target=name.isEmpty()?entry.getKey():base.resolve(decode(name)).normalize().toString().replace('\\','/');
                if((!tracked.contains(target)&&!dirs.contains(target))||!Privacy.ordinary(root.resolve(target)))
                    throw new IllegalArgumentException("Invalid local Markdown path: "+entry.getKey()+":"+line.number());
                if(parts.length==2&&!parts[1].isEmpty()&&allAnchors.containsKey(target)&&!allAnchors.get(target).contains(decode(parts[1])))
                    throw new IllegalArgumentException("Invalid local Markdown heading anchor: "+entry.getKey()+":"+line.number());
            }
        }
    }
    static void checkTestPackages(Path root) throws Exception {
        Path tests=root.resolve("test");
        for(Path source:javaFiles(tests)){
            String plain=Files.readString(source).replaceAll("(?s)/\\*.*?\\*/|//[^\\n]*","");
            Matcher m=Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;").matcher(plain);
            Path expected=(m.find()?tests.resolve(m.group(1).replace('.','/')):tests).resolve(source.getFileName());
            if(!source.equals(expected))throw new IllegalArgumentException("Java test package path mismatch: "+root.relativize(source));
        }
    }
    static String checkedVersion(Path root) throws Exception {
        var metadata=Json.object(Json.array(Json.read(root.resolve("mcmod.info"))).get(0));
        String version=(String)metadata.get("version");
        if(Version.parse(version,false)==null)throw new IllegalArgumentException("Invalid source version");
        checkLang(root);checkDocs(root);checkTestPackages(root);
        Packs.validate(root,Json.object(Json.read(root.resolve("assets/gtnhclienttweaks/packs.json"))));
        return version;
    }
    static int run(Path root,String[] args) throws Exception {
        if(args.length!=0)throw new IllegalArgumentException("checks takes no arguments");
        System.out.println("Source checks passed for "+checkedVersion(root));return 0;
    }
}
