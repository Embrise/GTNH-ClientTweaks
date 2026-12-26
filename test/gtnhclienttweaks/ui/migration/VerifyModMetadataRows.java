package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.ui.shared.UiChrome;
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

    private static int side(List<DetailEntry> entries, String side) {
        String label = L10n.tr("gtnhclienttweaks.mods." + side);
        check(entries.stream().filter(e -> e.isPath && e.label.equals(label)).count() == 1,
            "Exactly one original file field anchors " + side);
        return entries.indexOf(entries.stream().filter(e -> e.isPath && e.label.equals(label)).findFirst().get());
    }

    private static long occurrences(List<DetailEntry> entries, String value) {
        return entries.stream().filter(e -> e.value.equals(value)).count();
    }

    public static void targetOnlyDisabled(ModCheck result) {
        String previous = I18n.getLanguage();
        try {
            for (String language : Arrays.asList("zh_CN", "en_US")) {
                I18n.setLanguage(language);
                String state = L10n.tr("gtnhclienttweaks.mods.target_only_disabled");
                List<String> opened = new ArrayList<>();
                Row disabled = rows(result, opened).stream()
                    .filter(row -> row.inspectKey.startsWith("mods:TARGET_ONLY_DISABLED:only-disabled:"))
                    .findFirst().orElseThrow(() -> new AssertionError("Missing target-only disabled comparison row"));
                String expected = "zh_CN".equals(language) ? "\u4ec5\u76ee\u6807\u6709\uff08\u5df2\u7981\u7528\uff09" : "Target only (disabled)";
                check(state.equals(expected) && disabled.name.startsWith(state + "  ")
                    && disabled.detailCard.heading.equals(state) && disabled.detailCard.accentBorder == 0
                    && disabled.color == UiChrome.TEXT_SUB
                    && disabled.mark == null && disabled.click == null && !result.requiresWorldConfirmation()
                    && opened.isEmpty(), "Disabled target-only row must be translated and informational in " + language);
            }
        } finally { I18n.setLanguage(previous); }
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
                int sourceHeading = side(multi, "source"), targetHeading = side(multi, "target");
                check(multi.stream().noneMatch(e -> e.value.equals(L10n.tr("gtnhclienttweaks.mods.source"))
                    || e.value.equals(L10n.tr("gtnhclienttweaks.mods.target"))), "No second source/target heading");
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
                List<DetailEntry> one = entries(rows, "mods:MISSING:single-example:");
                check(side(one, "source") < one.indexOf(entry(one, "Example Author"))
                    && occurrences(one, "One Example") == 1 && occurrences(one, "single-example") == 1
                    && occurrences(one, "1.4.3") == 0 && occurrences(one, "1.4.3 → -") == 1
                    && occurrences(one, L10n.tr("gtnhclienttweaks.mods.source")) == 0,
                    "Single missing mod keeps original name, identity and compared version once instead of duplicating metadata");
                check(entry(one, "https://example.com/one").open != null && entry(one, "Single source description") != null,
                    "Actual extra source fields integrate into the original file section");
                List<DetailEntry> pair = entries(rows, "mods:VERSION:paired-example:");
                check(side(pair, "source") < pair.indexOf(entry(pair, "Old declaration"))
                    && pair.indexOf(entry(pair, "Old declaration")) < side(pair, "target")
                    && side(pair, "target") < pair.indexOf(entry(pair, "New declaration"))
                    && occurrences(pair, "Paired Example") == 1 && occurrences(pair, "paired-example") == 1
                    && occurrences(pair, "1") == 0 && occurrences(pair, "2") == 0
                    && occurrences(pair, "Shared Author") == 1 && occurrences(pair, "https://example.org/paired") == 1
                    && entry(pair, "https://example.org/paired").label.equals("URL"),
                    "Real side differences stay attached to their file, shared fields appear once without repeated identity or version");
                List<DetailEntry> common = entries(rows, "mods:VERSION:common-example:");
                String shared = L10n.tr("gtnhclienttweaks.mods.metaShared");
                check(side(common, "source") < side(common, "target")
                    && side(common, "target") < common.indexOf(entry(common, shared))
                    && occurrences(common, shared) == 1 && occurrences(common, "Common Author") == 1
                    && occurrences(common, "https://example.org/common") == 1
                    && occurrences(common, "Exactly the same description") == 1,
                    "When both declarations only differ by compared version, shared metadata is explicitly common, not attributed to target alone");
                List<DetailEntry> renamed = entries(rows, "mods:VERSION:renamed-example:");
                DetailEntry actualName = renamed.stream().filter(e -> e.label.equals(L10n.tr("gtnhclienttweaks.mods.metaName"))
                    && e.value.equals("renamed-example")).findFirst().get();
                check(renamed.indexOf(actualName) > side(renamed, "target") && occurrences(renamed, "Original Name") == 1,
                    "A real target name change to its Mod ID remains distinguishable from the source title");
                check(opened.size() == 2, "Rebuilding or inspecting details cannot open links");
            }
        } finally { I18n.setLanguage(previous); }
    }
}
