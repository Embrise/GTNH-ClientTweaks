package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.lang.reflect.Field;
import java.nio.file.Paths;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Mouse;
import static gtnhclienttweaks.ui.VerifyClientUi.*;

public final class VerifyMigrationScreen {
    private static long clickClock;
    private static void finishSingleClick(MigrationScreen screen) {
        clickClock += SelectionView.DOUBLE_CLICK_NANOS + 1;
        screen.func_73876_c();
    }
    private static void singleClick(MigrationScreen screen, int x, int y) {
        clickClock += SelectionView.DOUBLE_CLICK_NANOS + 1;
        screen.func_73864_a(x, y, 0);
        finishSingleClick(screen);
    }
    public static void checkScanErrors(MigrationPreview preview, boolean mixed) {

        List<ItemList.Row> rows = new java.util.ArrayList<>();
        Runnable render = () -> {
            rows.clear();
            SelectionTree.render(new MigrationSelection(preview.items), rows, false, preview.coverage, () -> {}, i -> {});
        };
        render.run();
        for (String group : new String[]{"singleplayer", "multiplayer"}) {
            String label = L10n.tr("gtnhclienttweaks.migration.group." + group);
            ItemList.Row row = rows.stream().filter(r -> r.name.contains(label)).findFirst().get();
            if (row.descColor != UiChrome.ACCENT_GOLD || row.detailCard == null
                    || (row.click != null) != mixed || (row.children != null) != mixed)
                throw new AssertionError("Only usable groups should be selectable, with visible error details");
            if (!mixed) continue;
            rows.clear();
            row.children.accept(rows);
            if ("multiplayer".equals(group)) {
                ItemList.Row maps = rows.stream().filter(r -> "branch:online:JM_MP".equals(r.inspectKey)).findFirst().get();
                rows.clear();
                maps.children.accept(rows);
            }
            String path = "multiplayer".equals(group) ? "journeymap/data/mp/Example/waypoints/bad.json" : "saves/Broken";
            if (rows.stream().filter(r -> r.name.equals(path) && r.click == null && r.children == null
                    && r.descColor == UiChrome.ACCENT_GOLD).count() != 1)
                throw new AssertionError("Show each failed path once beside valid data");
            render.run();
        }
    }

    public static void checkExportRoot(java.nio.file.Path game) throws Exception {
        ExportForm form = new ExportForm();
        java.nio.file.Path existing = java.nio.file.Files.createFile(game.resolve("keep.zip"));
        java.nio.file.Path picked = game.resolve("keep.zip.zip");
        form.applyPicked(picked, null);
        if (!picked.equals(form.resolveDestination(msg -> { throw new AssertionError(msg); }))
                || form.approvedOverwrite != null) throw new AssertionError("Dialog target changed");
        form.applyPicked(game.resolve("keep"), null);
        if (form.approvedOverwrite != null || !existing.equals(form.resolveDestination(msg -> {}))
                || gtnhclienttweaks.migration.transfer.ExportDestination.validatePicked(existing, null) == null)
            throw new AssertionError("Appending zip cannot grant overwrite; worker refuses conflict");
        form.applyPicked(existing, gtnhclienttweaks.migration.transfer.ExportDestination.approvedReplacement(existing, existing));
        if (!existing.equals(form.approvedOverwrite)) throw new AssertionError("Exact overwrite target lost");
        java.nio.file.Files.delete(existing);
        java.nio.file.Path options = game.resolve("options.txt");
        java.nio.file.Files.write(options, "soundCategory_music:0.5".getBytes("UTF-8"));
        MigrationPreview before = MigrationPreview.read(MigrationPreview.Mode.EXPORT, game, game, "", "", message -> {});
        for (MigrationItem item : before.items) item.choose(true);
        try (gtnhclienttweaks.migration.source.DataSource src = gtnhclienttweaks.migration.source.DataSource.openResolved(game)) {
            before.verify(src, game, "", message -> {});
            java.nio.file.Files.write(options, "soundCategory_music:0.6".getBytes("UTF-8"));
            try {
                before.verify(src, game, "", message -> {});
                throw new AssertionError("Changed settings must invalidate preview");
            } catch (java.io.IOException expected) {
                if (!expected.getMessage().equals(L10n.tr("gtnhclienttweaks.migration.err.stale"))) throw expected;
            }
        }
        java.nio.file.Files.delete(options);
        java.nio.file.Path driftRoot = java.nio.file.Files.createTempDirectory("preview-verify");
        try {
            java.nio.file.Path srcDir = java.nio.file.Files.createDirectories(driftRoot.resolve("src"));
            java.nio.file.Path dstDir = java.nio.file.Files.createDirectories(driftRoot.resolve("dst"));
            java.nio.file.Files.createDirectories(srcDir.resolve("mods"));
            java.nio.file.Files.createDirectories(dstDir.resolve("mods"));
            java.nio.file.Files.write(srcDir.resolve("options.txt"), "soundCategory_music:0.4\n".getBytes("UTF-8"));
            java.nio.file.Files.write(dstDir.resolve("options.txt"), "soundCategory_music:0.8\n".getBytes("UTF-8"));
            java.nio.file.Path jarPath = srcDir.resolve("mods/extra.jar");
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(jarPath))) {
                zos.putNextEntry(new java.util.zip.ZipEntry("mcmod.info"));
                zos.write("[{\"modid\":\"ExtraA\",\"version\":\"1.0\"}]".getBytes("UTF-8"));
            }
            java.nio.file.Path worldDir = java.nio.file.Files.createDirectories(srcDir.resolve("saves/W"));
            gtnhclienttweaks.codec.NbtIo.Compound rootTag = new gtnhclienttweaks.codec.NbtIo.Compound();
            gtnhclienttweaks.codec.NbtIo.Compound dataTag = new gtnhclienttweaks.codec.NbtIo.Compound();
            dataTag.putString("LevelName", "VerifyWorld");
            dataTag.putLong("LastPlayed", 1000L);
            rootTag.put("Data", dataTag);
            java.nio.file.Files.write(worldDir.resolve("level.dat"), gtnhclienttweaks.codec.NbtIo.writeCompressed(rootTag));

            java.nio.file.Files.write(srcDir.resolve("options.txt"), "soundCategory_music:0.8\nkey_key.jump:1\n".getBytes("UTF-8"));
            java.nio.file.Files.write(dstDir.resolve("options.txt"), "soundCategory_music:0.8\nkey_key.jump:2\n".getBytes("UTF-8"));
            MigrationPreview mixed = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, srcDir, dstDir, "", "", m -> {});
            gtnhclienttweaks.migration.model.MigrationPlan.apply(mixed.items, gtnhclienttweaks.migration.model.MigrationPlan.Preset.ALL);
            if (mixed.items.stream().anyMatch(i -> i.category == MigrationItem.Category.GAME)
                    || mixed.items.stream().noneMatch(i -> i.category == MigrationItem.Category.KEYS && i.selected()))
                throw new AssertionError("Select All must exclude unchanged settings sharing options.txt");

            List<ItemList.Row> rows = new java.util.ArrayList<>();
            SelectionTree.render(new MigrationSelection(mixed.items), rows, false, mixed.coverage, () -> {}, i -> {});
            if (!"1/1".equals(rows.get(0).rightMeta)) throw new AssertionError("Count only applicable settings");
            java.util.function.Consumer<List<ItemList.Row>> games = rows.get(0).children;
            rows.clear();
            games.accept(rows);
            ItemList.Row same = rows.get(0);
            if (same.click != null || same.children != null || same.color != UiChrome.TEXT_MUTED
                    || !same.description.equals(L10n.tr("gtnhclienttweaks.migration.scope.SAME"))
                    || rows.stream().filter(r -> r.name.contains(MigrationItem.Category.GAME.tag())).count() != 1)
                throw new AssertionError("Show unchanged game settings once, in place and disabled");
            java.nio.file.Files.write(srcDir.resolve("options.txt"), "soundCategory_music:0.4\n".getBytes("UTF-8"));
            java.nio.file.Files.write(dstDir.resolve("options.txt"), "soundCategory_music:0.8\n".getBytes("UTF-8"));

            // A broken secondary file must neither hide a valid change nor disappear from the inspection.
            java.nio.file.Path broken = java.nio.file.Files.createDirectories(srcDir.resolve("config"))
                .resolve("angelica-options.json");
            java.nio.file.Files.write(broken, "{".getBytes("UTF-8"));
            MigrationPreview partial = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, srcDir, dstDir, "", "", m -> {});
            rows.clear();
            SelectionTree.render(new MigrationSelection(partial.items), rows, false, partial.coverage, () -> {}, i -> {});
            if (rows.get(0).detailCard.entries.stream()
                    .filter(e -> e.value.equals("config/angelica-options.json")).count() != 1)
                throw new AssertionError("A parent must display each scan error exactly once");
            games = rows.get(0).children;
            rows.clear();
            games.accept(rows);
            if (partial.items.stream().noneMatch(i -> i.category == MigrationItem.Category.GAME)
                    || rows.stream().noneMatch(r -> r.name.equals("config/angelica-options.json")
                        && r.click == null && r.children == null
                        && r.description.equals(L10n.tr("gtnhclienttweaks.migration.scope.PARSE"))))
                throw new AssertionError("Keep partial scan errors next to usable settings");
            java.nio.file.Files.delete(broken);

            // 1. Target settings drift invalidates import preview
            MigrationPreview imp = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, srcDir, dstDir, "", "", m -> {});
            for (MigrationItem it : imp.items) it.choose(it.category == MigrationItem.Category.GAME);
            try (gtnhclienttweaks.migration.source.DataSource ds = gtnhclienttweaks.migration.source.DataSource.openResolved(srcDir)) {
                imp.verify(ds, dstDir, "", m -> {});
                java.nio.file.Files.write(dstDir.resolve("options.txt"), "soundCategory_music:0.9\n".getBytes("UTF-8"));
                try {
                    imp.verify(ds, dstDir, "", m -> {});
                    throw new AssertionError("Changed target settings must invalidate import preview");
                } catch (java.io.IOException expected) {
                    if (!expected.getMessage().equals(L10n.tr("gtnhclienttweaks.migration.err.stale"))) throw expected;
                }
            }

            // 2. Deleted source settings file throws stale error
            MigrationPreview delPreview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, srcDir, dstDir, "", "", m -> {});
            for (MigrationItem it : delPreview.items) it.choose(it.category == MigrationItem.Category.GAME);
            java.nio.file.Files.delete(srcDir.resolve("options.txt"));
            try (gtnhclienttweaks.migration.source.DataSource ds = gtnhclienttweaks.migration.source.DataSource.openResolved(srcDir)) {
                try {
                    delPreview.verify(ds, dstDir, "", m -> {});
                    throw new AssertionError("Deleted source settings must invalidate import preview");
                } catch (java.io.IOException expected) {
                    if (!expected.getMessage().equals(L10n.tr("gtnhclienttweaks.migration.err.stale"))) throw expected;
                }
            }

            // 3. Target mods change invalidates world import preview
            MigrationPreview worldImp = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, srcDir, dstDir, "", "", m -> {});
            for (MigrationItem it : worldImp.items) it.choose(it.category == MigrationItem.Category.WORLD);
            try (gtnhclienttweaks.migration.source.DataSource ds = gtnhclienttweaks.migration.source.DataSource.openResolved(srcDir)) {
                worldImp.verify(ds, dstDir, "", m -> {});
                java.nio.file.Path addedJar = dstDir.resolve("mods/extra.jar");
                try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(addedJar))) {
                    zos.putNextEntry(new java.util.zip.ZipEntry("mcmod.info"));
                    zos.write("[{\"modid\":\"ExtraA\",\"version\":\"1.0\"}]".getBytes("UTF-8"));
                }
                try {
                    worldImp.verify(ds, dstDir, "", m -> {});
                    throw new AssertionError("Changed mods must invalidate world import preview");
                } catch (java.io.IOException expected) {
                    if (!expected.getMessage().equals(L10n.tr("gtnhclienttweaks.migration.err.stale"))) throw expected;
                }
            }

            // 4. Complete SELECT ordering check across both languages
            checkFullSelectOrdering();
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(driftRoot)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try { java.nio.file.Files.deleteIfExists(p); } catch (java.io.IOException ignored) {}
                });
            }
        }
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.EXPORT, game, game, "", "", message -> {});
        if (!game.equals(preview.source.path) || preview.mods != null)
            throw new AssertionError("Export preview must use the running game directory without comparing mods");
    }

    public static void checkReopenedInstance(java.nio.file.Path game, java.nio.file.Path path) throws Exception {
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, path.getParent(),
            game, "", "GTNH 2.9.3", message -> {});
        if (!preview.source.path.equals(path) || !"Renamed".equals(preview.source.sourceInstance)
                || !preview.source.displayName.equals("Renamed") || preview.mods == null)
            throw new AssertionError("Reopened instance must supply fresh metadata and mod comparison");
    }

    public static void checkIncomplete(gtnhclienttweaks.migration.pack.ModCheck result) {
        ModCheckRows rows = new ModCheckRows(result);
        if (!result.incomplete || !modPending(worldPlan(true), rows) || modPending(worldPlan(false), rows))
            throw new AssertionError("Incomplete inventory must gate world import");
    }

    private static void checkFullSelectOrdering() throws Exception {
        java.util.List<MigrationItem> all = new java.util.ArrayList<>();
        all.add(MigrationItem.simple(MigrationItem.Category.GAME, "options.txt", "game"));
        all.add(MigrationItem.simple(MigrationItem.Category.SERVERS_DAT, "example.com", "server"));
        all.add(MigrationItem.simple(MigrationItem.Category.WORLD, "W", "World"));
        all.add(MigrationItem.customCfg("config/GregTech/Pollution.cfg", "GregTech/Pollution.cfg", "1 modified"));
        all.add(MigrationItem.simple(MigrationItem.Category.SHOTS, "screenshots/a.png", "shot"));
        MigrationItem risky = MigrationItem.simple(MigrationItem.Category.TC_NODES, "nodes", "risk");
        risky.assessRisk(MigrationItem.Risk.NEI_CONFLICT);
        all.add(risky);

        String previousLang = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                MigrationScreen screen = new MigrationScreen(null, () -> clickClock);
                screen.field_146294_l = 1280;
                screen.field_146295_m = 720;
                field("instance").set(screen, "test");
                ModCheck comparison;
                // Attach an unavailable ModCheck so modRows emits a visible notice row at the bottom.
                gtnhclienttweaks.migration.source.DataSource zipMissing = null;
                java.nio.file.Path tmpZip = java.nio.file.Files.createTempFile("order-mods", ".zip");
                try {
                    try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(tmpZip))) {
                        zos.putNextEntry(new java.util.zip.ZipEntry(gtnhclienttweaks.migration.source.SourceInfo.MANIFEST_ENTRY));
                        zos.write("{\"formatVersion\":1,\"items\":[]}".getBytes("UTF-8"));
                    }
                    zipMissing = gtnhclienttweaks.migration.source.DataSource.openResolved(tmpZip);
                    comparison = ModCheck.compare(zipMissing, tmpZip, tmpZip.getParent(), "");
                    ModCheckRows view = new ModCheckRows(comparison);
                    if (!modPending(worldPlan(true), view) || modPending(worldPlan(false), view))
                        throw new AssertionError("Missing manifest must gate only world imports");
                } finally {
                    if (zipMissing != null) zipMissing.close();
                    java.nio.file.Files.deleteIfExists(tmpZip);
                }
                bindFixture(screen, HomePage.Task.INSTANCE, all, fixtureSource(), comparison);
                List<ItemList.Row> r = screen.list.rows;
                String[] expected = {
                    L10n.tr("gtnhclienttweaks.migration.group.personal"),
                    L10n.tr("gtnhclienttweaks.migration.group.customCfg"),
                    L10n.tr("gtnhclienttweaks.migration.group.singleplayer"),
                    L10n.tr("gtnhclienttweaks.migration.group.multiplayer"),
                    L10n.tr("gtnhclienttweaks.migration.group.extras"),
                    L10n.tr("gtnhclienttweaks.mods.unavailable"),
                    L10n.tr("gtnhclienttweaks.migration.group.modPrefs")
                };
                if (r.size() != expected.length) throw new AssertionError("No separate manual group");
                int last = r.size() - 1;
                int y = screen.list.rowY(last);
                if (!r.get(last).inactive || screen.list.rowY(last + 1) - y != 17
                        || y - screen.list.rowY(last - 1) != 28)
                    throw new AssertionError("Inactive root sinks below mod information and keeps compact height");
                int x = screen.list.left + 8;
                screen.func_73864_a(x, y, 0);
                if (screen.list.inspectedRow != r.get(last) || screen.list.handleRowClick(x, y + 15, 0))
                    throw new AssertionError("Hit testing must stop at the bottom of the compact row");
                screen.func_73864_a(x, y - 3, 0);
                if (screen.list.inspectedRow != r.get(last - 1))
                    throw new AssertionError("Last pixel before the gap belongs to the preceding row");
                int prev = -1;
                for (String needle : expected) {
                    int found = -1;
                    for (int i = 0; i < r.size(); i++) {
                        if (r.get(i).name.contains(needle)) { found = i; break; }
                    }
                    if (found <= prev) {
                        throw new AssertionError("SELECT group order broken in " + lang + " at '" + needle + "' (found=" + found + ", prev=" + prev + ")");
                    }
                    prev = found;
                }
            }
        } finally {
            I18n.setLanguage(previousLang);
        }
    }

    public static void checkClearMods(ModCheck result) {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"zh_CN", "en_US"}) {
                I18n.setLanguage(lang);
                ModCheckRows view = new ModCheckRows(result);
                ItemList list = new ItemList();
                view.select(list.rows, false, () -> {});
                ItemList.Row row = list.rows.get(0);
                DetailRenderer.DetailCard card = row.detailCard;
                if (!row.description.equals(L10n.tr("gtnhclienttweaks.mods.readOnly"))
                        || !L10n.tr("gtnhclienttweaks.mods.noDifferences").equals(card.selection)
                        || card.headingColor != UiChrome.ACCENT_GREEN || card.entries.size() != 1
                        || card.entries.get(0).dividerBefore || card.entries.get(0).color != UiChrome.TEXT_SUB)
                    throw new AssertionError("Clean mod comparison should have one header and no warning");
                FontRenderer font = new FontRenderer();
                list.right = 400;
                new SelectionView(() -> {}).draw(list, font, row, 0, 26, false, 0);
                if (font.positions.get(row.name)[0] != SelectionView.TITLE_INSET
                        || font.positions.get(row.description)[0] != SelectionView.TITLE_INSET)
                    throw new AssertionError("Read-only description should align with its title");
                DetailRenderer.drawDetailPanel(font, card, 0, 0, 278, 160, "Details", "");
                if (!font.drawn.contains(card.heading) || !font.drawn.contains(card.selection) || card.maxScroll != 0)
                    throw new AssertionError("Mod result must fit the side panel in " + lang);
            }
        } finally {
            I18n.setLanguage(previous);
        }
    }

    public static void checkMods(gtnhclienttweaks.migration.pack.ModCheck result) {
        ModCheckRows view = new ModCheckRows(result);
        List<ItemList.Row> rows = new java.util.ArrayList<>();
        MigrationPlan[] plan = {worldPlan(true)};
        view.review(rows, false, plan[0]);
        if (!modPending(plan[0], view)) throw new AssertionError("Missing mod warning");
        if (modPending(worldPlan(false), view)) throw new AssertionError("Non-world import must not block");
        if (rows.get(0).color != UiChrome.ACCENT_GOLD || rows.get(0).mark != null || rows.get(0).click != null)
            throw new AssertionError("Risk facts must be readable, never a tree permission control");
        plan[0] = plan[0].withConfirmations(false, true);
        if (modPending(plan[0], view)) throw new AssertionError("Explicit world confirmation");
        rows.clear();
        view.review(rows, false, plan[0]);
        if (rows.get(0).mark != null || rows.get(0).click != null || rows.get(0).detailCard.isEmpty())
            throw new AssertionError("Risk facts remain available after permission");
        plan[0] = worldPlan(true);
        rows.clear();
        view.select(rows, false, () -> {});
        ItemList.Row summary = rows.get(0);
        if (summary.children == null || summary.mark != null || summary.detailCard == null || summary.detailCard.isEmpty())
            throw new AssertionError("Mod comparison needs details and navigation, not a checkbox");
        rows.clear();
        summary.children.accept(rows);
        if (rows.size() != result.differences.stream().filter(d -> d.state != ModCheck.State.SAME).count()
                + (result.differences.stream().anyMatch(d -> d.state == ModCheck.State.SAME) ? 1 : 0)
                || !modPending(plan[0], view) || rows.stream().anyMatch(r -> r.mark != null || r.depth != 0))
            throw new AssertionError("Read-only flat mod list");
        rows.clear();
        view.select(rows, true, () -> {});
        if (view.include) throw new AssertionError("Inventory must be opt-in");
        rows.get(0).click.run();
        if (!view.include) throw new AssertionError("Inventory sharing");
    }

    public static void checkModsNotices(gtnhclienttweaks.migration.pack.ModCheck result) {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"zh_CN", "en_US"}) {
                I18n.setLanguage(lang);
                ModCheckRows view = new ModCheckRows(result);
                List<ItemList.Row> rows = new java.util.ArrayList<>();
                view.select(rows, false, () -> {});
                boolean sawUnknown = false, sawIncomplete = false;
                for (ItemList.Row r : rows) {
                    if (r.name.equals(L10n.tr("gtnhclienttweaks.mods.unknownPack"))) sawUnknown = true;
                    if (r.name.equals(L10n.tr("gtnhclienttweaks.mods.incomplete"))) sawIncomplete = true;
                    if (r.name.contains("gtnhclienttweaks.") || r.description.contains("gtnhclienttweaks.")) {
                        throw new AssertionError("Untranslated mod notice in " + lang);
                    }
                }
                long uncertain = result.differences.stream().filter(d -> d.state == ModCheck.State.UNKNOWN).count();
                int changes = (int) result.differences.stream()
                    .filter(d -> d.state != ModCheck.State.UNKNOWN && d.state != ModCheck.State.SAME).count();
                ItemList.Row summary = rows.stream().filter(r -> "mods:summary".equals(r.inspectKey)).findFirst().get();
                if (!summary.description.equals(L10n.tr("gtnhclienttweaks.mods.uncertainCount", uncertain))
                        || !summary.name.equals(ModCheckRows.summary(changes, 0, true)))
                    throw new AssertionError("Unverified entries must not inflate the difference count");
                if (!sawUnknown || !sawIncomplete) {
                    throw new AssertionError("Both unknownPack and incomplete notices must appear in " + lang);
                }
                rows.clear();
                MigrationPlan[] plan = {worldPlan(true)};
                view.review(rows, false, plan[0]);
                ItemList.Row risk = rows.stream().filter(r -> "review:modRisk".equals(r.inspectKey)).findFirst().get();
                if (rows.stream().anyMatch(r -> r.mark != null || r.click != null) || !modPending(plan[0], view)
                        || !risk.description.equals(L10n.tr("gtnhclienttweaks.mods.riskCounts", result.missing, result.unconfirmed))
                        || risk.detailCard.entries.stream().noneMatch(e -> e.value.equals(L10n.tr("gtnhclienttweaks.mods.incomplete"))))
                    throw new AssertionError("Mixed inventory risks remain explained together, without a tree authorization");
                plan[0] = plan[0].withConfirmations(false, true);
                if (modPending(plan[0], view)) throw new AssertionError("Explicit risk confirmation must unlock review");
            }
        } finally {
            I18n.setLanguage(previous);
        }
    }

    public static void checkUnconfirmedWorldGate(gtnhclienttweaks.migration.pack.ModCheck result) {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"zh_CN", "en_US"}) {
                I18n.setLanguage(lang);
                ModCheckRows view = new ModCheckRows(result);
                if (!modPending(worldPlan(true), view)) {
                    throw new AssertionError("Unconfirmed-only mod scan must still gate world import");
                }
                List<ItemList.Row> rows = new java.util.ArrayList<>();
                view.select(rows, false, () -> {});
                long unknown = result.differences.stream().filter(d -> d.state == ModCheck.State.UNKNOWN).count();
                if (rows.stream().noneMatch(r -> r.name.equals(L10n.tr("gtnhclienttweaks.mods.uncertainOnly", unknown))))
                    throw new AssertionError("An uncertain scan is neither a mismatch nor a clean result");
                rows.clear();
                MigrationPlan[] plan = {worldPlan(true)};
                view.review(rows, false, plan[0]);
                if (rows.size() != 1 || !rows.get(0).description.equals(L10n.tr("gtnhclienttweaks.mods.riskCounts", 0, 1))
                        || rows.get(0).color != UiChrome.ACCENT_GOLD || rows.get(0).click != null || rows.get(0).mark != null) {
                    throw new AssertionError("Expected read-only unconfirmed world risk facts in " + lang);
                }
                plan[0] = plan[0].withConfirmations(false, true);
                if (modPending(plan[0], view)) {
                    throw new AssertionError("Accepting unconfirmed risk must unblock world import");
                }
            }
        } finally {
            I18n.setLanguage(previous);
        }
    }

    public static void checkPreferenceDetails(MigrationItem game) {
        MigrationItem keys = MigrationItem.simple(MigrationItem.Category.KEYS, "options.txt", "keys");
        keys.optionsBytes = game.optionsBytes;
        keys.bytes = keys.optionsBytes + 20;
        if (DetailContent.selectedBytes(java.util.Arrays.asList(game, keys), false) != game.bytes + 20)
            throw new AssertionError("Only options.txt is shared across categories");
        MigrationScreen screen = new MigrationScreen(null, () -> clickClock);
        String path = "config/lwjgl3ify.cfg";
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(path, 0xffffff);
        DetailContent.addSettings(card, new MigrationSelection(java.util.Collections.singletonList(game)), game, path, false, () -> {});
        FontRenderer font = screen.field_146289_q;
        DetailRenderer.drawDetailPanel(font, card, 0, 0, 260, 74, "Details", "");
        String first = String.join("", font.drawn);
        if (!first.contains("lwjgl3ify.cfg") || first.contains("HRTF") || card.maxScroll <= 0 || !card.scroll(-120)
                || card.entries.stream().filter(e -> e.toggle != null).count() != 2
                || card.entries.stream().anyMatch(e -> e.isPath))
            throw new AssertionError("Only this file's changed options belong in the detail panel: " + first);
        card.drag(74);
        font.lines.clear();
        DetailRenderer.drawDetailPanel(font, card, 0, 0, 260, 74, "Details", "");
        if (card.scrollY != card.maxScroll || !String.join("", font.drawn).contains("lwjgl3ify.cfg"))
            throw new AssertionError("File heading must remain visible");
        DetailRenderer.DetailCard compact = new DetailRenderer.DetailCard("Game", 0xffffff);
        compact.selection = "1 / 1";
        String previous = I18n.getLanguage();
        try {
            I18n.setLanguage("zh_CN");
            I18n.override("jm.common.show_grid", "区块网格");
            I18n.override("jm.minimap.show_time", "Show Time");
            if (!"区块网格".equals(PreferenceNames.resolve("showGrid"))
                    || !"显示游戏时间".equals(PreferenceNames.resolve("showTime"))
                    || !"地图缩放等级".equals(PreferenceNames.resolve("zoomLevel"))
                    || !"显示配方选项面板".equals(PreferenceNames.resolve("inventory.guirecipe.recipeOptions")))
                throw new AssertionError("Preference translations");
            I18n.override("jm.common.show_grid", null);
            if (!"显示网格".equals(PreferenceNames.resolve("showGrid"))) throw new AssertionError("Grid fallback");
            I18n.setLanguage("en_US");
            if (!"Show Grid".equals(PreferenceNames.resolve("showGrid"))) throw new AssertionError("Grid locale");
        } finally {
            I18n.setLanguage("zh_CN");
            I18n.override("jm.common.show_grid", null);
            I18n.override("jm.minimap.show_time", null);
            I18n.setLanguage(previous);
        }
        String scale = PreferenceNames.resolve("fractionalGuiScale");
        if (!scale.equals(L10n.tr("gtnhclienttweaks.settings.scalePatch"))) throw new AssertionError(scale);
        compact.addChange(scale, "fractionalGuiScale", new SettingChange("Off", "On")).selectable(true, () -> {});
        screen.field_146289_q.lines.clear();
        GuiScreen.rectangles = new java.util.ArrayList<>();
        try {
            DetailRenderer.drawDetailPanel(screen.field_146289_q, compact, 0, 0, 278, 260, "Details", "");
            if (!String.join("", font.drawn).contains(scale) || font.drawn.contains("fractionalGuiScale")
                    || !String.join("", font.drawn).contains("Off") || !font.drawn.contains("On")
                    || compact.maxScroll != 0 || VerifyCompareTable.buttons().size() != 1)
                throw new AssertionError("One reversible button and complete projected value expected: " + font.drawn);
        } finally {
            GuiScreen.rectangles = null;
        }
        try {
            for (String lang : new String[]{"zh_CN", "en_US"}) {
                I18n.setLanguage(lang);
                checkChangeTable();
                checkPreferenceOverview();
            }
        } finally {
            I18n.setLanguage(previous);
        }
        for (int i = 0; i < 20; i++) card.addText("Extra " + i, 0xffffff);
        DetailRenderer.drawDetailPanel(font, card, 10, 30, 310, 200, "Details", "");
        if (card.maxScroll == 0 || !card.scroll(120)) throw new AssertionError("Narrow detail overflow");
    }

    private static ItemList.Row row(MigrationScreen screen, String key) {
        return screen.list.rows.stream().filter(r -> key.equals(r.inspectKey)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing row key " + key));
    }

    private static void rowInput(MigrationScreen screen, String key, int button, boolean blankArrow) {
        ItemList list = screen.list;
        ItemList.Row row = row(screen, key);
        int index = list.rows.indexOf(row);
        if (index < list.offset || index >= list.offset + list.capacity) list.scroll(index);
        if (index < list.offset || index >= list.offset + list.capacity)
            throw new AssertionError("Input target is not visible: " + key);
        screen.func_73864_a(blankArrow ? list.right - 1 : list.rowLeft(row) + SelectionView.TITLE_INSET,
            list.rowY(index) + 5, button);
    }

    private static void doubleInput(MigrationScreen screen, String key, boolean emptyArrow) {
        clickClock += SelectionView.DOUBLE_CLICK_NANOS + 1;
        rowInput(screen, key, 0, emptyArrow);
        clickClock += 40_000_000L;
        rowInput(screen, key, 0, emptyArrow);
        finishSingleClick(screen);
    }

    private static void fillFile(MigrationItem item, String path, int count, String keyPrefix) {
        item.files.add(path);
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        for (int i = 0; i < count; i++) preview.changes.put(keyPrefix + i, new SettingChange("0", "1"));
        item.filePreviews.put(path, preview);
    }

    private static boolean hasFilePath(ItemList.Row row, String path) {
        return row.detailCard.heading.equals(path.substring(path.lastIndexOf('/') + 1))
            && row.detailCard.entries.stream().anyMatch(e -> e.isPath && path.equals(e.value));
    }

    private static void checkWrappedFilePaths(int width) throws Exception {
        String mapPath = "journeymap/config/5.2/journeymap.minimap.config";
        String rulePath = "config/AppliedEnergistics2/AppliedEnergistics2.cfg";
        MigrationItem map = MigrationItem.simple(Category.MAP_PREFS, mapPath, "Map");
        fillFile(map, mapPath, 3, "map.");
        MigrationItem rule = MigrationItem.customCfg(rulePath, "AppliedEnergistics2/AppliedEnergistics2.cfg", "AE2");
        fillFile(rule, rulePath, 2, "rule.");
        map.choose(true); rule.choose(true);
        MigrationScreen screen = selectionScreen(width, java.util.Arrays.asList(map, rule));
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.modPrefs"), 0, true);
        inspect(screen, map.category.tag(), 1);
        verifyRenderedFilePath(screen, mapPath);
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", "0"));
        if (map.selectedSettingCount() != 2 || rule.selectedSettingCount() != 2)
            throw new AssertionError("Wrapped paths must not offset file choice hit targets");
        if (screen.list.fullDetail) press(screen, 0);
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.customCfg"), 0, true);
        inspect(screen, "AppliedEnergistics2.cfg", 1);
        verifyRenderedFilePath(screen, rulePath);
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", "0"));
        if (rule.selectedSettingCount() != 1 || map.selectedSettingCount() != 2)
            throw new AssertionError("Wrapped rule path and warning must preserve the exact choice target");
    }

    private static void verifyRenderedFilePath(MigrationScreen screen, String path) {
        ItemList list = screen.list;
        FontRenderer font = screen.field_146289_q;
        DetailRenderer.DetailCard card = list.inspectedRow.detailCard;
        if (!hasFilePath(list.inspectedRow, path))
            throw new AssertionError("A real file card must keep its short title and full body path");
        List<String> parts = UiChrome.wrapPath(font, path, list.detailRight - list.detailLeft - 20);
        if (!String.join("", parts).equals(path)) throw new AssertionError("Path wrapping cannot remove characters");
        java.util.Set<String> missing = new java.util.HashSet<>(parts);
        card.scrollY = 0;
        boolean scrolled = false;
        for (int attempt = 0; attempt < 30; attempt++) {
            font.lines.clear();
            screen.func_73863_a(list.detailLeft + 10, list.detailTop + 40, 0);
            // Only the scrolling body is evidence; the shortened fixed heading is not.
            missing.removeIf(part -> {
                int[] at = font.positions.get(part);
                return at != null && at[0] >= list.detailLeft && at[1] >= list.detailTop + 26
                    && at[1] < list.detailBottom;
            });
            if (!card.scroll(-1)) break;
            scrolled = true;
        }
        if (!missing.isEmpty() || screen.field_146294_l == 320 && (!scrolled || parts.size() < 2))
            throw new AssertionError("Complete relative path must render in the scrollable detail: " + missing);
        card.scrollY = 0;
    }

    private static void checkUnifiedInputAndCounts(int width) throws Exception {
        MigrationItem game = MigrationItem.simple(Category.GAME, "options.txt", "Game");
        fillFile(game, "options.txt", 32, "game.");
        fillFile(game, "config/lwjgl3ify.cfg", 35, "window.");
        game.bytes = 200L; game.optionsBytes = 100L;
        MigrationItem keys = MigrationItem.simple(Category.KEYS, "options.txt", "Keys");
        fillFile(keys, "options.txt", 3, "key_");
        keys.bytes = 100L; keys.optionsBytes = 100L;
        game.choose(true); keys.choose(true);
        // Mixed preferences deliberately have a normal one-file leaf before a multi-file branch.
        MigrationItem tweaks = MigrationItem.simple(Category.TWEAKS, "config/GTNH-ClientTweaks.properties", "Tweaks");
        fillFile(tweaks, tweaks.sourceRelDir, 1, "tweaks.");
        MigrationItem map = MigrationItem.simple(Category.MAP_PREFS, "journeymap/config/5.2/journeymap.minimap.config", "Map");
        fillFile(map, map.sourceRelDir, 1, "map.");
        fillFile(map, "journeymap/config/5.2/journeymap.fullmap.config", 1, "full.");
        MigrationItem bookmark = MigrationItem.simple(Category.NEI_GLOBAL, "bookmarks", "Bookmarks");
        bookmark.assessRisk(MigrationItem.Risk.NEI_CONFLICT);
        List<MigrationItem> items = new java.util.ArrayList<>(java.util.Arrays.asList(game, keys, tweaks, map, bookmark));
        String[] rulePaths = {"config/AppliedEnergistics2/AppliedEnergistics2.cfg", "config/GregTech/GregTech.cfg",
            "config/GregTech/Pollution.cfg", "config/Thaumcraft.cfg", "config/WarpTheory.cfg",
            "config/SpiceOfLife.cfg", "config/RandomThings.cfg", "config/InfernalMobs.cfg"};
        for (int i = 0; i < rulePaths.length; i++) {
            MigrationItem rule = MigrationItem.customCfg(rulePaths[i], rulePaths[i].substring(7), "Rule");
            fillFile(rule, rulePaths[i], i == 0 ? 2 : 1, "rule.");
            rule.choose(true);
            items.add(rule);
        }
        MigrationScreen screen = selectionScreen(width, items);
        ItemList list = screen.list;
        boolean narrow = !list.useSidePanel;
        String personal = "branch:personal", gameKey = "files:GAME", optionsKey = "file:GAME:options.txt";
        String ruleGroup = "branch:customCfg", ae = "file:CUSTOM_CFG:" + rulePaths[0];
        if (!row(screen, personal).rightMeta.equals("70/70") || !row(screen, ruleGroup).rightMeta.equals("9/9"))
            throw new AssertionError("Aggregate pure groups must count fields, not files or categories");
        clickClock += SelectionView.DOUBLE_CLICK_NANOS + 1;
        rowInput(screen, personal, 0, false);
        if (list.fullDetail || list.isExpanded(row(screen, personal)) || !game.selected()
                || !narrow && !personal.equals(list.inspectedKey))
            throw new AssertionError("Single body click may inspect but never expand or select");
        finishSingleClick(screen);
        if (list.fullDetail != narrow || !personal.equals(list.inspectedKey))
            throw new AssertionError("A single click must open details also on narrow screens");
        if (narrow) press(screen, 0);
        doubleInput(screen, personal, false);
        if (!list.isExpanded(row(screen, personal)) || list.fullDetail || !game.selected())
            throw new AssertionError("Double body click expands exactly once without changing selection");
        if (!row(screen, gameKey).rightMeta.equals("67/67") || editable(row(screen, gameKey)))
            throw new AssertionError("Game overview counts every changed key and is read-only");
        doubleInput(screen, gameKey, false);
        if (!list.isExpanded(row(screen, gameKey)) || list.fullDetail)
            throw new AssertionError("Nested group also expands with double-click");
        String fixedPurpose = row(screen, optionsKey).description;
        clickClock += SelectionView.DOUBLE_CLICK_NANOS + 1;
        rowInput(screen, optionsKey, 1, false);
        if (!row(screen, gameKey).rightMeta.equals("35/67") || !row(screen, personal).rightMeta.equals("38/70")
                || !row(screen, optionsKey).rightMeta.equals("0/32") || keys.selectedSettingCount() != 3
                || !fixedPurpose.equals(row(screen, optionsKey).description))
            throw new AssertionError("Right-click selects real file fields without touching its second options.txt owner");
        if (!PreferenceNames.filePurpose("options.txt", Category.GAME).equals(fixedPurpose)
                || fixedPurpose.equals(PreferenceNames.filePurpose("options.txt", Category.KEYS))
                || !PreferenceNames.filePurpose("unknown.cfg", Category.GAME).equals(
                    L10n.tr("gtnhclienttweaks.migration.filePurpose.settings")))
            throw new AssertionError("Use short, owner-aware purposes with a safe unknown-file fallback");
        // The unused arrow column is the ordinary row body for both a single click and a double-click.
        clickClock += SelectionView.DOUBLE_CLICK_NANOS + 1;
        rowInput(screen, optionsKey, 0, true);
        finishSingleClick(screen);
        if (list.fullDetail != narrow || !optionsKey.equals(list.inspectedKey) || !editable(list.inspectedRow)
                || game.selectedCount("options.txt") != 0)
            throw new AssertionError("Single click in the empty arrow slot must inspect, not select");
        if (narrow) press(screen, 0);
        doubleInput(screen, optionsKey, true);
        if (list.fullDetail != narrow || !optionsKey.equals(list.inspectedKey) || !editable(list.inspectedRow)
                || game.selectedCount("options.txt") != 0)
            throw new AssertionError("Leaf double-click in the empty arrow slot is a safe inspection");
        if (narrow) press(screen, 0);
        rowInput(screen, optionsKey, 1, true);
        if (!row(screen, personal).rightMeta.equals("70/70") || game.selectedSettingCount() != 67)
            throw new AssertionError("Right-click on the empty arrow slot still selects fields");
        doubleInput(screen, gameKey, false);
        if (list.isExpanded(row(screen, gameKey)) || list.fullDetail)
            throw new AssertionError("Double-click also collapses exactly once");
        doubleInput(screen, ruleGroup, false);
        if (!row(screen, ruleGroup).rightMeta.equals("9/9") || editable(row(screen, ruleGroup)))
            throw new AssertionError("Rules use the same read-only overview, counting multiple rules per file");
        rowInput(screen, ae, 1, false);
        if (!row(screen, ruleGroup).rightMeta.equals("7/9") || !row(screen, ae).rightMeta.equals("0/2")
                || row(screen, ruleGroup).detailCard.entries.stream().noneMatch(e -> rulePaths[0].equals(e.value)
                    && e.fileCounts.equals("0/2") && e.trailingColor == UiChrome.TEXT_MUTED))
            throw new AssertionError("Rule counts update together with the same file view");
        rowInput(screen, ae, 1, false);
        if (!row(screen, ruleGroup).rightMeta.equals("9/9"))
            throw new AssertionError("Rule selections are reversible");
        String mod = "branch:modPrefs", mapKey = "files:MAP_PREFS";
        doubleInput(screen, mod, false);
        List<ItemList.Row> siblings = new java.util.ArrayList<>();
        int rootIndex = list.rows.indexOf(row(screen, mod));
        for (int i = rootIndex + 1; i < list.rows.size() && list.rows.get(i).depth > 0; i++)
            if (list.rows.get(i).depth == 1) siblings.add(list.rows.get(i));
        if (!siblings.get(0).inspectKey.equals(mapKey))
            throw new AssertionError("An expandable active sibling precedes leaf rows");
        rowInput(screen, mapKey, 1, false);
        if (!list.rows.get(rootIndex + 1).inspectKey.equals(mapKey))
            throw new AssertionError("Selection changes must not reorder sibling rows");
        ItemList.Row risk = list.rows.stream().filter(r -> r.inspectKey.startsWith("leaf:NEI_GLOBAL:")).findFirst().get();
        rowInput(screen, risk.inspectKey, 1, false);
        if (field("page").get(screen) != MigrationPage.WARNING || bookmark.selected())
            throw new AssertionError("Right-click on a risky row requires independent confirmation");
        press(screen, 0);
        if (bookmark.selected()) throw new AssertionError("Cancelling risk must leave the item unselected");
        // A pending narrow click must be discarded by a new scan; no late navigation.
        clickClock += SelectionView.DOUBLE_CLICK_NANOS + 1;
        rowInput(screen, mod, 0, false);
        bindFixture(screen, HomePage.Task.INSTANCE, java.util.Collections.singletonList(keys), fixtureSource(), null);
        finishSingleClick(screen);
        if (list.fullDetail || field("page").get(screen) != MigrationPage.SELECT)
            throw new AssertionError("A deferred click cannot survive rebinding to another preview");
    }

    private static void checkPreferenceOverview() {
        String path = "config/lwjgl3ify.cfg", options = "options.txt";
        MigrationItem game = MigrationItem.simple(Category.GAME, options, "Game");
        MigrationItem.FilePreview window = new MigrationItem.FilePreview();
        window.same = 6;
        window.changes.put("window.B:borderless", new SettingChange("Off", "On"));
        MigrationItem.FilePreview unchanged = new MigrationItem.FilePreview();
        unchanged.same = 46;
        game.files.add(options);
        game.files.add(path);
        game.filePreviews.put(options, unchanged);
        game.filePreviews.put(path, window);
        game.choose(true);
        MigrationSelection choices = new MigrationSelection(java.util.Collections.singletonList(game));
        PreferenceRows rows = new PreferenceRows(choices, false, () -> {});
        ItemList.Row root = rows.root(game, "Game", () -> {});
        if (!root.rightMeta.equals("1/1") || editable(root)
                || root.detailCard.entries.stream().anyMatch(e -> e.change != null)
                || root.detailCard.entries.stream().noneMatch(e -> e.value.equals(path)
                    && e.fileCounts.startsWith("1/1") && e.trailingColor == UiChrome.ACCENT_GREEN)
                || root.detailCard.entries.stream().noneMatch(e -> e.value.equals(options)
                    && e.fileCounts.equals(L10n.tr("gtnhclienttweaks.migration.scope.SAME")))
                || root.detailCard.entries.stream().noneMatch(e -> e.value.equals(L10n.tr("gtnhclienttweaks.migration.diff.same", 52))))
            throw new AssertionError("A category overview shows file counts and never setting controls");
        List<ItemList.Row> files = new java.util.ArrayList<>();
        root.children.accept(files);
        ItemList.Row changed = files.get(0);
        if (!changed.name.equals("lwjgl3ify.cfg") || !editable(changed))
            throw new AssertionError("Changed files precede unchanged read-only records");
        changed.detailCard.entries.stream().filter(e -> e.toggle != null).findFirst().get().toggle.run();
        rows = new PreferenceRows(choices, false, () -> {});
        root = rows.root(game, "Game", () -> {});
        if (game.selected() || editable(root) || !root.rightMeta.equals("0/1")
                || root.detailCard.entries.stream().noneMatch(e -> e.value.equals(path)
                    && e.fileCounts.startsWith("0/1") && e.trailingColor == UiChrome.TEXT_MUTED))
            throw new AssertionError("Excluded changes stay in the read-only overview with synchronized counts");
        files.clear();
        root.children.accept(files);
        if (files.get(0).detailCard.entries.stream().noneMatch(e -> e.toggle != null && !e.checked))
            throw new AssertionError("Excluded setting remains editable in the file only");
        window.changes.put("exampleA", new SettingChange("2", "4"));
        window.changes.put("exampleB", new SettingChange("1", "5"));
        game.choose(true);
        game.toggleSetting(path, "exampleA");
        root = new PreferenceRows(choices, false, () -> {}).root(game, "Game", () -> {});
        if (root.detailCard.entries.stream().anyMatch(e -> e.change != null) || !root.rightMeta.equals("2/3"))
            throw new AssertionError("Small and large diffs use the same overview");
        files.clear();
        root.children.accept(files);
        if (files.get(0).detailCard.entries.stream().filter(e -> e.toggle != null).count() != 3)
            throw new AssertionError("All changes must remain editable in the file");
    }

    private static void checkChangeTable() {
        DetailRenderer.Comparison mode = DetailRenderer.Comparison.IMPORT;
        if (!mode.skip(new SettingChange("—", "2")).equals(L10n.tr("gtnhclienttweaks.migration.diff.keep", "—"))
                || !mode.apply(new SettingChange(null, "2")).equals(L10n.tr("gtnhclienttweaks.migration.diff.add", "2"))
                || !mode.skip(new SettingChange("A → B", "C")).equals(L10n.tr("gtnhclienttweaks.migration.diff.keep", "A → B")))
            throw new AssertionError("Values are data, not delimiters or missing-value markers");
        FontRenderer fr = new FontRenderer();
        DetailRenderer.DetailCard map = new DetailRenderer.DetailCard("Map", 0xffffff);
        String grid = PreferenceNames.resolve("showGrid");
        String zoom = PreferenceNames.resolve("zoomLevel");
        String header = L10n.tr("gtnhclienttweaks.migration.diff.setting");
        map.addChange(grid, "showGrid", new SettingChange("关闭", "开启"));
        map.addChange(zoom, "zoomLevel", new SettingChange("3", "0"));
        try {
            GuiScreen.rectangles = new java.util.ArrayList<>();
            DetailRenderer.drawDetailPanel(fr, map, 0, 0, 360, 180, "Details", "");
            if (!fr.drawn.containsAll(java.util.Arrays.asList(header, grid, "showGrid", zoom, "zoomLevel",
                    "关闭", "开启", "3", "0")) || java.util.Collections.frequency(fr.drawn, header) != 1)
                throw new AssertionError("Missing or repeated comparison columns: " + fr.drawn);
            int keyY = fr.lines.entrySet().stream()
                .filter(e -> "zoomLevel".equals(e.getValue())).findFirst().get().getKey();
            int[] row = GuiScreen.rectangles.stream().filter(r -> r[2] - r[0] == 340
                && r[1] < keyY && r[3] > keyY && r[3] - r[1] < 40).findFirst().get();
            int labelY = row[1] + 5;
            if (!zoom.equals(fr.lines.get(labelY)) || keyY + 8 != row[3] - 5
                    || fr.positions.get("3")[1] != labelY || fr.positions.get("0")[1] != labelY
                    || GuiScreen.rectangles.stream().noneMatch(r -> r[2] - r[0] == 8
                        && r[3] - r[1] == 1 && r[1] == labelY + 4))
                throw new AssertionError("Align values and arrow with the name, not the key");
            fr.lines.clear();
            GuiScreen.rectangles.clear();
            // A 20px viewport clips the label by 1px but fits the key and its shadow.
            map.scrollY = row[1] - 24 + 6;
            DetailRenderer.drawDetailPanel(fr, map, 0, 0, 360, 51, "Details", "");
            if (!fr.drawn.contains("zoomLevel") || fr.drawn.contains(zoom)
                    || GuiScreen.rectangles.stream().noneMatch(r -> r[4] == row[4] && r[1] == 24 && r[3] == 44))
                throw new AssertionError("Clipped row must retain its background");
        } finally {
            GuiScreen.rectangles = null;
        }
        fr.lines.clear();
        DetailRenderer.drawDetailPanel(fr, map, 0, 0, 130, 180, "Details", "");
        if (fr.drawn.contains(header) || !fr.drawn.containsAll(java.util.Arrays.asList("showGrid", "关闭 → 开启",
                "zoomLevel", "3 → 0")) || map.maxScroll != 0)
            throw new AssertionError("Narrow comparison should stack without orphaned headings");
        fr.lines.clear();
        DetailRenderer.DetailCard export = new DetailRenderer.DetailCard("Options", 0xffffff);
        export.comparison = DetailRenderer.Comparison.EXPORT;
        String identifier = "gregtech.general.B:enableCleanroom";
        int[] clicks = {0};
        export.selection = "0 / 1";
        export.addChange("Example", identifier, new SettingChange(null, "Off")).selectable(false, () -> clicks[0]++);
        DetailRenderer.drawDetailPanel(fr, export, 0, 0, 360, 180, "Details", "");
        String include = L10n.tr("gtnhclienttweaks.migration.diff.include", "Off");
        if (!fr.drawn.contains("Example") || fr.drawn.contains(identifier) || !fr.drawn.contains(include)
                || !fr.drawn.contains(L10n.tr("gtnhclienttweaks.migration.diff.omit"))
                || fr.drawn.contains(L10n.tr("gtnhclienttweaks.migration.diff.current"))
                || fr.drawn.contains(L10n.tr("gtnhclienttweaks.migration.diff.default")))
            throw new AssertionError("Export values and translated name: " + fr.drawn);
        int[] at = fr.positions.get("Example");
        DetailRenderer.drawDetailPanel(fr, export, 0, 0, 360, 180, "Details", "", at[0], at[1]);
        if (!identifier.equals(export.hoveredKey)) throw new AssertionError("Hover must expose the original key");
        export.click(at[0], at[1]);
        export.click(355, at[1]);
        export.click(at[0], 165);
        if (clicks[0] != 0) throw new AssertionError("Keys and blank space must not change choices");
        int[] button = fr.positions.get(include);
        export.click(button[0], button[1]);
        if (clicks[0] != 1) throw new AssertionError("Key, scrollbar and blank hit regions");
        fr.lines.clear();
        DetailRenderer.DetailCard unknown = new DetailRenderer.DetailCard("Options", 0xffffff);
        unknown.selection = "0 / 1";
        unknown.addChange("", identifier, new SettingChange("1", "2")).selectable(false, () -> {});
        DetailRenderer.drawDetailPanel(fr, unknown, 0, 0, 322, 180, "Details", "");
        String wrapped = String.join("", fr.drawn);
        if (!wrapped.contains(identifier) || fr.drawn.contains("m"))
            throw new AssertionError("Long identifiers should wrap without isolated last letters");
    }

    private static Field field(String name) throws Exception {
        Field f = MigrationScreen.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void click(MigrationScreen screen, int index, boolean action) throws Exception {
        int x = action ? screen.frame.right - 30 : screen.frame.left + 5;
        screen.func_73864_a(x, Math.max(screen.list.listY + 1, screen.list.rowY(screen.list.firstVisibleIndex() + index) + 8), 0);
    }

    private static void pick(MigrationScreen screen, String label, int depth, boolean expand) throws Exception {
        pick(screen, label, depth, expand, false);
    }

    private static void inspect(MigrationScreen screen, String label, int depth) throws Exception {
        pick(screen, label, depth, false, true);
    }

    private static void mouseAt(MigrationScreen screen, int x, int y) {
        Mouse.eventX = Mouse.x = (x * screen.field_146297_k.field_71443_c + screen.field_146294_l - 1) / screen.field_146294_l;
        Mouse.eventY = Mouse.y = ((screen.field_146295_m - y - 1) * screen.field_146297_k.field_71440_d
            + screen.field_146295_m - 1) / screen.field_146295_m;
    }

    private static void pick(MigrationScreen screen, String label, int depth, boolean expand, boolean title) throws Exception {
        List<ItemList.Row> rows = screen.list.rows;
        for (int i = 0; i < rows.size(); i++) {
            ItemList.Row row = rows.get(i);
            if (!row.name.contains(label) || screen.list.rowView != null && row.depth != depth) continue;
            screen.func_73863_a(screen.list.left, screen.list.listY, 0);
            mouseAt(screen, screen.list.left + 3, screen.list.listY + 3);
            while (i < screen.list.offset) {
                int previous = screen.list.offset;
                Mouse.event = Mouse.accumulated = 120;
                screen.func_146269_k();
                Mouse.event = Mouse.accumulated = 0;
                if (screen.list.offset == previous) throw new AssertionError("Unable to scroll to " + label);
            }
            while (i >= screen.list.offset + screen.list.capacity) {
                int previous = screen.list.offset;
                Mouse.event = Mouse.accumulated = -120;
                screen.func_146269_k();
                Mouse.event = Mouse.accumulated = 0;
                if (screen.list.offset == previous) throw new AssertionError("Unable to scroll to " + label);
            }
            boolean tree = screen.list.rowView != null;
            int x;
            if (tree) {
                if (title || expand && row.children == null) x = screen.list.rowLeft(row) + SelectionView.TITLE_INSET;
                else if (expand) x = SelectionView.disclosureStart(screen.list);
                else if (row.mark != null) x = SelectionView.checkboxStart(screen.list);
                else x = screen.list.rowLeft(row) + SelectionView.TITLE_INSET;
            } else if (screen.list.interaction == ItemList.Interaction.REVIEW) {
                if (expand && row.disclosable()) x = screen.list.right - 12;
                else if (!title && row.mark != null) x = screen.list.rowLeft(row) + 12;
                else x = screen.list.rowLeft(row) + 30;
            } else x = expand ? screen.frame.right - 10 : screen.list.rowLeft(row) + 8;
            int y = screen.list.rowY(i) + 8;
            if (screen.list.interaction == ItemList.Interaction.REVIEW && !title && row.mark != null)
                y = screen.list.rowY(i) + (row.description.isEmpty() ? 9 : 5);
            screen.func_73863_a(x, y, 0);
            singleClick(screen, x, y);
            return;
        }
        throw new AssertionError("Missing row " + label);
    }

    private static void confirmReviewConsent(MigrationScreen screen, boolean source) throws Exception {
        ReviewFooter.Consent consent = screen.frame.reviewFooter.consents.stream().filter(c -> c.source == source)
            .findFirst().orElseThrow(() -> new AssertionError("Required footer confirmation missing"));
        MigrationPlan before = (MigrationPlan) field("plan").get(screen);
        screen.func_73864_a(consent.x + 17, consent.y + 4, 1);
        screen.func_73864_a(consent.x + 5, consent.y + 5, 1);
        if (field("plan").get(screen) != before) throw new AssertionError("Right-click on either text or mark may never authorize");
        screen.func_73864_a(consent.x + 17, consent.y + 4, 0);
        MigrationPlan after = (MigrationPlan) field("plan").get(screen);
        if (source ? after.sourceClosed == before.sourceClosed || after.modRiskAccepted != before.modRiskAccepted
                : after.modRiskAccepted == before.modRiskAccepted || after.sourceClosed != before.sourceClosed)
            throw new AssertionError("Only the actual footer consent row should toggle its own permission");
    }

    private static void press(MigrationScreen screen, int id) {
        for (GuiButton b : screen.field_146292_n) if (b.field_146127_k == id && b.field_146124_l) {
            screen.clickCenter(b);
            return;
        }
        throw new AssertionError("Missing button " + id);
    }

    private static void checkLongCards(MigrationScreen screen) {
        PageLayout frame = new PageLayout(MigrationPage.RESTORE,
            screen.field_146294_l, screen.field_146295_m, false, false);
        DetailRenderer.DetailCard first = new DetailRenderer.DetailCard("Source", UiChrome.TEXT_PRIMARY);
        DetailRenderer.DetailCard last = new DetailRenderer.DetailCard("Review", UiChrome.ACCENT_GOLD);
        for (int i = 0; i < 65; i++) {
            first.addText("Source " + i, UiChrome.TEXT_PRIMARY);
            last.addText("Review " + i, UiChrome.TEXT_PRIMARY);
        }
        frame.pageCards.add(first);
        frame.pageCards.add(last);
        int footer = frame.compact(screen.field_146289_q, new ItemList());
        int x = frame.right - 5, y = footer - 20;
        frame.drawCards(screen.field_146289_q, x, y);
        if (!frame.wheel(-1, x, y) || first.scrollY != 0 || last.scrollY == 0)
            throw new AssertionError("Wheel should scroll only the hovered card");
        if (!frame.press(x, y, 0) || last.scrollY != last.maxScroll)
            throw new AssertionError("Scrollbar should reach the end of the warning");
        frame.release();
        screen.field_146289_q.drawn.clear();
        frame.drawCards(screen.field_146289_q, x, footer);
        if (!screen.field_146289_q.drawn.contains("Review 64") || frame.wheel(1, x, footer) || frame.press(x, footer, 0))
            throw new AssertionError("Last message must be readable without capturing navigation");
        screen.field_146289_q.drawn.clear();
        screen.field_146289_q.lines.clear();
    }

    private static void checkHomeScan(int width, int height) throws Exception {
        MigrationScreen screen = new MigrationScreen(null, () -> clickClock);
        screen.field_146294_l = width;
        screen.field_146295_m = height;
        field("instance").set(screen, "test");
        field("currentPackVersion").set(screen, "GTNH 2.9.3");
        screen.func_73866_w_();
        GuiButton export = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 51).findFirst().get();
        GuiButton done = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 0).findFirst().get();
        GuiButton zip = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 52).findFirst().get();
        screen.func_73863_a(0, 0, 0);
        // The idle menu has no extra labels or hints between the client line and Done.
        int firstButtonY = screen.field_146292_n.stream().mapToInt(b -> b.field_146129_i).min().getAsInt();
        if (screen.field_146289_q.lines.keySet().stream().anyMatch(y -> y >= firstButtonY))
            throw new AssertionError("Unexpected idle migration text among actions");
        if (export.field_146129_i != zip.field_146129_i || export.field_146128_h + export.field_146120_f >= zip.field_146128_h)
            throw new AssertionError("Export and import must share a row without overlapping");
        for (GuiButton b : screen.field_146292_n) {
            if (b.field_146121_g != 20 || b.getClass().getMethod("func_146112_a", net.minecraft.client.Minecraft.class,
                    int.class, int.class).getDeclaringClass() != GuiButton.class)
                throw new AssertionError("Home buttons must use the resource pack's native drawing");
        }
        List<Integer> beforeScan = buttonBounds(screen);
        screen.clickCenter(export);
        if (!screen.activity.busy() || !"EXPORT".equals(String.valueOf(field("task").get(screen))))
            throw new AssertionError("Export must scan the current client");
        screen.activity.busySinceMs = 0L;
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        GuiButton cancel = screen.activity.cancelBusyBtn;
        if (cancel == null || !cancel.field_146124_l || cancel.field_146128_h != done.field_146128_h
                || cancel.field_146129_i != done.field_146129_i
                || screen.field_146292_n.stream().anyMatch(b -> b != cancel && b.field_146124_l))
            throw new AssertionError("Scan should leave only Cancel enabled, in place of Done");
        GuiButton restore = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 53).findFirst().get();
        int bottom = restore.field_146129_i + restore.field_146121_g;
        if (!beforeScan.equals(buttonBounds(screen)) || screen.field_146289_q.lines.entrySet().stream().noneMatch(line -> {
            int y = line.getKey();
            int x = screen.field_146289_q.lineX.get(y);
            return y >= bottom && y + 9 <= cancel.field_146129_i && !line.getValue().isEmpty()
                && x >= cancel.field_146128_h && x + screen.field_146289_q.func_78256_a(line.getValue())
                    <= cancel.field_146128_h + cancel.field_146120_f;
        })) throw new AssertionError("Scan status must fit above Cancel without moving the menu");
        // The native 310px container is centered; the reserved bar and label anchors never drift.
        int left = cancel.field_146128_h, room = cancel.field_146120_f;
        int textLeft = left + Math.min(56, room / 5) + 6;
        if (left != width / 2 - room / 2) throw new AssertionError("Home status container must be centered");
        for (String message : new String[]{"Scanning...", "正在扫描单人存档...", String.join("", java.util.Collections.nCopies(50, "W"))}) {
            UiChrome.drawBusyStatus(screen.field_146289_q, left, bottom, room, "", message, -1, 0, 500L);
            String shown = screen.field_146289_q.lines.get(bottom);
            int x = screen.field_146289_q.lineX.get(bottom);
            int textWidth = screen.field_146289_q.func_78256_a(shown);
            if (x != textLeft || x + textWidth > left + room)
                throw new AssertionError("Scan label moved or exceeded its reserved space: " + shown);
        }
        screen.clickCenter(cancel);
        screen.func_73876_c();
        if (screen.activity.busy() || !"HOME".equals(field("page").get(screen).toString())
                || screen.field_146292_n.stream().anyMatch(b -> !b.field_146124_l))
            throw new AssertionError("Cancelling an export scan must restore the home menu");
    }

    // Exercise the scanned fixture through real click handlers without starting Minecraft.
    public static void check(List<MigrationItem> items, ModCheck mods) throws Exception {
        String previousLang = I18n.getLanguage();
        try {
            I18n.setLanguage("ja_JP");
            if (!"Client Tweaks".equals(L10n.tr("gtnhclienttweaks.chrome.settings"))
                    || !"Migration & Backup".equals(L10n.tr("gtnhclienttweaks.chrome.migration"))) {
                throw new AssertionError("Third language must fall back to en_US");
            }
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                if (!ModCheckRows.summary(1, 1, false).equals(L10n.tr("gtnhclienttweaks.mods.onlyMissing", 1))
                        || !ModCheckRows.summary(3, 1, false).equals(L10n.tr("gtnhclienttweaks.mods.summary", 3, 1))
                        || !ModCheckRows.summary(2, 0, false).equals(L10n.tr("gtnhclienttweaks.mods.changes", 2))
                        || !ModCheckRows.summary(0, 0, true).equals(L10n.tr("gtnhclienttweaks.mods.partial")))
                    throw new AssertionError("Separate missing-only, mixed, non-missing and incomplete summaries");
                checkInLanguage(items, mods);
            }
        } finally {
            I18n.setLanguage(previousLang);
        }
    }

    private static void checkInLanguage(List<MigrationItem> items, ModCheck mods) throws Exception {
        for (int width : new int[]{320, 732, 1280}) {
            MigrationScreen screen = new MigrationScreen(null, () -> clickClock);
            screen.field_146294_l = width;
            screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
            List<MigrationItem> longList = new java.util.ArrayList<>(items);
            MigrationItem address = items.stream().filter(i -> i.category == MigrationItem.Category.SERVERS_DAT)
                .findFirst().get();
            longList.addAll(java.util.Collections.nCopies(12, address));
            checkSettings(width, screen.field_146295_m);
            field("instance").set(screen, "test");
            field("currentPackVersion").set(screen, "GTNH 2.9.3");
            screen.func_73866_w_();
            screen.func_73863_a(0, 0, 0);
            checkEntry(screen, 5);
            String homeDrawn = String.join("\n", screen.field_146289_q.drawn);
            if (!homeDrawn.contains("test (GTNH 2.9.3)")) {
                throw new AssertionError("Home screen must show unified Instance (Modpack) format: " + homeDrawn);
            }
            if (screen.field_146289_q.lines.values().stream().anyMatch(t -> t.contains("不含单人")))
                throw new AssertionError("Unexpected defensive home footer");
            checkHomeScan(width, screen.field_146295_m);
            screen.field_146289_q.lines.clear();
            checkShortcuts(width, screen.field_146295_m);
            bindFixture(screen, HomePage.Task.INSTANCE, longList, fixtureSource(), mods);
            screen.func_73866_w_();
            if (width >= 640) {
                if (screen.list.inspectedRow == null) {
                    throw new AssertionError("Wide SELECT must default-preview first item");
                }
                if (screen.list.detailTop != screen.frame.panelTop + 42) {
                    throw new AssertionError("Wide SELECT right detail panel must align with preset bar top");
                }
                screen.field_146289_q.lines.clear();
                screen.func_73863_a(0, 0, 0);
                String mixedHint = L10n.tr("gtnhclienttweaks.migration.detail.mixedBranchHint");
                String hintPrefix = mixedHint.substring(0, Math.min(12, mixedHint.length()));
                List<ItemList.Row> selRows = screen.list.rows;
                int capVal = screen.list.capacity;
                int leftVal = screen.frame.left;
                boolean checkedMp = false, checkedRisk = false;
                for (int r = 0; r < Math.min(selRows.size(), capVal); r++) {
                    String rowTitle = selRows.get(r).name;
                    if (rowTitle.contains(L10n.tr("gtnhclienttweaks.migration.group.multiplayer"))) {
                        screen.field_146289_q.lines.clear();
                        screen.func_73864_a(leftVal + SelectionView.TITLE_INSET, screen.list.rowY(r) + 8, 0);
                        screen.func_73863_a(0, 0, 0);
                        String mpDrawn = String.join("\n", screen.field_146289_q.drawn);
                        if (!mpDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.label.items"))
                                || !mpDrawn.contains(L10n.tr("gtnhclienttweaks.migration.cat.serversDat"))
                                || !mpDrawn.contains(L10n.tr("gtnhclienttweaks.migration.cat.jmMp"))
                                || !mpDrawn.contains(hintPrefix)) {
                            throw new AssertionError("Wide SELECT multiplayer branch must show category summary and mixed selection hint: " + mpDrawn);
                        }
                        if (mpDrawn.contains("[✓] First") || mpDrawn.contains("[✓] Server")) {
                            throw new AssertionError("Wide SELECT branch detail must not dump raw leaf items: " + mpDrawn);
                        }
                        checkedMp = true;
                    } else if (rowTitle.contains(L10n.tr("gtnhclienttweaks.migration.group.modPrefs"))) {
                        ItemList.Row group = selRows.get(r);
                        if (!group.description.equals(L10n.tr("gtnhclienttweaks.migration.group.pending", 1))
                                || group.descColor != UiChrome.ACCENT_GOLD || group.inactive || group.name.startsWith("["))
                            throw new AssertionError("Bookmarks needing confirmation must stay in an expandable group");
                        checkedRisk = true;
                    }
                }
                if (!checkedMp || !checkedRisk) throw new AssertionError("Expected inline review indications");
            }
            press(screen, 20);
            screen.func_73863_a(0, 0, 0);
            if (screen.field_146289_q.lines.values().stream().anyMatch(t -> t.contains("GTNH-ClientTweaks")))
                throw new AssertionError("Repeated credit");
            checkPresetBar(screen);
            press(screen, 23);
            if (items.stream().anyMatch(i -> i.risk() == null && !i.empty && !i.selected())
                    || items.stream().anyMatch(i -> i.risk() != null && i.selected())) {
                throw new AssertionError("Select All must select all non-risk items without skipping risk confirmation");
            }
            if (!DetailContent.onlinePolicy(MigrationItem.Category.TC_NODES, false)
                    .equals(L10n.tr("gtnhclienttweaks.migration.policy.default")))
                throw new AssertionError("Importing nodes must not show export guidance");
            checkBookmarksInPlace(screen, items);
            press(screen, 20);
            String worlds = L10n.tr("gtnhclienttweaks.migration.group.singleplayer");
            pick(screen, worlds, 0, true);
            pick(screen, "Test World", 1, true);
            if (screen.list.rows.stream().anyMatch(r -> r.inspectKey.startsWith("comp:") && r.mark != null))
                throw new AssertionError("Companions require a selected world");
            MigrationItem world = items.stream().filter(i -> i.category == MigrationItem.Category.WORLD).findFirst().get();
            String map = L10n.tr("gtnhclienttweaks.migration.world.map");
            ItemList.Row worldRow = screen.list.rows.stream().filter(r -> r.inspectKey.startsWith("world:")).findFirst().get();
            if (world.selected() || !world.includes(MigrationItem.Companion.MAP)
                    || worldRow.detailCard.entries.stream().noneMatch(e -> e.value.equals(map)
                        && DetailContent.selectionLabel(false, false).equals(e.fileCounts)))
                throw new AssertionError("Unselected world must not claim its remembered companions will migrate");
            pick(screen, "Test World", 1, false);
            if (!world.selected() || !world.includes(MigrationItem.Companion.MAP)) throw new AssertionError("World toggle");
            worldRow = screen.list.rows.stream().filter(r -> r.inspectKey.startsWith("world:")).findFirst().get();
            if (worldRow.detailCard.entries.stream().noneMatch(e -> e.value.equals(map)
                        && DetailContent.selectionLabel(true, false).equals(e.fileCounts)))
                throw new AssertionError("World parent must reflect the enabled companion");
            pick(screen, map, 2, false);
            if (world.includes(MigrationItem.Companion.MAP)) throw new AssertionError("Map exclusion");
            pick(screen, map, 2, false);
            press(screen, 3);
            if (screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 3 && b.field_146124_l))
                throw new AssertionError("Must confirm closed source");
            confirmReviewConsent(screen, true);
            MigrationPlan sourceAccepted = (MigrationPlan) field("plan").get(screen);
            if (!sourceAccepted.sourceClosed || sourceAccepted.modRiskAccepted)
                throw new AssertionError("Source confirmation is represented by the frozen plan only");
            if (screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 3 && b.field_146124_l))
                throw new AssertionError("World missing mods must be confirmed independently");
            confirmReviewConsent(screen, false);
            MigrationPlan bothAccepted = (MigrationPlan) field("plan").get(screen);
            if (!bothAccepted.sourceClosed || !bothAccepted.modRiskAccepted || bothAccepted == sourceAccepted)
                throw new AssertionError("Mod risk updates the permission wrapper without losing source approval");
            if (screen.field_146292_n.stream().noneMatch(b -> b.field_146127_k == 3 && b.field_146124_l))
                throw new AssertionError("Closed source confirmation");
            press(screen, 0);
            if (screen.list.rows.stream().noneMatch(r -> r.depth == 2 && r.name.equals(map)))
                throw new AssertionError("Review back must restore the world");
            pick(screen, "Test World", 1, true);
            if (screen.list.rows.stream().anyMatch(r -> r.name.equals(map))
                    || !world.selected() || !world.includes(MigrationItem.Companion.MAP))
                throw new AssertionError("Collapsing a world must preserve companion choices");
            checkPresetBar(screen);
            press(screen, 20);
            if (world.selected()) throw new AssertionError("World must be opt-in");
            pick(screen, L10n.tr("gtnhclienttweaks.migration.group.multiplayer"), 0, true);
            pick(screen, L10n.tr("gtnhclienttweaks.migration.cat.serversDat"), 1, true);
            if (!"SELECT".equals(field("page").get(screen).toString())) throw new AssertionError("Inline tree");
            if (screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 1 || b.field_146127_k == 2)) {
                throw new AssertionError("Scrollbar arrow buttons must be removed");
            }
            int rightEdge = screen.frame.right;
            int panelRightEdge = screen.frame.panelRight;
            if (rightEdge + 10 > panelRightEdge) {
                throw new AssertionError("Outer scrollbar must stay within panelRight");
            }
            int listRightAfter = screen.list.listRight();
            if (listRightAfter != rightEdge) {
                throw new AssertionError("listRight must stay fixed on overflow (0px jump)");
            }
            if (screen.list.rows.stream().noneMatch(r -> r.depth == 2 && r.inspectKey.startsWith("leaf:SERVERS_DAT:"))
                    || screen.list.rows.stream().noneMatch(r -> r.depth == 1 && r.name.contains("Test World"))
                    || screen.list.rows.stream().filter(r -> r.depth == 0).count() < 6)
                throw new AssertionError("Expanded groups must coexist in the overview");
            checkPresetBar(screen);
            int initial = screen.list.offset;
            mouseAt(screen, screen.list.left + 3, screen.list.listY + 3);
            Mouse.event = Mouse.accumulated = -120;
            screen.func_146269_k();
            if (screen.list.offset != initial + 1) throw new AssertionError("Multiplayer wheel");
            Mouse.event = 0;
            Mouse.accumulated = -120;
            screen.func_146269_k();
            if (screen.list.offset != initial + 2) throw new AssertionError("Multiplayer fallback");
            screen.func_73869_a('\0', 200);
            if (screen.list.offset != initial + 1) throw new AssertionError("Up key scroll");
            screen.func_73869_a('\0', 208);
            if (screen.list.offset != initial + 2) throw new AssertionError("Down key scroll");
            screen.func_73869_a('\0', 201);
            if (screen.list.offset > initial + 2 - 1 && initial + 2 > 0) {
                throw new AssertionError("PageUp key scroll");
            }
            screen.func_73869_a('\0', 209);
            if (screen.list.offset == 0 && screen.list.rows.size() > screen.list.capacity) {
                throw new AssertionError("PageDown key scroll");
            }
            int x = rightEdge + 7;
            int y = screen.list.listY;
            int h = screen.frame.listEnd - y;
            screen.func_73864_a(x, y + 4, 0);
            screen.func_146273_a(x, y + h - 4, 0, 50);
            screen.func_146286_b(x, y + h - 4, 0);
            if (screen.list.offset + screen.list.capacity != screen.list.rows.size())
                throw new AssertionError("Drag to bottom");
            pick(screen, MigrationItem.Category.SERVERS_DAT.tag(), 1, false);
            for (MigrationItem item : items) {
                if (item.category == MigrationItem.Category.SERVERS_DAT && item.selected()) throw new AssertionError("Address");
                if (item.category == MigrationItem.Category.JM_MP && !item.selected()) throw new AssertionError("Map");
            }
            pick(screen, "First", 2, false);
            if (items.stream().filter(i -> i.category == MigrationItem.Category.SERVERS_DAT && i.selected()).count() != 1)
                throw new AssertionError("Single address");
            if (width >= 640) {
                inspect(screen, "First", 2);
                screen.func_73863_a(0, 0, 0);
                String leafDrawn = String.join("\n", screen.field_146289_q.drawn);
                if (!leafDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.label.action"))
                        || !leafDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"))
                        || !leafDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.label.serverAddr"))) {
                    throw new AssertionError("Wide SELECT leaf detail must show server address, action and path: " + leafDrawn);
                }
            }
            pick(screen, MigrationItem.Category.SERVERS_DAT.tag(), 1, true);
            if (screen.list.rows.stream().anyMatch(r -> r.inspectKey.startsWith("leaf:SERVERS_DAT:"))
                    || screen.list.rows.stream().noneMatch(r -> r.depth == 1 && r.name.contains("Test World")))
                throw new AssertionError("Collapse only the chosen group");
            pick(screen, L10n.tr("gtnhclienttweaks.migration.cat.jmMp"), 1, true);
            pick(screen, "Server", 2, false);
            if (items.stream().anyMatch(i -> i.category == MigrationItem.Category.JM_MP && i.selected()))
                throw new AssertionError("Map toggle");
            pick(screen, L10n.tr("gtnhclienttweaks.migration.group.extras"), 0, true);
            pick(screen, L10n.tr("gtnhclienttweaks.migration.cat.shots"), 1, true);
            pick(screen, "screenshots/one.png", 2, false);
            pick(screen, MigrationItem.Category.VP_CLIENT.tag(), 1, true);
            pick(screen, "World_a", 2, false);
            press(screen, 0);
            if (!"SELECT".equals(field("page").get(screen).toString())) throw new AssertionError("Cancel skipped selection");
            if (items.stream().anyMatch(i -> i.risk() != null && i.selected())) throw new AssertionError("Cancel");
            pick(screen, "World_a", 2, false);
            press(screen, 3);
            if (!"SELECT".equals(field("page").get(screen).toString())) throw new AssertionError("Confirm skipped selection");
            MigrationItem vp = items.stream().filter(i -> i.category == MigrationItem.Category.VP_CLIENT).findFirst().get();
            if (!vp.selected() || !vp.approvedRisk(vp.riskKind())) throw new AssertionError("Confirm");
            press(screen, 3);
            String multiplayerGroup = L10n.tr("gtnhclienttweaks.migration.group.multiplayer");
            pick(screen, multiplayerGroup, 0, true);
            List<ItemList.Row> review = screen.list.rows;
            if (review.stream().filter(row -> row.inspectKey.startsWith("review:object:VP_CLIENT:")
                    && row.detailCard.entries.stream().anyMatch(e -> vp.risk().equals(e.value))).count() != 1)
                throw new AssertionError("Count confirmed records once and preserve their explicit risk in detail");
            press(screen, 0);
            for (int step = 0; step < 2; step++) {
                pick(screen, L10n.tr("gtnhclienttweaks.migration.group.multiplayer"), 0, false);
                if (!vp.selected() || !vp.approvedRisk(vp.riskKind())
                        || items.stream().anyMatch(i -> i.risk() != null && i != vp && i.selected()))
                    throw new AssertionError("Mixed group must leave all manual decisions untouched");
                if (address.selected() != (step == 0)) throw new AssertionError("Toggle ordinary items in mixed group");
            }
            press(screen, 20);
            if (items.stream().anyMatch(i -> i.risk() != null && i.selected())) throw new AssertionError("Reset");
            press(screen, 3);
            if (!"REVIEW".equals(field("page").get(screen).toString())) throw new AssertionError("Review");

            // Test UiChrome.shortenPath
            String shortPath = "/games/pack.zip";
            if (!shortPath.equals(UiChrome.shortenPath(screen.field_146289_q, shortPath, 400)))
                throw new AssertionError("Short path must remain unchanged");
            String longPath = "/opt/ExampleLauncher/instances/ExamplePack/.minecraft/exports/pack.zip";
            String shortened = UiChrome.shortenPath(screen.field_146289_q, longPath, 160);
            if (!shortened.startsWith("/...") || !shortened.contains("pack.zip") || screen.field_146289_q.func_78256_a(shortened) > 160)
                throw new AssertionError("Long path shorten mismatch: " + shortened);
            String winPath = "Games\\ExampleLauncher\\instances\\Pack_2.9.0\\pack.zip";
            List<String> wrappedWin = UiChrome.wrapPath(screen.field_146289_q, winPath, 220);
            if (wrappedWin.size() < 2 || !String.join("", wrappedWin).equals(winPath)
                    || !wrappedWin.get(0).endsWith("\\")) {
                throw new AssertionError("wrapPath must split cleanly on separator boundaries: " + wrappedWin);
            }

            // Enter export review with a usable default, keeping manual fallback available.
            bindFixture(screen, HomePage.Task.EXPORT, longList, fixtureSource(), null);
            press(screen, 3);
            java.nio.file.Path defaultZip = screen.exportForm.destination;
            if (!defaultZip.getParent().endsWith("clienttweaks/packages") || screen.exportForm.approvedOverwrite != null)
                throw new AssertionError("Unsafe default destination");
            if (!screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 3 && b.field_146124_l))
                throw new AssertionError("Default export must be enabled");
            screen.exportForm.destination = null;
            screen.exportForm.editPath = false;
            screen.func_73866_w_();
            screen.func_73863_a(0, 0, 0);
            GuiButton btnExport = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().get();
            GuiButton btnPick = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 31).findFirst().get();
            if (btnExport.field_146124_l) throw new AssertionError("Export button must be disabled without destination");
            if (!btnPick.field_146124_l || !L10n.tr("gtnhclienttweaks.migration.btn.chooseLoc").equals(btnPick.field_146126_j))
                throw new AssertionError("Pick location button mismatch");
            int cardTop = screen.frame.cardTop;
            if (btnPick.field_146129_i < cardTop || btnPick.field_146129_i + 20 > cardTop + 38)
                throw new AssertionError("Pick button outside path card");

            GuiButton beforePick = btnPick;
            screen.exportForm.destination = java.nio.file.Paths.get(longPath);
            screen.func_73866_w_();
            screen.func_73863_a(0, 0, 0);
            btnExport = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().get();
            btnPick = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 31).findFirst().get();
            if (beforePick.field_146128_h != btnPick.field_146128_h || beforePick.field_146129_i != btnPick.field_146129_i)
                throw new AssertionError("Location button moved after choosing a directory");
            if (!btnExport.field_146124_l) throw new AssertionError("Export button must enable after picking destination");
            if (!L10n.tr("gtnhclienttweaks.migration.btn.changeLoc").equals(btnPick.field_146126_j))
                throw new AssertionError("Pick button label after choosing");
            checkExportCustomNameAndNote(screen);
            checkSourceCardsAndImportNote(screen);

            checkLongCards(screen);
            // Exercise the backup selection and confirmation screens in both languages and all sizes.
            java.nio.file.Path backupRoot = java.nio.file.Files.createTempDirectory("fixture-review-backups");
            try {
                java.nio.file.Path old = backupRoot.resolve("20260101-010101");
                java.nio.file.Path pending = backupRoot.resolve("20260101-010102-001-123-v1");
                java.nio.file.Files.createDirectories(old);
                java.nio.file.Files.write(old.resolve("options.txt"), new byte[64]);
                writeUiBackup(pending, false);
                java.nio.file.Path invalid = backupRoot.resolve("20260101-010103-001-123-v1");
                java.nio.file.Files.createDirectories(invalid);
                java.nio.file.Files.write(invalid.resolve("manifest.json"), "{}".getBytes("UTF-8"));
                for (Object t : field("task").getType().getEnumConstants()) {
                    if ("RESTORE".equals(t.toString())) field("task").set(screen, t);
                }
                field("backups").set(screen, java.util.Arrays.asList(pending, old, invalid));
                for (Object page : field("page").getType().getEnumConstants()) {
                    if ("BACKUPS".equals(page.toString())) field("page").set(screen, page);
                }
                screen.func_73866_w_();
                if (width >= 640 && screen.list.inspectedRow == null) {
                    throw new AssertionError("Wide BACKUPS must default-preview first backup");
                }
                List<ItemList.Row> history = screen.list.rows;
                if (!history.get(0).name.equals(L10n.tr("gtnhclienttweaks.migration.backup.pending", "2026-01-01  01:01:02")))
                    throw new AssertionError("Missing interruption label");
                if (history.get(0).description.contains("20260101-010102-001-123-v1")) {
                    throw new AssertionError("Backup card must not expose opaque folder ID");
                }
                if (history.get(2).click != null || !BackupTransaction.inspect(invalid).invalid)
                    throw new AssertionError("A provably invalid modern backup cannot open restore");
                for (int i = 0; i < 2; i++) {
                    click(screen, i, false);
                    if (!"RESTORE".equals(field("page").get(screen).toString())) throw new AssertionError("Restore confirmation");
                    if (!screen.frame.compactLayout
                            || screen.frame.pageCards.size() != 2) {
                        throw new AssertionError("RESTORE must use compact 2-card layout");
                    }
                    screen.field_146289_q.lines.clear();
                    screen.func_73863_a(0, 0, 0);
                    String restoreRendered = String.join("\n", screen.field_146289_q.drawn);
                    if (!restoreRendered.contains(L10n.tr("gtnhclienttweaks.migration.restore.noticeTitle"))) {
                        throw new AssertionError("RESTORE card missing notice heading: " + restoreRendered);
                    }
                    String message = L10n.tr(i == 0 ? "gtnhclienttweaks.migration.restore.overwriteDesc"
                        : "gtnhclienttweaks.migration.restore.legacy");
                    DetailRenderer.DetailCard notice = screen.frame.pageCards.get(1);
                    if (notice.entries.stream().noneMatch(e -> message.equals(e.value)))
                        throw new AssertionError("Wrong complete restore policy");
                    String prefix = message.substring(0, Math.min(20, message.length()));
                    boolean visible = restoreRendered.contains(prefix);
                    int wheelX = screen.frame.left + 12;
                    int wheelY = screen.frame.panelBottom - 33;
                    mouseAt(screen, wheelX, wheelY);
                    for (int steps = 0; !visible && notice.scrollY < notice.maxScroll && steps < 30; steps++) {
                        int before = notice.scrollY;
                        Mouse.event = Mouse.accumulated = -120;
                        screen.func_146269_k();
                        Mouse.event = Mouse.accumulated = 0;
                        if (notice.scrollY == before) break;
                        screen.field_146289_q.lines.clear();
                        screen.func_73863_a(wheelX, wheelY, 0);
                        visible = String.join("\n", screen.field_146289_q.drawn).contains(prefix);
                    }
                    if (!visible) throw new AssertionError("Restore policy must be actually readable by scrolling its card");
                    for (GuiButton b : screen.field_146292_n) {
                        if (b.field_146129_i < 0 || b.field_146129_i + 20 > screen.field_146295_m
                                || b.field_146128_h < 0 || b.field_146128_h + b.field_146120_f > screen.field_146294_l) {
                            throw new AssertionError("RESTORE button out of viewport");
                        }
                    }
                    press(screen, 0);
                }
                field("backups").set(screen, java.util.Collections.nCopies(16, pending));
                screen.list.offset = 4;
                screen.func_73866_w_();
                click(screen, 0, false);
                if (!"RESTORE".equals(field("page").get(screen).toString())) throw new AssertionError("Scrolled backup");
                press(screen, 0);
                if (screen.list.offset != 4) throw new AssertionError("Lost backup scroll position");
                checkBackupInspectionAndCard(screen, width);
            } finally {
                try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(backupRoot)) {
                    for (java.nio.file.Path entry : walk.sorted(java.util.Comparator.reverseOrder())
                            .collect(java.util.stream.Collectors.toList())) java.nio.file.Files.deleteIfExists(entry);
                }
            }
        }
    }

    private static void checkBookmarksInPlace(MigrationScreen screen, List<MigrationItem> items) throws Exception {
        String group = L10n.tr("gtnhclienttweaks.migration.group.modPrefs");
        String label = L10n.tr("gtnhclienttweaks.migration.nei.bookmarks");
        MigrationItem bookmark = items.stream().filter(it -> it.category == MigrationItem.Category.NEI_GLOBAL)
            .findFirst().get();
        pick(screen, group, 0, true);
        ItemList.Row row = screen.list.rows.stream().filter(r -> r.inspectKey.startsWith("leaf:NEI_GLOBAL:"))
            .findFirst().get();
        if (row.depth != 1 || !row.description.contains(bookmark.risk())
                || !row.description.startsWith(L10n.tr("gtnhclienttweaks.migration.detail.pending"))
                || row.descColor != UiChrome.ACCENT_GOLD || bookmark.selected())
            throw new AssertionError("Risk and confirmation must be visible under Mod Settings & Bookmarks");
        inspect(screen, label, 1);
        if (!"SELECT".equals(field("page").get(screen).toString()) || bookmark.selected())
            throw new AssertionError("Reading a risk must not select it or open confirmation");
        if (screen.list.fullDetail) press(screen, 0);
        pick(screen, label, 1, false);
        if (!"WARNING".equals(field("page").get(screen).toString())) throw new AssertionError("Bookmark warning");
        DetailRenderer.DetailCard warning = screen.frame.pageCards.get(0);
        if (bookmark.selected() || warning.entries.stream().noneMatch(e -> bookmark.risk().equals(e.value))
                || warning.entries.stream().noneMatch(e -> bookmark.sourceRelDir.equals(e.value))
                || warning.entries.stream().noneMatch(e -> L10n.tr("gtnhclienttweaks.migration.warning.tipDesc").equals(e.value)))
            throw new AssertionError("Risk detail must identify the object and explain confirmation before selecting");
        press(screen, 0);
        if (bookmark.selected()) throw new AssertionError("Cancelling the warning must not select it");
        pick(screen, label, 1, false);
        press(screen, 3);
        if (!bookmark.selected() || !screen.list.rows.stream().filter(r -> r.name.equals(group)).findFirst().get().description.equals(
                L10n.tr("gtnhclienttweaks.migration.group.confirmed", 1)))
            throw new AssertionError("Confirmed bookmark count");
        press(screen, 21);
        if (!bookmark.selected() || screen.list.rows.stream().anyMatch(r -> r.depth > 0))
            throw new AssertionError("Collapse all must not revoke explicitly confirmed risks");
        pick(screen, group, 0, true);
        pick(screen, label, 1, false);
        if (bookmark.selected()) throw new AssertionError("Revoke bookmark choice");
        pick(screen, group, 0, true);
    }

    private static void checkPresetBar(MigrationScreen screen) throws Exception {
        int left = screen.frame.left;
        int right = screen.frame.right;
        if (screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 25))
            throw new AssertionError("Selection footer should only offer Back and Next");
        GuiButton[] presets = new GuiButton[5];
        int[] ids = {20, 24, 23, 22, 21};
        String[] keys = {"recommended", "worlds", "all", "none", "collapseAll"};
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            presets[i] = screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst()
                .orElseThrow(() -> new AssertionError("Missing preset button " + id));
            if (!presets[i].field_146126_j.equals(L10n.tr("gtnhclienttweaks.migration.preset." + keys[i])))
                throw new AssertionError("Incorrect preset label/order");
            if (screen.field_146289_q.func_78256_a(presets[i].field_146126_j) > presets[i].field_146120_f - 4)
                throw new AssertionError("Preset text overflow: " + presets[i].field_146126_j);
            if (presets[i].field_146128_h < left || presets[i].field_146128_h + presets[i].field_146120_f > right) {
                throw new AssertionError("Preset button out of bounds: " + id);
            }
            int expectedX = i == 0 ? left : presets[i - 1].field_146128_h + presets[i - 1].field_146120_f + 4;
            if (presets[i].field_146128_h != expectedX || presets[i].field_146129_i != presets[0].field_146129_i
                    || (i == ids.length - 1 && presets[i].field_146128_h + presets[i].field_146120_f != right))
                throw new AssertionError("Evenly space presets across the full list width");
        }
    }

    private static void checkExportCustomNameAndNote(MigrationScreen screen) throws Exception {
        GuiTextField nameField = screen.exportForm.nameField;
        GuiTextField noteField = screen.exportForm.noteField;
        GuiButton btnPick = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 31).findFirst().get();
        GuiButton btnExport = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().get();
        if (nameField == null || noteField == null) throw new AssertionError("Missing export name/note fields");
        if (!"pack".equals(nameField.func_146179_b())) throw new AssertionError("Expected stem without .zip");
        if (nameField.xPos != noteField.xPos) throw new AssertionError("Name and note fields must align horizontally");
        int cardTop = screen.frame.cardTop;
        int cardH = screen.exportForm.cardHeight;
        if (btnPick.field_146129_i < cardTop || btnPick.field_146129_i + 20 > cardTop + cardH
                || noteField.yPos + noteField.height >= cardTop + cardH) {
            throw new AssertionError("Export card controls exceed exportCardHeight");
        }
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        ItemList.Row destinationRow = screen.list.rows.stream().filter(r -> "review:destination".equals(r.inspectKey)).findFirst().get();
        if (destinationRow.detailCard.entries.stream().noneMatch(e -> e.value.replace('\\', '/')
                .contains("/opt/ExampleLauncher/instances/ExamplePack/.minecraft/exports")))
            throw new AssertionError("Export destination detail must retain the full save directory");
        if (nameField.xPos + nameField.width >= btnPick.field_146128_h) {
            throw new AssertionError("Name field overlaps pick button");
        }
        screen.exportForm.approvedOverwrite = screen.exportForm.destination;
        screen.func_73864_a(nameField.xPos + 2, nameField.yPos + 2, 0);
        if (!nameField.func_146206_l()) throw new AssertionError("Name field must focus on click");
        screen.func_73869_a('/', 0);
        if (btnExport.field_146124_l || screen.exportForm.exportNameError.isEmpty()) {
            throw new AssertionError("Invalid export filename must disable export button");
        }
        for (int i = 0; i < 6; i++) screen.func_73869_a('\0', 14);
        for (char c : "custom-pack".toCharArray()) screen.func_73869_a(c, 0);
        java.nio.file.Path updatedDest = screen.exportForm.destination;
        if (!btnExport.field_146124_l || !"custom-pack.zip".equals(updatedDest.getFileName().toString())
                || screen.exportForm.approvedOverwrite != null) {
            throw new AssertionError("Valid custom name must update destination and clear dialog overwrite flag");
        }
        screen.func_73869_a('\t', 15);
        if (!noteField.func_146206_l() || nameField.func_146206_l()) {
            throw new AssertionError("Tab must move focus to note field");
        }
        for (char c : "before 2.9.3".toCharArray()) screen.func_73869_a(c, 0);
        if (!"before 2.9.3".equals(screen.exportForm.exportNote)) {
            throw new AssertionError("Note field must update exportNote");
        }
        checkDialogs();
        String longZip = "GTNH-Migration-GTNH293-20261215-120729.zip";
        String shortZip = UiChrome.shortenFileName(screen.field_146289_q, longZip, 180);
        if (!shortZip.endsWith(".zip") || !shortZip.contains("...") || screen.field_146289_q.func_78256_a(shortZip) > 180) {
            throw new AssertionError("shortenFileName must preserve .zip extension: " + shortZip);
        }
        String ell = UiChrome.ellipsis(screen.field_146289_q, "abcdefghijklmnopqrstuvwxyz", 90);
        if (!ell.endsWith("...") || screen.field_146289_q.func_78256_a(ell) > 90) {
            throw new AssertionError("ellipsis must truncate cleanly: " + ell);
        }

        // Verify that editing a name does not perform filesystem IO on the UI thread.
        // VerifyReviewFailure exercises the actual worker refusing an existing destination.
        java.nio.file.Path tmpDir = java.nio.file.Files.createTempDirectory("dup-export-ui");
        try {
            java.nio.file.Path existing = tmpDir.resolve("taken.zip");
            java.nio.file.Files.write(existing, new byte[0]);
            screen.exportForm.destination = tmpDir.resolve("free.zip");
            screen.exportForm.exportNameEdited = false;
            screen.exportForm.approvedOverwrite = null;
            screen.func_73866_w_();
            GuiTextField nf = screen.exportForm.nameField;
            GuiButton confirm = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().get();
            if (!confirm.field_146124_l) throw new AssertionError("Non-existing name should enable export");
            screen.func_73864_a(nf.xPos + 2, nf.yPos + 2, 0);
            for (int i = 0; i < 4; i++) screen.func_73869_a('\0', 14);
            for (char c : "taken".toCharArray()) screen.func_73869_a(c, 0);
            if (!confirm.field_146124_l || !screen.exportForm.exportNameError.isEmpty()
                    || !L10n.tr("gtnhclienttweaks.migration.exportExists").equals(
                        gtnhclienttweaks.migration.transfer.ExportDestination.validatePicked(existing, null))) {
                throw new AssertionError("Editing is syntax-only; real destination validation still rejects an existing name");
            }
        } finally {
            java.nio.file.Files.deleteIfExists(tmpDir.resolve("taken.zip"));
            java.nio.file.Files.deleteIfExists(tmpDir);
        }

        // Manual fallback must reject non-.zip input without leaving editPath mode.
        ExportForm manual = new ExportForm();
        manual.enterManualFallback();
        String[] manualErr = {""};
        manual.manualPath = "not-a-zip.txt";
        java.nio.file.Path bad = manual.resolveDestination(msg -> manualErr[0] = msg);
        if (bad != null || manual.destination != null || !manual.editPath
                || !L10n.tr("gtnhclienttweaks.migration.err.needZipExt").equals(manualErr[0])) {
            throw new AssertionError("Manual fallback must keep destination null and stay in editPath on invalid input");
        }
    }

    private static SourceBrowser browser(MigrationScreen screen) throws Exception {
        return (SourceBrowser) field("browser").get(screen);
    }

    /** Exercise screen selection with a synthetic drive list: no Windows picker or scan starts here. */
    private static void checkDiskPicker(MigrationScreen screen) throws Exception {
        java.lang.reflect.Method show = MigrationScreen.class.getDeclaredMethod("showDiskPicker", List.class);
        java.lang.reflect.Method selection = MigrationScreen.class.getDeclaredMethod("selectedDriveRoots");
        show.setAccessible(true);
        selection.setAccessible(true);
        List<java.nio.file.Path> roots = java.util.Arrays.asList(Paths.get("C:/"), Paths.get("D:/"), Paths.get("E:/"));
        int previous = browser(screen).sources.size();
        show.invoke(screen, roots);
        GuiButton cancel = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 0).findFirst().get();
        GuiButton all = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 14).findFirst().get();
        GuiButton start = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().get();
        if (!"DISKS".equals(field("page").get(screen).toString()) || start.field_146124_l
                || cancel.field_146128_h + cancel.field_146120_f > all.field_146128_h
                || all.field_146128_h + all.field_146120_f > start.field_146128_h) {
            throw new AssertionError("Drive picker must start empty and fit even in a narrow screen");
        }
        click(screen, 0, false);
        if (!selection.invoke(screen).equals(java.util.Collections.singletonList(roots.get(0)))
                || !screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().get().field_146124_l) {
            throw new AssertionError("A single selected drive must enable Start");
        }
        click(screen, 2, false);
        if (!selection.invoke(screen).equals(java.util.Arrays.asList(roots.get(0), roots.get(2)))) {
            throw new AssertionError("Nonadjacent drive selections must stay selected");
        }
        press(screen, 14);
        if (!selection.invoke(screen).equals(roots)) throw new AssertionError("Select all must include every offered drive");
        press(screen, 14);
        if (!((List<?>) selection.invoke(screen)).isEmpty()) throw new AssertionError("Clear all must deselect every drive");
        click(screen, 1, false);
        screen.func_73869_a((char) 0, 1);
        if (!"SOURCE".equals(field("page").get(screen).toString()) || screen.activity.busy()
                || screen.activity.current() != null || browser(screen).sources.size() != previous) {
            throw new AssertionError("Cancelling drive selection must keep the old list and must not start a scan");
        }
    }

    private static void checkDiskBusyStatus(MigrationScreen screen) throws Exception {
        // No worker starts; this injects only one sample into the actual draw and cancel handlers.
        BackgroundJob job = new BackgroundJob("", null, null);
        job.onProgress(
            L10n.tr("gtnhclienttweaks.migration.worker.diskScanLive", "Z:", 3000000001L, 2, 1), 1, 3);
        screen.activity.attach(job, "", true, true);
        List<DiscoveredSource> sourceList = browser(screen).sources;
        List<DiscoveredSource> originalSources = new java.util.ArrayList<>(sourceList);
        for (int i = 0; i < 18; i++) {
            sourceList.add(new DiscoveredSource(Paths.get("test-scroll-" + i).toAbsolutePath(),
                false, "Scroll Fixture " + i, "/fixture/client-" + i));
        }
        java.util.List<?> existing = new java.util.ArrayList<>(sourceList);
        SourceBrowser.DiskScan scan = browser(screen).begin();
        screen.func_73866_w_();
        int offset = screen.list.offset;
        gtnhclienttweaks.migration.discovery.InstanceDiscovery.LiveScan live = scan.live;
        DiscoveredSource liveFirst = new DiscoveredSource(
            Paths.get("test-live-first").toAbsolutePath(), false, "Live First", "Test fixture");
        DiscoveredSource livePending = new DiscoveredSource(
            Paths.get("test-live-pending").toAbsolutePath(), false, "Live Pending", "Test fixture");
        live.record(liveFirst);
        screen.func_73876_c();
        List<?> showing = browser(screen).sources;
        if (!screen.activity.busy() || showing.size() != existing.size() + 1
                || !showing.subList(0, existing.size()).equals(existing)
                || showing.get(existing.size()) != liveFirst || screen.list.offset != offset) {
            throw new AssertionError("Live hits must append during the scan without reordering or moving the list");
        }
        int listX = screen.frame.left + 5;
        int listY = screen.list.listY + 8;
        hoverDiskRow(screen, listX, listY);
        mouseAt(screen, listX, listY);
        Mouse.event = Mouse.accumulated = -120;
        try {
            screen.func_146269_k();
        } finally {
            Mouse.event = Mouse.accumulated = 0;
        }
        if (screen.list.offset != offset + 12) {
            throw new AssertionError("Wheel should browse the source list while a disk scan is running");
        }
        hoverDiskRow(screen, listX, listY);
        screen.func_73864_a(listX, listY, 1);
        screen.func_73869_a('\r', 28);
        if (screen.activity.current() != job || !screen.activity.busy()
            || !"SOURCE".equals(field("page").get(screen).toString())) {
            throw new AssertionError("Hover, right click and Enter must not open a source while scanning");
        }
        offset = screen.list.offset;

        live.record(livePending);
        scan.checked = 3000079009L;
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        GuiButton cancel = screen.activity.cancelBusyBtn;
        if (cancel == null || !cancel.field_146124_l
            || !cancel.field_146126_j.equals(L10n.tr("gtnhclienttweaks.migration.btn.stopDiskScan"))
            || screen.field_146289_q.lines.values().stream().noneMatch(
                line -> line.contains("Z:") && line.contains("3000000001") && !line.contains("%"))
            || screen.field_146289_q.lines.values().stream().noneMatch(line -> line.contains("1/3") && !line.contains("%"))) {
            throw new AssertionError("Disk scan should show the current drive and visited count, not a guessed percent");
        }
        // A regular file cannot be a game directory: autosave cannot write anywhere in this fixture.
        java.nio.file.Path blockedGame = java.nio.file.Files.createTempFile("stop-scan-ui", ".tmp");
        java.io.File original = screen.field_146297_k.field_71412_D;
        try {
            screen.field_146297_k.field_71412_D = blockedGame.toFile();
            screen.func_73864_a(cancel.field_146128_h + 4, cancel.field_146129_i + 4, 0);
        } finally {
            screen.field_146297_k.field_71412_D = original;
            java.nio.file.Files.deleteIfExists(blockedGame);
        }
        List<?> stopped = browser(screen).sources;
        if (stopped.size() != existing.size() + 2 || !stopped.subList(0, existing.size()).equals(existing)
                || stopped.get(existing.size()) != liveFirst || stopped.get(existing.size() + 1) != livePending
                || screen.list.offset != offset) {
            throw new AssertionError("Stop must include pending hits, preserve the prior list and avoid duplicates");
        }
        if (screen.activity.busy() || screen.activity.current() != null
            || !"SOURCE".equals(field("page").get(screen).toString())) {
            throw new AssertionError("Cancel must detach the disk scan and keep the source page usable");
        }
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        String summary = L10n.tr("gtnhclienttweaks.migration.source.diskScanSummary", 2, 2);
        String reason = L10n.tr("gtnhclienttweaks.migration.source.diskScanStopped");
        int checkedY = screen.field_146289_q.lines.entrySet().stream().filter(line -> line.getValue().contains("3,000,079,009")).mapToInt(java.util.Map.Entry::getKey).min().orElse(Integer.MAX_VALUE);
        if (!(textY(screen, summary) < textY(screen, reason) && checkedY != Integer.MAX_VALUE && textY(screen, reason) < checkedY)) {
            throw new AssertionError("A stopped scan must show results first, then its reason and checked count");
        }
        ItemList.Row firstVisible = screen.list.rows.get(screen.list.firstVisibleIndex());
        Field rowClick = firstVisible.getClass().getDeclaredField("click");
        rowClick.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean activated = new java.util.concurrent.atomic.AtomicBoolean();
        rowClick.set(firstVisible, (Runnable) () -> activated.set(true));
        click(screen, 0, false);
        if (!activated.get()) throw new AssertionError("Old client rows must be actionable after stopping");

        String entered = "manual-client-path";
        field("input").set(screen, entered);
        press(screen, 11);
        screen.func_73869_a((char) 0, 1);
        if (screen.activity.busy() || !entered.equals(field("input").get(screen))
                || !summary.equals(browser(screen).diskSearchNotice)) {
            throw new AssertionError("Cancelled refresh lost path or the last disk report");
        }
        field("input").set(screen, "");
        SourceBrowser browser = browser(screen);
        SourceBrowser.DiskScan recheck = browser.begin();
        DiscoveredSource renamed = new DiscoveredSource(liveFirst.path, false, "Renamed", "Updated path label");
        recheck.live.record(renamed);
        if (!browser.tick() || browser.sources.get(existing.size()) != renamed
                || browser.sources.size() != existing.size() + 2 || recheck.live.counts().added != 0)
            throw new AssertionError("A rechecked path must replace stale metadata in place");
        browser.failed();
        if (browser.scanning() || recheck.live.record(livePending))
            throw new AssertionError("A failed disk scan must seal its results");
        browser.replace(originalSources, null);
        screen.func_73866_w_();
    }

    private static void awaitWorker(MigrationScreen screen, MigrationPage expected) throws Exception {
        BackgroundJob job = screen.activity.current();
        if (job == null) throw new AssertionError("Actual action did not start worker");
        Field threadField = BackgroundJob.class.getDeclaredField("thread");
        threadField.setAccessible(true);
        Thread worker = (Thread) threadField.get(job);
        worker.join(10000);
        if (worker.isAlive()) throw new AssertionError("Synthetic worker timed out");
        screen.func_73876_c();
        if (screen.activity.busy() || field("page").get(screen) != expected)
            throw new AssertionError("Expected " + expected + " got " + field("page").get(screen) + ": " + field("error").get(screen));
    }

    private static void doneActions(MigrationScreen screen, boolean changed) throws Exception {
        String hint = L10n.tr("gtnhclienttweaks.migration.done." + (changed ? "importHint" : "noRestartHint"));
        if (!hint.equals(field("hint").get(screen))) throw new AssertionError("DONE hint must match actual write outcome");
        if (!screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == (changed ? 32 : 33) && b.field_146124_l)
                || screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == (changed ? 33 : 32)))
            throw new AssertionError("DONE offers restart only when actual writes require it");
    }

    private static MigrationScreen restoreFixture(GuiScreen parent, java.nio.file.Path backup) throws Exception {
        MigrationScreen screen = new MigrationScreen(parent);
        screen.field_146294_l = 732;
        screen.field_146295_m = 386;
        screen.func_73866_w_();
        press(screen, 53);
        awaitWorker(screen, MigrationPage.BACKUPS);
        int index = -1;
        for (int i = 0; i < screen.list.rows.size(); i++)
            if (backup.toString().equals(screen.list.rows.get(i).inspectKey)) index = i;
        if (index < 0) throw new AssertionError("Actual backup missing from restore list");
        screen.list.scroll(index);
        screen.func_73864_a(screen.list.left + 12, screen.list.rowY(index) + 5, 0);
        if (field("page").get(screen) != MigrationPage.RESTORE) throw new AssertionError("Actual restore row did not open");
        press(screen, 3);
        awaitWorker(screen, MigrationPage.DONE);
        return screen;
    }

    private static void checkFoundSourceAndDone() throws Exception {
        java.nio.file.Path tmp = java.nio.file.Files.createTempDirectory("ct-source-done");
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.func_71410_x();
        java.io.File previousGame = mc.field_71412_D;
        GuiScreen previousScreen = mc.field_71462_r;
        int previousChanges = mc.screenChanges;
        try {
            java.nio.file.Path target = java.nio.file.Files.createDirectory(tmp.resolve("target"));
            java.nio.file.Path source = java.nio.file.Files.createDirectories(tmp.resolve("old/.minecraft"));
            java.nio.file.Files.write(target.resolve("options.txt"), "soundCategory_music:0.5\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.nio.file.Files.write(source.resolve("options.txt"), "soundCategory_music:0.5\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            java.nio.file.Path sourceShot = java.nio.file.Files.createDirectories(source.resolve("screenshots")).resolve("actual.png");
            java.nio.file.Files.write(sourceShot, new byte[]{7,8,9});
            java.nio.file.Path targetShot = target.resolve("screenshots/actual.png");
            mc.field_71412_D = target.toFile();
            GuiScreen parent = new GuiScreen();
            MigrationScreen screen = new MigrationScreen(parent);
            screen.field_146294_l = 732;
            screen.field_146295_m = 386;
            field("task").set(screen, HomePage.Task.INSTANCE);
            field("page").set(screen, MigrationPage.SOURCE);
            // No disk scan worker is started: inject the exact live result through its real bounded publication API.
            BackgroundJob old = new BackgroundJob("disk", null, null);
            screen.activity.attach(old, "disk", true, true);
            SourceBrowser.DiskScan disk = browser(screen).begin();
            DiscoveredSource found = new DiscoveredSource(source, false, "Actual fixture", "Actual fixture");
            if (!disk.live.record(found)) throw new AssertionError("Fixture live result rejected");
            screen.func_73866_w_();
            screen.func_73876_c();
            click(screen, 0, false);
            if (screen.activity.current() == old || !screen.activity.busy() || browser(screen).scanning()
                || disk.live.record(new DiscoveredSource(tmp.resolve("late"), false, "late", "late")))
                throw new AssertionError("Choosing found client must seal and detach old disk job before actual source preview");
            Field completed = BackgroundJob.class.getDeclaredField("completed");
            completed.setAccessible(true);
            completed.set(old, (Runnable) () -> { throw new AssertionError("Late old discovery completed on new screen"); });
            awaitWorker(screen, MigrationPage.SELECT);
            MigrationPreview preview = (MigrationPreview) field("reviewed").get(screen);
            if (!preview.source.path.equals(source.toAbsolutePath().normalize())) throw new AssertionError("Actual selected preview is the found client");
            press(screen, 23);
            press(screen, 3);
            press(screen, 3);
            awaitWorker(screen, MigrationPage.DONE);
            if (!java.util.Arrays.equals(java.nio.file.Files.readAllBytes(targetShot), new byte[]{7,8,9}))
                throw new AssertionError("Actual import did not write chosen source data");
            java.nio.file.Path backup = (java.nio.file.Path) field("resultDir").get(screen);
            if (backup == null) throw new AssertionError("Actual import must produce a recovery record");
            doneActions(screen, true);
            press(screen, 0);
            if (mc.field_71462_r != parent) throw new AssertionError("DONE left Back must return to actual parent without quitting");
            MigrationScreen restore = restoreFixture(parent, backup);
            if (java.nio.file.Files.exists(targetShot) || field("restoreUndoDir").get(restore) == null)
                throw new AssertionError("Actual write restore must remove owned file and produce undo backup");
            doneActions(restore, true);
            press(restore, 0);
            if (mc.field_71462_r != parent) throw new AssertionError("Written recovery Back must return to parent");
            MigrationScreen noWrite = restoreFixture(parent, backup);
            if (java.nio.file.Files.exists(targetShot) || field("restoreUndoDir").get(noWrite) != null)
                throw new AssertionError("Repeating already restored backup must actually have no write/undo backup");
            doneActions(noWrite, false);
            press(noWrite, 33);
            if (field("page").get(noWrite) != MigrationPage.HOME)
                throw new AssertionError("No-write DONE Home returns to migration home without quitting");
        } finally {
            mc.field_71412_D = previousGame;
            mc.field_71462_r = previousScreen;
            mc.screenChanges = previousChanges;
            try (java.util.stream.Stream<java.nio.file.Path> paths = java.nio.file.Files.walk(tmp)) {
                for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) paths.sorted(java.util.Comparator.reverseOrder())::iterator)
                    java.nio.file.Files.deleteIfExists(p);
            }
        }
    }

    private static void hoverDiskRow(MigrationScreen screen, int x, int y) {
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(x, y, 0);
        if (screen.list.useSidePanel || screen.list.inspectedRow != null || screen.list.fullDetail
                || screen.list.rows.stream().anyMatch(row -> row.detailCard != null))
            throw new AssertionError("Instance list must not have a second detail surface");
        screen.func_73864_a(x, y, 1);
        if (screen.list.inspectedRow != null || screen.list.fullDetail || !screen.activity.busy())
            throw new AssertionError("Hover and right click remain non-actionable while scanning");
    }

    private static void checkDiskExternalClose(MigrationScreen screen) throws Exception {
        Class<?> jobType = BackgroundJob.class;
        java.lang.reflect.Field completed = jobType.getDeclaredField("completed");
        completed.setAccessible(true);
        java.lang.reflect.Field cancelled = jobType.getDeclaredField("cancelled");
        cancelled.setAccessible(true);
        BackgroundJob closedJob = new BackgroundJob("", null, null);
        SourceBrowser.DiskScan scan = browser(screen).begin();
        gtnhclienttweaks.migration.discovery.InstanceDiscovery.LiveScan live = scan.live;
        DiscoveredSource pending = new DiscoveredSource(
            Paths.get("test-close-pending").toAbsolutePath(), false, "Close Pending", "Test fixture");
        live.record(pending);
        screen.activity.attach(closedJob, "", true, false);
        screen.func_73866_w_();
        List<?> oldButtons = new java.util.ArrayList<>(screen.field_146292_n);
        List<?> oldSources = new java.util.ArrayList<>(browser(screen).sources);
        java.nio.file.Path blockedGame = java.nio.file.Files.createTempFile("close-scan-ui", ".tmp");
        java.io.File original = screen.field_146297_k.field_71412_D;
        try {
            screen.field_146297_k.field_71412_D = blockedGame.toFile();
            screen.func_146281_b();
        } finally {
            screen.field_146297_k.field_71412_D = original;
            java.nio.file.Files.deleteIfExists(blockedGame);
        }
        if (!cancelled.getBoolean(closedJob) || screen.activity.current() != null
            || screen.activity.busy() || live.record(new DiscoveredSource(
                Paths.get("test-close-late").toAbsolutePath(), false, "Close Late", "Test fixture"))
            || !live.sealAndSnapshot().equals(java.util.Collections.singletonList(pending))
            || !oldButtons.equals(screen.field_146292_n) || !oldSources.equals(browser(screen).sources)) {
            throw new AssertionError("Closing should seal pending hits and detach without rebuilding or editing closed UI");
        }
        completed.set(closedJob, (Runnable) () -> { throw new AssertionError("Closed scan changed the screen"); });
        screen.func_73876_c();
        screen.func_73866_w_();
        screen.func_73876_c();

        BackgroundJob writingJob = new BackgroundJob("", null, null);
        screen.activity.attach(writingJob, "", false, true);
        screen.func_146281_b();
        if (cancelled.getBoolean(writingJob) || screen.activity.current() != null) {
            throw new AssertionError("Closing should detach, not cancel an irrevocable write");
        }
        screen.func_73866_w_();
    }

    private static void checkSourceBusy(MigrationScreen screen, int index, boolean escape) throws Exception {
        // A scan can finish on the worker, but only the next UI tick can consume its result.
        // This lets us test cancellation deterministically without sleeping or using real game data.
        click(screen, index, false);
        if (!screen.activity.busy() || screen.field_146292_n.stream().anyMatch(b -> b.field_146124_l))
            throw new AssertionError("Scanning must disable the background controls");
        screen.activity.busySinceMs = 0L;
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(screen.frame.left + 6, screen.list.listY + 6, 0);
        GuiButton cancel = screen.activity.cancelBusyBtn;
        if (cancel == null || !screen.field_146292_n.contains(cancel) || !cancel.field_146124_l
                || !cancel.field_146126_j.equals(L10n.tr("gtnhclienttweaks.migration.btn.cancel"))
                || cancel.field_146128_h != screen.frame.left)
            throw new AssertionError("Cancel must replace Back in the existing footer");
        int listEnd = screen.list.detailBottom;
        if (screen.field_146289_q.lines.entrySet().stream().noneMatch(line -> line.getKey() >= listEnd
                && line.getKey() + 9 <= cancel.field_146129_i && !line.getValue().isEmpty()))
            throw new AssertionError("Scan status must fit between the list and the footer controls");
        if (screen.list.useSidePanel
                && screen.list.inspectedRow != screen.list.rows.get(index))
            throw new AssertionError("Scan preview jumped away from the clicked source");
        if (escape) screen.func_73869_a((char) 0, 1);
        else screen.func_73864_a(cancel.field_146128_h + 4, cancel.field_146129_i + 4, 0);
        screen.func_73876_c();
        if (screen.activity.busy() || !"SOURCE".equals(field("page").get(screen).toString())
                || !field("error").get(screen).toString().isEmpty())
            throw new AssertionError("Cancelled scan must leave the source page usable");
        if (screen.list.useSidePanel
                && screen.list.inspectedRow != screen.list.rows.get(index))
            throw new AssertionError("Cancelled scan lost the inspected source");
    }

    @SuppressWarnings("unchecked")
    private static void checkSourceCardsAndImportNote(MigrationScreen screen) throws Exception {
        for (Object t : field("task").getType().getEnumConstants()) {
            if ("ZIP".equals(t.toString())) field("task").set(screen, t);
        }
        List<DiscoveredSource> sources = browser(screen).sources;
        sources.clear();
        sources.add(new DiscoveredSource(
            Paths.get("/opt/ExampleLauncher/instances/GTNH290/.minecraft/clienttweaks/packages/custom.zip"),
            true,
            "custom.zip",
            "/opt/ExampleLauncher/instances/GTNH290/.minecraft/clienttweaks/packages",
            "GTNH290",
            "GTNH 2.9.0",
            "2026-12-15 10:55:04",
            "my test note",
            "2.9-9.9.9",
            2048L,
            1700000000000L,
            2,
            1,
            1,
            1,
            14,
            java.util.Collections.singletonList("Test World")
        ));
        sources.add(new DiscoveredSource(
            Paths.get("/opt/legacy.zip"),
            true,
            "legacy.zip",
            "/opt",
            "",
            "",
            "",
            "",
            "",
            512L,
            1700000000000L
        ));
        for (Object p : field("page").getType().getEnumConstants()) {
            if ("SOURCE".equals(p.toString())) field("page").set(screen, p);
        }
        field("input").set(screen, "");
        screen.func_73866_w_();
        GuiButton zipBack = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 0).findFirst().get();
        GuiButton zipBrowse = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 12).findFirst().get();
        GuiButton zipLoad = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 10).findFirst().get();
        GuiButton zipRefresh = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 11).findFirst().get();
        if (!zipBrowse.field_146124_l || zipLoad.field_146124_l) {
            throw new AssertionError("SOURCE Load button must start disabled while Browse stays enabled");
        }
        GuiTextField srcField = (GuiTextField) field("field").get(screen);
        boolean separatePath = srcField.yPos + srcField.height <= zipBack.field_146129_i;
        if (srcField.xPos < screen.frame.left || srcField.xPos + srcField.width > screen.frame.actionRight
                || (!separatePath && (srcField.xPos < zipBack.field_146128_h + zipBack.field_146120_f
                    || srcField.xPos + srcField.width > zipBrowse.field_146128_h))
                || (separatePath && screen.frame.listEnd > srcField.yPos)) {
            throw new AssertionError("SOURCE path controls must fit without overlapping list or footer navigation");
        }
        screen.func_73864_a(srcField.xPos + 2, srcField.yPos + 2, 0);
        screen.func_73869_a('a', 0);
        if (!zipLoad.field_146124_l) {
            throw new AssertionError("Typing path must enable SOURCE Load button");
        }
        field("input").set(screen, "");
        screen.func_73866_w_();
        boolean expectSide = screen.field_146294_l >= 640;
        if (expectSide && screen.list.inspectedRow == null) {
            throw new AssertionError("Wide SOURCE must default-preview first item before hover");
        }
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        if (screen.list.rowH != (expectSide ? 36 : 46)) {
            throw new AssertionError("ZIP source row height mismatch for side panel=" + expectSide);
        }
        if (screen.list.useSidePanel != expectSide) {
            throw new AssertionError("Side panel responsiveness mismatch at width " + screen.field_146294_l);
        }
        if (expectSide) {
            int rEdge = screen.frame.right;
            int dLeft = screen.list.detailLeft;
            int dRight = screen.list.detailRight;
            int pRight = screen.frame.panelRight;
            if (dLeft < rEdge + 18 || dRight > pRight || dRight - dLeft < 180) {
                throw new AssertionError("Right detail panel geometry mismatch");
            }
            screen.field_146289_q.lines.clear();
            screen.func_73863_a(screen.frame.left + 12, screen.list.listY + 10, 0);
            String sideDrawn = String.join("\n", screen.field_146289_q.drawn);
            if (!sideDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.label.packExported"))
                    || !sideDrawn.contains("2026-12-15 10:55"))
                throw new AssertionError("Missing export time in the package details: " + sideDrawn);
            if (screen.list.inspectedRow == null
                    || !sideDrawn.replace("\n", "").replace('\\', '/').contains("clienttweaks/packages")
                    || !sideDrawn.contains("GTNH-ClientTweaks v9.9")
                    || !sideDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.label.newerMod"))
                    || !sideDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.label.contents"))
                    || !sideDrawn.contains(L10n.tr("gtnhclienttweaks.migration.detail.contentsWithFiles", 5, 14))
                    || !sideDrawn.contains("Test World")) {
                throw new AssertionError("Side detail panel missing expected metadata: " + sideDrawn);
            }
        }
        for (String lineText : screen.field_146289_q.drawn) {
            if (lineText.startsWith("    1-")) {
                throw new AssertionError("Range status must not have leading spaces: [" + lineText + "]");
            }
        }
        String rendered = String.join("\n", screen.field_146289_q.drawn);
        ItemList.Row zipRow = screen.list.rows.get(0);
        if (!zipRow.description.replace('\\', '/').contains("clienttweaks/packages")
                || zipRow.description.contains("2026-12-15"))
            throw new AssertionError("Package row metadata must use the directory, not export time: " + zipRow.description);
        if (!rendered.replace('\\', '/').contains("packages"))
            throw new AssertionError("Package row should retain directory tail");
        if (!zipRow.detailCard.entries.stream().anyMatch(e -> e.value.replace('\\', '/')
                .contains("clienttweaks/packages/custom.zip")))
            throw new AssertionError("Package detail must retain the actual complete source ZIP path");
        if (!rendered.contains("custom")
                || !rendered.contains("my test note")
                || rendered.contains("来自 ") || rendered.contains("From ")
                || (screen.field_146294_l >= 732 && (!rendered.contains("custom.zip")
                    || !rendered.contains("GTNH290 (GTNH 2.9.0)")
                    || !rendered.contains(L10n.tr("gtnhclienttweaks.migration.source.newerModTag"))
                    || !rendered.contains("2 KB")))) {
            throw new AssertionError("Source card missing expected metadata: " + rendered);
        }
        for (String lineText : screen.field_146289_q.drawn) {
            if (lineText.contains("gtnhclienttweaks.") || lineText.contains("Format error:")) {
                throw new AssertionError("Untranslated text on SOURCE: " + lineText);
            }
        }

        // Verify Task.INSTANCE also exposes Browse button and modpack version card.
        checkSourceBusy(screen, 1, false);

        for (Object t : field("task").getType().getEnumConstants()) {
            if ("INSTANCE".equals(t.toString())) field("task").set(screen, t);
        }
        sources.clear();
        sources.add(new DiscoveredSource(
            Paths.get("/opt/instances/GTNH290/.minecraft"),
            false,
            "GTNH290",
            "/opt/instances/GTNH290",
            "GTNH290",
            "GTNH 2.9.0",
            "",
            "",
            "",
            0L,
            1700000000000L
        ));
        screen.func_73866_w_();
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        String oldClientHint = L10n.tr("gtnhclienttweaks.migration.source.dirHint");
        int subtitleY = screen.frame.panelTop + 23;
        if (screen.list.listY != subtitleY + 9 + 10)
            throw new AssertionError("Source content follows the shared ten-pixel subtitle gap");
        if (!oldClientHint.equals(screen.field_146289_q.lines.get(subtitleY))) {
            throw new AssertionError("Old client subtitle must be rendered in full at width "
                + screen.field_146294_l + ": " + screen.field_146289_q.lines.get(subtitleY));
        }
        GuiButton browse = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 12).findFirst().get();
        GuiButton load = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 10).findFirst().get();
        GuiButton refresh = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 11).findFirst().get();
        GuiButton fullScan = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 13).findFirst().get();
        GuiButton back = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 0).findFirst().get();
        if (!browse.field_146124_l || !fullScan.field_146124_l
                || !L10n.tr("gtnhclienttweaks.migration.btn.scanDisks").equals(fullScan.field_146126_j)
                || fullScan.field_146129_i != refresh.field_146129_i || fullScan.field_146129_i != back.field_146129_i
                || back.field_146128_h + back.field_146120_f > fullScan.field_146128_h
                || fullScan.field_146128_h + fullScan.field_146120_f > refresh.field_146128_h
                || field("fieldY").getInt(screen) != browse.field_146129_i + 2
                || load.field_146129_i != browse.field_146129_i
                || browse.field_146128_h != fullScan.field_146128_h
                || browse.field_146120_f != fullScan.field_146120_f
                || load.field_146128_h != refresh.field_146128_h
                || load.field_146120_f != refresh.field_146120_f
                || browse.field_146129_i + browse.field_146121_g >= fullScan.field_146129_i
                || field("fieldX").getInt(screen) + field("fieldW").getInt(screen) > browse.field_146128_h
                || (browse.field_146128_h + browse.field_146120_f > load.field_146128_h)) {
            throw new AssertionError("Search belongs beside Refresh; typed path and Browse must fit in their own row");
        }
        String instRendered = String.join("\n", screen.field_146289_q.drawn);
        String instFlat = instRendered.replace("\n", "").replace('\\', '/');
        if (!instRendered.contains("GTNH290")
                || (screen.field_146294_l >= 732 && !instRendered.contains("GTNH290 (GTNH 2.9.0)"))
                || !instFlat.contains("/opt/instances/GTNH290")) {
            throw new AssertionError("Old client card missing expected metadata: " + instRendered);
        }

        if (screen.list.useSidePanel || screen.list.rows.stream().anyMatch(r -> r.detailCard != null))
            throw new AssertionError("Instance choices must show their complete paths directly");
        if (expectSide) {
            sources.add(new DiscoveredSource(Paths.get("/opt/instances/GTNH292/.minecraft"),
                false, "GTNH292", "/opt/instances/GTNH292"));
            sources.add(new DiscoveredSource(Paths.get("/opt/instances/GTNH291/.minecraft"),
                false, "GTNH291", "/opt/instances/GTNH291"));
            screen.func_73866_w_();
            checkSourceBusy(screen, 2, true);
        }
        checkDiskPicker(screen);
        checkDiskBusyStatus(screen);
        checkDiskExternalClose(screen);

        MigrationItem selected = MigrationItem.simple(Category.SHOTS, "screenshots/example.png", "Fixture");
        selected.choose(true);
        List<MigrationItem> example = java.util.Collections.singletonList(selected);
        bindFixture(screen, HomePage.Task.ZIP, example, new DiscoveredSource(Paths.get("/opt/imports/custom.zip"),
            true, "custom.zip", "", "GTNH290", "GTNH 2.9.0", "2026-12-15 10:55:04", "my test note",
            "2.9-9.9.9", 2048L, 0L), null);
        press(screen, 3);
        if (screen.frame.importReviewCard == null
                || screen.frame.cardTop != screen.frame.panelTop + 42
                || screen.list.listY <= screen.frame.cardTop + 20) {
            throw new AssertionError("Import REVIEW must render top framed summary card above listY");
        }
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        String reviewDrawn = String.join("\n", screen.field_146289_q.drawn);
        String expectedGameDir = screen.field_146297_k.field_71412_D.toPath()
            .toAbsolutePath().normalize().toString().replace('\\', '/');
        if (!reviewDrawn.contains(L10n.tr("gtnhclienttweaks.migration.review.newerModTitle")))
            throw new AssertionError("Important newer-version warning must be visible");
        String originalInspect = screen.list.inspectedKey;
        screen.func_73863_a(screen.frame.left + 12, screen.frame.cardTop + 12, 0);
        if (!originalInspect.equals(screen.list.inspectedKey) || screen.list.fullDetail)
            throw new AssertionError("Top identity summary does not open hover details");
        DetailRenderer.DetailCard identity = screen.frame.importReviewCard;
        String newerWarning = "zh_CN".equals(I18n.getLanguage())
            ? "该包由 GTNH-ClientTweaks v9.9.9 导出（当前 " + UiChrome.VERSION + "），部分项目可能无法完全兼容"
            : "Exported by GTNH-ClientTweaks v9.9.9 (current " + UiChrome.VERSION + "); some data may not be fully supported";
        if (identity.entries.stream().noneMatch(e -> e.value.equals(newerWarning)))
            throw new AssertionError("Newer package warning must show each version exactly once");
        if (screen.list.rows.stream().anyMatch(r -> "review:identity".equals(r.inspectKey)))
            throw new AssertionError("Source and target must not be duplicated as a tree item");
        if (identity.entries.stream().noneMatch(e -> e.value.replace('\\', '/').contains("/opt/imports/custom.zip"))
                || identity.entries.stream().noneMatch(e -> e.value.replace('\\', '/').contains(expectedGameDir))
                || identity.entries.stream().noneMatch(e -> e.value.contains("my test note")))
            throw new AssertionError("Top identity must preserve full source and target paths and note");

        // Instance review retains both paths without inventing a ZIP note.
        bindFixture(screen, HomePage.Task.INSTANCE, example, new DiscoveredSource(Paths.get("/opt/instances/GTNH284/.minecraft"),
            false, "GTNH284", "", "GTNH284", "GTNH 2.8.4", "", "", 0L, 0L), null);
        press(screen, 3);
        identity = screen.frame.importReviewCard;
        if (identity.entries.stream().noneMatch(e -> e.value.replace('\\', '/').contains("/opt/instances/GTNH284/.minecraft"))
                || identity.entries.stream().noneMatch(e -> e.value.replace('\\', '/').contains(expectedGameDir)))
            throw new AssertionError("Instance review must retain both complete paths at the top");
        if (identity.entries.stream().anyMatch(e -> e.value.contains("my test note")))
            throw new AssertionError("Direct instance has no ZIP note");

        // Verify compact centered DONE summary card (renders full path directly without hover).
        for (Object t : field("task").getType().getEnumConstants()) {
            if ("EXPORT".equals(t.toString())) field("task").set(screen, t);
        }
        screen.exportForm.destination = Paths.get("/opt/exports/custom-pack.zip");
        field("result").set(screen, L10n.tr("gtnhclienttweaks.migration.done.exportTitle", 12));
        screen.exportForm.doneBytes = 4096L;
        screen.exportForm.doneTime = "2026-12-15 11:50";
        screen.exportForm.doneOrigin = "GTNH290 (GTNH 2.9.0)";
        screen.exportForm.doneNote = "export done note";
        screen.exportForm.doneSummary = L10n.tr("gtnhclienttweaks.migration.done.summaryItems", 3,
            L10n.tr("gtnhclienttweaks.migration.done.summaryPersonal", 3));
        for (Object p : field("page").getType().getEnumConstants()) {
            if ("DONE".equals(p.toString())) field("page").set(screen, p);
        }
        screen.func_73866_w_();
        if (!screen.frame.compactLayout) {
            throw new AssertionError("DONE must use compact centered card layout");
        }
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        String doneRendered = String.join("\n", screen.field_146289_q.drawn);
        if (!doneRendered.contains("custom-pack.zip") || !doneRendered.contains("4 KB")
                || !doneRendered.contains("2026-12-15 11:50") || !doneRendered.contains("export done note")
                || !doneRendered.replace("\n", "").replace('\\', '/').contains("/opt/exports")
                || (screen.field_146294_l >= 732 && !doneRendered.contains("GTNH290 (GTNH 2.9.0)"))) {
            throw new AssertionError("Export DONE summary card missing expected details: " + doneRendered);
        }
        for (GuiButton b : screen.field_146292_n) {
            if (b.field_146129_i < 0 || b.field_146129_i + 20 > screen.field_146295_m
                    || b.field_146128_h < 0 || b.field_146128_h + b.field_146120_f > screen.field_146294_l) {
                throw new AssertionError("DONE button out of viewport");
            }
        }
        for (String lineText : screen.field_146289_q.drawn) {
            if (lineText.contains("gtnhclienttweaks.") || lineText.contains("Format error:")) {
                throw new AssertionError("Untranslated text on DONE: " + lineText);
            }
        }
        sources.clear();
    }

    private static String fixtureDigest(byte[] data) throws Exception {
        return java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static void writeUiBackup(java.nio.file.Path backup, boolean complete) throws Exception {
        java.nio.file.Path files = backup.resolve("files");
        java.nio.file.Files.createDirectories(files);
        byte[] original = new byte[64];
        java.nio.file.Files.write(files.resolve("options.txt"), original);
        if (complete) java.nio.file.Files.write(backup.resolve("complete"), new byte[0]);
        String before = fixtureDigest(original), after = fixtureDigest(new byte[]{1});
        String manifest = "{\"formatVersion\":1,\"modVersion\":\"2.9-0.3.0+dev13.abcdef0\","
            + "\"operation\":\"import\",\"source\":\"GTNH290 (GTNH 2.9.0)\","
            + "\"changes\":[[\"options.txt\",\"" + before + "\",\"" + after
            + "\"],[\"servers.dat\",\"-\",\"" + after + "\"]]}";
        byte[] encoded = manifest.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.nio.file.Files.write(backup.resolve("manifest.json"), encoded);
        java.nio.file.Files.write(backup.resolve("manifest.sha256"), fixtureDigest(encoded).getBytes("US-ASCII"));
    }

    private static void checkBackupInspectionAndCard(MigrationScreen screen, int width) throws Exception {
        java.nio.file.Path tmpRoot = java.nio.file.Files.createTempDirectory("backup-ui-test");
        try {
            java.nio.file.Path backupDir = tmpRoot.resolve("20261215-093527-105-4255635523699204764-v1");
            writeUiBackup(backupDir, true);

            BackupTransaction.BackupInfo info = BackupTransaction.inspect(backupDir);
            if (!info.readable || !"import".equals(info.operation)
                    || !"GTNH290 (GTNH 2.9.0)".equals(info.sourceLabel)
                    || info.overwrittenCount != 1 || info.addedCount != 1 || info.backupBytes != 64L
                    || !info.scopeTags.contains(L10n.tr("gtnhclienttweaks.migration.backup.scope.personal"))
                    || !info.scopeTags.contains(L10n.tr("gtnhclienttweaks.migration.cat.serversDat"))) {
                throw new AssertionError("Unexpected BackupInfo parsed from manifest");
            }

            field("backups").set(screen, java.util.Collections.singletonList(backupDir));
            for (Object p : field("page").getType().getEnumConstants()) {
                if ("BACKUPS".equals(p.toString())) field("page").set(screen, p);
            }
            screen.func_73866_w_();
            List<ItemList.Row> bRows = screen.list.rows;
            if (bRows.get(0).description.contains("4255635523699204764")) {
                throw new AssertionError("Backup card row must not expose opaque folder ID");
            }
            screen.field_146289_q.lines.clear();
            screen.func_73863_a(0, 0, 0);
            String rendered = String.join("\n", screen.field_146289_q.drawn);
            if (width < 640 && rendered.contains("4255635523699204764")) {
                throw new AssertionError("Narrow backup card must not draw opaque folder ID");
            }
            if (width >= 732 && !rendered.contains("GTNH290 (GTNH 2.9.0)")) {
                throw new AssertionError("Backup card missing sourceLabel summary: " + rendered);
            }
            if (width >= 640) {
                ItemList.Row inspected = screen.list.inspectedRow;
                // The compatibility font trims rather than wraps; verify the visible prefix and full card value.
                if (!rendered.contains("GTNH-ClientTweaks 2.9-") || inspected == null
                        || inspected.detailCard.entries.stream().noneMatch(e ->
                            "GTNH-ClientTweaks 2.9-v0.3.0+dev13.abcdef0".equals(e.value)))
                    throw new AssertionError("Wide BACKUPS default-preview missing tool version: " + rendered);
                // A long temporary root can wrap the folder ID below the visible card.
                if (!rendered.replace("\n", "").contains("4255635523699204764")) {
                    if (inspected.detailCard.maxScroll <= 0)
                        throw new AssertionError("Backup folder ID must be reachable");
                    inspected.detailCard.drag(screen.field_146295_m);
                    screen.field_146289_q.lines.clear();
                    screen.func_73863_a(0, 0, 0);
                    if (!String.join("", screen.field_146289_q.drawn).contains("4255635523699204764"))
                        throw new AssertionError("Backup folder ID missing after scrolling");
                }
            }
        } finally {
            try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(tmpRoot)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                    try { java.nio.file.Files.deleteIfExists(path); } catch (java.io.IOException ignored) {}
                });
            }
        }
    }

    public static void checkPackOrder(List<MigrationItem> items) throws Exception {
        String previousLang = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (int width : new int[]{320, 732, 1280}) {
                    MigrationScreen screen = new MigrationScreen(null, () -> clickClock);
                    screen.field_146294_l = width;
                    screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
                    field("instance").set(screen, "test");
                    bindFixture(screen, HomePage.Task.INSTANCE, items, fixtureSource(), null);
                    screen.func_73866_w_();
                    press(screen, 20);

                    MigrationItem order = items.stream()
                        .filter(i -> i.category == MigrationItem.Category.PACK_ORDER).findFirst().get();
                    if (order.selected()) throw new AssertionError("PACK_ORDER must not be selected by default");

                    pick(screen, L10n.tr("gtnhclienttweaks.migration.group.extras"), 0, true);
                    pick(screen, L10n.tr("gtnhclienttweaks.migration.cat.packs"), 1, true);

                    List<ItemList.Row> rows = screen.list.rows;
                    int packs = rows.indexOf(rows.stream().filter(r -> "branch:extra:PACKS".equals(r.inspectKey)).findFirst().get());
                    if (!rows.get(packs + 1).name.contains(L10n.tr("gtnhclienttweaks.migration.cat.packOrder"))) {
                        throw new AssertionError("PACK_ORDER must appear first under PACKS");
                    }
                    if (!rows.get(packs + 2).description.contains(L10n.tr("gtnhclienttweaks.migration.pack.active", 2))) {
                        throw new AssertionError("First existing active pack must show Active #2");
                    }

                    pick(screen, "hotbar-ui.zip", 2, false);
                    if (!order.selected()) throw new AssertionError("Selecting active pack must auto-enable PACK_ORDER");
                    rows = screen.list.rows;
                    if (!rows.get(packs + 1).description.contains("2/5")) {
                        throw new AssertionError("PACK_ORDER preview did not update after selecting pack");
                    }

                    pick(screen, L10n.tr("gtnhclienttweaks.migration.cat.packOrder"), 2, false);
                    if (order.selected()) throw new AssertionError("Unchecking PACK_ORDER");
                    pick(screen, "demo", 2, false);
                    if (order.selected()) throw new AssertionError("Manual-off must prevent re-enabling PACK_ORDER");

                    pick(screen, MigrationItem.Category.PACKS.tag(), 1, false);
                    if (!order.selected() || items.stream().anyMatch(i -> i.category == MigrationItem.Category.PACKS && !i.selected())) {
                        throw new AssertionError("PACKS branch toggle must select all packs and PACK_ORDER");
                    }

                    press(screen, 3);
                    if (!"REVIEW".equals(field("page").get(screen).toString())) {
                        throw new AssertionError("Expected REVIEW page");
                    }
                    screen.field_146289_q.lines.clear();
                    screen.func_73863_a(0, 0, 0);
                    for (String lineText : screen.field_146289_q.lines.values()) {
                        if (lineText.contains("gtnhclienttweaks.") || lineText.contains("Format error:")) {
                            throw new AssertionError("Untranslated text on REVIEW: " + lineText);
                        }
                    }
                    for (GuiButton b : screen.field_146292_n) {
                        if (b.field_146126_j.contains("gtnhclienttweaks.") || b.field_146126_j.contains("Format error:")) {
                            throw new AssertionError("Untranslated button on REVIEW: " + b.field_146126_j);
                        }
                    }
                }
            }
        } finally {
            I18n.setLanguage(previousLang);
        }
    }

    public static void checkCustomConfigLabels(List<String> keys) {
        String previousLang = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (String key : keys) {
                    String label = PreferenceNames.resolve(key);
                    if (label == null || label.trim().isEmpty() || label.contains("gtnhclienttweaks.")) {
                        throw new AssertionError("Missing localized label in " + lang + " for " + key + ": " + label);
                    }
                }
            }
        } finally {
            I18n.setLanguage(previousLang);
        }
    }

    public static void checkMatchingRules(java.nio.file.Path source, java.nio.file.Path target) throws Exception {
        MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "2.9.3", m -> {});
        if (preview.coverage.matching(Category.CUSTOM_CFG).isEmpty() || preview.coverage.fileErrors(Category.CUSTOM_CFG).isEmpty()
                || preview.items.stream().anyMatch(i -> i.category == MigrationItem.Category.CUSTOM_CFG))
            throw new AssertionError("Matching and unreadable rules belong in inspection only");
    }

    private static boolean editable(ItemList.Row row) {
        return row.detailCard != null && row.detailCard.entries.stream().anyMatch(e -> e.toggle != null);
    }

    private static void clickDetail(MigrationScreen screen, String text) {
        ItemList list = screen.list;
        FontRenderer font = screen.field_146289_q;
        DetailRenderer.DetailCard card = list.inspectedRow.detailCard;
        if (card.comparison == DetailRenderer.Comparison.IMPORT) {
            DetailRenderer.DetailEntry target = card.entries.stream().filter(e -> e.change != null && e.toggle != null
                && (card.comparison.skip(e.change).equals(text) || card.comparison.apply(e.change).equals(text)))
                .findFirst().orElseThrow(() -> new AssertionError("Missing setting for desired choice " + text));
            boolean desired = card.comparison.apply(target.change).equals(text);
            GuiScreen.rectangles = new java.util.ArrayList<>();
            try {
                for (int attempt = 0; attempt < 80; attempt++) {
                    font.lines.clear();
                    GuiScreen.rectangles.clear();
                    screen.func_73863_a(list.detailLeft + 10, list.detailTop + 40, 0);
                    int[] title = font.positions.entrySet().stream().filter(e -> !e.getKey().isEmpty()
                            && target.value.startsWith(e.getKey()) && e.getValue()[0] == list.detailLeft + 14)
                        .map(java.util.Map.Entry::getValue).min(java.util.Comparator.comparingInt(at -> at[1])).orElse(null);
                    int[] button = title == null ? null : VerifyCompareTable.buttons().stream()
                        .filter(r -> r[0] > list.detailLeft && r[2] < list.detailRight && r[3] > title[1])
                        .findFirst().orElse(null);
                    if (button != null) {
                        String expectedAction = target.checked
                            ? target.change.before == null ? L10n.tr("gtnhclienttweaks.migration.compare.cancelMissing")
                                : L10n.tr("gtnhclienttweaks.migration.compare.cancel", target.change.before)
                            : L10n.tr("gtnhclienttweaks.migration.compare.bring", target.change.value);
                        // Duplicate labels ("Cancel, keep 0", etc.) still have separate painted lines.
                        int[] action = font.lines.entrySet().stream().filter(e -> !e.getValue().isEmpty()
                                && expectedAction.startsWith(e.getValue()) && font.lineX.get(e.getKey()) > button[0]
                                && font.lineX.get(e.getKey()) < button[2] && e.getKey() >= button[1]
                                && e.getKey() + 9 <= button[3])
                            .map(e -> new int[]{font.lineX.get(e.getKey()), e.getKey()})
                            .min(java.util.Comparator.comparingInt(at -> at[1])).orElse(null);
                        if (action != null) {
                            int scroll = card.scrollY;
                            if (target.checked != desired) screen.func_73864_a(action[0], action[1] + 2, 0);
                            else screen.func_73864_a(title[0], title[1], 0);
                            if (list.inspectedRow.detailCard.scrollY != scroll)
                                throw new AssertionError("Action/read-only value reset detail scroll");
                            if (list.inspectedRow.detailCard.entries.stream().noneMatch(e -> e.change != null
                                    && e.value.equals(target.value) && e.rawKey.equals(target.rawKey) && e.checked == desired))
                                throw new AssertionError("Migration action must affect the exact named setting");
                            return;
                        }
                    }
                    if (!card.scroll(-1)) break;
                }
                throw new AssertionError("Unreachable actual migration action: " + text + " " + font.drawn);
            } finally {
                GuiScreen.rectangles = null;
            }
        }
        for (int attempt = 0; attempt < 30; attempt++) {
            font.lines.clear();
            screen.func_73863_a(list.detailLeft + 10, list.detailTop + 40, 0);
            int[] at = font.positions.get(text);
            if (at != null && at[0] >= list.detailLeft) {
                int scroll = card.scrollY;
                screen.func_73864_a(at[0] + 1, at[1] + 2, 0);
                if (list.inspectedRow.detailCard.scrollY != scroll)
                    throw new AssertionError("Selection reset detail scroll");
                return;
            }
            if (!card.scroll(-1)) break;
        }
        throw new AssertionError("Unreachable detail: " + text + " " + font.drawn);
    }

    private static void checkSelectionSurfaces(MigrationScreen screen) {
        ItemList list = screen.list;
        try {
            GuiScreen.rectangles = new java.util.ArrayList<>();
            screen.func_73863_a(list.detailLeft + 20, list.detailTop + 40, 0);
            boolean focus = false, outline = false, branch = false, editorSurface = false;
            for (int[] rect : GuiScreen.rectangles) {
                boolean left = !list.fullDetail && rect[0] >= list.left && rect[2] <= list.right
                    && rect[1] >= list.listY && rect[3] <= list.detailBottom;
                boolean right = rect[0] >= list.detailLeft && rect[2] <= list.detailRight
                    && rect[1] >= list.detailTop && rect[3] <= list.detailBottom;
                if (left && rect[4] == UiChrome.FOCUS_BG && rect[0] == list.rowLeft(list.inspectedRow) + 1
                        && rect[2] == list.right - 1) focus = true;
                if (left && rect[4] == UiChrome.FOCUS_EDGE && rect[0] == list.rowLeft(list.inspectedRow)
                        && rect[2] == list.right) outline = true;
                if (left && rect[4] == UiChrome.TREE_LINE && rect[2] == list.rowLeft(list.inspectedRow)
                        && rect[3] - rect[1] == 1) branch = true;
                if (right && rect[2] - rect[0] > 30 && rect[3] - rect[1] >= 9
                        && (rect[4] == 0xff242424 || rect[4] == 0xff343434)) editorSurface = true;
            }
            if (!editorSurface || list.useSidePanel && !(focus && outline && branch))
                throw new AssertionError("Missing tree connector, focused row or editor choices");
        } finally {
            GuiScreen.rectangles = null;
        }
    }

    private static void checkRightActions(int width) throws Exception {
        MigrationItem game = MigrationItem.simple(Category.GAME, "options.txt", "Game");
        game.choose(true);
        MigrationScreen screen = selectionScreen(width, game);
        ItemList list = screen.list;
        ItemList.Row group = list.rows.stream().filter(r -> "branch:personal".equals(r.inspectKey)).findFirst().get();
        int index = list.rows.indexOf(group), rowY = list.rowY(index) + 8;
        int start = SelectionView.disclosureStart(list), check = SelectionView.checkboxStart(list);
        if (start - check != SelectionView.CHECK_WIDTH || list.right - start != SelectionView.DISCLOSURE_WIDTH
                || start - check > 30 || list.right - start > 30
                || SelectionView.bodyRight(list, group) != check || check <= list.rowLeft(group) + 120)
            throw new AssertionError("Aligned checkbox and rightmost disclosure must use adjacent compact targets");
        int initialSize = list.rows.size();
        String focus = list.inspectedKey;
        // The aligned checkbox acts on data only, even on a collapsed row.
        screen.func_73864_a(check, rowY, 0);
        if (game.selected() || list.rows.size() != initialSize || !focus.equals(list.inspectedKey) || list.fullDetail)
            throw new AssertionError("Right checkbox must not inspect or expand");
        screen.func_73864_a(start - 1, rowY, 0);
        if (!game.selected() || list.rows.size() != initialSize || !focus.equals(list.inspectedKey))
            throw new AssertionError("The checkbox's rightmost pixel must not trigger expansion");
        // The 0.4.0 row surfaces, focus outline and solid control marks return; hit targets stay on the right.
        try {
            GuiScreen.rectangles = new java.util.ArrayList<>();
            screen.func_73863_a(start, rowY, 0);
            int groupLeft = list.rowLeft(group);
            boolean fullRowFocus = GuiScreen.rectangles.stream().anyMatch(r -> r[0] == groupLeft + 1
                && r[2] == list.right - 1 && r[4] == UiChrome.FOCUS_BG);
            boolean focusEdge = GuiScreen.rectangles.stream().anyMatch(r -> r[0] == groupLeft
                && r[2] == list.right && r[4] == UiChrome.FOCUS_EDGE);
            boolean node = GuiScreen.rectangles.stream().anyMatch(r -> r[0] >= list.left && r[2] < check
                && r[2] - r[0] == 3 && r[3] - r[1] == 3 && r[4] == UiChrome.TREE_LINE);
            boolean individualCards = GuiScreen.rectangles.stream().anyMatch(r -> r[0] >= list.left
                && r[2] <= list.right && r[1] >= list.listY && r[2] - r[0] > 50 && r[4] == UiChrome.CARD_BG);
            boolean greenSquare = GuiScreen.rectangles.stream().anyMatch(r -> r[0] >= check && r[2] <= start
                && r[2] - r[0] == 11 && r[3] - r[1] == 1 && r[4] == (0xff000000 | UiChrome.ACCENT_GREEN));
            boolean solidArrow = GuiScreen.rectangles.stream().anyMatch(r -> r[0] >= start && r[2] <= list.right
                && r[2] - r[0] == 1 && r[3] - r[1] == 7 && r[4] == (0xff000000 | UiChrome.ACCENT_GOLD));
            boolean hoveredBlock = GuiScreen.rectangles.stream().anyMatch(r -> r[0] >= check
                && r[2] <= list.right && r[2] - r[0] > 10 && r[4] == UiChrome.CARD_HOVER);
            if (node || !individualCards || !greenSquare || !solidArrow || hoveredBlock
                    || list.useSidePanel && !(fullRowFocus && focusEdge))
                throw new AssertionError("Restore the original translucent rows, focus outline and compact filled controls without leading markers");
            GuiScreen.rectangles.clear();
            screen.func_73863_a(check, rowY, 0);
            if (GuiScreen.rectangles.stream().anyMatch(r -> r[0] >= check && r[2] <= list.right
                    && r[2] - r[0] > 10 && r[4] == UiChrome.CARD_HOVER))
                throw new AssertionError("Checkbox hover must not paint a separate rectangular background");
        } finally {
            GuiScreen.rectangles = null;
        }
        screen.func_73864_a(start, rowY, 0);
        if (list.rows.size() <= initialSize || !game.selected() || !focus.equals(list.inspectedKey) || list.fullDetail)
            throw new AssertionError("The left boundary of the expansion column must expand only");
        group = list.rows.get(index);
        ItemList.Row leaf = list.rows.stream().filter(r -> r.depth == 1 && r.children == null && r.mark != null).findFirst().get();
        if (SelectionView.bodyRight(list, leaf) != check)
            throw new AssertionError("A leaf has no expansion control and keeps its checkbox aligned");
        int expandedSize = list.rows.size(), leafIndex = list.rows.indexOf(leaf);
        list.scroll(index);
        if (leafIndex >= list.offset && leafIndex < list.offset + list.capacity) {
            singleClick(screen, list.right - 1, list.rowY(leafIndex) + 8);
            if (!game.selected() || list.rows.size() != expandedSize || list.fullDetail == list.useSidePanel
                    || !leaf.inspectKey.equals(list.inspectedKey))
                throw new AssertionError("The empty arrow slot on leaf rows must inspect without changing selection");
            if (list.fullDetail) press(screen, 0);
        }
        singleClick(screen, SelectionView.bodyRight(list, group) - 1, list.rowY(index) + 8);
        if (!"branch:personal".equals(list.inspectedKey) || list.rows.size() != expandedSize
                || !game.selected() || list.fullDetail == list.useSidePanel)
            throw new AssertionError("Body edge must inspect, never toggle the adjacent action");
        if (list.fullDetail) press(screen, 0);
        // Clicking the rightmost arrow edge collapses, never touching the neighboring checkbox.
        screen.func_73864_a(list.right - 1, list.rowY(index) + 8, 0);
        if (list.rows.size() != initialSize || !game.selected() || !"branch:personal".equals(list.inspectedKey))
            throw new AssertionError("Expansion right boundary must not be interpreted as the checkbox");
    }

    private static void checkMixedSelection(int width) throws Exception {
        List<MigrationItem> items = new java.util.ArrayList<>();
        MigrationItem ore = MigrationItem.simple(Category.VP_CLIENT, "World_1", "Ore");
        ore.assessRisk(MigrationItem.Risk.VP_PLAYER);
        items.add(ore);
        for (int i = 0; i < 18; i++) {
            MigrationItem map = MigrationItem.simple(Category.JM_MP, "Map_" + i, "Map");
            map.assessRisk(i < 2 ? MigrationItem.Risk.JM_CONFLICT : null);
            items.add(map);
        }
        for (int i = 0; i < 6; i++) {
            MigrationItem server = MigrationItem.server(i, "server" + i + ".example.org", "Server " + i);
            server.choose(true);
            items.add(server);
        }
        MigrationScreen screen = selectionScreen(width, items);
        ItemList list = screen.list;
        String title = L10n.tr("gtnhclienttweaks.migration.group.multiplayer");
        pick(screen, title, 0, true);
        ItemList.Row root = list.rows.stream().filter(r -> r.name.equals(title)).findFirst().get();
        int index = list.rows.indexOf(root);
        if (root.mark != ItemList.Mark.ALL || !"22/25".equals(root.rightMeta)
                || !root.description.equals(L10n.tr("gtnhclienttweaks.migration.group.pending", 3)))
            throw new AssertionError("Only ordinary items determine the checkbox, all items determine the total");
        List<DetailRenderer.DetailEntry> summary = new java.util.ArrayList<>();
        for (DetailRenderer.DetailEntry entry : root.detailCard.entries)
            if (entry.fileCounts != null) summary.add(entry);
        if (!summary.get(0).value.equals(Category.SERVERS_DAT.tag())
                || !summary.get(0).fileCounts.equals(DetailContent.itemsSelected(6, 6))
                || summary.get(0).trailingColor != UiChrome.ACCENT_GREEN
                || !summary.get(1).value.equals(Category.JM_MP.tag())
                || !summary.get(1).fileCounts.contains(DetailContent.itemsSelected(16, 18))
                || !summary.get(1).fileCounts.contains(DetailContent.selectionLabel(true, true))
                || summary.get(1).trailingColor != UiChrome.ACCENT_GOLD
                || !summary.get(2).value.equals(Category.VP_CLIENT.tag())
                || !summary.get(2).fileCounts.equals(DetailContent.itemsSelected(0, 1))
                || summary.get(2).trailingColor != UiChrome.TEXT_MUTED
                || root.detailCard.entries.stream().noneMatch(e -> e.value.equals(ore.risk()))
                || root.detailCard.entries.stream().noneMatch(e -> e.value.equals("Map_1")))
            throw new AssertionError("Show actual selection state, risks and categories in tree order");

        FontRenderer font = new FontRenderer();
        for (int i = index; i <= index + Category.ONLINE.size(); i++) {
            ItemList.Row row = list.rows.get(i);
            font.lines.clear();
            list.rowView.draw(list, font, row, 0, row.inactive ? 15 : 26, false, 0);
            String name = font.drawn.stream().filter(t -> !t.isEmpty() && row.name.startsWith(t.replace("...", "")))
                .findFirst().orElseThrow(() -> new AssertionError("Missing row title " + row.name));
            int x = font.positions.get(name)[0];
            if (x != list.rowLeft(row) + SelectionView.TITLE_INSET)
                throw new AssertionError("Names must share the original text inset, with checkboxes aligned on the right");
            if (row == root && !font.drawn.contains(root.description))
                throw new AssertionError("Individual review notice must fit without the detail panel");
            if (row.rightMeta.isEmpty()) continue;
            String count = " (" + row.rightMeta + ")";
            int metaX = font.positions.get(count)[0];
            if (metaX != x + font.func_78256_a(name) || metaX + font.func_78256_a(count) > SelectionView.textRight(list, row))
                throw new AssertionError("Counts belong beside the title, clear of the disclosure arrow");
            if (row == root && (font.colors.get(name) != UiChrome.ACCENT_GREEN || font.colors.get(count) != UiChrome.ACCENT_GOLD))
                throw new AssertionError("Original green selections and yellow pending confirmations remain distinct");
        }
        pick(screen, title, 0, false);
        if (list.rows.get(index).mark != ItemList.Mark.NONE || !"0/25".equals(list.rows.get(index).rightMeta))
            throw new AssertionError("Checked group must clear ordinary items");
        pick(screen, title, 0, false);
        if (list.rows.get(index).mark != ItemList.Mark.ALL || items.stream().anyMatch(i -> i.selected() != (i.risk() == null)))
            throw new AssertionError("Reselecting ordinary items must leave risks pending");
    }

    private static void checkServerRowIdentity(int width) throws Exception {
        MigrationItem first = MigrationItem.server(0, "shared.example.org", "First fixture");
        MigrationItem second = MigrationItem.server(1, "shared.example.org", "Second fixture");
        first.choose(true);
        second.choose(true);
        MigrationScreen screen = selectionScreen(width, java.util.Arrays.asList(first, second));
        String online = L10n.tr("gtnhclienttweaks.migration.group.multiplayer");
        pick(screen, online, 0, true);
        pick(screen, Category.SERVERS_DAT.tag(), 1, true);
        ItemList list = screen.list;
        List<ItemList.Row> leaves = new java.util.ArrayList<>();
        for (ItemList.Row row : list.rows) if (row.inspectKey.startsWith("leaf:SERVERS_DAT:")) leaves.add(row);
        if (leaves.size() != 2 || leaves.get(0).inspectKey.equals(leaves.get(1).inspectKey))
            throw new AssertionError("Separate server records at the same address need separate inspection identities");
        inspect(screen, second.serverLabel, 2);
        String key = list.inspectedKey;
        if (!second.serverLabel.equals(list.inspectedRow.detailCard.heading))
            throw new AssertionError("Inspect the exact duplicate-address server");
        if (list.fullDetail) press(screen, 0);
        pick(screen, first.serverLabel, 2, false);
        if (first.selected() || !second.selected() || !key.equals(list.inspectedKey))
            throw new AssertionError("Selecting a sibling must not change duplicate-address inspection identity");
        if (!list.useSidePanel) inspect(screen, second.serverLabel, 2);
        if (!second.serverLabel.equals(list.inspectedRow.detailCard.heading))
            throw new AssertionError("Refreshing must retain the second server's own details");
    }

    private static void checkExtraScanNotice() {
        gtnhclienttweaks.migration.model.ScanCoverage coverage = new gtnhclienttweaks.migration.model.ScanCoverage();
        gtnhclienttweaks.migration.model.ScanCoverage.Status read =
            gtnhclienttweaks.migration.model.ScanCoverage.Status.READ;
        String path = "resourcepacks/incomplete/assets";
        coverage.fileError(Category.PACKS, path, read);
        MigrationItem complete = MigrationItem.simple(Category.PACKS, "resourcepacks/complete.zip", "Pack");
        List<ItemList.Row> roots = new java.util.ArrayList<>();

        for (boolean mixed : new boolean[]{false, true}) {
            roots.clear();
            SelectionTree.render(new MigrationSelection(mixed ? java.util.Collections.singletonList(complete) : java.util.Collections.emptyList()),
                roots, false, coverage, () -> {}, item -> {});
            ItemList.Row extra = roots.stream().filter(r -> r.name.equals(L10n.tr("gtnhclienttweaks.migration.group.extras")))
                .findFirst().orElseThrow(() -> new AssertionError("Missing resources scan status"));
            if (extra.descColor != UiChrome.ACCENT_GOLD || (extra.children != null) != mixed
                    || extra.detailCard.entries.stream().noneMatch(e -> path.equals(e.value)))
                throw new AssertionError("Incomplete resource scans must expose the failed path at the parent");
            if (!mixed) continue;
            List<ItemList.Row> groups = new java.util.ArrayList<>(), children = new java.util.ArrayList<>();
            extra.children.accept(groups);
            ItemList.Row packs = groups.stream().filter(r -> "branch:extra:PACKS".equals(r.inspectKey))
                .findFirst().orElseThrow(() -> new AssertionError("Missing resource pack branch"));
            packs.children.accept(children);
            if (children.stream().filter(r -> path.equals(r.name) && r.mark == null).count() != 1
                    || packs.detailCard.entries.stream().noneMatch(e -> path.equals(e.value)))
                throw new AssertionError("Expose the read failure beside intact packs, not as a selectable item");
        }
    }

    private static void checkReviewPlanFreeze(int width) throws Exception {
        MigrationItem keys = MigrationItem.simple(Category.KEYS, "options.txt", "Keys fixture");
        keys.files.add(keys.sourceRelDir);
        MigrationItem.FilePreview changed = new MigrationItem.FilePreview();
        changed.changes.put("key_key.jump", new SettingChange("1", "2"));
        keys.filePreviews.put(keys.sourceRelDir, changed);
        keys.choose(true);
        MigrationItem world = MigrationItem.simple(Category.WORLD, "saves/Example", "Example world");
        world.choose(true);
        MigrationScreen screen = selectionScreen(width, java.util.Arrays.asList(keys, world));
        Object stats = field("selectionStats").get(screen);
        if (stats == null) throw new AssertionError("Selection totals must be computed when binding the preview");
        String personal = L10n.tr("gtnhclienttweaks.migration.group.personal");
        pick(screen, personal, 0, true);
        screen.func_73863_a(0, 0, 0);
        if (field("selectionStats").get(screen) != stats)
            throw new AssertionError("Showing details and drawing must not recompute totals");
        pick(screen, personal, 0, false);
        Object changedStats = field("selectionStats").get(screen);
        if (changedStats == stats || keys.selected())
            throw new AssertionError("A selection command must invalidate the totals");
        pick(screen, personal, 0, false);
        if (field("selectionStats").get(screen) == changedStats || !keys.selected())
            throw new AssertionError("Reselection must refresh totals");
        press(screen, 3);
        MigrationPlan frozen = (MigrationPlan) field("plan").get(screen);
        if (frozen == null || frozen.worlds != 1 || frozen.changes != 1 || frozen.sourceClosed || frozen.modRiskAccepted)
            throw new AssertionError("First review must freeze the selected records with no implicit permissions");
        Object reviewItems = field("reviewItems").get(screen), reviewStats = field("reviewStats").get(screen);
        keys.choose(false); // A stale selection object must not change the review snapshot.
        if (screen.list.rows.stream().anyMatch(r -> r.depth > 0))
            throw new AssertionError("Review summary must start collapsed");
        pick(screen, personal, 0, true);
        ItemList.Row selectedFile = screen.list.rows.stream().filter(r -> r.name.equals("options.txt")).findFirst().get();
        SettingChange expectedDisplay = PreferenceNames.displayChange("options.txt", "key_key.jump", new SettingChange("1", "2"));
        if (field("plan").get(screen) != frozen || selectedFile.detailCard.entries.stream()
                .noneMatch(e -> e.change != null && expectedDisplay.before.equals(e.change.before)
                    && expectedDisplay.value.equals(e.change.value)) || editable(selectedFile)
                || frozen.selection().stream().filter(it -> it.category == Category.KEYS).noneMatch(it ->
                    "2".equals(it.filePreviews.get("options.txt").changes.get("key_key.jump").value)))
            throw new AssertionError("Opening a summary exposes only frozen, read-only file details");
        pick(screen, personal, 0, true);
        if (field("plan").get(screen) != frozen || field("reviewItems").get(screen) != reviewItems
                || field("reviewStats").get(screen) != reviewStats
                || screen.list.rows.stream().anyMatch(r -> r.depth > 0))
            throw new AssertionError("Closing must keep the frozen plan, presentation and totals despite stale original choices");
        keys.choose(true);
        confirmReviewConsent(screen, true);
        MigrationPlan permitted = (MigrationPlan) field("plan").get(screen);
        if (permitted == frozen || !permitted.sourceClosed || permitted.modRiskAccepted || permitted.changes != frozen.changes
                || field("reviewItems").get(screen) != reviewItems || field("reviewStats").get(screen) != reviewStats)
            throw new AssertionError("Explicit source confirmation changes only the permission wrapper");
        press(screen, 0);
        if (field("plan").get(screen) != null) throw new AssertionError("Returning to selection must invalidate the plan");
        press(screen, 3);
        MigrationPlan revised = (MigrationPlan) field("plan").get(screen);
        if (revised == permitted || revised.sourceClosed || revised.modRiskAccepted)
            throw new AssertionError("Review permissions do not survive returning to the selection page");
        confirmReviewConsent(screen, true);

        // Rebinding a preview must discard the former plan and all presentation state.
        MigrationItem risky = MigrationItem.simple(Category.TC_NODES, "nodes", "Risk");
        risky.assessRisk(MigrationItem.Risk.TC_NODES);
        bindFixture(screen, HomePage.Task.INSTANCE, java.util.Collections.singletonList(risky), fixtureSource(), null);
        if (field("plan").get(screen) != null || field("reviewStats").get(screen) != null)
            throw new AssertionError("Changing sources must discard review permissions and totals");
        MigrationSelection oldSession = (MigrationSelection) field("choices").get(screen);
        Object oldStats = field("selectionStats").get(screen);
        String multiplayer = L10n.tr("gtnhclienttweaks.migration.group.multiplayer");
        pick(screen, multiplayer, 0, true);
        pick(screen, risky.category.tag(), 1, true);
        ItemList.Row stale = screen.list.rows.stream().filter(r -> r.mark != null && r.depth == 2).findFirst().get();
        stale.click.run();
        if (field("page").get(screen) != MigrationPage.WARNING || oldSession.pendingRisk() != risky)
            throw new AssertionError("A risk row must be bound to its real pending selection");
        MigrationItem fresh = MigrationItem.simple(Category.TC_NODES, "new-nodes", "Fresh");
        fresh.assessRisk(MigrationItem.Risk.TC_NODES);
        bindFixture(screen, HomePage.Task.INSTANCE, java.util.Collections.singletonList(fresh), fixtureSource(), null);
        MigrationSelection session = (MigrationSelection) field("choices").get(screen);
        if (session == oldSession || session.pendingRisk() != null || oldSession.pendingRisk() != null
                || field("selectionStats").get(screen) == oldStats || screen.list.rows.stream().anyMatch(r -> r.depth > 0))
            throw new AssertionError("The new source must clear old pending risks, tree state and totals");
        stale.click.run();
        if (field("page").get(screen) != MigrationPage.SELECT || session.pendingRisk() != null || fresh.selected())
            throw new AssertionError("An old risk callback must never navigate to the new source's warning page");
        MigrationPreview preview = (MigrationPreview) field("reviewed").get(screen);
        try {
            preview.items.clear();
            throw new AssertionError("Preview item membership must remain fixed for the whole selection session");
        } catch (UnsupportedOperationException expected) {}
    }

    private static void checkSingleFile(int width) throws Exception {
        String path = "config/NEI/client.cfg";
        MigrationItem nei = MigrationItem.simple(MigrationItem.Category.NEI_PREFS, path, "NEI");
        nei.files.add(path);
        MigrationItem.FilePreview file = new MigrationItem.FilePreview();
        for (int i = 0; i < 41; i++) file.changes.put("example.key_" + i, new SettingChange("0", "1"));
        nei.filePreviews.put(path, file);
        nei.choose(true);
        MigrationScreen screen = selectionScreen(width, nei);
        ItemList list = screen.list;
        String group = L10n.tr("gtnhclienttweaks.migration.group.modPrefs");
        pick(screen, group, 0, true);
        int groupIndex = list.rows.indexOf(row(screen, "branch:modPrefs"));
        if (groupIndex < 0 || !list.rows.get(groupIndex + 1).name.equals(nei.category.tag())
                || !list.rows.get(groupIndex + 2).inactive || list.rows.get(groupIndex + 2).depth != 1)
            throw new AssertionError("Inactive siblings must follow the editable file inside its group");
        if (list.rows.stream().filter(VerifyMigrationScreen::editable).count() != 1 || list.rows.stream()
                .noneMatch(r -> r.children == null && r.name.equals(nei.category.tag()) && hasFilePath(r, path)
                    && r.description.equals(PreferenceNames.filePurpose(path, nei.category))))
            throw new AssertionError("Single file must not add another folder");
        pick(screen, nei.category.tag(), 1, true);
        screen.func_73863_a(0, 0, 0);
        if (!hasFilePath(list.inspectedRow, path) || !list.inspectedRow.detailCard.scroll(-120))
            throw new AssertionError("Open the only file directly");
        checkSelectionSurfaces(screen);
        int scroll = list.inspectedRow.detailCard.scrollY;
        if (list.fullDetail) press(screen, 0);
        press(screen, 3);
        press(screen, 0);
        if (list.rows.stream().noneMatch(r -> r.depth > 0) || list.useSidePanel && (!editable(list.inspectedRow)
                || list.inspectedRow.detailCard.scrollY != scroll))
            throw new AssertionError("Review back must restore the file and detail position");
        pick(screen, group, 0, true);
        if (list.rows.stream().anyMatch(r -> r.depth > 0) || list.useSidePanel && !list.inspectedRow.name.equals(group))
            throw new AssertionError("Collapse must leave the parent in focus");
        pick(screen, group, 0, true);
        if (list.rows.stream().noneMatch(r -> r.depth > 0) || list.fullDetail || nei.selectedSettingCount() != 41)
            throw new AssertionError("Re-entering must not resurrect stale subfolders or change any choices");
    }

    private static void checkBindingNames(int width) throws Exception {
        String bogo = "config/bogosorter/keybinds.json";
        boolean chinese = I18n.getLanguage().equals("zh_CN");
        String[] values = {"[-100,29]", "[-100,56]", "[-100,57]", "[56]", "[56,29]", "[-99,29]", "[-98,29]",
            "[]", "[-97,30]", "[255]", "[0,29]"};
        String[] expected = chinese
            ? new String[]{"鼠标左键 + 左 Ctrl", "鼠标左键 + 左 Alt", "鼠标左键 + 空格", "左 Alt", "左 Alt + 左 Ctrl",
                "鼠标右键 + 左 Ctrl", "鼠标中键 + 左 Ctrl", "未绑定", "鼠标按键 4 + A", "按键码 255", "按键码 0 + 左 Ctrl"}
            : new String[]{"Left mouse + L Ctrl", "Left mouse + L Alt", "Left mouse + Space", "L Alt",
                "L Alt + L Ctrl", "Right mouse + L Ctrl", "Middle mouse + L Ctrl", "Unbound",
                "Mouse button 4 + A", "Key code 255", "Key code 0 + L Ctrl"};
        for (int i = 0; i < values.length; i++) {
            SettingChange raw = new SettingChange(null, values[i]);
            SettingChange shown = PreferenceNames.displayChange(bogo, "move_single", raw);
            if (shown.before != null || !shown.value.equals(expected[i]) || !raw.value.equals(values[i]))
                throw new AssertionError("Wrong combo name for " + values[i] + ": " + shown.value);
        }
        SettingChange raw = new SettingChange("0", "-98:CONTROL");
        SettingChange shown = PreferenceNames.displayChange("options.txt", "key_key.jump", raw);
        if (!shown.before.equals(expected[7]) || !shown.value.equals(chinese ? "Ctrl + 鼠标中键" : "Ctrl + Middle mouse"))
            throw new AssertionError("Game binding names and modifier");
        raw = new SettingChange("[1]", "[56]");
        if (PreferenceNames.displayChange("config/other.json", "move_single", raw) != raw
                || PreferenceNames.displayChange("options.txt", "mouseSensitivity", raw) != raw)
            throw new AssertionError("Unrelated settings must remain unchanged");

        MigrationItem keys = MigrationItem.simple(Category.KEYS, bogo, "Keys");
        keys.files.add(bogo);
        MigrationItem.FilePreview file = new MigrationItem.FilePreview();
        raw = new SettingChange(values[0], values[3]);
        file.changes.put("move_single", raw);
        keys.filePreviews.put(bogo, file);
        keys.choose(false);
        MigrationScreen screen = selectionScreen(width, keys);
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.personal"), 0, true);
        inspect(screen, keys.category.tag(), 1);
        DetailRenderer.DetailEntry entry = screen.list.inspectedRow.detailCard.entries.stream()
            .filter(e -> e.change != null).findFirst().get();
        if (!entry.change.before.equals(expected[0]) || !entry.change.value.equals(expected[3]))
            throw new AssertionError("Actual selection screen must show the readable shortcut");
        // A click still selects the original raw binding, not the formatted text.
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.use", expected[3]));
        if (file.changes.get("move_single") != raw || !raw.value.equals(values[3]) || !keys.selected())
            throw new AssertionError("Formatting changed migration data");
        if (screen.list.fullDetail) press(screen, 0);
        press(screen, 3);
        ItemList.Row reviewed = reviewFile(screen, L10n.tr("gtnhclienttweaks.migration.group.personal"), "keybinds.json");
        if (reviewed.detailCard.entries.stream().noneMatch(e -> e.change != null
                && expected[0].equals(e.change.before) && expected[3].equals(e.change.value)) || editable(reviewed))
            throw new AssertionError("Confirmation file detail must also show the readable shortcut");
    }

    private static void checkGameFiles(int width) throws Exception {
        String options = "options.txt", video = "config/angelica-options.json";
        MigrationItem game = MigrationItem.simple(MigrationItem.Category.GAME, options, "Game");
        game.files.add(options);
        game.files.add(video);
        MigrationItem.FilePreview mouse = new MigrationItem.FilePreview();
        mouse.changes.put("mouseSensitivity", new SettingChange("0.5", "0.43"));
        game.filePreviews.put(options, mouse);
        MigrationItem.FilePreview graphics = new MigrationItem.FilePreview();
        graphics.changes.put("biome_blend_radius", new SettingChange("3", "2"));
        graphics.changes.put("grass_quality", new SettingChange("DEFAULT", "FAST"));
        game.filePreviews.put(video, graphics);
        game.choose(true);
        MigrationScreen screen = selectionScreen(width, game);
        ItemList list = screen.list;
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.personal"), 0, true);
        pick(screen, game.category.tag(), 1, true);
        pick(screen, options, 2, true);
        FontRenderer font = screen.field_146289_q;
        font.lines.clear();
        screen.func_73863_a(0, 0, 0);
        String name = PreferenceNames.resolve("mouseSensitivity");
        if (!String.join("", font.drawn).contains(name) || font.drawn.contains("mouseSensitivity"))
            throw new AssertionError("Show the full localized setting");
        int[] label = font.positions.get(font.drawn.stream().filter(part -> !part.isEmpty() && name.startsWith(part))
            .findFirst().get());
        screen.func_73863_a(label[0], label[1], 0);
        if (screen.tooltip == null || !screen.tooltip.contains("mouseSensitivity"))
            throw new AssertionError("Raw key should be in the native tooltip");
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", "0.5"));
        if (list.fullDetail) press(screen, 0);
        pick(screen, "angelica-options.json", 2, true);
        if (!hasFilePath(list.inspectedRow, video) || list.inspectedRow.detailCard.entries.stream().filter(e -> e.toggle != null).count() != 2)
            throw new AssertionError("Switching files must replace the editor");
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", "3"));
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.use", "FAST"));
        if (game.selectedSettingCount() != 1 || !game.includesSetting(video, "grass_quality"))
            throw new AssertionError("Actions leaked to another setting or file");
        if (list.fullDetail) press(screen, 0);
        pick(screen, options, 2, true);
        if (list.inspectedRow.detailCard.entries.stream()
                .noneMatch(e -> "mouseSensitivity".equals(e.rawKey) && e.toggle != null && !e.checked))
            throw new AssertionError("Switching back must retain the previous choice");
        if (list.fullDetail) press(screen, 0);
        press(screen, 3);
        ItemList.Row reviewed = reviewFile(screen, L10n.tr("gtnhclienttweaks.migration.group.personal"), "angelica-options.json");
        if (reviewed.detailCard.entries.stream().filter(e -> e.change != null).count() != 1
                || reviewed.detailCard.entries.stream().noneMatch(e -> e.change != null
                    && "DEFAULT".equals(e.change.before) && "FAST".equals(e.change.value))
                || editable(reviewed) || list.rows.stream().anyMatch(r -> r.name.equals(options)))
            throw new AssertionError("Review must show only the selected graphics change");
    }

    private static ItemList.Row reviewFile(MigrationScreen screen, String group, String filename) throws Exception {
        pick(screen, group, 0, true);
        ItemList.Row row = screen.list.rows.stream().filter(r -> r.depth > 0 && r.name.equals(filename)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing selected review file " + filename + " in "
                + screen.list.rows.stream().map(r -> r.name).collect(java.util.stream.Collectors.joining(", "))));
        inspect(screen, filename, row.depth);
        if (!row.inspectKey.equals(screen.list.inspectedKey) || screen.list.fullDetail == screen.list.useSidePanel)
            throw new AssertionError("File detail must be explicitly inspectable in every width");
        return screen.list.inspectedRow;
    }

    private static MigrationScreen selectionScreen(int width, MigrationItem item) throws Exception {
        return selectionScreen(width, java.util.Collections.singletonList(item));
    }

    private static DiscoveredSource fixtureSource() {
        return new DiscoveredSource(Paths.get("fixture"), false, "fixture", "");
    }

    private static void bindFixture(MigrationScreen screen, HomePage.Task task, List<MigrationItem> items,
            DiscoveredSource source, ModCheck mods) throws Exception {
        java.lang.reflect.Constructor<MigrationPreview> ctor = MigrationPreview.class.getDeclaredConstructor(
            MigrationPreview.Mode.class, java.nio.file.Path.class, DiscoveredSource.class, List.class,
            ModCheck.class, gtnhclienttweaks.migration.model.ScanCoverage.class,
            gtnhclienttweaks.migration.settings.SettingsSnapshot.class, String.class);
        ctor.setAccessible(true);
        MigrationPreview preview = ctor.newInstance(task.mode(), screen.field_146297_k.field_71412_D.toPath(),
            source, items, mods, new gtnhclienttweaks.migration.model.ScanCoverage(),
            new gtnhclienttweaks.migration.settings.SettingsSnapshot(), "");
        field("task").set(screen, task);
        screen.bindPreview(preview);
    }

    private static MigrationPlan worldPlan(boolean world) {
        MigrationItem item = MigrationItem.simple(Category.WORLD, "saves/Fixture", "Fixture");
        item.choose(world);
        return new MigrationPlan(java.util.Collections.singletonList(item), false);
    }

    private static boolean modPending(MigrationPlan plan, ModCheckRows view) {
        return plan.pendingConfirmation(false, view.requiresWorldConfirmation()) == MigrationPlan.PendingConfirmation.MOD_RISK;
    }

    private static MigrationScreen selectionScreen(int width, List<MigrationItem> items) throws Exception {
        MigrationScreen screen = new MigrationScreen(null, () -> clickClock);
        screen.field_146294_l = width;
        screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
        field("instance").set(screen, "test");
        bindFixture(screen, HomePage.Task.INSTANCE, items, fixtureSource(), null);
        return screen;
    }

    private static void checkSettingRows(int width) throws Exception {
        String full = "journeymap/config/5.2/journeymap.fullmap.config";
        String mini = "journeymap/config/5.2/journeymap.minimap.config";
        MigrationItem map = MigrationItem.simple(MigrationItem.Category.MAP_PREFS, mini, "Map");
        map.files.add(mini);
        map.files.add(full);
        MigrationItem.FilePreview unchanged = new MigrationItem.FilePreview();
        unchanged.same = 38;
        map.filePreviews.put(mini, unchanged);
        MigrationItem.FilePreview changed = new MigrationItem.FilePreview();
        changed.changes.put("showGrid", new SettingChange("On", "Off"));
        changed.changes.put("zoomLevel", new SettingChange("0", "3"));
        map.filePreviews.put(full, changed);
        map.importSummary = L10n.tr("gtnhclienttweaks.migration.personal.preview", 2, 38);
        map.choose(true);
        MigrationScreen screen = selectionScreen(width, map);
        List<ItemList.Row> rows = screen.list.rows;
        String title = map.category.tag(), zoom = PreferenceNames.resolve("zoomLevel");
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.modPrefs"), 0, true);
        pick(screen, title, 1, true);
        ItemList list = screen.list;
        if (list.fullDetail || !map.selected() || rows.stream().anyMatch(r -> r.depth > 2 || r.name.equals(zoom))
                || rows.stream().noneMatch(r -> r.depth == 2 && r.name.endsWith("minimap.config") && r.click == null))
            throw new AssertionError("Expand to files only, including unchanged files as read-only rows");
        inspect(screen, title, 1);
        if (!list.inspectedRow.name.equals(title) || list.fullDetail == list.useSidePanel
                || rows.stream().noneMatch(r -> r.depth == 2 && r.name.endsWith("fullmap.config")))
            throw new AssertionError("Inspecting an expanded group must not collapse it");
        if (list.useSidePanel) {
            int tree = list.right - list.left, panel = list.detailRight - list.detailLeft;
            if (tree <= panel || panel < 276 || tree > panel * 3 / 2)
                throw new AssertionError("The tree needs more space without crowding the editor");
            FontRenderer font = screen.field_146289_q;
            font.lines.clear();
            screen.func_73863_a(0, 0, 0);
            String rendered = String.join("", font.drawn);
            if (!rendered.contains(full) || !rendered.contains(L10n.tr("gtnhclienttweaks.migration.diff.same", 38))
                    || editable(list.inspectedRow))
                throw new AssertionError("Changed files must be summarized without duplicated editors: " + font.drawn);
        }
        String focus = list.inspectedKey;
        if (list.fullDetail) press(screen, 0);
        inspect(screen, "fullmap.config", 2);
        String fileFocus = list.inspectedKey;
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", "0"));
        if (!fileFocus.equals(list.inspectedKey) || list.inspectedRow.detailCard.entries.stream()
                .filter(e -> e.toggle != null).count() != 2 || !map.partial()
                || map.includesSetting(full, "zoomLevel") || !map.includesSetting(full, "showGrid"))
            throw new AssertionError("Changing one setting in the full file must retain the other and the file");
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.use", "3"));
        if (list.fullDetail) press(screen, 0);
        inspect(screen, title, 1);
        if (list.fullDetail) press(screen, 0);
        if (!focus.equals(list.inspectedKey) || rows.stream().noneMatch(r -> r.depth == 2 && r.name.endsWith("fullmap.config")))
            throw new AssertionError("Returning from the overview must preserve focus and expansion");
        pick(screen, "fullmap.config", 2, false);
        if (map.selected() || !focus.equals(list.inspectedKey) || list.fullDetail)
            throw new AssertionError("File checkbox must clear the item without switching the inspected group");
        ItemList.Row folder = list.rows.stream().filter(r -> r.name.equals(title)).findFirst().get();
        if (!folder.rightMeta.equals("0/2") || editable(folder)
                || folder.detailCard.entries.stream().noneMatch(e -> full.equals(e.value) && e.fileCounts.startsWith("0/2")))
            throw new AssertionError("Excluded settings must retain their file location while totals update");
        pick(screen, "fullmap.config", 2, true);
        int offset = list.offset;
        if (list.fullDetail != (width == 320) || !editable(list.inspectedRow) || map.selected()
                || !hasFilePath(list.inspectedRow, full))
            throw new AssertionError("Clicking a filename opens only its options");
        screen.func_73863_a(list.left + 10, list.listY + 4, 0);
        if (!list.inspectedRow.name.contains("fullmap.config")) throw new AssertionError("Hover switched files");
        screen.func_73864_a(list.detailLeft + 10, list.detailTop + 6, 0);
        screen.func_73864_a(list.detailRight - 4, list.detailTop + 50, 0);
        screen.func_146286_b(list.detailRight - 4, list.detailTop + 50, 0);
        if (map.selected()) throw new AssertionError("Header or scrollbar toggled a row");
        list.inspectedRow.detailCard.scrollY = 0;
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", "0"));
        if (map.selected()) throw new AssertionError("Choosing the current value must be idempotent");
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.use", "3"));
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.use", "3"));
        if (!map.partial() || map.selectedCount(full) != 1 || !map.includesSetting(full, "zoomLevel")
                || list.inspectedRow.mark != ItemList.Mark.SOME || list.inspectedRow.detailCard.entries.stream()
                    .noneMatch(e -> "showGrid".equals(e.rawKey) && !e.checked && e.toggle != null))
            throw new AssertionError("Unchecked rows must remain editable and counts must reflect the selection");
        if (list.fullDetail) screen.func_73869_a((char) 0, 1);
        if (list.offset != offset || list.fullDetail) throw new AssertionError("Back must restore the list");
        press(screen, 3);
        ItemList.Row reviewedMap = reviewFile(screen, L10n.tr("gtnhclienttweaks.migration.group.modPrefs"), "journeymap.fullmap.config");
        if (reviewedMap.detailCard.entries.stream().filter(e -> e.change != null).count() != 1
                || reviewedMap.detailCard.entries.stream().noneMatch(e -> e.change != null && "3".equals(e.change.value))
                || editable(reviewedMap))
            throw new AssertionError("Confirmation must include only selected settings");
        if (list.fullDetail) press(screen, 0);
        press(screen, 0);
        if (list.offset != offset || !map.partial()) throw new AssertionError("Review changed selection or scroll");
        pick(screen, title, 1, false);
        if (map.selectedSettingCount() != 2 || map.partial()) throw new AssertionError("Restore full selection");
        pick(screen, title, 1, false);
        if (map.selected()) throw new AssertionError("Clear whole item");
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.modPrefs"), 0, true);
        if (rows.stream().anyMatch(r -> r.depth != 0) || map.selected())
            throw new AssertionError("Closing the group must leave file selections unchanged");
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.modPrefs"), 0, true);
        if (rows.stream().noneMatch(r -> r.depth == 2 && r.name.endsWith("fullmap.config")))
            throw new AssertionError("Reopening a group must remember its expanded subgroups");
        pick(screen, title, 1, false);
        inspect(screen, "fullmap.config", 2);
        clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", "0"));
        if (list.fullDetail) press(screen, 0);
        inspect(screen, "fullmap.config", 2);
        if (list.fullDetail) press(screen, 0);
        checkPresetBar(screen);
        press(screen, 21);
        if (rows.stream().anyMatch(r -> r.depth != 0) || !map.partial()
                || map.includesSetting(full, "zoomLevel") || !map.includesSetting(full, "showGrid")
                || !list.inspectedKey.equals("branch:modPrefs"))
            throw new AssertionError("Collapse all must keep the selected settings and inspect the visible ancestor");
        if (screen.field_146292_n.stream().anyMatch(b -> b.field_146127_k == 21 && b.field_146124_l))
            throw new AssertionError("Collapse all should not be enabled without expanded branches");
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.modPrefs"), 0, true);
        if (rows.stream().anyMatch(r -> r.depth > 1))
            throw new AssertionError("Collapse all must clear remembered nested disclosures");
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.modPrefs"), 0, true);
        changed.changes.clear();
        if (DetailContent.hasSettingChanges(map)) throw new AssertionError("No editor for unchanged settings");

        MigrationItem rules = MigrationItem.customCfg("config/test.cfg", "test.cfg", "2");
        rules.files.add(rules.sourceRelDir);
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        preview.changes.put("showGrid", new SettingChange("On", "Off"));
        preview.changes.put("zoomLevel", new SettingChange("0", "3"));
        rules.filePreviews.put(rules.sourceRelDir, preview);
        rules.choose(true);
        rules.toggleSetting(rules.sourceRelDir, "showGrid");
        bindFixture(screen, HomePage.Task.INSTANCE, java.util.Collections.singletonList(rules), fixtureSource(), null);
        pick(screen, L10n.tr("gtnhclienttweaks.migration.group.customCfg"), 0, true);
        ItemList.Row partial = rows.stream().filter(r -> r.name.contains("test.cfg")).findFirst().get();
        if (partial.mark != ItemList.Mark.SOME || !DetailContent.selectionLabel(true, true).equals(partial.detailCard.selection)
                || partial.detailCard.headingColor != UiChrome.ACCENT_GOLD
                || partial.detailCard.entries.stream().noneMatch(e -> DetailContent.settingSummary(rules).equals(e.value))
                || partial.detailCard.entries.stream().noneMatch(e -> "showGrid".equals(e.rawKey) && !e.checked)
                || partial.detailCard.entries.stream().noneMatch(e -> "zoomLevel".equals(e.rawKey) && e.checked))
            throw new AssertionError("Partial rules must remain editable");
        int index = rows.indexOf(partial);
        screen.list.scroll(index);
        singleClick(screen, screen.list.rowLeft(partial) + SelectionView.TITLE_INSET,
            screen.list.rowY(index) + 5);
        if (rules.selectedRuleCount() != 1 || rows.stream().anyMatch(r -> r.depth == 2))
            throw new AssertionError("Clicking the first letter must inspect without selecting more rules");
        if (list.fullDetail) press(screen, 0);
        press(screen, 3);
        ItemList.Row reviewedRule = reviewFile(screen, L10n.tr("gtnhclienttweaks.migration.group.customCfg"), "test.cfg");
        if (reviewedRule.detailCard.entries.stream().filter(e -> e.change != null).count() != 1
                || reviewedRule.detailCard.entries.stream().noneMatch(e -> e.change != null && "3".equals(e.change.value))
                || editable(reviewedRule))
            throw new AssertionError("Review must only include selected rules");
        DetailRenderer.DetailCard export = new DetailRenderer.DetailCard("test.cfg", 0xffffff);
        DetailContent.addSettings(export, new MigrationSelection(java.util.Collections.singletonList(rules)), rules, rules.sourceRelDir, true, () -> {});
        FontRenderer font = new FontRenderer();
        DetailRenderer.drawDetailPanel(font, export, 0, 0, 420, 240, "Details", "");
        if (!font.drawn.contains(L10n.tr("gtnhclienttweaks.migration.diff.ruleDefault", "On"))
                || !font.drawn.contains(L10n.tr("gtnhclienttweaks.migration.diff.include", "Off")))
            throw new AssertionError("Rule defaults must remain reference values on export");
        List<ItemList.Row> review = new java.util.ArrayList<>();
        new SettingRows(review, true).add(rules);
        ItemList reviewList = new ItemList();
        reviewList.bindTree(review, new ItemList.TreeState(), false, () -> {});
        ItemList.Row selected = reviewList.rows.stream().filter(r -> r.name.equals("test.cfg")).findFirst().get();
        if (selected.detailCard.entries.stream().noneMatch(e -> e.change != null && "3".equals(e.change.value)
                && "0".equals(e.change.before))
                || selected.click != null || selected.detailCard.comparison != DetailRenderer.Comparison.DEFAULTS
                || editable(selected))
            throw new AssertionError("Export review must distinguish the exported rule from its default");

    }

    private static boolean reviewContains(List<ItemList.Row> rows, String value) {
        return rows.stream().anyMatch(r -> r.detailCard != null && r.detailCard.entries.stream()
            .anyMatch(e -> value.equals(e.value)));
    }

    private static void checkConfirmationContents(int width) {
        MigrationItem first = MigrationItem.server(0, "one.example.org", "Same label");
        MigrationItem second = MigrationItem.server(1, "two.example.org", "Same label");
        MigrationItem map = MigrationItem.simple(Category.JM_MP, "journeymap/data/mp/Test_A", "Map");
        MigrationItem shot = MigrationItem.simple(Category.SHOTS, "screenshots/test.png", "Screenshot");
        MigrationItem keys = MigrationItem.simple(Category.KEYS, "options.txt", "Keys");
        keys.files.add(keys.sourceRelDir);
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        preview.changes.put("key_key.jump", new SettingChange("1", "2"));
        preview.changes.put("key_key.sneak", new SettingChange("29", "42"));
        keys.filePreviews.put(keys.sourceRelDir, preview);
        keys.choose(true);
        keys.toggleSetting(keys.sourceRelDir, "key_key.sneak");
        first.choose(true);
        second.choose(false);
        map.choose(true);
        shot.choose(true);
        List<MigrationItem> items = java.util.Arrays.asList(first, second, map, shot, keys);
        List<ItemList.Row> roots = new java.util.ArrayList<>();
        ItemList reviewList = new ItemList();
        List<ItemList.Row> rows = reviewList.rows;
        ItemList.TreeState state = new ItemList.TreeState();
        ReviewRows review = new ReviewRows(roots);
        MigrationPlan plan = new MigrationPlan(items, false);
        review.render(items, plan.selection(), plan, false, DetailContent.SelectionCounts.of(plan.selection()));
        reviewList.bindTree(roots, state, false, () -> {});
        if (rows.stream().anyMatch(r -> r.depth > 0))
            throw new AssertionError("Confirmation groups must begin collapsed");
        for (ItemList.Row root : roots) state.toggle(root);
        reviewList.bindTree(roots, state, false, () -> {});
        if (!reviewContains(rows, first.sourceKey) || reviewContains(rows, second.sourceKey)
                || !reviewContains(rows, map.sourceRelDir) || !reviewContains(rows, shot.sourceRelDir))
            throw new AssertionError("Confirmation must distinguish the exact selected objects in explicit detail");
        ItemList.Row keyReview = rows.stream().filter(r -> r.name.equals("options.txt")).findFirst().get();
        if (keyReview.detailCard == null || keyReview.detailCard.entries.stream()
                .filter(e -> e.change != null).count() != 1 || editable(keyReview))
            throw new AssertionError("Confirmation file must contain only selected read-only key changes");
        first.choose(false);
        second.choose(true);
        roots.clear();
        plan = new MigrationPlan(items, false);
        review.render(items, plan.selection(), plan, false, DetailContent.SelectionCounts.of(plan.selection()));
        reviewList.bindTree(roots, state, false, () -> {});
        if (reviewContains(rows, first.sourceKey) || !reviewContains(rows, second.sourceKey))
            throw new AssertionError("Equal selection counts must not hide a changed choice");
        rows.clear();
        ModCheckRows modView = new ModCheckRows(null);
        modView.select(rows, true, () -> {});
        ItemList.Row manifest = rows.get(0);
        if (!DetailContent.selectionLabel(false, false).equals(manifest.detailCard.selection))
            throw new AssertionError("Manifest must indicate opt-out by default");
        manifest.click.run();
        rows.clear();
        modView.select(rows, true, () -> {});
        if (!DetailContent.selectionLabel(true, false).equals(rows.get(0).detailCard.selection))
            throw new AssertionError("Manifest preview must reflect opt-in");
        rows.clear();
        modView.review(rows, true, new MigrationPlan(java.util.Collections.emptyList(), true));
        if (rows.size() != 1 || rows.get(0).click != null || rows.get(0).detailCard == null)
            throw new AssertionError("Manifest confirmation must be read-only and informative");

        // A configuration with one selected setting is not a fully selected file.
        rows.clear();
        MigrationItem rule = MigrationItem.customCfg("config/rules.cfg", "rules.cfg", "Rule");
        rule.files.add(rule.sourceRelDir);
        MigrationItem.FilePreview rulePreview = new MigrationItem.FilePreview();
        rulePreview.changes.put("showGrid", new SettingChange("On", "Off"));
        rulePreview.changes.put("zoomLevel", new SettingChange("0", "3"));
        rule.filePreviews.put(rule.sourceRelDir, rulePreview);
        rule.choose(true);
        rule.toggleSetting(rule.sourceRelDir, "showGrid");
        gtnhclienttweaks.migration.model.ScanCoverage coverage = new gtnhclienttweaks.migration.model.ScanCoverage();
        coverage.fileError(Category.CUSTOM_CFG, "config/unreadable.cfg", gtnhclienttweaks.migration.model.ScanCoverage.Status.READ);

        SelectionTree.render(new MigrationSelection(java.util.Arrays.asList(keys, rule)), rows, false, coverage, () -> {}, i -> {});
        ItemList.Row rulesGroup = rows.stream().filter(r -> "branch:customCfg".equals(r.inspectKey)).findFirst().get();
        if (rulesGroup.mark != ItemList.Mark.SOME
                || !rulesGroup.rightMeta.equals("1/2") || editable(rulesGroup)
                || rulesGroup.detailCard.entries.stream().noneMatch(e -> e.value.equals(rule.sourceRelDir)
                    && e.fileCounts.equals("1/2") && e.trailingColor == UiChrome.ACCENT_GOLD)
                || rulesGroup.detailCard.entries.stream().filter(e -> e.value.equals("config/unreadable.cfg")).count() != 1
                || rulesGroup.descColor != UiChrome.ACCENT_GOLD)
            throw new AssertionError("Partial rule count and incomplete scan must both be visible in the parent");
    }

    private static void checkPresetPolicies() {
        List<MigrationItem> candidates = new java.util.ArrayList<>();
        for (Category category : Category.values())
            candidates.add(MigrationItem.simple(category, category.name(), "Example"));
        MigrationItem conflicted = MigrationItem.simple(Category.NEI_GLOBAL, "conflict", "Conflict");
        conflicted.assessRisk(MigrationItem.Risk.NEI_CONFLICT);
        conflicted.acceptRisk();
        candidates.add(conflicted);
        MigrationItem empty = new MigrationItem(Category.GAME, "empty", "empty", null, "", true);
        candidates.add(empty);
        java.util.Set<Category> expected = java.util.EnumSet.of(Category.GAME, Category.KEYS, Category.TWEAKS,
            Category.NEI_PREFS, Category.MAP_PREFS, Category.NEI_GLOBAL, Category.SERVERS_DAT, Category.JM_MP, Category.VP_CLIENT);

        MigrationPlan.apply(candidates, MigrationPlan.Preset.RECOMMENDED);
        if (!MigrationPlan.categories(candidates).equals(expected) || conflicted.selected() || empty.selected())
            throw new AssertionError("Recommended means ordinary game, preferences and multiplayer data only");
        MigrationPlan.apply(candidates, MigrationPlan.Preset.WORLDS);
        if (!MigrationPlan.categories(candidates).equals(java.util.EnumSet.of(Category.WORLD)))
            throw new AssertionError("Saves only must exclude other data");
        MigrationPlan.apply(candidates, MigrationPlan.Preset.ALL);
        if (candidates.stream().anyMatch(i -> i.selected() != (!i.empty && i.risk() == null)))
            throw new AssertionError("All available must exclude empty items and unconfirmed risks");
        MigrationPlan.apply(candidates, MigrationPlan.Preset.CLEAR);
        if (candidates.stream().anyMatch(MigrationItem::selected))
            throw new AssertionError("Deselect all must clear every selection");
    }

    public static void checkCustomConfigs(List<MigrationItem> items) throws Exception {
        checkPresetPolicies();
        checkFoundSourceAndDone();
        VerifyTreeState.run();
        VerifyExplicitReading.run();
        VerifyCompareTable.run();
        VerifyInstanceSourceList.run();
        VerifyImportReviewLayout.run();
        VerifyExportReviewTree.run();
        VerifyDetailConsistency.run();
        VerifyLegacyDefaultsUi.run();
        VerifyDualDefaultUi.run();
        VerifyObservationHelp.run();
        VerifyMigrationExplanations.run();
        VerifyMigrationPresentationDetails.run();
        gtnhclienttweaks.ui.VerifyUpdateSettingsLanguage.run();
        VerifyExportFallback.run();
        VerifySettingPresentation.run();
        VerifyFileSettingView.run();
        VerifyMigrationDetailAdjustments.run();
        String previousLang = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                checkExtraScanNotice();
                for (int width : new int[]{320, 732, 1280}) {
                    checkRightActions(width);
                    checkServerRowIdentity(width);
                    checkReviewPlanFreeze(width);
                    checkUnifiedInputAndCounts(width);
                    checkWrappedFilePaths(width);
                    checkConfirmationContents(width);
                    checkMixedSelection(width);
                    checkSingleFile(width);
                    checkBindingNames(width);
                    I18n.override("options.sensitivity", "zh_CN".equals(lang) ? "鼠标灵敏度" : "Sensitivity");
                    try {
                        checkGameFiles(width);
                    } finally {
                        I18n.override("options.sensitivity", null);
                    }
                    checkSettingRows(width);
                    MigrationScreen screen = new MigrationScreen(null, () -> clickClock);
                    screen.field_146294_l = width;
                    screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
                    field("instance").set(screen, "test");
                    bindFixture(screen, HomePage.Task.INSTANCE, items, fixtureSource(), null);
                    screen.func_73866_w_();
                    ModCheckRows inventory = (ModCheckRows) field("modRows").get(screen);
                    inventory.include = true;
                    screen.func_73866_w_();
                    press(screen, 22);
                    if (inventory.include) throw new AssertionError("Clear must reset manifest sharing");
                    press(screen, 20);
                    if (items.stream().anyMatch(i -> i.category == MigrationItem.Category.CUSTOM_CFG && i.selected())) {
                        throw new AssertionError("Recommended preset must leave CUSTOM_CFG unchecked in " + lang);
                    }
                    checkPresetBar(screen);
                    // Verify top-level SELECT ordering: personal < customCfg < extras < modRows
                    List<ItemList.Row> topRows = screen.list.rows;
                    int personalIdx = -1, customIdx = -1, worldsIdx = -1, extrasIdx = -1;
                    for (int i = 0; i < topRows.size(); i++) {
                        String rn = topRows.get(i).name;
                        if (rn.contains(L10n.tr("gtnhclienttweaks.migration.group.personal"))) personalIdx = i;
                        else if (rn.contains(L10n.tr("gtnhclienttweaks.migration.group.singleplayer"))) worldsIdx = i;
                        else if (rn.contains(L10n.tr("gtnhclienttweaks.migration.group.customCfg"))) customIdx = i;
                        else if (rn.contains(L10n.tr("gtnhclienttweaks.migration.group.extras"))) extrasIdx = i;
                    }
                    if (items.stream().noneMatch(i -> i.category == MigrationItem.Category.WORLD)) {
                        if (worldsIdx < 0 || topRows.get(worldsIdx).click != null || topRows.get(worldsIdx).children != null
                                || topRows.get(worldsIdx).color != UiChrome.TEXT_MUTED)
                            throw new AssertionError("Empty worlds must stay visible and disabled in " + lang);
                    }
                    if (customIdx < 0 || (personalIdx >= 0 && customIdx <= personalIdx)
                            || (extrasIdx >= 0 && customIdx >= extrasIdx)) {
                        throw new AssertionError("customCfg must appear after personal/worlds and before extras in " + lang);
                    }
                    // Verify muted 0/N color and contained file preview in customCfg branch detail card
                    DetailRenderer.DetailCard customCard = topRows.get(customIdx).detailCard;
                    if (customCard == null || customCard.headingColor != UiChrome.TEXT_MUTED) {
                        throw new AssertionError("Unselected customCfg branch detail must show muted 0/N color in " + lang);
                    }
                    if (customCard.entries.stream().noneMatch(e -> e.value.contains("Pollution.cfg")
                            && e.fileCounts != null && e.trailingColor == UiChrome.TEXT_MUTED)) {
                        throw new AssertionError("customCfg branch detail must list contained rule files in " + lang);
                    }
                    pick(screen, L10n.tr("gtnhclienttweaks.migration.group.customCfg"), 0, true);
                    pick(screen, L10n.tr("gtnhclienttweaks.migration.group.customCfg"), 0, false);
                    if (items.stream().noneMatch(i -> i.category == MigrationItem.Category.CUSTOM_CFG && i.selected())) {
                        throw new AssertionError("Toggling customCfg group must select items in " + lang);
                    }
                    MigrationItem ruleFile = items.stream().filter(i -> i.category == MigrationItem.Category.CUSTOM_CFG
                        && i.filePreviews.containsKey(i.sourceRelDir)
                        && !i.filePreviews.get(i.sourceRelDir).changes.isEmpty()).findFirst().get();
                    java.util.Map<String, SettingChange> changes = ruleFile.filePreviews.get(ruleFile.sourceRelDir).changes;
                    String key = changes.keySet().iterator().next();
                    pick(screen, ruleFile.sourceRelDir.substring(ruleFile.sourceRelDir.lastIndexOf('/') + 1), 1, true);
                    SettingChange pair = changes.get(key);
                    clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.keep", pair.before));
                    if (ruleFile.includesRule(key)) throw new AssertionError("Rule must toggle off");
                    clickDetail(screen, L10n.tr("gtnhclienttweaks.migration.diff.use", pair.value));
                    if (!ruleFile.includesRule(key)) throw new AssertionError("Rule must toggle on");
                    if (screen.list.fullDetail) press(screen, 0);
                    screen.field_146289_q.lines.clear();
                    screen.func_73863_a(0, 0, 0);
                    for (String lineText : screen.field_146289_q.lines.values()) {
                        if (lineText.contains("gtnhclienttweaks.") || lineText.contains("Format error:")) {
                            throw new AssertionError("Untranslated text on SELECT with customCfg: " + lineText);
                        }
                    }
                    press(screen, 3);
                    if (!"REVIEW".equals(field("page").get(screen).toString())) {
                        throw new AssertionError("Expected REVIEW page");
                    }
                    screen.field_146289_q.lines.clear();
                    screen.func_73863_a(0, 0, 0);
                    for (String lineText : screen.field_146289_q.lines.values()) {
                        if (lineText.contains("gtnhclienttweaks.") || lineText.contains("Format error:")) {
                            throw new AssertionError("Untranslated text on REVIEW with customCfg: " + lineText);
                        }
                    }
                }
            }
        } finally {
            I18n.setLanguage(previousLang);
        }
    }
}
