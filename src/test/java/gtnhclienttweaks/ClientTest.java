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
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClientTest {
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
        assertEquals("Auto", Scale.label("Auto", 0));
        assertEquals("2.5x", Scale.label("unused", 3));
        assertEquals("3x", Scale.label("unused", 4));
        assertEquals("3.5x", Scale.label("unused", 5));
        assertEquals(4, Scale.maximum(3, 1120, 839));
        assertEquals(5, Scale.maximum(3, 1120, 840));
        assertEquals(5, GuiPixels.pixels(2, 10));
        assertEquals(GuiPixels.pixels(7, 10) - GuiPixels.pixels(4, 10), GuiPixels.span(3, 10, 4));
    }

    @Test void stationLayoutKeepsEveryVisibleSlotAtAnIndependentGridPosition() {
        assertNull(Panel.plan(960, 540, 54, 20));
        assertNull(Panel.plan(960, 540, 60, 20));
        for (int count : new int[]{72, 80, 81, 128, 256, 512}) {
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

    @Test void lastScrolledStorageRowStaysInsideThePanelAndClearOfTheSortButtons() {
        int width = 576, height = 320, count = 256, header = 10, slider = 12;
        int guiLeft = (width - 176) / 2, guiTop = (height - 166) / 2;
        for (Panel panel : new Panel[] {Panel.plan(width, height, count, header),
                Panel.choose(width, height, count, header, 170, 170, true, 2)}) {
            assertNotNull(panel);
            assertTrue(panel.scroll);
            int left = width / 2 - panel.centerOffset(), top = guiTop - header - panel.step - 14;
            int firstRow = top + 7 + header;
            int first = panel.capacity + (panel.totalRows - panel.rightRows) * panel.columns;
            assertEquals(panel.rightRows - 1, panel.row(count - 1, first));
            assertEquals(panel.slotX(panel.capacity, panel.capacity), panel.slotX(first, first));
            var buttons = StorageButtons.side(left + panel.width + slider, firstRow, guiLeft, guiTop, width, height);
            assertNotNull(buttons);
            Rectangle track = new Rectangle(left + panel.width - 7, firstRow, slider, panel.rightRows * 18);
            assertFalse(buttons.intersects(track));
            for (int i = first; i < count; i++) {
                Rectangle slot = new Rectangle(left + 7 + panel.slotX(i, first), firstRow + 18 * panel.row(i, first), 18, 18);
                assertTrue(panel.hit(slot, left, top, header, slider));
                assertFalse(track.intersects(slot));
                assertFalse(buttons.intersects(slot));
            }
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
