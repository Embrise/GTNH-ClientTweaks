package gtnhclienttweaks.maintenance;

import gtnhclienttweaks.common.VersionRules;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class RulesTest {
    private static int assertions;
    private static void yes(boolean condition,String detail) {
        assertions++;
        if(!condition)throw new AssertionError(detail);
    }
    interface Checked {void run() throws Exception;}
    private static void rejects(Checked action,String detail) throws Exception {
        try {action.run();} catch(IllegalArgumentException|IOException|IllegalStateException expected) {assertions++; return;}
        throw new AssertionError("Expected rejection: "+detail);
    }
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args.length==0?"":args[0]).toAbsolutePath().normalize();
        versions(root);
        json();
        System.out.println("Shared version and JSON rules: "+assertions+" assertions passed");
    }
    private static void versions(Path root) throws Exception {
        int[] prior=null;
        for(String row:Files.readAllLines(root.resolve("test/version-cases.tsv"))) {
            if(row.isBlank()||row.startsWith("#"))continue;
            String[] c=row.split("\\t");var parsed=Version.parse(c[2],true);
            if(c[0].equals("invalid")) {yes(parsed==null,c[2]);continue;}
            yes(parsed!=null&&parsed.channel().equals(c[1]),c[2]);
            yes(parsed.track().equals(c[2].split("-")[0]),"track");
            yes((Version.parse(c[2],false)==null)==c[1].equals("dev"),"public gate");
            if(c[0].equals("order")){if(prior!=null)yes(Arrays.compare(prior,parsed.order())<0,"ordering");prior=parsed.order();}
        }
        yes(VersionRules.parse("0.0.1")!=null&&Version.parse("0.0.1",true)==null,"historic game-only identity");
        yes(Version.parse("2.9-0.4.1 ",true)==null,"strict whitespace");
        yes(Version.parse("2.9-0.4.1-RC1",true)==null,"strict phase");
        yes(Arrays.equals(Version.parse("2.9.3-01.02.003",false).order(),new int[]{1,2,3,4,0,0}),"numeric leading zero");
        yes(Version.releaseTag("2.9-0.4.1").equals("2.9-v0.4.1"),"new tag");
        yes(Version.releaseVersionFromTag("v2.9-0.4.1").equals("2.9-0.4.1"),"actual historic tag");
        yes(Version.releaseVersionFromTag("v0.0.1")==null,"no invented compatibility track");
        yes(Version.releaseVersionFromTag("2.9/v0.4.1/stable")==null,"not historical public identity");
        rejects(()->Version.releaseTag("2.9-0.4.1+stage1"),"internal tag gate");
    }
    private static void json() throws Exception {
        String raw="{\"text\":\"中文\\n\\uD83D\\uDE00\",\"integer\":12,\"fraction\":1.25,\"nested\":[null,true,false]}";
        Object data=Json.parse(raw);yes(data.equals(Json.parse(Json.stringify(data))),"round-trip");
        yes(Json.object(data).get("integer").equals(12L),"integer identity");
        for(String bad:List.of("{\"a\":null,\"a\":1}","{\"a\":2,}","[01]","[1e]","false x","\"bad\\u000z\"","[".repeat(257)+"]".repeat(257)))rejects(()->Json.parse(bad),"invalid JSON");
    }
}
