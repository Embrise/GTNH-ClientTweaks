package gtnhclienttweaks;

import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.merge.ServerList;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.ConfigStore.Toggle;
import gtnhclienttweaks.config.StorageLayout;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientTest {
    @TempDir Path temp;

    @Test void configReadsDoNotWriteAndEditsPreserveIndependentChoices() throws IOException {
        Path file = temp.resolve(ConfigStore.FILE);
        Path old = Files.createDirectories(file.getParent()).resolve("GTNH-ClientTweaks.properties");
        byte[] original = "configVersion=2\nfractionalGuiScale=true\n".getBytes(StandardCharsets.UTF_8);
        Files.write(old, original);
        assertFalse(ConfigStore.load(file).enabled(Toggle.SCALE_PATCH));
        assertFalse(Files.exists(file));
        ConfigStore.edit(file, value -> value.withHalfBase(3).toggle(Toggle.VERTICAL_SORT));
        ConfigStore.edit(file, value -> value.toggle(Toggle.UPDATES).withLayout(StorageLayout.MIRROR));
        var options = ConfigStore.load(file);
        assertFalse(options.enabled(Toggle.VERTICAL_SORT));
        assertFalse(options.enabled(Toggle.UPDATES));
        assertEquals(StorageLayout.MIRROR, options.layout);
        assertEquals(3, options.halfBase);
        var reset = ConfigStore.edit(file, ConfigStore.Options::resetPreferences);
        assertTrue(reset.enabled(Toggle.VERTICAL_SORT));
        assertEquals(3, reset.halfBase);
        assertEquals(StorageLayout.ADAPTIVE, reset.layout);
        assertArrayEquals(original, Files.readAllBytes(old));
    }

    @Test void unrecognizedPreferencesAreNeverRewritten() throws IOException {
        Path file = temp.resolve("bad.properties");
        for (String invalid : new String[]{"configVersion=2", "scale.half=1.5", "scale.half=0.5",
                "station.enabled=maybe", "station.layout=UNKNOWN", "scale.half=3.0"}) {
            byte[] bytes = invalid.getBytes(StandardCharsets.UTF_8);
            Files.write(file, bytes);
            assertThrows(IOException.class, () -> ConfigStore.load(file));
            assertThrows(IOException.class, () -> ConfigStore.edit(file, value -> value.toggle(Toggle.UPDATES)));
            assertArrayEquals(bytes, Files.readAllBytes(file));
        }
        Properties selected = new Properties();
        selected.setProperty("station.verticalButtons", "FALSE");
        assertEquals(java.util.Collections.singletonMap("station.verticalButtons", "false"), ConfigStore.preferences(selected));
    }

    @Test void truncatedOrOversizedInputFails() {
        for (long size : new long[]{-1, 1, 3, BoundedInput.MAX_BYTES + 1L}) {
            assertThrows(IOException.class, () -> BoundedInput.read(new ByteArrayInputStream(new byte[2]), size));
        }
    }

    @Test void mergingServersTwicePreservesExistingEntries() throws IOException {
        byte[] source = servers("LOCALHOST", "example.org", "example.org");
        MergeResult first = ServerList.mergeServersDat(source, servers("localhost"));
        assertEquals(1, first.addedCount);
        assertEquals(2, ServerList.countServers(first.data));
        MergeResult again = ServerList.mergeServersDat(source, first.data);
        assertFalse(again.changed);
        assertArrayEquals(first.data, again.data);
    }

    @Test void firstImportDeduplicatesLikeAnEmptyDestination() throws IOException {
        byte[] source = servers("LOCALHOST", " localhost ", "example.org");
        MergeResult first = ServerList.mergeServersDat(source, null);
        assertEquals(2, first.addedCount);
        assertArrayEquals(servers("LOCALHOST", "example.org"), first.data);
        assertArrayEquals(ServerList.mergeServersDat(source, servers()).data, first.data);
        assertFalse(ServerList.mergeServersDat(source, first.data).changed);
    }

    private static byte[] servers(String... addresses) throws IOException {
        NbtIo.Compound root = new NbtIo.Compound();
        NbtIo.ListTag servers = new NbtIo.ListTag();
        for (String address : addresses) {
            NbtIo.Compound server = new NbtIo.Compound();
            server.putString("ip", address);
            servers.add(server);
        }
        root.put("servers", servers);
        return NbtIo.writeUncompressed(root);
    }
}
