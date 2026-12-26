package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.common.Sha256;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Exercise a real private tree with an injected metadata API failure, not a fake filesystem. */
public final class VerifyStagedDate {
    private static final long DATE = 1700000000000L;
    private static final byte[] CONTENT = {1, 2, 3};
    private static final String SHA = Base64.getEncoder().encodeToString(Sha256.sha256Digest().digest(CONTENT));
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void run() throws Exception {
        Path root = Files.createTempDirectory("staged-date");
        try {
            Path game = Files.createDirectory(root.resolve("game")), recovery;
            List<String> warnings = new ArrayList<>();
            try (BackupTransaction tx = new BackupTransaction(game, "import")) {
                Path staged = Files.write(tx.newTree("saves/Fixture").resolve("level.dat"), CONTENT);
                tx.preserveStagedDate(staged, DATE, SHA, CONTENT.length, warnings);
                check(Files.getLastModifiedTime(staged).toMillis() == DATE && warnings.isEmpty(), "Actual timestamp preserved");
                for (int i = 0; i < 2; i++)
                    tx.preserveStagedDate(staged, DATE, SHA, CONTENT.length, warnings,
                        (path, date) -> { throw new AccessDeniedException(path.toString()); });
                check(warnings.size() == 1 && Arrays.equals(Files.readAllBytes(staged), CONTENT),
                    "Only the optional attribute failure is a single warning");
                tx.commit(null);
                recovery = tx.dir;
            }
            Path actual = game.resolve("saves/Fixture/level.dat");
            check(Arrays.equals(Files.readAllBytes(actual), CONTENT), "Healthy tree published despite optional timestamp failure");
            BackupTransaction.restore(game, recovery);
            check(Arrays.equals(Files.readAllBytes(actual), CONTENT), "Owned world is preserved during restore");
            for (String mode : Arrays.asList("bytes", "missing", "directory", "cancel")) {
                Path testGame = Files.createDirectory(root.resolve(mode));
                warnings.clear();
                try (BackupTransaction tx = new BackupTransaction(testGame, "import")) {
                    Path staged = Files.write(tx.newTree("saves/Fixture").resolve("level.dat"), CONTENT);
                    try {
                        tx.preserveStagedDate(staged, DATE, SHA, CONTENT.length, warnings, (path, date) -> {
                            if ("cancel".equals(mode)) throw new InterruptedIOException("fixture");
                            if ("bytes".equals(mode)) Files.write(path, new byte[]{4, 5, 6});
                            else {
                                Files.delete(path);
                                if ("directory".equals(mode)) Files.createDirectory(path);
                            }
                            throw new AccessDeniedException(path.toString());
                        });
                        throw new AssertionError("Real data/path/cancellation failure became optional: " + mode);
                    } catch (IOException expected) { }
                    check(warnings.isEmpty(), "Failed content or ownership must not be advertised as successful date warning");
                    try { tx.commit(null); throw new AssertionError("Invalid stage was published"); }
                    catch (IOException expected) { }
                    check(!Files.exists(testGame.resolve("saves/Fixture")), "No failed tree published");
                }
            }
        } finally {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path p : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(p);
            }
        }
    }
}
