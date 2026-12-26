package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.DefaultChange;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.util.Arrays;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailEntry;
import java.lang.reflect.Method;
import java.lang.reflect.Field;
import net.minecraft.client.gui.GuiButton;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Dual official defaults are visible optional choices, not ordinary bulk migration or legacy footer entries. */
public final class VerifyDualDefaultUi {
    private static final String PATH = "options.txt", DUAL = "dualValue", NORMAL = "normalValue", LEGACY = "legacyValue";

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }

    private static MigrationItem item(boolean ordinary, boolean dual, boolean legacy) {
        MigrationItem item = MigrationItem.simple(Category.GAME, PATH, "fixture");
        item.files.add(PATH);
        FilePreview preview = new FilePreview();
        if (ordinary) preview.changes.put(NORMAL, new SettingChange("NormalNow", "NormalOld"));
        if (dual) {
            preview.changes.put(DUAL, new SettingChange("NewDefault", "OldDefault"));
            preview.legacyDefaults.put(DUAL, new DefaultChange("OldDefault", "NewDefault", true));
        }
        if (legacy) {
            preview.changes.put(LEGACY, new SettingChange("CustomTarget", "LegacyOld"));
            preview.legacyDefaults.put(LEGACY, new DefaultChange("LegacyOld", "TargetDefault", false));
        }
        item.filePreviews.put(PATH, preview);
        return item;
    }

    private static ItemList.Row file(MigrationSelection session, MigrationItem item) {
        return new PreferenceRows(session, false, () -> {}).root(item, item.category.tag(), () -> {});
    }

    private static DetailEntry entry(DetailCard card, String key) {
        return card.entries.stream().filter(e -> e.change != null && e.value.equals(key)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing file setting " + key));
    }

    private static String compact(String text) { return text.replace(" ", ""); }

    private static void draw(FontRenderer font, DetailCard card, int width) {
        font.lines.clear();
        GuiScreen.rectangles.clear();
        DetailRenderer.drawDetailPanel(font, card, 0, 0, width, 330, "Details", "");
    }

    private static int[] findButton(FontRenderer font, String label) {
        return VerifyCompareTable.buttons().stream()
            .filter(b -> compact(VerifyCompareTable.buttonText(font, b)).contains(compact(label)))
            .findFirst().orElseThrow(() -> new AssertionError("Missing actual button " + label + " " + font.drawn));
    }

    private static void click(DetailCard card, int[] button) {
        card.click((button[0] + button[2]) / 2, (button[1] + button[3]) / 2);
    }

    private static void pureOptional(int width) throws Exception {
        MigrationItem item = item(false, true, false);
        MigrationSelection session = new MigrationSelection(Collections.singletonList(item));
        session.apply(MigrationPlan.Preset.ALL);
        check(!item.selected() && item.offeredCount(PATH) == 0 && item.bothDefaultCount(PATH) == 1,
            "Ordinary all cannot select a pure dual-default difference");
        ItemList.Row row = file(session, item);
        DetailCard card = row.detailCard;
        String observation = L10n.tr("gtnhclienttweaks.migration.diff.defaultChanges", 1);
        check(!row.inactive && row.mark == null && row.rightMeta.isEmpty()
            && card.entries.stream().filter(e -> e.value.contains(observation)).count() == 1
            && card.entries.stream().noneMatch(e -> e.value.contains("0/0") || e.value.contains("0 / 0")),
            "Pure optional file remains inspectable without a fake count, bulk mark or duplicate observation");
        DetailEntry dual = entry(card, DUAL);
        check(dual.bothOfficialDefaults && !dual.checked && dual.toggle != null
            && (dual.note == null || dual.note.isEmpty()), "Dual-default action is explicit and needs no repeat warning");
        MigrationScreen screen = new MigrationScreen(null);
        screen.field_146294_l = width;
        screen.field_146295_m = width == 320 ? 240 : width == 732 ? 386 : 720;
        Method bind = VerifyMigrationScreen.class.getDeclaredMethod("bindFixture", MigrationScreen.class,
            HomePage.Task.class, List.class, DiscoveredSource.class, ModCheck.class);
        bind.setAccessible(true);
        bind.invoke(null, screen, HomePage.Task.INSTANCE, Collections.singletonList(item),
            new DiscoveredSource(Paths.get("dual-default-ui-fixture"), false, "fixture", ""), null);
        PageLayout base = new PageLayout(MigrationScreen.Page.SELECT, width, screen.field_146295_m, false, false);
        check(screen.frame.listEnd == base.listEnd, "A dual-default candidate does not reserve a legacy footer");
    }

    private static void mixed(int width) {
        MigrationItem item = item(true, true, false);
        MigrationSelection session = new MigrationSelection(Collections.singletonList(item));
        session.apply(MigrationPlan.Preset.ALL);
        check(item.includesSetting(PATH, NORMAL) && !item.includesSetting(PATH, DUAL)
            && item.offeredCount(PATH) == 1 && item.selectedCount(PATH) == 1,
            "Only ordinary setting is offered and selected by bulk all");
        DetailCard card = file(session, item).detailCard;
        FontRenderer font = new VerifyExplicitReading.ProportionalFont();
        draw(font, card, width);
        String bring = L10n.tr("gtnhclienttweaks.migration.compare.useOldDefault", "OldDefault");
        int[] useDefault = findButton(font, bring);
        VerifyCompareTable.rowColor(font, useDefault, DUAL, "NewDefault", false);
        check(VerifyCompareTable.buttons().size() == 2 && font.drawn.contains("NewDefault"),
            "Current official target result and explicit old-default action are actually drawn");
        int[] name = font.positions.get(DUAL), result = font.positions.get("NewDefault");
        check(name != null && result != null, "Both native setting identity and projected result are visible");
        card.click(name[0], name[1]);
        card.click(result[0], result[1]);
        check(!item.includesSetting(PATH, DUAL), "Read-only name and result cannot select old default");
        click(card, useDefault);
        check(item.includesSetting(PATH, DUAL) && item.selectedCount(PATH) == 2 && item.offeredCount(PATH) == 2,
            "Dedicated action alone selects the old default and updates the actual count");
        card = file(session, item).detailCard;
        draw(font, card, width);
        int[] cancel = findButton(font, L10n.tr("gtnhclienttweaks.migration.compare.cancel", "NewDefault"));
        VerifyCompareTable.rowColor(font, cancel, DUAL, "OldDefault", true);
        check(font.drawn.contains("OldDefault"), "Selected result is the true old official value");
        click(card, cancel);
        check(!item.includesSetting(PATH, DUAL) && item.includesSetting(PATH, NORMAL)
            && item.selectedCount(PATH) == 1 && item.offeredCount(PATH) == 1
            && item.bothDefaultCount(PATH) == 1, "Cancel keeps target default and fixed difference observation");
        card = file(session, item).detailCard;
        draw(font, card, width);
        VerifyCompareTable.rowColor(font, findButton(font, bring), DUAL, "NewDefault", false);
        click(card, findButton(font, L10n.tr("gtnhclienttweaks.migration.compare.cancel", "NormalNow")));
        check(!item.selected(), "Ordinary current-value cancellation retains original semantics");
    }

    private static GuiButton button(MigrationScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst()
            .orElseThrow(() -> new AssertionError("Missing navigation button " + id));
    }

    private static Object state(MigrationScreen screen, String name) throws Exception {
        Field field = MigrationScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(screen);
    }

    private static void reviewExplicit(int screenWidth, int cardWidth) throws Exception {
        MigrationItem item = item(false, true, false);
        String second = "anotherDualValue";
        item.filePreviews.get(PATH).changes.put(second, new SettingChange("AnotherNew", "AnotherOld"));
        item.filePreviews.get(PATH).legacyDefaults.put(second, new DefaultChange("AnotherOld", "AnotherNew", true));
        MigrationScreen screen = new MigrationScreen(null);
        screen.field_146294_l = screenWidth;
        screen.field_146295_m = screenWidth == 320 ? 240 : 386;
        Method bind = VerifyMigrationScreen.class.getDeclaredMethod("bindFixture", MigrationScreen.class,
            HomePage.Task.class, List.class, DiscoveredSource.class, ModCheck.class);
        bind.setAccessible(true);
        bind.invoke(null, screen, HomePage.Task.INSTANCE, Collections.singletonList(item),
            new DiscoveredSource(Paths.get("dual-review-fixture"), false, "fixture", ""), null);
        MigrationSelection session = (MigrationSelection) state(screen, "choices");
        FontRenderer font = new VerifyExplicitReading.ProportionalFont();
        DetailCard card = file(session, item).detailCard;
        draw(font, card, cardWidth);
        click(card, findButton(font, L10n.tr("gtnhclienttweaks.migration.compare.useOldDefault", "OldDefault")));
        screen.func_73866_w_();
        check(button(screen, 3).field_146124_l && item.selectedCount(PATH) == 1,
            "An explicitly selected optional default can enter review without ordinary data");
        screen.clickCenter(button(screen, 3));
        MigrationPlan frozen = (MigrationPlan) state(screen, "plan");
        check(frozen != null && frozen.changes == 1 && frozen.selection().size() == 1
            && frozen.selection().get(0).includesSetting(PATH, DUAL)
            && !frozen.selection().get(0).includesSetting(PATH, second),
            "Frozen review carries exactly the explicit dual-default selection");
        ItemList.Row group = screen.list.rows.stream().filter(r -> "review:group:personal".equals(r.inspectKey)).findFirst()
            .orElseThrow(() -> new AssertionError("Explicit default has a normal review group"));
        check("1/1".equals(group.detailCard.selection) && group.description.contains(
            L10n.tr("gtnhclienttweaks.migration.diff.chosen", 1, 1)),
            "Review denominator excludes the other unselected change of defaults");
        ReviewFooter footer = screen.frame.reviewFooter;
        check(footer.legacyY < 0 && footer.consents.isEmpty() && footer.headingLines.isEmpty()
            && footer.summaryLines.isEmpty(), "Selected dual defaults do not create a legacy or permission footer");
        // Simulate a stale caller mutating the live model while the confirmation page is open.
        item.toggleSetting(PATH, second);
        check(item.includesSetting(PATH, second) && item.offeredCount(PATH) == 2, "Live fixture mutation really occurred");
        screen.func_73866_w_();
        group = screen.list.rows.stream().filter(r -> "review:group:personal".equals(r.inspectKey)).findFirst().get();
        List<ItemList.Row> files = new ArrayList<>();
        group.children.accept(files);
        check(state(screen, "plan") == frozen && frozen.changes == 1
                && "1/1".equals(group.detailCard.selection) && files.size() == 1
                && "1/1".equals(files.get(0).detailCard.selection)
                && files.get(0).detailCard.entries.stream().filter(e -> e.change != null).count() == 1,
            "Review group and file counts remain frozen despite a later live dual-default choice");
        item.toggleSetting(PATH, second);
        screen.clickCenter(button(screen, 0)); // Return to selection, never execute migration.
        check(state(screen, "plan") == null && item.includesSetting(PATH, DUAL) && !item.includesSetting(PATH, second),
            "Back invalidates the frozen review, but preserves explicit choices");
        card = file((MigrationSelection) state(screen, "choices"), item).detailCard;
        draw(font, card, cardWidth);
        click(card, findButton(font, L10n.tr("gtnhclienttweaks.migration.compare.cancel", "NewDefault")));
        check(!item.selected() && item.offeredCount(PATH) == 0 && item.bothDefaultCount(PATH) == 2,
            "Cancel returns to observations-only state without losing either available default");
    }

    private static String stat(String key, int count) {
        return L10n.tr("gtnhclienttweaks.migration.diff." + key, count);
    }

    private static void attention(ItemList.Row row, int count) {
        check(row.extra.equals(stat("attention", count)) && row.extraColor == UiChrome.ACCENT_GOLD,
            "Fixed attention count belongs to each tree level: " + row.name + " " + row.extra);
    }

    private static void cardStats(DetailCard card, int same, int skipped, int defaults) {
        check(card.entries.stream().anyMatch(e -> e.value.equals(stat("same", same)) && e.color == UiChrome.TEXT_SUB),
            "Normal observations remain normal text: " + card.heading);
        String text = PreferenceRows.withDefaultChanges(skipped == 0 ? "" : stat("skipped", skipped), defaults);
        check(card.entries.stream().filter(e -> e.value.equals(text) && e.color == UiChrome.ACCENT_GOLD).count() == 1,
            "One exact warning summary, with no normal values coloured yellow: " + card.heading);
    }

    private static void hierarchy(int width) {
        MigrationItem game = item(true, true, false);
        FilePreview gameFile = game.filePreviews.get(PATH);
        gameFile.same = 41;
        MigrationItem keys = MigrationItem.simple(Category.KEYS, PATH, "synthetic");
        keys.files.add(PATH);
        FilePreview keyFile = new FilePreview();
        keys.filePreviews.put(PATH, keyFile);
        for (int i = 0; i < 3; i++) {
            String key = DUAL + i;
            keyFile.changes.put(key, new SettingChange("NewDefault", "OldDefault"));
            keyFile.legacyDefaults.put(key, new DefaultChange("OldDefault", "NewDefault", true));
        }
        keyFile.same = 269;
        for (int i = 0; i < 7; i++) keyFile.skippedSettings.put("skip" + i, MigrationItem.SkipReason.TARGET_KEY_MISSING);
        String bogo = "config/bogosorter/keybinds.json";
        keys.files.add(bogo);
        FilePreview sameFile = new FilePreview();
        sameFile.same = 7;
        keys.filePreviews.put(bogo, sameFile);
        ScanCoverage coverage = new ScanCoverage();
        MigrationItem readOnly = MigrationItem.simple(Category.MAP_PREFS, "config/map.cfg", "synthetic");
        readOnly.files.add("config/map.cfg");
        FilePreview readOnlyFile = new FilePreview();
        readOnlyFile.same = 2;
        readOnly.filePreviews.put("config/map.cfg", readOnlyFile);
        coverage.retainReadOnly(readOnly);
        coverage.record(Category.MAP_PREFS, ScanCoverage.Status.SAME);
        MigrationSelection session = new MigrationSelection(Arrays.asList(game, keys));
        session.apply(MigrationPlan.Preset.ALL);
        FontRenderer font = new VerifyExplicitReading.ProportionalFont();
        PageLayout frame = new PageLayout(MigrationScreen.Page.SELECT, width, width == 320 ? 240 : 386, false, false);
        ItemList list = new ItemList();
        Runnable[] refresh = new Runnable[1];
        SelectionView view = new SelectionView(() -> refresh[0].run());
        refresh[0] = () -> {
            list.clearForInit();
            List<ItemList.Row> roots = new ArrayList<>();
            SelectionTree.render(session, roots, false, coverage, refresh[0], item -> {});
            view.bind(list, roots);
            list.setBounds(frame.left, frame.right, frame.listY, frame.rowH, frame.useSidePanel,
                frame.detailLeft, frame.detailRight, frame.listY, frame.listEnd);
            list.finishInit(frame.listEnd, font);
        };
        refresh[0].run();
        ItemList.Row parent = list.rows.get(0);
        check(parent.inspectKey.equals("branch:personal") && parent.rightMeta.equals("1/1")
            && parent.description.equals(L10n.tr("gtnhclienttweaks.migration.group.personalDesc")), "Collapsed parent retains actual numerator and purpose");
        attention(parent, 11);
        cardStats(parent.detailCard, 317, 7, 4);
        check(parent.detailCard.entries.stream().anyMatch(e -> e.value.equals(Category.KEYS.tag())
                && e.fileCounts.equals(stat("attention", 10)) && e.skippedStat.isEmpty() && e.defaultsStat.isEmpty()),
            "A purely optional category keeps its short attention status, not all repeated child statistics");
        ItemList.Row empty = list.rows.stream().filter(r -> r.name.equals(L10n.tr("gtnhclienttweaks.migration.group.modPrefs"))).findFirst().get();
        check(empty.inactive && empty.extra.isEmpty() && empty.detailCard.entries.stream().anyMatch(e -> e.value.equals(stat("same", 2))),
            "Retained same-only observations are counted but do not create a choice or a warning");
        list.toggleBranch(0);
        parent = list.rows.get(0);
        attention(parent, 11);
        ItemList.Row category = list.rows.stream().filter(r -> r.inspectKey.equals("files:KEYS")).findFirst().get();
        attention(category, 10);
        cardStats(category.detailCard, 276, 7, 3);
        check(category.description.equals(PreferenceNames.categoryPurpose(Category.KEYS))
                && category.descColor == UiChrome.TEXT_SUB && category.mark == null,
            "Ordinary summary stays grey, and dual defaults alone do not acquire a bulk mark");
        list.toggleBranch(list.rows.indexOf(category));
        for (ItemList.Row row : list.rows) {
            if (row.extra.isEmpty()) continue;
            int index = list.rows.indexOf(row);
            list.scroll(index);
            check(index >= list.offset && index < list.offset + list.capacity, "Attention row is visible in the supported viewport");
            font.lines.clear();
            int top = list.rowY(index), bottom = list.rowY(index + 1) - 2;
            view.draw(list, font, row, top, bottom, false, 0);
            int[] pos = font.positions.get(row.extra);
            check(pos != null && font.colors.get(row.extra) == UiChrome.ACCENT_GOLD
                    && pos[0] + font.func_78256_a(row.extra) <= SelectionView.textRight(list, row)
                    && pos[1] + 9 <= bottom && pos[1] >= top + 15,
                "Complete yellow attention fits actual text bounds at " + width + " for " + row.name);
            check(font.drawn.stream().anyMatch(t -> t.startsWith(row.description.substring(0, Math.min(4, row.description.length())))
                && font.colors.get(t) == row.descColor), "Normal purpose/summary remains separately visible");
        }
        ItemList.Row option = list.rows.stream().filter(r -> r.inspectKey.equals("file:KEYS:" + PATH)).findFirst().get();
        attention(option, 10);
        cardStats(option.detailCard, 269, 7, 3);
        check(option.description.equals(PreferenceNames.filePurpose(PATH, Category.KEYS)), "File purpose is preserved");
        session.toggleSetting(keys, PATH, DUAL + "0");
        refresh[0].run();
        parent = list.rows.get(0);
        attention(parent, 11);
        check(parent.rightMeta.equals("2/2"), "Explicit default updates actual selection without changing observation total");
        session.apply(MigrationPlan.Preset.ALL);
        check(keys.selectedCount(PATH) == 1 && game.selectedCount(PATH) == 1,
            "Bulk all does not select any further defaults or skipped keys");
        session.apply(MigrationPlan.Preset.CLEAR);
        refresh[0].run();
        attention(list.rows.get(0), 11);
        check(!keys.selected() && !game.selected(), "Clearing all does not remove the factual observation");
    }

    private static void skippedPlanScope() {
        MigrationItem owner = item(true, false, false);
        FilePreview a = owner.filePreviews.get(PATH);
        a.skippedSettings.put("skipA", MigrationItem.SkipReason.TARGET_KEY_MISSING);
        String bPath = "config/lwjgl3ify.cfg", cPath = "config/Waila.cfg";
        owner.files.add(bPath);
        owner.files.add(cPath);
        FilePreview b = new FilePreview(), c = new FilePreview();
        b.changes.put("ordinaryB", new SettingChange("old", "new"));
        b.skippedSettings.put("skipB", MigrationItem.SkipReason.NO_COMPATIBLE_VALUE);
        c.skippedSettings.put("skipC", MigrationItem.SkipReason.TARGET_KEY_MISSING);
        owner.filePreviews.put(bPath, b);
        owner.filePreviews.put(cPath, c);
        List<MigrationItem> items = Collections.singletonList(owner);
        MigrationSelection selection = new MigrationSelection(items);
        selection.apply(MigrationPlan.Preset.CLEAR);
        selection.toggleSetting(owner, PATH, NORMAL);
        MigrationPlan partial = new MigrationPlan(items, false);
        check(partial.skipped == 1 && partial.skippedUnwritten == 0 && partial.changes == 1
            && owner.reportsSkipped(PATH) && !owner.reportsSkipped(bPath) && !owner.reportsSkipped(cPath),
            "A selected partial file reports its own pre-existing skipped keys, never unselected valid keys or siblings");
        List<ItemList.Row> rows = new ArrayList<>();
        new ReviewRows(rows).render(items, partial.selection(), partial, false, DetailContent.SelectionCounts.of(partial.selection()));
        check(rows.get(0).detailCard.entries.stream().anyMatch(e -> e.value.equals(stat("skipped", 1))),
            "Frozen partial summary agrees with its selected file's observation");
        selection.apply(MigrationPlan.Preset.ALL);
        MigrationPlan full = new MigrationPlan(items, false);
        check(full.skipped == 3 && full.skippedUnwritten == 1 && full.changes == 2 && partial.skipped == 1,
            "Whole-owner selection preserves the known read-only sibling warning separately; old plan remains frozen");
        rows.clear();
        new ReviewRows(rows).render(items, full.selection(), full, false, DetailContent.SelectionCounts.of(full.selection()));
        check(rows.get(0).detailCard.entries.stream().anyMatch(e -> e.value.equals(
            L10n.tr("gtnhclienttweaks.migration.plan.skippedUnwritten", 1))), "Final summary explains the one no-payload sibling observation");
        check(full.withConfirmations(true, true).skippedUnwritten == 1, "Review permission changes do not alter the frozen observation scope");
    }

    private static void legacyStillNotDual() {
        MigrationItem legacy = item(false, false, true);
        DetailEntry entry = entry(file(new MigrationSelection(Collections.singletonList(legacy)), legacy).detailCard, LEGACY);
        check(!entry.bothOfficialDefaults && entry.note != null
            && entry.note.contains(L10n.tr("gtnhclienttweaks.migration.legacy.notice")),
            "Customized-target/legacy evidence continues to display the original concise note");
    }

    public static void run() throws Exception {
        String previous = I18n.getLanguage();
        GuiScreen.rectangles = new ArrayList<>();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                skippedPlanScope();
                for (int screenWidth : new int[]{320, 732, 1280}) {
                    pureOptional(screenWidth);
                    hierarchy(screenWidth);
                    PageLayout frame = new PageLayout(MigrationScreen.Page.SELECT, screenWidth,
                        screenWidth == 320 ? 240 : 386, false, false);
                    int cardWidth = frame.useSidePanel ? frame.detailRight - frame.detailLeft : frame.right - frame.left;
                    mixed(cardWidth);
                    reviewExplicit(screenWidth, cardWidth);
                    legacyStillNotDual();
                }
            }
        } finally {
            GuiScreen.rectangles = null;
            I18n.setLanguage(previous);
        }
    }
}
