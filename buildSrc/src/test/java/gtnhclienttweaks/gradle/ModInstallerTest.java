package gtnhclienttweaks.gradle;

import java.nio.file.Files;
import java.nio.file.Path;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ModInstallerTest {
    @Test void installsOnceAndNeverOverwritesAnExistingModOrPendingUpdate(@TempDir Path root) throws Exception {
        Path mods = Files.createDirectory(root.resolve("mods"));
        Path jar = Files.writeString(root.resolve("GTNH-ClientTweaks-new.jar"), "tested");
        Path other = Files.writeString(mods.resolve("other.jar"), "unrelated");
        Path target = mods.resolve(jar.getFileName());
        ModInstaller.install(jar, mods, "1.7.10");
        ModInstaller.install(jar, mods, "1.7.10");
        assertEquals("tested", Files.readString(target));
        assertEquals("unrelated", Files.readString(other));
        Path pending = Files.writeString(Files.createDirectory(mods.resolve("1.7.10"))
            .resolve("GTNH-ClientTweaks-old.jar.ct-update"), "pending");
        assertThrows(GradleException.class, () -> ModInstaller.install(jar, mods, "1.7.10"));
        assertEquals("pending", Files.readString(pending));
        Files.delete(pending);
        Files.writeString(target, "different");
        assertThrows(GradleException.class, () -> ModInstaller.install(jar, mods, "1.7.10"));
        assertEquals("different", Files.readString(target));
    }
}
