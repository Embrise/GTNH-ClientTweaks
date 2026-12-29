package gtnhclienttweaks.migration.discovery;

import gtnhclienttweaks.migration.ClientTweaksPaths;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.AbstractCollection;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class KnownClientsTest {
    @Test void explicitScanCanRecoverHintsLostByAnotherWriter(@TempDir Path game) throws IOException {
        Path first = Files.createDirectory(game.resolve("one"));
        Path second = Files.createDirectory(game.resolve("two"));
        assertTrue(KnownClients.load(game).absent);
        assertFalse(Files.exists(ClientTweaksPaths.cache(game)));
        KnownClients.merge(game, Collections.singletonList(first), Collections.emptyList());
        KnownClients.merge(game, Collections.singletonList(second), Collections.emptyList());
        assertEquals(Arrays.asList(first, second), KnownClients.load(game).paths);

        // Simulate another client publishing a cache that contains only its own newly found hint.
        writeCache(game, "{\"schemaVersion\":1,\"paths\":[]}");
        assertTrue(KnownClients.load(game).paths.isEmpty());
        KnownClients.merge(game, Arrays.asList(first, second), Collections.emptyList());
        assertEquals(Arrays.asList(first, second), KnownClients.load(game).paths);
        KnownClients.prune(game, Collections.singletonList(first));
        assertEquals(Collections.singletonList(second), KnownClients.load(game).paths);
    }

    @Test void pruneNeverRebuildsUnknownCacheButExplicitScanMay(@TempDir Path game) throws IOException {
        Path first = Files.createDirectory(game.resolve("one"));
        KnownClients.merge(game, Collections.singletonList(first), Collections.emptyList());
        String unknown = "{\"schemaVersion\":9,\"paths\":[]}";
        writeCache(game, unknown);
        assertFalse(KnownClients.load(game).writable);
        KnownClients.prune(game, Collections.singletonList(first));
        assertEquals(unknown, cacheText(game));
        KnownClients.merge(game, Collections.singletonList(first), Collections.emptyList());
        assertEquals(Collections.singletonList(first), KnownClients.load(game).paths);
    }

    @Test void pruneDoesNotOverwriteUnknownCachePublishedAfterItStarted(@TempDir Path game) throws IOException {
        Path first = Files.createDirectory(game.resolve("one"));
        KnownClients.merge(game, Collections.singletonList(first), Collections.emptyList());
        String unknown = "{\"schemaVersion\":9,\"paths\":[]}";
        // The caller's set is consulted only after the valid original cache has been loaded.
        // Replace the cache there, reproducing a different writer without timing or production hooks.
        KnownClients.prune(game, new AbstractCollection<Path>() {
            @Override public Iterator<Path> iterator() { return Collections.singleton(first).iterator(); }
            @Override public int size() { return 1; }
            @Override public boolean contains(Object value) {
                try { writeCache(game, unknown); }
                catch (IOException e) { throw new UncheckedIOException(e); }
                return first.equals(value);
            }
        });
        assertEquals(unknown, cacheText(game));
    }

    @Test void invalidPathAndOccupiedCacheSlotAreNeverOverwritten(@TempDir Path game) throws IOException {
        assertThrows(IOException.class,
            () -> KnownClients.merge(game, Collections.singletonList(Paths.get("relative")), Collections.emptyList()));
        assertFalse(Files.exists(ClientTweaksPaths.cache(game)));

        Files.createDirectories(ClientTweaksPaths.cache(game));
        Path occupied = Files.createDirectory(ClientTweaksPaths.knownClients(game));
        Path marker = Files.write(occupied.resolve("unknown.bin"), new byte[]{1, 2, 3});
        assertFalse(KnownClients.load(game).writable);
        assertThrows(IOException.class,
            () -> KnownClients.merge(game, Collections.singletonList(game.resolve("one")), Collections.emptyList()));
        assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(marker));
    }

    private static void writeCache(Path game, String text) throws IOException {
        Files.write(ClientTweaksPaths.knownClients(game), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String cacheText(Path game) throws IOException {
        return new String(Files.readAllBytes(ClientTweaksPaths.knownClients(game)), StandardCharsets.UTF_8);
    }
}
