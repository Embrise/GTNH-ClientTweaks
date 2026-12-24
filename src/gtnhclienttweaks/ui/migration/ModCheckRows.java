package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.pack.JarMetadata;
import gtnhclienttweaks.ui.DesktopActions;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Informational rows are never MigrationItems, even when selecting everything. */
final class ModCheckRows {
    private final ModCheck check;
    private final Consumer<String> openUrl;
    boolean include;

    ModCheckRows(ModCheck result) {
        this(result, DesktopActions::openUrl);
    }

    ModCheckRows(ModCheck result, Consumer<String> openUrl) {
        check = result;
        this.openUrl = openUrl;
    }

    boolean requiresWorldConfirmation() {
        return check != null && check.requiresWorldConfirmation();
    }

    private static String tr(String key, Object... args) {
        return L10n.tr("gtnhclienttweaks.mods." + key, args);
    }

    private static Row notice(String key, String message) {
        Row row = new Row(message, tr("manual"), UiChrome.ACCENT_GOLD, null);
        row.inspectKey = "mods:notice:" + key;
        row.detailCard = new DetailRenderer.DetailCard(message, UiChrome.ACCENT_GOLD);
        row.detailCard.accentBorder = UiChrome.WARNING_EDGE;
        row.detailCard.addText(tr("manual"), UiChrome.TEXT_SUB);
        return row;
    }

    void select(List<Row> rows, boolean export, Runnable refresh) {
        if (export) {
            Row share = new Row(tr("include"), tr("privacy"), UiChrome.TEXT_PRIMARY,
                () -> { include = !include; refresh.run(); });
            share.mark(include, false);
            share.inspectKey = "mods:include";
            share.detailCard = manifestCard(share, include);
            rows.add(share);
            return;
        }
        if (check == null) return;
        if (check.unavailable) {
            rows.add(notice("unavailable", tr("unavailable")));
        } else if (check.manifestOnly) {
            rows.add(notice("manifestOnly", tr("manifestOnly")));
        } else {
            if (check.unknownPack) rows.add(notice("unknownPack", tr("unknownPack")));
            if (check.incomplete) rows.add(notice("incomplete", tr("incomplete")));
        }
        if (check.unavailable) return;
        Map<ModCheck.State, Integer> counts = new EnumMap<>(ModCheck.State.class);
        for (ModCheck.Difference d : check.differences) counts.merge(d.state, 1, Integer::sum);
        int unchanged = counts.getOrDefault(ModCheck.State.SAME, 0);
        int unknown = counts.getOrDefault(ModCheck.State.UNKNOWN, 0);
        int changed = check.differences.size() - unchanged - unknown;
        String summaryTitle = changed == 0 && unknown > 0 ? tr("uncertainOnly", unknown)
            : summary(changed, counts.getOrDefault(ModCheck.State.MISSING, 0), check.incomplete);
        int summaryColor = requiresWorldConfirmation() || unknown > 0
            ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
        boolean mixed = unknown > 0 && changed > 0;
        boolean clear = changed == 0 && unknown == 0 && !check.needsReview();
        String hint = tr(requiresWorldConfirmation() || unknown > 0 ? "manual" : "readOnly");
        Row summary = new Row(summaryTitle, mixed ? tr("uncertainCount", unknown) : hint,
            summaryColor, null);
        if (mixed) summary.descColor = UiChrome.ACCENT_GOLD;
        summary.inspectKey = "mods:summary";
        if (!check.differences.isEmpty()) summary.children = children -> differences(children, unchanged);
        DetailRenderer.DetailCard summaryCard = clear
            ? new DetailRenderer.DetailCard(tr("title"), UiChrome.ACCENT_GREEN)
            : new DetailRenderer.DetailCard(summaryTitle, summaryColor);
        if (clear) summaryCard.selection = tr("noDifferences");
        if (requiresWorldConfirmation()) summaryCard.accentBorder = UiChrome.WARNING_EDGE;
        for (Map.Entry<ModCheck.State, Integer> entry : counts.entrySet()) {
            ModCheck.State st = entry.getKey();
            int c = st == ModCheck.State.SAME ? UiChrome.ACCENT_GREEN
                : st == ModCheck.State.MISSING ? UiChrome.ACCENT_RED : UiChrome.TEXT_SUB;
            summaryCard.add(tr(st.name().toLowerCase(Locale.ROOT)), String.valueOf(entry.getValue()), c);
        }
        summaryCard.divide().addText(clear ? tr("scope") : hint,
            requiresWorldConfirmation() || unknown > 0 ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_SUB);
        summary.detailCard = summaryCard;
        rows.add(summary);
    }

    private void differences(List<Row> rows, int unchanged) {
        // Missing and disabled mods first, followed by version/file changes and target-only files.
        for (ModCheck.State state : ModCheck.State.values()) {
            if (state == ModCheck.State.SAME) continue;
            for (ModCheck.Difference d : check.differences) if (d.state == state) difference(rows, d);
        }
        if (unchanged > 0) {
            Row rest = new Row(tr("others", unchanged), tr("same"), UiChrome.TEXT_MUTED, null);
            rest.inspectKey = "mods:unchanged";
            rest.inactive = true;
            rest.detailCard = new DetailRenderer.DetailCard(rest.name, UiChrome.TEXT_PRIMARY).addText(rest.description, UiChrome.TEXT_SUB);
            rest.children = children -> {
                for (ModCheck.Difference d : check.differences)
                    if (d.state == ModCheck.State.SAME) difference(children, d);
            };
            rows.add(rest);
        }
    }

    static String summary(int changed, int missing, boolean incomplete) {
        if (changed == 0) return tr(incomplete ? "partial" : "clear");
        if (missing == changed) return tr("onlyMissing", missing);
        if (missing == 0) return tr("changes", changed);
        return tr("summary", changed, missing);
    }

    private void difference(List<Row> rows, ModCheck.Difference d) {
        String state = tr(d.state.name().toLowerCase(Locale.ROOT));
        String versions = d.before + " → " + d.after;
        int color = d.state == ModCheck.State.SAME ? UiChrome.ACCENT_GREEN
            : d.state == ModCheck.State.MISSING ? UiChrome.ACCENT_RED : d.needsReview() ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_SUB;
        Row row = new Row(state + "  " + d.label(),
            (d.replacement ? tr("replacement") + "  " : "") + versions,
            color, null);
        row.inspectKey = "mods:" + d.state.name() + ":" + d.id + ":" + d.sourceFile + ":" + d.targetFile;
        row.detailCard = new DetailRenderer.DetailCard(state, color);
        if (d.state == ModCheck.State.MISSING || d.state == ModCheck.State.DISABLED) {
            row.detailCard.accentBorder = UiChrome.WARNING_EDGE;
        }
        row.detailCard.addText(d.label(), UiChrome.TEXT_PRIMARY);
        if (!d.name.isEmpty()) row.detailCard.add(tr("modId"), d.id, UiChrome.TEXT_SUB);
        row.detailCard.addText(versions, UiChrome.TEXT_SUB);
        if (d.replacement) row.detailCard.addText(tr("replacement"), UiChrome.ACCENT_GOLD);
        if (!d.sourceFile.isEmpty()) row.detailCard.addPath(tr("source"), d.sourceFile, UiChrome.TEXT_SUB);
        if (!d.targetFile.isEmpty()) row.detailCard.addPath(tr("target"), d.targetFile, UiChrome.TEXT_SUB);
        addMetadata(row.detailCard, "source", d.sourceMetadata);
        addMetadata(row.detailCard, "target", d.targetMetadata);
        rows.add(row);
    }

    private void addMetadata(DetailRenderer.DetailCard card, String side, List<JarMetadata.Declaration> declarations) {
        boolean heading = false;
        for (JarMetadata.Declaration mod : declarations) {
            if (!mod.hasFields()) continue;
            if (!heading) {
                card.divide().addText(tr(side), UiChrome.TEXT_PRIMARY);
                heading = true;
            } else card.divide();
            card.add(tr("modId"), mod.id, UiChrome.TEXT_SUB);
            addTextField(card, "metaName", mod.name, 512);
            addTextField(card, "metaVersion", mod.version, 512);
            addTextField(card, "metaAuthors", mod.authors, 2048);
            addTextField(card, "metaCredits", mod.credits, 2048);
            addTextField(card, "metaDescription", mod.description, 4096);
            String url = displayText(mod.url, 2048);
            if (url.isEmpty()) continue;
            if (url.equals(mod.url) && DesktopActions.safeHttpUri(url) != null)
                card.addLink("URL", url, UiChrome.ACCENT_BLUE, () -> openUrl.accept(mod.url));
            else card.add("URL", url, UiChrome.TEXT_SUB);
        }
    }

    private static void addTextField(DetailRenderer.DetailCard card, String key, String raw, int limit) {
        String text = displayText(raw, limit);
        if (!text.isEmpty()) card.add(tr(key), text, UiChrome.TEXT_SUB);
    }

    // Declarations are untrusted data, never Minecraft formatting or an inferred link.
    private static String displayText(String raw, int limit) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < raw.length();) {
            int c = raw.codePointAt(i);
            i += Character.charCount(c);
            if (c == 0xA7) {
                if (i < raw.length()) i += Character.charCount(raw.codePointAt(i));
                continue;
            }
            if (c == '\r') {
                if (i < raw.length() && raw.charAt(i) == '\n') continue;
                c = '\n';
            }
            if (c == '\t') c = ' ';
            int type = Character.getType(c);
            if (c != '\n' && (type == Character.CONTROL || type == Character.FORMAT
                    || type == Character.SURROGATE || type == Character.PRIVATE_USE || type == Character.UNASSIGNED)) continue;
            if (result.length() + Character.charCount(c) > limit) {
                result.append("...");
                break;
            }
            result.appendCodePoint(c);
        }
        return result.toString().trim();
    }

    private DetailRenderer.DetailCard manifestCard(Row row, boolean selected) {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(row.name,
            DetailContent.selectionColor(selected, false));
        card.selection = DetailContent.selectionLabel(selected, false);
        card.addText(row.description, UiChrome.TEXT_SUB);
        return card;
    }

    void review(List<Row> rows, boolean export, MigrationPlan plan, Runnable toggleModRisk) {
        if (export) {
            if (plan.shareMods) {
                Row share = new Row(tr("include"), tr("privacy"), UiChrome.TEXT_PRIMARY, null);
                share.detailCard = manifestCard(share, plan.shareMods);
                rows.add(share);
            }
            return;
        }
        if (check == null) return;
        boolean hasWorld = plan.worlds > 0;
        boolean accepted = plan.modRiskAccepted;
        if (hasWorld && requiresWorldConfirmation()) {
            String label;
            if (check.unavailable) label = tr("acceptUnavailable");
            else if (check.incomplete && check.missing == 0 && check.unconfirmed == 0) label = tr("acceptIncomplete");
            else if (check.unconfirmed == 0) label = tr("accept", check.missing);
            else if (check.missing == 0) label = tr("acceptUnconfirmed", check.unconfirmed);
            else label = tr("acceptMixed", check.missing, check.unconfirmed);
            boolean combined = check.incomplete && (check.missing > 0 || check.unconfirmed > 0);
            String description = combined ? tr("incomplete") + " | " + tr("loss") : tr("loss");
            Row risk = new Row(label, description, accepted ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_GOLD,
                toggleModRisk).mark(accepted, false);
            DetailRenderer.DetailCard detail = new DetailRenderer.DetailCard(label,
                DetailContent.selectionColor(accepted, false));
            detail.selection = DetailContent.selectionLabel(accepted, false);
            detail.addText(label, UiChrome.TEXT_PRIMARY);
            if (combined) detail.addText(tr("incomplete"), UiChrome.ACCENT_GOLD);
            detail.addText(tr("loss"), UiChrome.TEXT_SUB);
            risk.detailCard = detail;
            rows.add(risk);
        } else if (hasWorld && check.needsReview()) {
            rows.add(new Row(tr("review"), tr("manual"), UiChrome.ACCENT_GOLD, null));
        }
    }
}
