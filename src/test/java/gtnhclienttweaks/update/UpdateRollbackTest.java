package gtnhclienttweaks.update;

import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.common.VersionRules;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class UpdateRollbackTest {
    private static final String OLD = "GTNH-ClientTweaks-2.9-0.4.0.jar";

    @Test void competingTargetBeforeOrDuringSwapKeepsBothOriginalFiles(@TempDir Path root) throws IOException {
        for (boolean duringSwap : new boolean[]{false, true}) {
            Path mods = Files.createDirectory(root.resolve(duringSwap ? "during" : "before"));
            Path active = Files.write(mods.resolve(OLD), new byte[]{1});
            Path target = mods.resolve("GTNH-ClientTweaks-2.9-0.4.1.jar");
            Path pending = Files.write(mods.resolve(target.getFileName() + PendingRecord.SUFFIX), new byte[]{2});
            Runnable occupy = () -> assertDoesNotThrow(() -> Files.write(target, new byte[]{3}));
            Runnable noop = () -> {};
            assertFalse(UpdateApplier.applyNow(active, pending, target, Sha256.computeSha256(pending), null,
                0L, duringSwap ? noop : occupy, duringSwap ? occupy : noop));
            assertArrayEquals(new byte[]{1}, Files.readAllBytes(active));
            assertArrayEquals(new byte[]{2}, Files.readAllBytes(pending));
            assertArrayEquals(new byte[]{3}, Files.readAllBytes(target));
        }
    }

    @Test void pruneOnlyVerifiedOlderReleasesAndKeepTiesAtTheCutoff(@TempDir Path mods) throws IOException {
        Path oldest = rollback(mods, "2.9-0.4.0", 1);
        Path tied = rollback(mods, "2.9-0.4.1", 2);
        Path third = rollback(mods, "2.9-0.4.2", 2);
        Path second = rollback(mods, "2.9-0.4.3", 3);
        Path first = rollback(mods, "2.9-0.4.4", 4);
        Path internal = rollback(mods, "2.9-0.4.5-stage1", 5);
        Path foreign = rollback(mods, "2.10-0.4.0", 1);
        Path changed = rollback(mods, "2.9-0.3.3", 1);
        Files.write(changed, new byte[]{7});
        Files.setLastModifiedTime(changed, FileTime.fromMillis(10_000L));

        Path mismatch = rollback(mods, "2.9-0.3.2", 1);
        mismatch = Files.move(mismatch, mods.resolve(mismatch.getFileName().toString().replace("0.3.2", "0.3.1")));
        Path oldFormat = rollback(mods, "2.9-0.3.0", 1);
        oldFormat = Files.move(oldFormat, mods.resolve(oldFormat.getFileName().toString().replace(UpdateApplier.ROLLBACK_SUFFIX, ".rollback")));
        UpdateFiles.pruneRollbacks(mods, "2.9-0.4.5");
        assertFalse(Files.exists(oldest));
        for (Path kept : Arrays.asList(tied, third, second, first, internal, foreign, changed, mismatch, oldFormat))
            assertTrue(Files.isRegularFile(kept), kept.toString());
    }

    private static Path rollback(Path mods, String embedded, int age) throws IOException {
        Path file = mods.resolve("fixture.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry("mcmod.info"));
            out.write(("[{\"modid\":\"gtnhclienttweaks\",\"version\":\"" + embedded + "\"}]").getBytes(StandardCharsets.UTF_8));
        }
        Path backup = Files.move(file, mods.resolve(VersionRules.parse(embedded).jarFileName() + "."
            + Sha256.computeSha256(file) + UpdateApplier.ROLLBACK_SUFFIX));
        return Files.setLastModifiedTime(backup, FileTime.fromMillis(10_000L * age));
    }
}
