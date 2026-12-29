package gtnhclienttweaks;

import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.merge.ServerList;
import gtnhclienttweaks.scale.Scale;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientTest {
    @Test void halfStepRequiresEnoughPixelsOnBothAxes() {
        assertEquals(2, Scale.maximum(2, 799, 600));
        assertEquals(2, Scale.maximum(2, 800, 599));
        assertEquals(3, Scale.maximum(2, 800, 600));
        assertEquals("2.5x", Scale.label("unused", 3));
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
