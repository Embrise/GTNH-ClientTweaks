package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationItem;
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
            new ModCheckRows(null).select(rows, false, () -> fail("No selection change"), calls::incrementAndGet);
            assertEquals(1, rows.size());
            assertEquals("mods:compare", rows.get(0).inspectKey);
            assertNull(rows.get(0).mark);
            ItemList list = new ItemList();
            list.setBounds(0, 300, 10, 28, wide, 310, 600, 10);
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
        MigrationPreview original = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, game, "", "", null);
        MigrationReview review = new MigrationReview(original, () -> {}, System::nanoTime);
        for (MigrationItem item : original.items) if (item.world() != null && !item.selected()) review.choices.toggle(item);
        assertThrows(IllegalStateException.class, () -> review.freeze(false));
        assertNull(review.plan);
        MigrationPreview other = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, game, "", "", null);
        assertFalse(review.acceptComparison(other.compareMods(null)));
        MigrationPreview compared = original.compareMods(null);
        assertTrue(review.acceptComparison(compared));
        assertFalse(review.acceptComparison(compared));
        ItemList list = new ItemList();
        list.setBounds(0, 300, 10, 28, true, 310, 600, 10);
        List<ItemList.Row> rows = new ArrayList<>();
        review.mods.select(rows, false, () -> fail(), () -> fail());
        review.mods.focusResult(list);
        list.clearForInit();
        review.selection.bind(list, rows);
        list.finishInit(38, null);
        assertEquals("mods:summary", list.inspectedRow.inspectKey);
        assertEquals(list.inspectedRow, list.rows.get(list.offset));
        review.freeze(false);
        assertTrue(review.plan.hasWorlds());
        assertTrue(review.plan.belongsTo(compared.items));
        assertFalse(review.plan.belongsTo(original.items));
        var frozen = review.summary();
        assertEquals(1, frozen.worlds);
        assertFalse(review.confirmed());
        assertTrue(review.toggleConfirmation(review.plan, true));
        assertSame(frozen, review.summary());
        assertEquals(MigrationPlan.PendingConfirmation.MOD_RISK, compared.pendingConfirmation(review.plan));
        assertFalse(review.confirmed());
        assertTrue(review.toggleConfirmation(review.plan, false));
        assertTrue(review.confirmed());
        review.clearPlan();
        assertFalse(review.confirmed());
        assertSame(compared, review.preview);
        review.freeze(false);
        assertFalse(review.plan.sourceClosed);
        assertFalse(review.plan.modRiskAccepted);
    }
}
