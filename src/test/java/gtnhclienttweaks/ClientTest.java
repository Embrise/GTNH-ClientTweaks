package gtnhclienttweaks;

import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.merge.MergeResult;
import gtnhclienttweaks.migration.merge.ServerList;
import gtnhclienttweaks.scale.Scale;
import gtnhclienttweaks.scale.GuiPixels;
import gtnhclienttweaks.station.Panel;
import gtnhclienttweaks.station.StorageButtons;
import java.awt.Rectangle;
import java.util.HashSet;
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

    @Test void configurationCodecPreservesHistoricalPreferencesAndReadOnlySchemas() throws IOException {
        Path file = temp.resolve("GTNH-ClientTweaks.properties");
        byte[] legacy = ("fractionalGuiScale=TRUE\nstorageLayoutEnabled=false\n"
            + "storageLayout=mirror\nscale=3.5\ncheckUpdates=invalid\n").getBytes(StandardCharsets.UTF_8);
        Files.write(file, legacy);
        var options = ConfigStore.load(file);
        assertTrue(options.enabled(Toggle.SCALE_PATCH));
        assertFalse(options.enabled(Toggle.STATION_PATCH));
        assertTrue(options.enabled(Toggle.UPDATES));
        assertEquals(StorageLayout.MIRROR, options.layout);
        assertEquals(3, options.halfBase);
        try (var backups = Files.newDirectoryStream(temp, "*.upgrade-*.bak")) {
            var it = backups.iterator();
            assertArrayEquals(legacy, Files.readAllBytes(it.next()));
            assertFalse(it.hasNext());
        }
        var changed = ConfigStore.edit(file, current -> current.toggle(Toggle.UPDATES).withLayout(StorageLayout.ORIGINAL));
        assertFalse(changed.enabled(Toggle.UPDATES));
        assertEquals(StorageLayout.ORIGINAL, ConfigStore.load(file).layout);
        var reset = ConfigStore.edit(file, ConfigStore.Options::resetPreferences);
        assertEquals(3, reset.halfBase);
        assertEquals(StorageLayout.ADAPTIVE, reset.layout);
        byte[] future = "configVersion=3\nscale=4.5\nnewKey=preserve\n".getBytes(StandardCharsets.UTF_8);
        Files.write(file, future);
        assertFalse(ConfigStore.load(file).editable());
        assertThrows(IOException.class, () -> ConfigStore.edit(file, current -> current.toggle(Toggle.UPDATES)));
        assertArrayEquals(future, Files.readAllBytes(file));

        Properties explicit = new Properties();
        explicit.load(new ByteArrayInputStream(legacy));
        var transferable = ConfigStore.preferences(explicit);
        assertEquals("true", transferable.get("fractionalGuiScale"));
        assertEquals("MIRROR", transferable.get("storageLayout"));
        assertEquals("3.5", transferable.get("scale"));
        assertFalse(transferable.containsKey("checkUpdates"));
        assertFalse(transferable.containsKey("configVersion"));
    }

    @Test void stationButtonPreferenceSurvivesBetaUpgradeEditsAndMigration() throws IOException {
        Path file = temp.resolve("station.properties");
        String v2 = "configVersion=2\nfractionalGuiScale=false\nstorageLayoutEnabled=true\n"
            + "checkUpdates=true\nstorageLayout=MIRROR\nscale=3.0\n";
        Files.write(file, v2.getBytes(StandardCharsets.UTF_8));
        assertTrue(ConfigStore.load(file).enabled(Toggle.VERTICAL_SORT));
        assertArrayEquals(v2.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(file));

        byte[] beta = (v2 + "verticalStorageButtons=false\n").getBytes(StandardCharsets.UTF_8);
        Files.write(file, beta);
        assertFalse(ConfigStore.load(file).enabled(Toggle.VERTICAL_SORT));
        assertArrayEquals(beta, Files.readAllBytes(file));
        ConfigStore.edit(file, options -> options.toggle(Toggle.UPDATES));
        assertFalse(ConfigStore.load(file).enabled(Toggle.VERTICAL_SORT));
        Properties preferences = new Properties();
        preferences.load(new ByteArrayInputStream(Files.readAllBytes(file)));
        assertEquals("false", ConfigStore.preferences(preferences).get("verticalStorageButtons"));
        assertTrue(ConfigStore.isPreference("verticalStorageButtons"));
        ConfigStore.edit(file, ConfigStore.Options::resetPreferences);
        assertTrue(ConfigStore.load(file).enabled(Toggle.VERTICAL_SORT));
        try (var backups = Files.newDirectoryStream(temp, "*.upgrade-*.bak")) {
            assertFalse(backups.iterator().hasNext());
        }
    }

    @Test void sideButtonsReserveTheirOuterEdgeWithoutCoveringSliderOrPlayer() {
        var side = StorageButtons.side(630, 37, 296, 127, 768, 432);
        assertTrue(side.vertical && side.enabled);
        assertEquals(338, side.x);
        assertEquals(-70, side.y);
        assertTrue(side.intersects(new Rectangle(633, 56, 1, 1)));
        assertFalse(side.intersects(new Rectangle(611, 37, 12, 320)));
        assertNull(StorageButtons.side(765, 37, 296, 127, 768, 432));
        assertNull(StorageButtons.side(296, 127, 296, 127, 768, 432));
        assertNull(StorageButtons.side(630, 413, 296, 127, 768, 432));
    }

    @Test void topButtonsUseHeaderOrTabAndHideWhenNeitherFits() {
        var tab = new StorageButtons(138, 30, 605, 0, 0, 296, 127, 768);
        assertTrue(tab.enabled && !tab.vertical);
        assertEquals(309, tab.x);
        assertEquals(-97, tab.y);
        assertTrue(tab.intersects(new Rectangle(585, 20, 20, 10)));
        assertFalse(tab.intersects(new Rectangle(611, 16, 12, 320)));
        assertFalse(tab.intersects(new Rectangle(138, 37, 467, 18)));
        var header = new StorageButtons(10, 4, 110, 10, 40, 128, 80, 320);
        assertTrue(header.enabled);
        assertFalse(header.intersects(new Rectangle(0, 0, 320, 240)));
        assertFalse(new StorageButtons(10, 4, 110, 10, 81, 128, 80, 320).enabled);
        assertFalse(new StorageButtons(10, 13, 110, 0, 0, 128, 80, 320).enabled);
        assertTrue(new StorageButtons(10, 14, 110, 0, 0, 128, 80, 320).enabled);
    }

    @Test void halfStepRequiresEnoughPixelsOnBothAxes() {
        assertEquals(2, Scale.maximum(2, 799, 600));
        assertEquals(2, Scale.maximum(2, 800, 599));
        assertEquals(3, Scale.maximum(2, 800, 600));
        assertEquals("2.5x", Scale.label("unused", 3));
        assertEquals(5, GuiPixels.pixels(2, 10));
        assertEquals(GuiPixels.pixels(7, 10) - GuiPixels.pixels(4, 10), GuiPixels.span(3, 10, 4));
    }

    @Test void stationLayoutKeepsEveryVisibleSlotAtAnIndependentGridPosition() {
        assertNull(Panel.plan(960, 540, 60, 20));
        for (int count : new int[]{80, 128, 256, 512}) {
            Panel panel = Panel.plan(960, 540, count, 20);
            assertNotNull(panel);
            int visible = Math.min(count, panel.capacity + panel.columns * panel.rightRows);
            var coordinates = new HashSet<String>();
            for (int i = 0; i < visible; i++) {
                assertTrue(coordinates.add(panel.slotX(i, panel.capacity) + "," + panel.row(i, panel.capacity)),
                    "Overlapping slot " + i + "/" + count);
            }
            assertEquals(visible, coordinates.size());
            if (panel.scroll) assertTrue(visible < count);
            else assertEquals(count, visible);
        }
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
