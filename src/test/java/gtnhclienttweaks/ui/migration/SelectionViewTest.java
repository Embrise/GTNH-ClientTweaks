package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan.Mode;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.transfer.BackupRestore;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.gui.GuiButton;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class SelectionViewTest {
    @Test void completionUsesTheAppliedChangeAndItsRealUndoDirectory(@TempDir Path root) {
        var imported = new MigrationJobs.Imported(new MigrationReport(0, null, java.util.Map.of(), List.of(), List.of()));
        assertNull(imported.directory());
        assertFalse(imported.restart());
        Path point = root.resolve("selected"), undo = root.resolve("undo");
        var kept = new MigrationJobs.Restored(point, new BackupRestore.Result(0, 0, 1, List.of(), null));
        assertEquals(point, kept.directory());
        assertFalse(kept.restart());
        var applied = new MigrationJobs.Restored(point, new BackupRestore.Result(1, 0, 0, List.of(), undo));
        assertEquals(undo, applied.directory());
        assertTrue(applied.restart());
    }

    @Test void controlsBindToVisiblePageCommandsAndSourceInputUsesItsOwnAction(@TempDir Path game) {
        List<GuiButton> buttons = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        PageControls controls = new PageControls(buttons, new TaskActivity(), calls::incrementAndGet);
        GuiButton active = controls.add(0, 0, 50, "active", true, calls::incrementAndGet);
        GuiButton disabled = controls.add(0, 20, 50, "disabled", false, calls::incrementAndGet);
        assertTrue(controls.activate(active));
        assertFalse(controls.activate(disabled));
        buttons.clear();
        assertFalse(controls.activate(active));
        assertEquals(1, calls.get());

        AtomicReference<Path> chosen = new AtomicReference<>();
        AtomicReference<String> failure = new AtomicReference<>();
        SourceBrowser source = new SourceBrowser(new SourceBrowser.Commands() {
            public void choose(Path path, String label) { chosen.set(path); }
            public void browse() {}
            public void refreshSources() {}
            public void pickDisks() {}
            public void redraw() {}
            public void error(String message) { failure.set(message); }
        });
        source.setInput("\"" + game + "\"");
        source.loadEntered();
        assertEquals(game.toAbsolutePath().normalize(), chosen.get());
        source.setInput(" ");
        source.loadEntered();
        assertNotNull(failure.get());
    }
    @Test void navigationKeepsOnlyTheActivePreviewAndClearsAReviewWhenReturning(@TempDir Path root) throws Exception {
        Path game = Files.createDirectory(root.resolve("game"));
        Files.write(game.resolve("options.txt"), "fov:0.35\nkey_key.forward:42\n".getBytes(StandardCharsets.UTF_8));
        MigrationPreview preview = MigrationPreview.read(Mode.EXPORT, game, game, "", "2.9.3", null);
        MigrationFlow flow = new MigrationFlow(() -> {}, System::nanoTime);
        assertThrows(IllegalStateException.class, () -> flow.navigate(MigrationPage.REVIEW));
        flow.start(HomePage.Task.EXPORT);
        flow.navigate(MigrationPage.HOME); // Cancel while the startup task is still showing Home.
        assertNull(flow.task());
        assertThrows(IllegalArgumentException.class, () -> flow.bindPreview(preview));
        flow.start(HomePage.Task.EXPORT);
        flow.bindPreview(preview);
        flow.navigate(MigrationPage.SELECT);
        MigrationReview review = flow.review();
        review.choices.apply(MigrationSelection.Preset.ALL);
        assertTrue(review.preview.items.stream().anyMatch(MigrationItem::selected));
        review.freeze();
        flow.navigate(MigrationPage.REVIEW);
        var first = review.plan;
        flow.navigate(MigrationPage.SELECT);
        assertSame(review, flow.review());
        assertNull(review.plan);
        assertTrue(review.preview.items.stream().anyMatch(MigrationItem::selected));
        review.freeze();
        assertNotSame(first, review.plan);
        flow.navigate(MigrationPage.REVIEW);
        Path archive = root.resolve("export.zip");
        var completed = new AtomicReference<MigrationJobs.Outcome>();
        MigrationJobs.export(preview, review.plan, game, "Fixture", archive, "", null, "note", completed::set).run(null).run();
        MigrationJobs.Outcome result = completed.get();
        var receipt = assertInstanceOf(MigrationJobs.Exported.class, result).archive();
        assertFalse(result.restart());
        assertEquals(archive.getParent(), result.directory());
        assertEquals(archive, receipt.path);
        assertEquals(Files.size(archive), receipt.fileSize);
        assertEquals("note", receipt.note);
        flow.complete(result);
        flow.navigate(MigrationPage.DONE);
        assertNull(flow.review());
        assertSame(result, flow.outcome());
        assertTrue(flow.exporting());
        flow.navigate(MigrationPage.HOME);
        assertNull(flow.task());
        assertNull(flow.outcome());
    }
    @Test void reviewExpandsAndInspectsWithoutChangingChoices() {
        AtomicInteger actions = new AtomicInteger();
        SelectionView view = new SelectionView(() -> {}, () -> 0L, true);
        ItemList list = list(true);
        ItemList.Row branch = row("group", actions), leaf = row("leaf", actions);
        leaf.mark(true, false);
        branch.children = rows -> rows.add(leaf);
        view.bind(list, Collections.singletonList(branch));
        list.finishInit(200, null);
        list.handleRowClick(299, list.rowY(0) + 1, 0);
        view.bind(list, Collections.singletonList(branch));
        list.finishInit(200, null);
        list.handleRowClick(70, list.rowY(1) + 1, 0);
        list.handleRowClick(70, list.rowY(1) + 1, 1);
        assertSame(leaf, list.inspectedRow);
        assertEquals(0, actions.get());
        list.handleRowClick(299, list.rowY(0) + 1, 0);
        assertSame(branch, list.inspectedRow);
        assertFalse(view.isExpanded(branch));
    }

    @Test void checkboxAndRightClickOnlyChangeEditableSelections() {
        AtomicInteger actions = new AtomicInteger();
        ItemList list = list(true);
        ItemList.Row choice = row("choice", actions).mark(false, false);
        int checkbox = SelectionView.checkboxStart(list) + SelectionView.CHECK_WIDTH / 2;

        SelectionView review = new SelectionView(() -> {}, () -> 0L, true);
        review.bind(list, Collections.singletonList(choice));
        list.finishInit(200, null);
        assertTrue(list.handleRowClick(checkbox, list.rowY(0) + 1, 0));
        assertTrue(list.handleRowClick(70, list.rowY(0) + 1, 1));
        assertEquals(0, actions.get());

        SelectionView selection = new SelectionView(() -> {}, () -> 0L);
        selection.bind(list, Collections.singletonList(choice));
        list.finishInit(200, null);
        assertTrue(list.handleRowClick(checkbox, list.rowY(0) + 1, 0));
        assertEquals(1, actions.get());
        assertTrue(list.handleRowClick(70, list.rowY(0) + 1, 1));
        assertEquals(2, actions.get());
    }

    @Test void sectionsCoverEveryCategoryOnceAndReviewKeepsTheOriginalPackCounts() {
        var seen = java.util.EnumSet.noneOf(Category.class);
        for (MigrationSection section : MigrationSection.values()) {
            for (Category category : section.categories) assertTrue(seen.add(category), category.name());
        }
        assertEquals(java.util.EnumSet.allOf(Category.class), seen);

        var pack = MigrationItem.simple(Category.PACKS, "resourcepacks/test.zip", "Test");
        var order = MigrationItem.packSequence("options.txt", "Order", List.of("test.zip"), List.of(), java.util.Set.of());
        var screenshot = MigrationItem.simple(Category.SHOTS, "screenshots/shot.png", "Shot");
        var items = List.of(pack, order, screenshot);
        items.forEach(MigrationItem::sealObservation);
        var choices = new MigrationSelection(MigrationPlan.Mode.EXPORT, items);
        assertTrue(choices.toggleGroup(List.of(pack, order)));
        List<ItemList.Row> rows = new ArrayList<>();
        SelectionTree.render(choices, rows, true, new ScanCoverage(), () -> {}, item -> fail());
        var extras = rows.stream().filter(row -> row.inspectKey.equals("branch:extras")).findFirst().orElseThrow();
        assertEquals("2/3", extras.rightMeta);
        List<ItemList.Row> folders = new ArrayList<>();
        extras.children.accept(folders);
        assertEquals("2/2", folders.get(0).rightMeta);
        assertEquals(4, folders.size());

        var plan = choices.freeze(null);
        choices.apply(MigrationSelection.Preset.CLEAR);
        rows.clear();
        new ReviewRows(rows).render(plan, true);
        assertEquals(1, rows.size());
        assertEquals(extras.name, rows.get(0).name);
        assertEquals("2/3", rows.get(0).detailCard.selection);
        List<ItemList.Row> selected = new ArrayList<>();
        rows.get(0).children.accept(selected);
        assertEquals(List.of("resourcepacks/test.zip", Category.PACK_ORDER.tag()),
            selected.stream().map(row -> row.name).toList());
    }

    @Test void rowGapsAndEntryButtonUseTheirRealBoundaries() {
        AtomicInteger actions = new AtomicInteger();
        ItemList list = list(false);
        list.interaction = ItemList.Interaction.ENTRY;
        ItemList.Row first = row("first", actions);
        first.framed = true;
        list.rows.add(first);
        list.rows.add(row("second", actions));
        list.finishInit(100, null);
        assertTrue(list.handleRowClick(50, 32, 0));
        assertFalse(list.handleRowClick(50, 33, 0));
        assertFalse(list.handleRowClick(50, 64, 0));
        assertTrue(list.handleRowClick(241, 14, 0));
        assertTrue(list.handleRowClick(242, 14, 0));
        assertEquals(2, actions.get());
        assertTrue(list.fullDetail);
    }

    @Test void instanceScrollUsesPixelsIncludingPartialRows() {
        AtomicInteger actions = new AtomicInteger();
        ItemList list = list(false);
        list.interaction = ItemList.Interaction.INSTANCE;
        for (String key : new String[]{"first", "second"}) {
            ItemList.Row row = row(key, actions);
            row.framed = true;
            row.instanceLines.add(new ItemList.SourceLine(key, row.color, "", 0));
            row.instanceLines.add(new ItemList.SourceLine("path", row.color, "", 0));
            list.rows.add(row);
        }
        list.finishInit(55, null);
        list.scroll(10);
        assertEquals(0, list.rowY(0));
        assertTrue(list.handleRowClick(50, 32, 0));
        assertFalse(list.handleRowClick(50, 33, 0));
        assertTrue(list.handleRowClick(50, 38, 0));
        assertEquals(2, actions.get());
    }

    @Test void compactCardsExcludeTheirGapAndOuterEdge() {
        PageLayout frame = new PageLayout(MigrationPage.DONE, 320, 240, false, false);
        for (int i = 0; i < 2; i++) frame.pageCards.add(new DetailRenderer.DetailCard("", 0xffffff));
        frame.compact(null, new ItemList()); // Empty cards use the existing fixed minimum height.
        int top = frame.panelTop + 48;
        assertTrue(frame.wheel(1, frame.left, top + 27));
        assertFalse(frame.wheel(1, frame.left, top + 28));
        assertTrue(frame.wheel(1, frame.left, top + 36));
        assertFalse(frame.wheel(1, frame.right, top + 36));
    }

    private static ItemList list(boolean wide) {
        ItemList list = new ItemList();
        list.setBounds(0, 300, 10, 28, wide, 310, 600, 10, 200);
        return list;
    }

    private static ItemList.Row row(String key, AtomicInteger actions) {
        ItemList.Row row = new ItemList.Row(key, "", 0xffffff, actions::incrementAndGet);
        row.inspectKey = key;
        row.detailCard = new DetailRenderer.DetailCard(key, 0xffffff);
        return row;
    }
}
