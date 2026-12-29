package gtnhclienttweaks.maintenance;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Shared Git repository proof, independent of product version grammar. */
final class GitRoot {
    static void requireGitRoot(Path root) throws Exception {
        Path marker=root.resolve(".git");
        // Git normally discovers an enclosing repository. A source export is
        // not a checkout and must never derive identity from that parent.
        if(!(Files.isDirectory(marker,LinkOption.NOFOLLOW_LINKS)||Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)))
            throw new IllegalArgumentException("This project root has no local Git repository");
        if(!Path.of(git(root,"rev-parse","--show-toplevel")).toRealPath().equals(root.toRealPath()))
            throw new IllegalArgumentException("Git repository root differs from the selected project root");
    }
    static void removeRepositoryOverrides(Map<String,String> environment) {
        environment.keySet().removeIf(key->Set.of("GIT_DIR","GIT_WORK_TREE","GIT_COMMON_DIR").contains(key.toUpperCase(Locale.ROOT)));
    }
    static String git(Path root, String... args) throws Exception {
        var command = new ArrayList<String>(); command.add("git"); command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).directory(root.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT);
        removeRepositoryOverrides(builder.environment());
        builder.environment().put("GIT_NO_LAZY_FETCH","1");
        builder.environment().put("GIT_TERMINAL_PROMPT","0");
        builder.environment().put("GIT_OPTIONAL_LOCKS","0");
        var process = builder.start();
        String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (process.waitFor() != 0) throw new IllegalStateException("Git version query failed: " + args[0]);
        return result;
    }
}
