package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.DetailRenderer.Comparison;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailCard;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailEntry;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.resources.I18n;

/** The same file component describes personal settings and rules, without editing from overviews. */
public final class VerifyFileSettingView {
    private static final String OPTIONS = "options.txt";
    private static final String OTHER = "config/lwjgl3ify.cfg";
    private static final String RULE = "config/InfernalMobs.cfg";
    private static final String RULE2 = "config/RandomThings.cfg";
    private static final String NOTE = "Example default changed";

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static FilePreview file(MigrationItem item, String path, String... keys) {
        item.files.add(path);
        FilePreview preview = new FilePreview();
        for (String key : keys) preview.changes.put(key, new SettingChange("20", "100"));
        item.filePreviews.put(path, preview);
        return preview;
    }

    private static List<Row> children(Row row) {
        List<Row> result = new ArrayList<>();
        row.children.accept(result);
        return result;
    }

    private static List<DetailEntry> fileEntries(DetailCard card) {
        List<DetailEntry> entries = new ArrayList<>();
        for (DetailEntry entry : card.entries) if (entry.fileCounts != null) entries.add(entry);
        return entries;
    }

    private static List<DetailEntry> changes(DetailCard card) {
        List<DetailEntry> entries = new ArrayList<>();
        for (DetailEntry entry : card.entries) if (entry.change != null) entries.add(entry);
        return entries;
    }

    private static boolean shows(DetailCard card, String text) {
        return card.entries.stream().anyMatch(entry -> text.equals(entry.value) || text.equals(entry.note));
    }

    private static void readOnlyOverview(DetailCard card) {
        check(changes(card).isEmpty() && card.entries.stream().noneMatch(entry -> entry.toggle != null)
            && !shows(card, L10n.tr("gtnhclienttweaks.migration.select.filesHint")),
            "An overview lists file summaries only; no setting choices or old edit prompt");
    }

    public static void run() {
        String old = I18n.getLanguage();
        try {
            for (String language : Arrays.asList("zh_CN", "en_US")) {
                I18n.setLanguage(language);
                personal();
                rules();
            }
        } finally { I18n.setLanguage(old); }
    }

    private static void personal() {
        MigrationItem game = MigrationItem.simple(Category.GAME, OPTIONS, "Example");
        FilePreview sharedGame = file(game, OPTIONS, "gamma", "mouseSensitivity");
        sharedGame.same = 3;
        sharedGame.skippedSettings.put("skipped", MigrationItem.SkipReason.NO_COMPATIBLE_VALUE);
        file(game, OTHER, "window.B:borderless", "window.B:maximized", "openalcontext.B:enableHRTF");
        game.bytes = 4096;
        game.optionsBytes = 1024;
        game.choose(true);
        MigrationItem keys = MigrationItem.simple(Category.KEYS, OPTIONS, "Example");
        FilePreview sharedKeys = file(keys, OPTIONS, "key_key.jump");
        sharedKeys.changes.put("key_key.jump", new SettingChange(null, "-98:CONTROL"));
        keys.bytes = 1024;
        keys.optionsBytes = 1024;
        MigrationSelection choices = new MigrationSelection(Arrays.asList(game, keys));
        choices.toggleSetting(game, OPTIONS, "gamma");
        int[] refresh = {0};
        PreferenceRows rows = new PreferenceRows(choices, false, () -> refresh[0]++);
        DetailCard overview = new DetailCard("Example", UiChrome.TEXT_PRIMARY);
        rows.appendFiles(overview, Arrays.asList(game, keys));
        readOnlyOverview(overview);
        List<DetailEntry> files = fileEntries(overview);
        check(files.size() == 3 && OPTIONS.equals(files.get(0).value) && OTHER.equals(files.get(1).value)
            && OPTIONS.equals(files.get(2).value), "File summaries preserve separate owners even at the same path");
        check(files.get(0).fileCounts.equals("1/2") && files.get(1).fileCounts.equals("3/3")
            && files.get(2).fileCounts.equals("0/1") && files.stream().allMatch(e -> e.skippedStat.isEmpty() && e.defaultsStat.isEmpty()),
            "Direct file summaries show selected/available counts only, without repeating observation statistics");
        check(files.stream().allMatch(entry -> entry.color == UiChrome.TEXT_PRIMARY)
            && files.get(0).trailingColor == UiChrome.ACCENT_GOLD && files.get(1).trailingColor == UiChrome.ACCENT_GREEN
            && files.get(2).trailingColor == UiChrome.TEXT_MUTED, "Path labels are text; selection color belongs to counts");

        Row gameRoot = rows.root(game, game.category.tag(), () -> choices.toggle(game));
        readOnlyOverview(gameRoot.detailCard);
        check(gameRoot.rightMeta.equals("4/5") && gameRoot.inspectKey.equals("files:GAME"), "Category overview shows all available fields");
        check(shows(gameRoot.detailCard, L10n.tr("gtnhclienttweaks.migration.diff.same", 3))
            && shows(gameRoot.detailCard, L10n.tr("gtnhclienttweaks.migration.diff.skipped", 1))
            && !shows(gameRoot.detailCard, L10n.tr("gtnhclienttweaks.migration.detail.sourceFilesSize", DetailContent.size(game.bytes))),
            "Current category shows its actual observations without a misleading source-size total");
        List<Row> gameFiles = children(gameRoot);
        Row small = gameFiles.get(0), large = gameFiles.get(1);
        check(small.inspectKey.equals("file:GAME:" + OPTIONS) && small.rightMeta.equals("1/2")
            && large.rightMeta.equals("3/3") && small.description.equals(PreferenceNames.filePurpose(OPTIONS, Category.GAME))
            && large.description.equals(PreferenceNames.filePurpose(OTHER, Category.GAME)), "File rows show a fixed purpose and selected/total");
        check(changes(small.detailCard).size() == 2 && changes(large.detailCard).size() == 3
            && changes(large.detailCard).stream().allMatch(entry -> entry.toggle != null), "Small and large files have the full editor only in their details");
        DetailEntry gamma = changes(small.detailCard).get(0);
        gamma.toggle.run();
        check(itemSelected(game, OPTIONS, "gamma") && !keys.selected() && refresh[0] == 1,
            "An editor changes only its owning category/file/key");

        Row bind = rows.root(keys, keys.category.tag(), () -> choices.toggle(keys));
        check(bind.children == null && bind.inspectKey.equals("file:KEYS:" + OPTIONS) && bind.rightMeta.equals("0/1")
            && bind.description.equals(PreferenceNames.filePurpose(OPTIONS, Category.KEYS)), "A single-file category opens its own editor directly");
        DetailEntry jump = changes(bind.detailCard).get(0);
        check(jump.change.before == null && jump.toggle != null && !jump.checked, "Unselected binding remains visible with the correct source value");
        jump.toggle.run();
        check(keys.selected() && game.includesSetting(OPTIONS, "gamma") && refresh[0] == 2, "Shared path is never shared selection ownership");
        Row rebound = rows.root(keys, keys.category.tag(), () -> choices.toggle(keys));
        check(rebound.rightMeta.equals("1/1") && rebound.description.equals(bind.description), "Purpose stays fixed after selecting a file");
        check(changes(rebound.detailCard).get(0).change == jump.change, "One owner/path view shares its display records within this render");
        game.choose(false);
        PreferenceRows export = new PreferenceRows(choices, true, () -> {});
        Row cleared = export.root(game, game.category.tag(), () -> choices.toggle(game));
        List<Row> clearedFiles = children(cleared);
        check(cleared.rightMeta.equals("0/5") && clearedFiles.get(0).rightMeta.equals("0/2")
            && clearedFiles.get(1).rightMeta.equals("0/3") && clearedFiles.get(0).description.equals(small.description)
            && changes(clearedFiles.get(0).detailCard).size() == 2
            && clearedFiles.get(0).detailCard.comparison == Comparison.EXPORT, "Zero selection and export retain full editors and fixed counters");
    }

    private static boolean itemSelected(MigrationItem item, String path, String key) {
        return item.includesSetting(path, key);
    }

    private static void rules() {
        MigrationItem rule = MigrationItem.customCfg(RULE, "InfernalMobs.cfg", "Example");
        FilePreview preview = file(rule, RULE, "general.I:eliteRarity", "general.I:ultraRarity");
        preview.notes.put("general.I:eliteRarity", NOTE);
        rule.bytes = 512;
        rule.choose(true);
        MigrationItem other = MigrationItem.customCfg(RULE2, "RandomThings.cfg", "Example");
        file(other, RULE2, "settings.D:BloodMoonChance", "settings.B:BloodMoonNoSleep");
        MigrationSelection choices = new MigrationSelection(Arrays.asList(rule, other));
        choices.toggleSetting(rule, RULE, "general.I:ultraRarity");
        PreferenceRows rows = new PreferenceRows(choices, true, () -> {});
        DetailCard overview = new DetailCard("Example rules", UiChrome.TEXT_PRIMARY);
        rows.appendFiles(overview, Arrays.asList(rule, other));
        readOnlyOverview(overview);
        List<DetailEntry> files = fileEntries(overview);
        check(files.size() == 2 && files.get(0).value.equals(RULE) && files.get(0).fileCounts.equals("1/2")
            && files.get(1).value.equals(RULE2) && files.get(1).fileCounts.equals("0/2")
            && !shows(overview, NOTE), "Rules use the same read-only file overview, without hidden controls or notes");
        Row row = rows.root(rule, rule.sourceKey, () -> choices.toggle(rule));
        check(row.name.equals("InfernalMobs.cfg") && row.inspectKey.equals("file:CUSTOM_CFG:" + RULE)
            && row.detailCard.heading.equals("InfernalMobs.cfg") && row.rightMeta.equals("1/2")
            && row.detailCard.entries.stream().anyMatch(entry -> entry.isPath && RULE.equals(entry.value))
            && row.description.equals(PreferenceNames.filePurpose(RULE, Category.CUSTOM_CFG)) && row.children == null,
            "Rule file is a directly inspectable, named file with the same fixed counter");
        DetailEntry elite = changes(row.detailCard).get(0);
        check(row.detailCard.comparison == Comparison.DEFAULTS && changes(row.detailCard).size() == 2
            && elite.change.before.equals("20") && elite.change.value.equals("100")
            && shows(row.detailCard, NOTE) && shows(row.detailCard, L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"))
            && shows(row.detailCard, L10n.tr("gtnhclienttweaks.migration.detail.sourceFilesSize", DetailContent.size(rule.bytes))),
            "Rule detail preserves source defaults, its notice, notes and explicit source-file size");
        elite.toggle.run();
        check(!rule.selected() && !other.selected(), "A rule editor cannot alter another rule owner");
        Row cleared = new PreferenceRows(choices, false, () -> {}).root(rule, rule.sourceKey, () -> choices.toggle(rule));
        check(cleared.rightMeta.equals("0/2") && changes(cleared.detailCard).size() == 2
            && cleared.detailCard.comparison == Comparison.IMPORT && shows(cleared.detailCard, NOTE),
            "Cleared rules still show all candidates, import comparison and default-change note");
    }
}
