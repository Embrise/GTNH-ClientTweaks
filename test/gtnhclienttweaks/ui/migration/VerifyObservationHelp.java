package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.DefaultChange;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.migration.model.MigrationItem.SkipReason;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.migration.MigrationScreen.Page;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Actual independent observation-help icons are read-only point targets, including when clipped. */
public final class VerifyObservationHelp {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class GlyphRun {
        final String text;
        final int x, y, color;
        GlyphRun(String text, int x, int y, int color) {
            this.text = text; this.x = x; this.y = y; this.color = color;
        }
    }

    /** Keeps all drawn runs: a text -> position map loses one of the several literal '?' glyphs. */
    private static final class RecordingFont extends FontRenderer {
        final List<GlyphRun> runs = new ArrayList<>();
        final FontRenderer proportional = new VerifyExplicitReading.ProportionalFont();
        @Override public int func_78256_a(String text) { return proportional.func_78256_a(text); }
        @Override public String func_78269_a(String text, int width) { return proportional.func_78269_a(text, width); }
        @Override public List<String> func_78271_c(String text, int width) { return proportional.func_78271_c(text, width); }
        @Override public int func_78261_a(String text, int x, int y, int color) {
            runs.add(new GlyphRun(text, x, y, color));
            return super.func_78261_a(text, x, y, color);
        }
        void reset() { lines.clear(); runs.clear(); GuiScreen.rectangles.clear(); }
        List<GlyphRun> questions() {
            return runs.stream().filter(r -> "?".equals(r.text))
                .sorted(Comparator.comparingInt((GlyphRun r) -> r.y).thenComparingInt(r -> r.x))
                .collect(Collectors.toList());
        }
    }

    private static final String PREFIX = "gtnhclienttweaks.migration.diff.";
    private static String skipHelp() { return L10n.tr(PREFIX + "helpSkipped"); }
    private static String defaultsHelp() { return L10n.tr(PREFIX + "helpDefaults"); }
    private static String compact(String text) { return text.replaceAll("\\s+", ""); }

    private static void paint(RecordingFont font, DetailCard card, int width, int height, int x, int y) {
        font.reset();
        DetailRenderer.drawDetailPanel(font, card, 0, 0, width, height, "Details", "", x, y);
    }

    private static void actualIcon(RecordingFont font, GlyphRun question) {
        int left = question.x - (11 / 2 - font.func_78256_a("?") / 2);
        check(question.color == UiChrome.TEXT_MUTED && font.func_78256_a("?") <= 11,
            "Idle explanation is a quiet grey glyph");
        check(GuiScreen.rectangles.stream().noneMatch(r -> r[0] >= left && r[2] <= left + 11
            && r[1] >= question.y && r[3] <= question.y + 9), "No button box or fill surrounds the question glyph");
    }

    private static void tip(RecordingFont font, DetailCard card, int width, int height, GlyphRun question, String expected) {
        paint(font, card, width, height, question.x + 1, question.y + 1);
        check(expected.equals(card.hoveredHelp), "Only the matching observation help should open: " + card.hoveredHelp);
        check(card.hoveredKey.isEmpty(), "Help is not an original-setting-key tooltip");
        int left = question.x - (11 / 2 - font.func_78256_a("?") / 2);
        check(font.questions().stream().anyMatch(q -> q.x == question.x && q.y == question.y
            && q.color == UiChrome.TEXT_PRIMARY), "Only the hovered question becomes bright");
        paint(font, card, width, height, left, question.y);
        check(expected.equals(card.hoveredHelp), "The full 11x9 hit target remains even without a drawn border");
        paint(font, card, width, height, left + 11, question.y);
        check(card.hoveredHelp.isEmpty(), "Immediately outside the question's actual hit target stays inactive");
        paint(font, card, width, height, question.x + 1, question.y + 1);
        int[] box = GuiScreen.rectangles.stream().filter(r -> r[4] == 0xff202020 && r[2] - r[0] > 11
                && r[3] - r[1] > 9).reduce((a, b) -> b)
            .orElseThrow(() -> new AssertionError("Help must paint a real small tooltip frame"));
        check(box[0] >= 0 && box[1] >= 0 && box[2] <= width && box[3] <= height, "Tooltip remains inside its panel");
        check(VerifyCompareTable.buttons().stream().allMatch(b -> box[2] <= b[0] || box[0] >= b[2]
            || box[3] <= b[1] || box[1] >= b[3]), "Help does not obscure any visible migration button");
        String drawn = font.runs.stream().filter(r -> r.x >= box[0] && r.x < box[2]
                && r.y >= box[1] && r.y + 9 <= box[3])
            .map(r -> r.text).collect(Collectors.joining());
        check(compact(drawn).contains(compact(expected)), "Help text must actually be drawn completely");
    }

    private static void direct(int width) {
        RecordingFont font = new RecordingFont();
        PreferenceRows.Observations observations = new PreferenceRows.Observations();
        observations.same = 4;
        observations.skipped = 2;
        observations.defaults = 3;
        DetailCard card = new DetailCard("Fixture", UiChrome.TEXT_PRIMARY);
        card.selection = "0/1";
        observations.addTo(card);
        int[] selected = {0};
        card.addChange("Native setting", "raw.setting", new SettingChange("Now", "Old"))
            .selectable(false, () -> selected[0]++);
        for (int i = 0; i < 25; i++) card.addText("Additional detail " + i, UiChrome.TEXT_SUB);
        paint(font, card, width, 250, -1, -1);
        List<GlyphRun> questions = font.questions();
        check(questions.size() == 2 && card.hoveredHelp.isEmpty(), "Each independent observation paints just its own question");
        GlyphRun skipped = questions.get(0), defaults = questions.get(1);
        actualIcon(font, skipped);
        actualIcon(font, defaults);
        check(skipped.x != defaults.x || skipped.y != defaults.y, "Question controls do not share a hit target");
        check(font.runs.stream().anyMatch(r -> r.text.contains(L10n.tr(PREFIX + "skipped", 2)))
            && font.runs.stream().anyMatch(r -> r.text.contains(L10n.tr(PREFIX + "defaultChanges", 3))),
            "Skip and changed-default counts are visibly separate");
        tip(font, card, width, 250, skipped, skipHelp());
        card.click(skipped.x + 1, skipped.y + 1);
        tip(font, card, width, 250, defaults, defaultsHelp());
        card.click(defaults.x + 1, defaults.y + 1);
        check(selected[0] == 0, "Clicking a help icon cannot change migration selection");
        GlyphRun count = font.runs.stream().filter(r -> r.text.contains(L10n.tr(PREFIX + "skipped", 2)))
            .findFirst().orElseThrow(() -> new AssertionError("Actual observation text should be visible"));
        paint(font, card, width, 250, count.x + 1, count.y + 1);
        check(card.hoveredHelp.isEmpty(), "Text of an observation is not a help target");
        int[] button = VerifyCompareTable.buttons().get(0);
        paint(font, card, width, 250, (button[0] + button[2]) / 2, (button[1] + button[3]) / 2);
        check(card.hoveredHelp.isEmpty() && selected[0] == 0, "Migration controls do not open observation help");
        GlyphRun name = font.runs.stream().filter(r -> r.text.equals("Native setting") || r.text.startsWith("Native"))
            .findFirst().get();
        paint(font, card, width, 250, name.x + 1, name.y + 1);
        check(card.hoveredHelp.isEmpty() && "raw.setting".equals(card.hoveredKey), "Native-key hover remains independent");

        // Clip the original question at the upper edge. Extra content guarantees the exact scroll offset.
        card.scrollY = Math.max(1, skipped.y - 26 + 2);
        int intended = card.scrollY;
        paint(font, card, width, 150, skipped.x + 1, skipped.y - intended + 1);
        check(card.scrollY == intended && card.hoveredHelp.isEmpty(),
            "A clipped observation cannot leave a stale help target");
        check(selected[0] == 0, "Reading/scrolling observations cannot select anything");
    }

    /** Test the actual list wheel path, not a simulated hover-scroll trap. */
    private static void wheel(int width) {
        RecordingFont font = new RecordingFont();
        DetailCard card = new DetailCard("Fixture", UiChrome.TEXT_PRIMARY);
        PreferenceRows.Observations observations = new PreferenceRows.Observations();
        observations.skipped = 2;
        observations.defaults = 3;
        observations.addTo(card);
        for (int i = 0; i < 35; i++) card.addText("Tail detail " + i, UiChrome.TEXT_SUB);
        ItemList list = new ItemList();
        Row row = new Row("Fixture", "", UiChrome.TEXT_PRIMARY, null);
        row.detailCard = card;
        row.inspectKey = "observations";
        list.rows.add(row);
        list.setBounds(0, 100, 0, 28, true, 118, 118 + width, 0, 185);
        list.finishInit(185, font);
        font.reset();
        list.draw(font, -1, -1, true, false);
        GlyphRun q = font.questions().get(0);
        font.reset();
        list.draw(font, q.x + 1, q.y + 1, true, false);
        check(skipHelp().equals(card.hoveredHelp), "Actual list detail opens help at the independent icon");
        int before = card.scrollY;
        list.wheel(-1, q.x + 1, q.y + 1, true);
        check(card.scrollY > before && list.offset == 0, "Help tooltip never consumes or reroutes panel wheel input");
        card.drag(185);
        font.reset();
        list.draw(font, q.x + 1, q.y + 1, true, false);
        check(card.hoveredHelp.isEmpty() && font.questions().isEmpty(), "No stale hover after scrolling help out of view");
    }

    private static void checkAllQuestions(DetailCard card, int width) {
        RecordingFont font = new RecordingFont();
        Set<String> kinds = new HashSet<>();
        for (int attempt = 0; attempt < 100; attempt++) {
            paint(font, card, width, 200, -1, -1);
            List<GlyphRun> questions = font.questions();
            check(questions.size() <= 2, "Current card can show only one help icon for each kind, never another set for its children");
            Set<String> visibleKinds = new HashSet<>();
            for (GlyphRun question : questions) {
                paint(font, card, width, 200, question.x + 1, question.y + 1);
                check(skipHelp().equals(card.hoveredHelp) || defaultsHelp().equals(card.hoveredHelp),
                    "Every visible question is a real independent skip/default help target");
                check(visibleKinds.add(card.hoveredHelp), "No repeated help of the same kind in one view");
                kinds.add(card.hoveredHelp);
            }
            if (!card.scroll(-1)) break;
        }
        check(kinds.size() == 2 && kinds.contains(skipHelp()) && kinds.contains(defaultsHelp()),
            "Both help types remain accessible at this level of the detail hierarchy");
    }

    private static void hierarchy(int width) {
        MigrationItem item = MigrationItem.simple(Category.GAME, "options.txt", "Fixture");
        FilePreview preview = new FilePreview();
        preview.changes.put("ordinaryFixture", new SettingChange("current", "old"));
        preview.changes.put("dualFixture", new SettingChange("newDefault", "oldDefault"));
        preview.legacyDefaults.put("dualFixture", new DefaultChange("oldDefault", "newDefault", true));
        preview.skippedSettings.put("missingFixture", SkipReason.TARGET_KEY_MISSING);
        item.files.add("options.txt");
        item.filePreviews.put("options.txt", preview);
        List<MigrationItem> items = Collections.singletonList(item);
        MigrationSelection session = new MigrationSelection(items);
        // The parent contains both its own aggregate and the direct category counts, but only one pair of help icons.
        List<Row> roots = new ArrayList<>();
        SelectionTree.render(session, roots, false, new ScanCoverage(), () -> {}, ignored -> {});
        Row parent = roots.stream().filter(r -> r.inspectKey.equals("branch:personal")).findFirst().get();
        checkAllQuestions(parent.detailCard, width);
        Row file = new PreferenceRows(session, false, () -> {}).root(item, item.category.tag(), () -> {});
        checkAllQuestions(file.detailCard, width);
        check(!item.selected(), "Visiting group and file observation help never changes actual choice");

        DetailCard annotated = new DetailCard("File summary", UiChrome.TEXT_PRIMARY);
        new PreferenceRows(session, false, () -> {}).appendFiles(annotated, items);
        RecordingFont font = new RecordingFont();
        paint(font, annotated, width, 200, -1, -1);
        check(font.questions().isEmpty() && annotated.hoveredHelp.isEmpty(), "Direct file listings have no duplicate help icons");
        check(font.runs.stream().anyMatch(r -> r.text.equals("0/1"))
                && font.runs.stream().noneMatch(r -> r.text.equals(L10n.tr(PREFIX + "skipped", 1)) || r.text.equals(L10n.tr(PREFIX + "defaultChanges", 1))),
            "Child listings keep the necessary selection count; observation detail belongs to the current file");
        // Inspect the real file itself and recover both explanations, not just its parent.
        file.detailCard.scrollY = 0;
        paint(font, file.detailCard, width, 260, -1, -1);
        check(font.questions().size() == 2, "The file's own card has its own pair of help icons");
    }

    public static void run() {
        String previous = I18n.getLanguage();
        GuiScreen.rectangles = new ArrayList<>();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (int screenWidth : new int[]{320, 732, 1280}) {
                    PageLayout frame = new PageLayout(Page.SELECT, screenWidth, screenWidth == 320 ? 240 : 386, false, false);
                    int width = frame.useSidePanel ? frame.detailRight - frame.detailLeft : frame.right - frame.left;
                    direct(width);
                    wheel(width);
                    hierarchy(width);
                }
            }
        } finally {
            GuiScreen.rectangles = null;
            I18n.setLanguage(previous);
        }
    }
}
