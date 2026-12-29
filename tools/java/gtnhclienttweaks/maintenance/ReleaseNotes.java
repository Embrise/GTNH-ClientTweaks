package gtnhclienttweaks.maintenance;

import java.util.*;
import java.nio.charset.StandardCharsets;

/** The public body, game summary and published-history projection use the same announcement. */
final class ReleaseNotes {
    record Identity(String version, String tag) {
        String fileName() { return "GTNH-ClientTweaks-"+version+".jar"; }
        String releaseUrl() { return Release.ORIGIN+"/releases/tag/"+tag; }
        String downloadUrl() { return Release.ORIGIN+"/releases/download/"+tag+"/"+fileName(); }
        List<String> patterns() { return List.of(tag, tag+"/*", "v"+version); }
    }
    record Notes(String summary, String body) {}
    static Identity identity(String version) { return new Identity(version, Version.releaseTag(version)); }
    static Identity existing(Map<String,Object> item) {
        String prefix=Release.ORIGIN+"/releases/tag/";
        String url=Release.string(item.get("releaseUrl"));
        Release.require(url.startsWith(prefix), "Unexpected release URL");
        String tag=url.substring(prefix.length()), version=Version.releaseVersionFromTag(tag);
        Release.require(version!=null && version.equals(item.get("version")), "Wrong release version");
        var id=new Identity(version,tag);
        Release.require(id.fileName().equals(item.get("fileName")) && id.releaseUrl().equals(url)
            && id.downloadUrl().equals(item.get("downloadUrl")), "Manifest URLs do not match release identity");
        return id;
    }
    static String announcement(String version) {
        var p=Release.parsed(version);
        return "releases/"+p.track()+"/v"+p.base()+"/"+p.channel()+
            (p.channel().equals("stable")?"":p.order()[4])+".md";
    }
    static Notes notes(String text) {
        String body=text.strip().replaceFirst("\\A<!-- release-date: [0-9]{4}-[0-9]{2}-[0-9]{2} -->[ \\t]*(?:\\r?\\n|$)","").strip();
        var lines=new ArrayList<String>(); boolean hasContent=false;
        for (String raw:body.split("\\R",-1)) {
            String line=raw.strip().replaceFirst("^>[ \\t]+","");
            if (line.matches("#{1,6}[ \\t]+.+")) {
                lines.add("【"+line.replaceFirst("^#{1,6}[ \\t]+","").replaceFirst("[ \\t]+#+$","").strip()+"】");
            } else {
                hasContent|=!line.isBlank();
                String indent=line.matches("^(?:[-*+]|\\d+[.)])[ \\t]+.*") ? raw.replaceFirst("[^ \\t].*$","") : "";
                lines.add(indent+line.replaceFirst("^[-*+][ \\t]+","- "));
            }
        }
        Release.require(hasContent,"Missing release notes");
        return new Notes(String.join("\n",lines).replaceAll("\\[([^\\]\\n]+)\\]\\([^)]+\\)","$1")
            .replaceAll("`([^`\\n]+)`","$1").replaceAll("\\*\\*([^*\\n]+)\\*\\*","$1"),body+"\n");
    }
    static Map<String,Object> history(String version,List<Map<String,Object>> snapshots) {
        var target=Release.parsed(version); var stable=new TreeMap<int[],Map.Entry<String,Object>>(Arrays::compare);
        var previews=new TreeMap<int[],Map.Entry<String,Object>>(Arrays::compare);
        var seen=new TreeSet<int[]>(Arrays::compare);
        boolean stableTarget=target.channel().equals("stable");
        for (var manifest:snapshots) for (boolean root:new boolean[]{true,false}) {
            Object node=root?manifest:manifest.get("prerelease");
            if (!(node instanceof Map)) continue;
            var entry=Release.map(node);
            if (!(entry.get("version") instanceof String key)) continue;
            var parsed=Version.parse(key,false);
            if (parsed==null||!parsed.track().equals(target.track())
                ||!entry.getOrDefault("track",target.track()).equals(target.track())
                ||root!=parsed.channel().equals("stable")) continue;
            if (!root && (stableTarget || !Arrays.equals(Arrays.copyOf(parsed.order(),3),Arrays.copyOf(target.order(),3)))) continue;
            if (Arrays.compare(parsed.order(),target.order())>=0) {
                Release.require(root,"Preview must advance beyond previously published same-cycle history");
                continue;
            }
            if (!seen.add(parsed.order())) continue;
            if (entry.get("summary") instanceof String summary && !summary.isBlank())
                (root?stable:previews).put(parsed.order(),Map.entry(key,summary));
        }
        var result=new LinkedHashMap<String,Object>();
        previews.descendingMap().values().forEach(e->result.put(e.getKey(),e.getValue()));
        stable.descendingMap().values().stream().limit(stableTarget?4:5).forEach(e->result.put(e.getKey(),e.getValue()));
        return result;
    }
}
