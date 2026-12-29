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
            System.out.println("java tools/Launcher.java <prepare|verify-full|compare-candidate|install|release|packs|pack-checks> [options]");
            return args.length==0?2:0;
        }
        String[] rest=Arrays.copyOfRange(args,1,args.length);
        switch(args[0]) {
            case "prepare": {
                if(rest.length!=0)throw new IllegalArgumentException("prepare takes no additional arguments");
                Gradle.prepare(root);return 0;
            }
            case "verify-full": {
                boolean samples=rest.length==2&&rest[0].equals("--samples");
                if(!samples&&rest.length!=1)throw new IllegalArgumentException("verify-full <four static official ZIP directory> | --samples <reviewed material>");
                String selected=(samples?"-PsampleDir=":"-PpackDir=")+Path.of(rest[samples?1:0]).toAbsolutePath().normalize();
                Path result=Gradle.newResult(root);
                Gradle.run(root,List.of("fullVerification",selected),result,true);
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
            case "packs": {
                if(rest.length==2&&rest[0].equals("--prepare-samples")) {
                    PackSamples.create(root,Path.of(rest[1]));return 0;
                }
                return Packs.run(root,rest);
            }
            case "pack-checks": return PackChecks.run(root,rest);
            default: throw new IllegalArgumentException("Unknown maintenance command: "+args[0]);
        }
    }
}
