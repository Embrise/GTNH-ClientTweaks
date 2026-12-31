package gtnhclienttweaks.update;

import gtnhclienttweaks.common.Sha256;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class NameSyncTest {
    private static final String OLD = "GTNH-ClientTweaks-2.9-0.4.1.jar";
    private static final String NEW = "GTNH-ClientTweaks-2.9-0.4.2.jar";

    @Test void nameCorrectionIsOptionalAndSeparateFromInstallingBytes(@TempDir Path mods) throws IOException {
        mods = mods.toRealPath();
        Path active = Files.write(mods.resolve(OLD), new byte[]{1});
        Path target = mods.resolve(NEW);
        Path pending = Files.write(mods.resolve(NEW + PendingRecord.SUFFIX), new byte[]{2});

        boolean supported = UpdateApplier.canSyncName(active, target);
        if (java.io.File.separatorChar != '\\' || !"NTFS".equalsIgnoreCase(Files.getFileStore(mods).type())) {
            assertFalse(supported);
        } else if (mods.getRoot().toString().matches("[A-Za-z]:\\\\")
                && "sun.nio.fs.WindowsFileSystemProvider".equals(mods.getFileSystem().provider().getClass().getName())
                && Files.getFileStore(mods).equals(Files.getFileStore(active))) {
            assertTrue(supported);
        }
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(active));
        assertFalse(Files.exists(target));
        assertTrue(UpdateApplier.applyNow(active, pending, target, Sha256.computeSha256(pending), null, 0L));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(supported ? target : active));
        assertFalse(Files.exists(supported ? active : target));
    }

    @Test void rejectCustomNamesOtherTracksUnsafePathsAndOccupiedTargets(@TempDir Path mods) throws IOException {
        Path active = mods.resolve(OLD), target = mods.resolve(NEW);
        assertFalse(UpdateApplier.canSyncName(active, target));
        Files.write(active, new byte[]{1});
        Path custom = Files.write(mods.resolve("my-tweaks.jar"), new byte[]{2});
        assertFalse(UpdateApplier.canSyncName(custom, target));
        assertFalse(UpdateApplier.canSyncName(active, mods.resolve("custom.jar")));
        assertFalse(UpdateApplier.canSyncName(active, mods.resolve(NEW.replace("2.9", "2.10"))));
        assertFalse(UpdateApplier.canSyncName(active, mods.resolve("other").resolve(NEW)));
        assertFalse(UpdateApplier.canSyncName(active, mods.resolve(".").resolve(NEW)));
        assertFalse(UpdateApplier.canSyncName(active, active));
        Files.write(target, new byte[]{3});
        assertFalse(UpdateApplier.canSyncName(active, target));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(target));
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(active));
    }
}
