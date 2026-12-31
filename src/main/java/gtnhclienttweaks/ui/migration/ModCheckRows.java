package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.pack.JarMetadata;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.shared.DesktopActions;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Informational rows are never MigrationItems, even when selecting everything. */
final class ModCheckRows {
    private static final String SUMMARY = "mods:summary";
    private final ModCheck check;
    private final Consumer<String> openUrl;

    ModCheckRows(ModCheck result) {
        this(result, DesktopActions::openUrl);
    }

    ModCheckRows(ModCheck result, Consumer<String> openUrl) {
        check = result;
        this.openUrl = openUrl;
    }

    void focusResult(ItemList list) {
        list.focusOnRefresh(check.unavailable ? "mods:notice:unavailable" : SUMMARY);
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

    void select(List<Row> rows, MigrationSelection choices, Runnable refresh, Runnable compare) {
        if (choices.mode == MigrationPlan.Mode.EXPORT) {
            Row share = new Row(tr("include"), tr("privacy"), UiChrome.TEXT_PRIMARY,
                () -> { choices.toggleModList(); refresh.run(); });
            share.mark(choices.shareMods(), false);
            share.inspectKey = "mods:include";
            share.detailCard = manifestCard(share, choices.shareMods());
            rows.add(share);
            return;
        }
        if (check == null) {
            Row load = new Row(tr("compare"), tr("deferred"), UiChrome.TEXT_PRIMARY, compare);
            load.inspectKey = "mods:compare";
            rows.add(load);
            return;
        }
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
        summary.inspectKey = SUMMARY;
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
        summaryCard.divide().addText(tr("scope"), UiChrome.TEXT_SUB);
        if (requiresWorldConfirmation() || unknown > 0)
            summaryCard.addText(tr("manual"), UiChrome.ACCENT_GOLD);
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
        addModDetails(row.detailCard, d);
        rows.add(row);
    }

    private void addModDetails(DetailRenderer.DetailCard card, ModCheck.Difference d) {
        // A one-to-one match may have genuinely shared declarations. Do not infer a match for
        // multiple Mod IDs, or when a ZIP/official hash has no actual source declaration.
        JarMetadata.Declaration source = single(d.sourceMetadata), target = single(d.targetMetadata);
        boolean paired = source != null && target != null && source.id.equals(target.id) && source.id.equals(d.id);
        addSide(card, d, "source", d.sourceFile, d.before, d.sourceMetadata, paired ? target : null);
        addSide(card, d, "target", d.targetFile, d.after, d.targetMetadata, paired ? source : null);
        if (!paired) return;
        // Equal supplemental fields belong to both actual declarations; render each once.
        String name = shared(source.name, target.name);
        String version = shared(source.version, target.version);
        String authors = shared(source.authors, target.authors), credits = shared(source.credits, target.credits);
        String description = shared(source.description, target.description), url = shared(source.url, target.url);
        if (redundantName(d, source, name, false)) name = "";
        if (version.equals(d.before) && version.equals(d.after)) version = "";
        if (displayText(name, 512).isEmpty() && displayText(version, 512).isEmpty()
                && displayText(authors, 2048).isEmpty() && displayText(credits, 2048).isEmpty()
                && displayText(description, 4096).isEmpty() && displayText(url, 2048).isEmpty()) return;
        card.divide().addText(tr("metaShared"), UiChrome.TEXT_PRIMARY);
        addTextField(card, "metaName", name, 512);
        addTextField(card, "metaVersion", version, 512);
        addTextField(card, "metaAuthors", authors, 2048);
        addTextField(card, "metaCredits", credits, 2048);
        addUrl(card, url);
        addTextField(card, "metaDescription", description, 4096);
    }

    private void addSide(DetailRenderer.DetailCard card, ModCheck.Difference d, String side, String file,
                            String shownVersion, List<JarMetadata.Declaration> declarations, JarMetadata.Declaration other) {
        // The existing source/target file field is the section anchor; no second source/target heading.
        if (!file.isEmpty()) card.addPath(tr(side), file, UiChrome.TEXT_SUB);
        for (JarMetadata.Declaration mod : declarations) {
            if (!mod.hasFields()) continue;
            // Multi-ID JARs need an actual identifier so their declared names and fields remain attributable.
            boolean individual = declarations.size() > 1 || !d.id.equals(mod.id);
            if (individual) card.addText(mod.id, UiChrome.TEXT_PRIMARY);
            if (!redundantName(d, mod, mod.name, individual))
                addTextField(card, "metaName", unique(mod.name, other == null ? null : other.name), 512);
            if (!displayText(mod.version, 512).equals(shownVersion))
                addTextField(card, "metaVersion", unique(mod.version, other == null ? null : other.version), 512);
            addTextField(card, "metaAuthors", unique(mod.authors, other == null ? null : other.authors), 2048);
            addTextField(card, "metaCredits", unique(mod.credits, other == null ? null : other.credits), 2048);
            addUrl(card, unique(mod.url, other == null ? null : other.url));
            addTextField(card, "metaDescription", unique(mod.description, other == null ? null : other.description), 4096);
        }
    }

    private static JarMetadata.Declaration single(List<JarMetadata.Declaration> declarations) {
        return declarations.size() == 1 ? declarations.get(0) : null;
    }

    private static boolean redundantName(ModCheck.Difference d, JarMetadata.Declaration mod, String name, boolean individual) {
        String shown = displayText(name, 512);
        return shown.equals(d.label()) || individual && shown.equals(mod.id);
    }

    private static String shared(String value, String other) { return value.equals(other) ? value : ""; }
    private static String unique(String value, String other) { return value.equals(other) ? "" : value; }

    private void addUrl(DetailRenderer.DetailCard card, String raw) {
        String url = displayText(raw, 2048);
        if (url.isEmpty()) return;
        if (url.equals(raw) && DesktopActions.safeHttpUri(url) != null)
            card.addLink("URL", url, UiChrome.ACCENT_BLUE, () -> openUrl.accept(raw));
        else card.add("URL", url, UiChrome.TEXT_SUB);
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

    void review(List<Row> rows, boolean export, MigrationPlan plan) {
        if (export) {
            if (plan.shareMods) {
                Row share = new Row(tr("include"), tr("privacy"), UiChrome.TEXT_PRIMARY, null);
                share.inspectKey = "review:shareMods";
                share.detailCard = manifestCard(share, plan.shareMods);
                rows.add(share);
            }
            return;
        }
        if (check == null) return;
        boolean hasWorld = plan.hasWorlds();
        if (hasWorld && requiresWorldConfirmation()) {
            String label = tr("riskReview");
            String description = check.unavailable ? tr("unavailable") : check.incomplete
                && check.missing == 0 && check.unconfirmed == 0 ? tr("incomplete")
                : tr("riskCounts", check.missing, check.unconfirmed);
            Row risk = new Row(label, description, UiChrome.ACCENT_GOLD, null);
            DetailRenderer.DetailCard detail = new DetailRenderer.DetailCard(label, UiChrome.ACCENT_GOLD);
            risk.inspectKey = "review:modRisk";
            if (check.unavailable) detail.addText(tr("unavailable"), UiChrome.ACCENT_GOLD);
            if (check.incomplete) detail.addText(tr("incomplete"), UiChrome.ACCENT_GOLD);
            if (check.missing > 0 || check.unconfirmed > 0)
                detail.addText(tr("riskCounts", check.missing, check.unconfirmed), UiChrome.TEXT_SUB);
            detail.addText(tr("loss"), UiChrome.TEXT_SUB);
            for (ModCheck.Difference difference : check.differences) {
                if (difference.state == ModCheck.State.MISSING || difference.state == ModCheck.State.DISABLED
                        || difference.state == ModCheck.State.UNKNOWN) {
                    detail.addText(difference.label() + " | " + tr(difference.state.name().toLowerCase(java.util.Locale.ROOT)),
                        UiChrome.ACCENT_GOLD);
                }
            }
            risk.detailCard = detail;
            rows.add(risk);
        } else if (hasWorld && check.needsReview()) {
            Row notice = new Row(tr("review"), tr("manual"), UiChrome.ACCENT_GOLD, null);
            notice.inspectKey = "review:modNotice";
            notice.detailCard = new DetailRenderer.DetailCard(notice.name, UiChrome.ACCENT_GOLD)
                .addText(notice.description, UiChrome.TEXT_SUB);
            for (ModCheck.Difference difference : check.differences)
                if (difference.needsReview()) notice.detailCard.addText(
                    difference.label() + " | " + tr(difference.state.name().toLowerCase(java.util.Locale.ROOT)),
                    UiChrome.TEXT_SUB);
            rows.add(notice);
        }
    }
}
