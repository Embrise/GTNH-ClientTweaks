package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.DetailRenderer.DetailEntry;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.resources.I18n;

/** No native browser: exercise declared link actions through the actual comparison row factory. */
public final class VerifyModMetadataRows {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static List<Row> rows(ModCheck check, List<String> opened) {
        List<Row> tops = new ArrayList<>();
        new ModCheckRows(check, opened::add).select(tops, false, () -> {});
        Row summary = tops.stream().filter(row -> "mods:summary".equals(row.inspectKey)).findFirst().get();
        List<Row> children = new ArrayList<>();
        summary.children.accept(children);
        return children;
    }

    private static List<DetailEntry> entries(List<Row> rows, String prefix) {
        return rows.stream().filter(row -> row.inspectKey.startsWith(prefix)).findFirst().get().detailCard.entries;
    }

    private static DetailEntry entry(List<DetailEntry> entries, String value) {
        return entries.stream().filter(e -> value.equals(e.value)).findFirst()
            .orElseThrow(() -> new AssertionError("Missing detail value: " + value));
    }

    public static void run(ModCheck local, ModCheck archived) {
        String previous = I18n.getLanguage();
        try {
            for (String language : Arrays.asList("zh_CN", "en_US")) {
                I18n.setLanguage(language);
                List<String> opened = new ArrayList<>();
                List<Row> rows = rows(local, opened);
                List<DetailEntry> multi = entries(rows, "mods:VERSION:example-a, example-b:");
                check(opened.isEmpty(), "Rendering must not open a URL");
                int sourceHeading = multi.indexOf(entry(multi, L10n.tr("gtnhclienttweaks.mods.source")));
                int targetHeading = multi.indexOf(entry(multi, L10n.tr("gtnhclienttweaks.mods.target")));
                check(sourceHeading < multi.indexOf(entry(multi, "Source A"))
                    && multi.indexOf(entry(multi, "Source B")) < targetHeading
                    && targetHeading < multi.indexOf(entry(multi, "Target A"))
                    && multi.indexOf(entry(multi, "Target A")) < multi.indexOf(entry(multi, "Target B")),
                    "Separate source and target metadata for both Mod IDs");
                check(entry(multi, "Author A, Author B").label.equals(L10n.tr("gtnhclienttweaks.mods.metaAuthors"))
                    && entry(multi, "Target credits").label.equals(L10n.tr("gtnhclienttweaks.mods.metaCredits"))
                    && entry(multi, "Source A description\nsecond line").label.equals(L10n.tr("gtnhclienttweaks.mods.metaDescription")),
                    "Field labels and safe multiline display");
                DetailEntry source = entry(multi, "https://example.com/source-a");
                DetailEntry target = entry(multi, "http://example.org:8080/target-a");
                check(source.open != null && target.open != null && source.label.equals("URL") && target.label.equals("URL")
                    && source.color == UiChrome.ACCENT_BLUE, "Safe original URLs are explicit URL actions");
                DetailEntry removedControl = entry(multi, "https://example.com/path");
                check(removedControl.open == null && removedControl.color != UiChrome.ACCENT_BLUE
                    && entry(multi, "file:///example.txt").open == null, "Sanitizing cannot invent a clickable URL");
                source.open.run(); target.open.run();
                check(opened.equals(Arrays.asList(source.value, target.value)), "Only explicit actions open exact displayed addresses");
                List<DetailEntry> oversized = entries(rows, "mods:MISSING:long-only:");
                check(entry(oversized, "${version}").open == null && oversized.stream().anyMatch(e -> e.value.length() == 4099
                    && e.value.endsWith("...")) && oversized.stream().anyMatch(e -> e.label.equals("URL")
                    && e.value.length() <= 2051 && e.open == null), "Bound long presentation without partial URL action");
                List<DetailEntry> zip = entries(rows(archived, opened), "mods:VERSION:example-a, example-b:");
                check(zip.stream().noneMatch(e -> e.value.equals("Source A") || e.value.equals("Forged ZIP name")
                    || e.value.equals("https://example.org/forged") || e.value.equals("https://example.com/source-a"))
                    && entry(zip, "Target A").open == null && entry(zip, "http://example.org:8080/target-a").open != null,
                    "ZIP has actual target declaration only, never manufactured source information");
                check(opened.size() == 2, "Rebuilding or inspecting details cannot open links");
            }
        } finally { I18n.setLanguage(previous); }
    }
}
