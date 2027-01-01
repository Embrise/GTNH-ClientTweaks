package gtnhclienttweaks.station;

import gtnhclienttweaks.config.StorageLayout;
import java.awt.Rectangle;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StationTest {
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

    @Test void narrowChestsFitBetweenTheStationAndTheEdge() {
        assertNull(Layout.narrowGrid(420, 300, 54, 10, 122, 12));
        assertNull(Layout.narrowGrid(320, 240, 0, 0, 122, 12));
        Panel.Grid chest = Layout.narrowGrid(400, 300, 54, 10, 122, 12);
        assertEquals(5, chest.columns);
        assertEquals(11, chest.rows);
        assertTrue(chest.y - 14 >= 40);
        assertTrue(Layout.narrowGrid(320, 240, 512, 10, 116, 12).y - 14 >= 60);
        for (int width = 320; width < 420; width++) {
            int side = (width - Layout.CRAFT_WIDTH) / 2;
            for (int slots : new int[]{1, 27, 54, 60, 72, 81, 512}) {
                for (int header : new int[]{0, 10, 20}) {
                    Panel.Grid grid = Layout.narrowGrid(width, 240, slots, header, 122, 12);
                    int slider = grid.end() < slots ? 12 : 0;
                    assertTrue(grid.columns > 0 && grid.rows > 0);
                    assertTrue(grid.width() + Panel.FRAME + slider <= side);
                    assertTrue(grid.y + grid.height() + Panel.FRAME + header <= 240 - 22);
                    assertTrue(grid.rows <= (slots + grid.columns - 1) / grid.columns);
                }
            }
        }
    }

    @Test void onlyAdaptWhenSpaceImprovesWithoutAddingASlider() {
        assertNull(Layout.choose(StorageLayout.SYMMETRIC, 960, 540, 60, 20, 200, 300, false, 2));
        assertNull(Layout.choose(StorageLayout.ADAPTIVE, 960, 540, 200, 20, 60, 200, false, 2));
        assertNull(Layout.choose(StorageLayout.ADAPTIVE, 600, 360, 512, 20, 200, 300, false, 2));
        Panel scroll = Layout.choose(StorageLayout.ADAPTIVE, 600, 360, 512, 20, 200, 300, true, 2);
        assertNotNull(scroll);
        assertTrue(scroll.scroll);
        assertTrue(scroll.lowerWidth < 200);
        assertEquals(4, Layout.compactColumns(640, 360, 72, 0, 140, 340));
        assertEquals(5, Layout.compactColumns(640, 360, 81, 0, 140, 340));
        assertEquals(0, Layout.compactColumns(640, 270, 81, 20, 140, 340));
    }

    @Test void fixedRowsAndScrolledPagesCoverEachSlotExactlyOncePerView() {
        for (StorageLayout mode : new StorageLayout[]{StorageLayout.ADAPTIVE, StorageLayout.SYMMETRIC}) {
            for (int slots : new int[]{61, 72, 80, 81, 128, 200, 256, 512, 1024}) {
                for (int header : new int[]{0, 20}) {
                    for (int width : new int[]{600, 769, 960}) {
                        Panel p = Layout.choose(mode, width, width * 9 / 16, slots, header, 240, 360, true, 2);
                        assertNotNull(p, mode + " " + width + " " + slots);
                        assertEquals(p.scroll, p.right.end() < slots);
                        assertEquals(p.scroll, p.totalRows > p.right.rows);
                        int lastPage = Math.max(0, p.totalRows - p.right.rows);
                        for (int page : new int[]{0, lastPage}) {
                            int first = p.scroll ? p.right.first + page * p.right.columns : 0;
                            int last = Math.min(slots, p.right.end() + page * p.right.columns);
                            if (page == lastPage) assertEquals(slots, last);
                            checkGrid(p, first, last, header);
                        }
                    }
                }
            }
        }
    }

    private static void checkGrid(Panel p, int first, int last, int header) {
        Set<Integer> coordinates = new HashSet<>();
        assertFalse(p.hit(new Rectangle(p.lowerWidth + 88, p.offset + 20, 1, 1), 0, 0, 12));
        for (int i = 0; i < last; i++) {
            if (i >= p.right.first && i < first) continue;
            int x = p.slotX(i, first), y = p.slotY(i, first);
            assertTrue(x >= 0 && x + Panel.CELL <= p.width - Panel.FRAME);
            assertTrue(y >= 0 && y + Panel.CELL <= p.height - Panel.FRAME - header);
            assertTrue(coordinates.add(y * p.width + x), "Overlapping slot " + i);
            assertTrue(p.hit(new Rectangle(x + 7, y + header + 7, 1, 1), 0, 0, 12));
        }
        assertEquals(last - Math.max(0, first - p.right.first), coordinates.size());
    }
}
