package gtnhclienttweaks.migration.discovery;

import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class KnownClientsTest {
    @Test void selectedSyntheticScopeUsesOneAcceptedSetForRowsAndRememberedPaths(@TempDir Path root) throws IOException {
        Path scope = Files.createDirectory(root.resolve("scope"));
        Path game = Files.createDirectory(root.resolve("current"));
        Path first = fakeClient(scope.resolve("one"));
        Path second = fakeClient(scope.resolve("two"));
        Path foreign = fakeClient(root.resolve("outside"));
        Path server = fakeClient(scope.resolve("server"));
        Files.write(server.resolve("server.properties"), new byte[0]);
        Files.write(server.resolve("eula.txt"), new byte[0]);
        KnownClients.merge(first, Collections.singletonList(foreign), Collections.emptyList());

        InstanceDiscovery.LiveScan live = new InstanceDiscovery.LiveScan(Collections.singleton(first));
        InstanceDiscovery.Result result = InstanceDiscovery.scanSelectedDisks(game,
            Collections.singletonList(scope), null, live);
        var expected = new HashSet<>(Arrays.asList(first, second));
        assertEquals(expected, result.sources.stream().map(source -> source.path).collect(Collectors.toSet()));
        assertEquals(expected, new HashSet<>(KnownClients.load(game).paths));
        assertEquals(2, live.counts().confirmed);
        assertEquals(1, live.counts().added);
        assertEquals(1, live.take(1).size());
        assertEquals(expected, live.sealAndSnapshot().stream().map(source -> source.path).collect(Collectors.toSet()));
        assertFalse(live.record(new DiscoveredSource(foreign, false, "Outside", "", "", "", "", "", "", 0L, 0L)));
        assertTrue(live.take(10).isEmpty());
    }

    @Test void anotherClientCannotReintroduceAnExcludedBackup(@TempDir Path root) throws IOException {
        Path scope = Files.createDirectory(root.resolve("scope"));
        Path normal = fakeClient(scope.resolve("normal"));
        Path backup = fakeClient(Files.createDirectory(scope.resolve("backups")).resolve("copy"));
        Path first = Files.createDirectory(root.resolve("first"));
        var before = InstanceDiscovery.scanSelectedDisks(first, Collections.singletonList(scope), null, null);
        assertEquals(Collections.singletonList(normal), before.sources.stream().map(s -> s.path).collect(Collectors.toList()));

        KnownClients.merge(normal, Collections.singletonList(backup), Collections.emptyList());
        Path game = Files.createDirectory(root.resolve("current"));
        var live = new InstanceDiscovery.LiveScan(Collections.emptyList());
        var phases = new LinkedHashSet<InstanceDiscovery.ScanPhase>();
        var after = InstanceDiscovery.scanSelectedDisks(game, Collections.singletonList(scope),
            progress -> phases.add(progress.phase), live);
        assertEquals(Arrays.asList(InstanceDiscovery.ScanPhase.RECHECK, InstanceDiscovery.ScanPhase.WALK,
            InstanceDiscovery.ScanPhase.SAVE), new ArrayList<>(phases));
        assertEquals(Collections.singletonList(normal), after.sources.stream().map(s -> s.path).collect(Collectors.toList()));
        assertEquals(1, live.counts().confirmed);
        assertEquals(Collections.singletonList(normal), KnownClients.load(game).paths);
        assertEquals(Collections.singletonList(backup), KnownClients.load(normal).paths);

        // Discovery exclusions do not prevent a manual import from the directory picker.
        try (DataSource chosen = DataSource.openResolved(DataSource.resolveSourcePath(backup))) {
            assertEquals(backup, chosen.localRoot());
            assertTrue(chosen.exists("options.txt"));
        }
    }

    @Test void fullScanFindsDeepClientsAndPrunesOnlyAccessibleScopes(@TempDir Path root) throws IOException {
        Path game = Files.createDirectory(root.resolve("current"));
        Path scope = Files.createDirectory(root.resolve("scope"));
        Path deep = fakeClient(Files.createDirectories(scope.resolve("a/b/c/d/e/f/g/h/i")).resolve("client"));
        Path offline = root.resolve("offline");
        Path offlineClient = offline.resolve("other");
        KnownClients.merge(game, Arrays.asList(scope.resolve("missing"), offlineClient), Collections.emptyList());
        var result = InstanceDiscovery.scanSelectedDisks(game, Arrays.asList(scope, offline), null, null);

        assertEquals(1, result.completedDisks);
        assertEquals(1, result.unavailableDisks);
        assertEquals(Collections.singletonList(deep), result.sources.stream().map(s -> s.path).collect(Collectors.toList()));
        assertEquals(Arrays.asList(offlineClient, deep), KnownClients.load(game).paths);
        assertEquals(deep, InstanceSearch.recheck(game, deep).path);
        Files.write(deep.resolve("server.properties"), new byte[0]);
        Files.write(deep.resolve("eula.txt"), new byte[0]);
        assertNull(InstanceSearch.recheck(game, deep));
    }

    private static Path fakeClient(Path folder) throws IOException {
        Files.createDirectory(folder);
        Files.write(folder.resolve("options.txt"), "fov:0.35\n".getBytes(StandardCharsets.UTF_8));
        Path jar = Files.createDirectory(folder.resolve("mods")).resolve("NewHorizonsCoreMod-fixture.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("mcmod.info"));
            zip.write("[{\"modid\":\"dreamcraft\",\"name\":\"GT: New Horizons\"}]".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return folder.toRealPath();
    }
    @Test void explicitScanCanRecoverHintsLostByAnotherWriter(@TempDir Path game) throws IOException {
        Path first = Files.createDirectory(game.resolve("one"));
        Path second = Files.createDirectory(game.resolve("two"));
        assertTrue(KnownClients.load(game).absent);
        assertFalse(Files.exists(ClientTweaksPaths.cache(game)));
        KnownClients.merge(game, Collections.singletonList(first), Collections.emptyList());
        KnownClients.merge(game, Collections.singletonList(second), Collections.emptyList());
        assertEquals(Arrays.asList(first, second), KnownClients.load(game).paths);

        // Simulate another client publishing a cache that contains only its own newly found hint.
        writeCache(game, "[]");
        assertTrue(KnownClients.load(game).writable);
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
