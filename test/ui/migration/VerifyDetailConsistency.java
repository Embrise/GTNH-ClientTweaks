package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.FilePreview;
import gtnhclienttweaks.migration.model.MigrationItem.SettingChange;
import gtnhclienttweaks.ui.UiChrome;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;

/** Read-only settings and the review must expose native identities without hover. */
public final class VerifyDetailConsistency {
    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }

    public static void run() {
        String previous = I18n.getLanguage();
        try {
            for (String language : Arrays.asList("zh_CN", "en_US")) {
                I18n.setLanguage(language);
                String name = PreferenceNames.resolve("storageLayout");
                check(name.equals(L10n.tr("gtnhclienttweaks.migration.pref.storageLayout"))
                    && !name.equals(L10n.tr("gtnhclienttweaks.settings.section.layout"))
                    && !name.contains("\u00a7"), "Migration layout label must not carry settings-page status");
                String hint = L10n.tr("gtnhclienttweaks.migration.detail.mixedBranchHint");
                check(!hint.contains("checkbox") && !hint.contains("方框"), "Group hint must not mention hidden control");
                for (int width : new int[]{280, 720}) {
                    FontRenderer font = new FontRenderer();
                    DetailRenderer.DetailCard skipped = new DetailRenderer.DetailCard("Skipped", UiChrome.TEXT_PRIMARY);
                    String raw = "client.extremelyLongConfigurationBranch.render.OpaqueNativeSettingId";
                    skipped.addReadOnlySetting(name, raw, UiChrome.TEXT_MUTED);
                    String untranslated = "unknown.untranslatedIdentifier.withoutDisplayName";
                    skipped.addReadOnlySetting("", untranslated, UiChrome.TEXT_MUTED);
                    DetailRenderer.drawDetailPanel(font, skipped, 0, 0, width, 300, "Details", "");
                    String drawn = String.join("", font.drawn);
                    check(drawn.contains(name + raw) && drawn.contains(untranslated)
                        && drawn.indexOf(untranslated) == drawn.lastIndexOf(untranslated),
                        "Read-only key is drawn entirely without a hover, untranslated key is shown once");
                    check(skipped.hoveredKey.isEmpty(), "Static read-only key must not rely on hover");
                    font.lines.clear();
                    MigrationItem item = MigrationItem.simple(MigrationItem.Category.TWEAKS,
                        "config/GTNH-ClientTweaks.properties", "Example");
                    String file = "config/GTNH-ClientTweaks.properties";
                    item.files.add(file);
                    FilePreview preview = new FilePreview();
                    preview.changes.put("storageLayout", new SettingChange("ADAPTIVE", "MIRROR"));
                    item.filePreviews.put(file, preview);
                    item.choose(true);
                    for (boolean exporting : new boolean[]{false, true}) {
                        List<ItemList.Row> roots = new ArrayList<>();
                        new SettingRows(roots, exporting).add(item);
                        DetailRenderer.DetailCard card = roots.get(0).detailCard;
                        font.lines.clear();
                        DetailRenderer.drawDetailPanel(font, card, 0, 0, width, 300, "Details", "");
                        check(font.drawn.contains("storageLayout"), "Read-only review shows the native setting key");
                    }
                }
            }
        } finally { I18n.setLanguage(previous); }
    }
}
