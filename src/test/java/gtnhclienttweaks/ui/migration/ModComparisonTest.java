package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ModComparisonTest {
    @Test void uncheckedRowRunsOnlyAsASelectionCommand() {
        for (boolean wide : new boolean[]{false, true}) {
            AtomicInteger calls = new AtomicInteger();
            List<ItemList.Row> rows = new ArrayList<>();
            new ModCheckRows(null).select(rows, new MigrationSelection(Mode.INSTANCE, List.of()), () -> fail("No selection change"), calls::incrementAndGet);
            assertEquals(1, rows.size());
            assertEquals("mods:compare", rows.get(0).inspectKey);
            assertNull(rows.get(0).mark);
            ItemList list = new ItemList();
            list.setBounds(0, 300, 10, 28, wide, 310, 600, 10, 200);
            for (boolean readOnly : new boolean[]{true, false}) {
                SelectionView view = new SelectionView(() -> {}, () -> 0L, readOnly);
                view.bind(list, rows);
                list.finishInit(200, null);
                assertTrue(list.handleRowClick(60, list.rowY(0) + 1, 1));
                assertEquals(0, calls.get());
                assertTrue(list.handleRowClick(60, list.rowY(0) + 1, 0));
                assertEquals(readOnly ? 0 : 1, calls.get());
            }
        }
    }

    @Test void onlyACheckForTheActiveSelectionCanUnlockWorldReview(@TempDir Path root) throws Exception {
        Path game = Files.createDirectory(root.resolve("game"));
        Path source = Files.createDirectory(root.resolve("source"));
        NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
        data.putString("LevelName", "Home");
        level.put("Data", data);
        Files.write(Files.createDirectories(source.resolve("saves/Home")).resolve("level.dat"),
            NbtIo.writeUncompressed(level));
        MigrationPreview original = MigrationPreview.read(Mode.INSTANCE, source, game, "", "", null);
        MigrationReview review = new MigrationReview(original, () -> {}, System::nanoTime);
        for (MigrationItem item : original.items) if (item.world() != null && !item.selected()) review.choices.toggle(item);
        assertThrows(IllegalStateException.class, () -> review.freeze());
        assertNull(review.plan);
        MigrationPreview other = MigrationPreview.read(Mode.INSTANCE, source, game, "", "", null);
        assertFalse(review.acceptComparison(other.compareMods(null)));
        MigrationPreview compared = original.compareMods(null);
        assertTrue(review.acceptComparison(compared));
        assertFalse(review.acceptComparison(compared));
        ItemList list = new ItemList();
        list.setBounds(0, 300, 10, 28, true, 310, 600, 10, 200);
        List<ItemList.Row> rows = new ArrayList<>();
        review.mods.select(rows, review.choices, () -> fail(), () -> fail());
        review.mods.focusResult(list);
        list.clearForInit();
        review.selection.bind(list, rows);
        list.finishInit(38, null);
        assertEquals("mods:summary", list.inspectedRow.inspectKey);
        assertEquals(list.inspectedRow, list.rows.get(list.offset));
        review.freeze();
        assertTrue(review.plan.hasWorlds());
        assertTrue(compared.owns(review.plan));
        assertFalse(original.owns(review.plan));
        var frozen = review.summary();
        assertEquals(1, frozen.worlds);
        var initial = review.plan;
        assertEquals(MigrationPlan.Confirmation.SOURCE_CLOSED, initial.pendingConfirmation());
        assertTrue(review.toggleConfirmation(initial, MigrationPlan.Confirmation.SOURCE_CLOSED));
        assertSame(initial.summary, review.plan.summary);
        assertFalse(review.toggleConfirmation(initial, MigrationPlan.Confirmation.MOD_RISK));
        assertSame(frozen, review.summary());
        assertEquals(MigrationPlan.Confirmation.MOD_RISK, review.plan.pendingConfirmation());
        assertTrue(review.toggleConfirmation(review.plan, MigrationPlan.Confirmation.MOD_RISK));
        assertNull(review.pendingConfirmation());
        review.clearPlan();
        assertSame(compared, review.preview);
        review.freeze();
        assertFalse(review.plan.confirmed(MigrationPlan.Confirmation.SOURCE_CLOSED));
        assertFalse(review.plan.confirmed(MigrationPlan.Confirmation.MOD_RISK));
    }
}
