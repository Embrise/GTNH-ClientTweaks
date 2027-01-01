package gtnhclienttweaks.gradle;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.gradle.api.GradleException;

/** Only install into an existing instance. Never replace a different JAR or a pending update. */
public final class ModInstaller {
    private ModInstaller() {}

    public static void install(Path jar, Path mods, String minecraft) throws IOException {
        if (mods == null || !Files.isDirectory(mods) || !"mods".equalsIgnoreCase(String.valueOf(mods.getFileName())))
            throw new GradleException("Specify an existing mods directory with -PmodsDir=...");
        Path target = mods.resolve(jar.getFileName());
        for (Path dir : new Path[]{mods, mods.resolve(minecraft)}) {
            if (!Files.isDirectory(dir)) continue;
            try (var files = Files.newDirectoryStream(dir)) {
                for (Path file : files) {
                    if (!file.getFileName().toString().matches("(?i)GTNH-ClientTweaks.*\\.jar(\\.ct-update)?")) continue;
                    if (file.equals(target) && !Files.isSymbolicLink(file) && Files.mismatch(jar, file) == -1) continue;
                    throw new GradleException("Existing installation or pending update: " + file);
                }
            }
        }
        if (Files.exists(target)) return;
        Path temp = Files.createTempFile(mods, ".clienttweaks-", ".tmp");
        try {
            Files.copy(jar, temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
