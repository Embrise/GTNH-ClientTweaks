package gtnhclienttweaks.migration.merge;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NeiBookmarksTest {
    @Test void favoritesKeepExistingLinesAndAppendOnlyNewOnes() {
        byte[] source = bytes("shared\nnew\nnew\n");
        var first = NeiBookmarks.mergeNeiFavorites(source, bytes("local\nlocal\nshared\n"));
        assertEquals(1, first.addedCount);
        assertArrayEquals(bytes("local\nlocal\nshared\nnew\n"), first.data);
        var repeat = NeiBookmarks.mergeNeiFavorites(source, first.data);
        assertFalse(repeat.changed);
        assertEquals(0, repeat.addedCount);
        assertArrayEquals(first.data, repeat.data);
    }

    @Test void reimportRecognizesTheWholeRenumberedGroup() {
        byte[] source = bytes("""
            ; {"groups":{"1":{"name":"source"}}}
            {"groupId":1, "item":{"id":7,"count":3}}
            """);
        byte[] local = bytes("""
            ; {"groups":{"1":{"name":"local"}}}
            {"groupId":1,"item":{"id":7,"count":3}}
            """);
        MergeResult first = NeiBookmarks.mergeNeiBookmarks(source, local);
        assertTrue(first.changed);
        assertEquals(1, first.addedCount);
        assertArrayEquals(bytes("""
            ; {"groups":{"1":{"name":"local"},"2":{"name":"source"}}}
            {"groupId":1,"item":{"id":7,"count":3}}
            {"groupId":2,"item":{"id":7,"count":3}}
            """), first.data);
        assertUnchanged(source, first.data);
    }

    @Test void identicalGroupsAreMatchedOneToOneAndFreeIdsStayReserved() {
        byte[] source = bytes("""
            ; {"groups":{"1":{},"2":{},"3":{}}}
            {"groupId":1,"id":7}
            {"groupId":2,"id":7}
            {"groupId":3,"id":7}
            """);
        byte[] local = bytes("""
            ; {"groups":{"1":{},"2":{}}}
            {"groupId":1,"id":8}
            {"groupId":2,"id":7}
            """);
        MergeResult first = NeiBookmarks.mergeNeiBookmarks(source, local);
        assertEquals(2, first.addedCount);
        String result = new String(first.data, StandardCharsets.UTF_8);
        assertTrue(result.contains("{\"groupId\":3,\"id\":7}"), result);
        assertTrue(result.contains("{\"groupId\":4,\"id\":7}"), result);
        assertUnchanged(source, first.data);
    }

    @Test void partialMatchesAndRepeatedEntriesStaySeparateAndOrdered() {
        byte[] source = bytes("""
            ; {"groups":{"1":{}}}
            {"groupId":1,"id":7}
            {"groupId":1,"id":8}
            {"groupId":1,"id":7}
            """);
        byte[] local = bytes("""
            ; {"groups":{"1":{},"2":{}},"local":true}
            {"groupId":1,"id":7}
            {"groupId":1,"id":7}
            {"groupId":1,"id":8}
            {"groupId":2,"id":7}
            {"groupId":2,"id":8}
            """);
        MergeResult first = NeiBookmarks.mergeNeiBookmarks(source, local);
        assertEquals(3, first.addedCount);
        String result = new String(first.data, StandardCharsets.UTF_8);
        assertTrue(result.contains("\"local\":true"), result);
        assertTrue(result.endsWith("""
            {"groupId":1,"id":7}
            {"groupId":1,"id":7}
            {"groupId":1,"id":8}
            {"groupId":2,"id":7}
            {"groupId":2,"id":8}
            {"groupId":3,"id":7}
            {"groupId":3,"id":8}
            {"groupId":3,"id":7}
            """), result);
        assertUnchanged(source, first.data);
    }

    @Test void defaultGroupKeepsLocalSettingsAndUndeclaredGroupsOwnTheirIds() {
        byte[] source = bytes("""
            ; {"groups":{"0":{"mode":1},"1":{}}}
            {"groupId":0,"id":4}
            {"groupId":1,"id":5}
            {"groupId":2,"id":6}
            """);
        byte[] local = bytes("""
            ; {"groups":{"0":{"mode":2},"2":{}}}
            {"groupId":0,"id":4}
            {"groupId":1,"id":5}
            {"groupId":2,"id":6}
            """);
        MergeResult first = NeiBookmarks.mergeNeiBookmarks(source, local);
        assertEquals(2, first.addedCount);
        assertArrayEquals(bytes("""
            ; {"groups":{"0":{"mode":2},"2":{},"3":{}}}
            {"groupId":0,"id":4}
            {"groupId":1,"id":5}
            {"groupId":2,"id":6}
            {"groupId":3,"id":5}
            {"groupId":4,"id":6}
            """), first.data);
        assertUnchanged(source, first.data);
    }

    @Test void multiplePagesOrAmbiguousIdsAreKeptIntact() {
        byte[] source = bytes("""
            ; {"groups":{"1":{}}}
            {"groupId":1,"id":2}
            """);
        for (String local : new String[]{
                "; {\"groups\":{\"1\":{}}}\n{\"groupId\":1,\"groupId\":2,\"id\":7}\n",
                "; {\"groups\":{\"1\":{}}}\n{\"groupId\":1,\"id\":2}\n{\"groupId\":1,\"id\":3}\n; {\"groups\":{}}\n",
                "; {\"groups\":{\"1\":{}}}\n{\"groupId\":1,\"id\":7}\n; {\"groups\":{}}\n{\"id\":8}\n"}) {
            MergeResult first = NeiBookmarks.mergeNeiBookmarks(source, bytes(local));
            assertArrayEquals(bytes(local + new String(source, StandardCharsets.UTF_8)), first.data);
            assertUnchanged(source, first.data);
        }
    }

    @Test void unrecognizedHeaderlessEntriesUseTheirOwnPageOnlyOnce() {
        byte[] source = bytes("opaque\n");
        byte[] local = bytes("; {\"groups\":{\"1\":{}}}\nopaque\n");
        MergeResult first = NeiBookmarks.mergeNeiBookmarks(source, local);
        assertArrayEquals(bytes("; {\"groups\":{\"1\":{}}}\nopaque\n; {\"groups\":{}}\nopaque\n"), first.data);
        assertUnchanged(source, first.data);
    }

    private static void assertUnchanged(byte[] source, byte[] target) {
        MergeResult repeat = NeiBookmarks.mergeNeiBookmarks(source, target);
        assertFalse(repeat.changed, new String(repeat.data, StandardCharsets.UTF_8));
        assertEquals(0, repeat.addedCount);
        assertArrayEquals(target, repeat.data);
    }

    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
}
