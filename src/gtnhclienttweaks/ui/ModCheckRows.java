package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.ui.MigrationList.Row;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Informational rows are never MigrationItems, even when selecting everything. */
final class ModCheckRows {
    private ModCheck check;
    private boolean open, showOthers;
    private String feedback = "";
    boolean include, accepted;

    void reset(ModCheck result) {
        check = result;
        include = accepted = open = showOthers = false;
        feedback = "";
    }

    private boolean hasRisk() {
        return check.requiresWorldConfirmation();
    }

    boolean needsConfirmation(boolean hasWorld) {
        return hasWorld && check != null && hasRisk() && !accepted;
    }

    private static String tr(String key, Object... args) {
        return L10n.tr("gtnhclienttweaks.mods." + key, args);
    }

    private static Row notice(String key, String message) {
        Row row = new Row(message, tr("manual"), UiChrome.ACCENT_GOLD, null, "", null);
        row.inspectKey = "mods:notice:" + key;
        row.detailCard = new UiChrome.DetailCard(message, UiChrome.ACCENT_GOLD);
        row.detailCard.accentBorder = 0xffb8862b;
        row.detailCard.addText(tr("manual"), UiChrome.TEXT_SUB);
        return row;
    }

    void select(List<Row> rows, boolean export, Runnable refresh) {
        if (export) {
            rows.add(new Row((include ? "[✓] " : "[  ] ") + tr("include"), tr("privacy"),
                UiChrome.TEXT_PRIMARY, () -> { include = !include; refresh.run(); }, "", null));
            return;
        }
        if (check == null) return;
        if (check.unavailable) {
            rows.add(notice("unavailable", tr("unavailable")));
        } else {
            if (check.unknownPack) rows.add(notice("unknownPack", tr("unknownPack")));
            if (check.incomplete) rows.add(notice("incomplete", tr("incomplete")));
        }
        if (check.unavailable) return;
        int reviewCount = (int) check.differences.stream().filter(ModCheck.Difference::needsReview).count();
        String summaryTitle = check.unconfirmed > 0
            ? tr("summaryUnconfirmed", check.differences.size(), check.missing, check.unconfirmed)
            : tr("summary", check.differences.size(), check.missing);
        if (!check.needsReview()) summaryTitle = tr("clear");
        else if (reviewCount > 0) summaryTitle = tr("toReview", reviewCount);
        int summaryColor = hasRisk()
            ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
        Runnable toggle = () -> { open = !open; refresh.run(); };
        Row summary = new Row(summaryTitle, tr("manual"), summaryColor,
            toggle, open ? "\u25bc" : "\u25c0", toggle);
        summary.inspectKey = "mods:summary";
        UiChrome.DetailCard summaryCard = new UiChrome.DetailCard(summaryTitle, summaryColor);
        if (hasRisk()) summaryCard.accentBorder = 0xffb8862b;
        Map<ModCheck.State, Integer> counts = new EnumMap<>(ModCheck.State.class);
        for (ModCheck.Difference d : check.differences) {
            counts.put(d.state, counts.getOrDefault(d.state, 0) + 1);
        }
        for (Map.Entry<ModCheck.State, Integer> entry : counts.entrySet()) {
            ModCheck.State st = entry.getKey();
            int c = st == ModCheck.State.SAME ? UiChrome.ACCENT_GREEN
                : st == ModCheck.State.MISSING ? UiChrome.ACCENT_RED : UiChrome.TEXT_SUB;
            summaryCard.add(tr(st.name().toLowerCase(Locale.ROOT)), String.valueOf(entry.getValue()), c);
        }
        summaryCard.divide().addText(tr("manual"), UiChrome.ACCENT_GOLD);
        summary.detailCard = summaryCard;
        rows.add(summary);
        if (!open) return;
        for (ModCheck.Difference d : check.differences) if (d.needsReview()) difference(rows, d);
        int others = check.differences.size() - reviewCount;
        if (others > 0) {
            Runnable more = () -> { showOthers = !showOthers; refresh.run(); };
            Row rest = new Row(tr("others", others), tr("manual"), UiChrome.TEXT_SUB,
                more, showOthers ? "▼" : "◀", more);
            rest.depth = 1;
            rows.add(rest);
            if (showOthers) for (ModCheck.Difference d : check.differences) if (!d.needsReview()) difference(rows, d);
        }
    }

    private static void difference(List<Row> rows, ModCheck.Difference d) {
        String state = tr(d.state.name().toLowerCase(Locale.ROOT));
        String versions = d.before + " → " + d.after;
        int color = d.state == ModCheck.State.SAME ? UiChrome.ACCENT_GREEN
            : d.state == ModCheck.State.MISSING ? UiChrome.ACCENT_RED : UiChrome.ACCENT_GOLD;
        Row row = new Row(state + "  " + d.label(),
            (d.replacement ? tr("replacement") + "  " : "") + versions,
            color, null, "", null);
        row.depth = d.needsReview() ? 1 : 2;
        row.inspectKey = "mods:" + d.state.name() + ":" + d.id + ":" + d.sourceFile + ":" + d.targetFile;
        row.detailCard = new UiChrome.DetailCard(state, color);
        if (d.state == ModCheck.State.MISSING || d.state == ModCheck.State.DISABLED) {
            row.detailCard.accentBorder = 0xffb8862b;
        }
        row.detailCard.addText(d.label(), UiChrome.TEXT_PRIMARY);
        if (!d.name.isEmpty()) row.detailCard.add(tr("modId"), d.id, UiChrome.TEXT_SUB);
        row.detailCard.addText(versions, UiChrome.TEXT_SUB);
        if (d.replacement) row.detailCard.addText(tr("replacement"), UiChrome.ACCENT_GOLD);
        if (!d.sourceFile.isEmpty()) row.detailCard.addPath(tr("source"), d.sourceFile, UiChrome.TEXT_SUB);
        if (!d.targetFile.isEmpty()) row.detailCard.addPath(tr("target"), d.targetFile, UiChrome.TEXT_SUB);
        row.detailCard.addText(advice(d), UiChrome.ACCENT_GOLD);
        rows.add(row);
    }

    private static String advice(ModCheck.Difference d) {
        switch (d.state) {
            case MISSING: return tr("install");
            case DISABLED: return tr("enable");
            case UNKNOWN: return tr("identify");
            default: return tr("manual");
        }
    }

    List<String> checklist() {
        List<String> lines = new java.util.ArrayList<>();
        if (check == null) return lines;
        if (check.unavailable) lines.add(tr("requestList"));
        if (check.unknownPack) lines.add(tr("unknownPack"));
        if (check.incomplete) lines.add(tr("incomplete"));
        for (ModCheck.Difference d : check.differences) if (d.needsReview()) {
            String state = tr(d.state.name().toLowerCase(Locale.ROOT));
            lines.add(state + "  " + d.label() + "  " + d.before + " → " + d.after
                + (d.sourceFile.isEmpty() ? "" : "  " + d.sourceFile)
                + (d.targetFile.isEmpty() ? "" : "  " + d.targetFile)
                + (d.replacement ? "  " + tr("replacement") : ""));
        }
        return lines;
    }

    void actions(List<Row> rows, Runnable source, Runnable target, Runnable recheck, Runnable refresh) {
        if (check == null || (!open && !check.unavailable)) return;
        if (check.needsReview()) {
            rows.add(new Row(tr("copy"), feedback.isEmpty() ? tr("copyHint") : feedback, UiChrome.TEXT_PRIMARY, () -> {
                try {
                    java.awt.datatransfer.StringSelection text =
                        new java.awt.datatransfer.StringSelection(String.join("\n", checklist()));
                    java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(text, null);
                    feedback = tr("copied");
                } catch (RuntimeException | java.awt.AWTError e) {
                    feedback = tr("copyFailed");
                }
                refresh.run();
            }, "", null));
        }
        if (check.unavailable) return;
        if (source != null) rows.add(new Row(tr("openSource"), tr("manual"), UiChrome.TEXT_PRIMARY, source, "", null));
        rows.add(new Row(tr("openTarget"), tr("manual"), UiChrome.TEXT_PRIMARY, target, "", null));
        rows.add(new Row(tr("recheck"), tr("recheckHint"), UiChrome.TEXT_PRIMARY, recheck, "", null));
    }

    void showDetails() {
        open = true;
    }

    void rechecked(ModCheck result) {
        reset(result);
        open = true;
    }

    void review(List<Row> rows, boolean export, boolean hasWorld, Runnable refresh) {
        if (export) {
            if (include) rows.add(new Row(tr("include"), tr("privacy"), UiChrome.TEXT_PRIMARY, null, "", null));
            return;
        }
        if (check == null) return;
        if (hasWorld && hasRisk()) {
            String label;
            if (check.unavailable) label = tr("acceptUnavailable");
            else if (check.incomplete && check.missing == 0 && check.unconfirmed == 0) label = tr("acceptIncomplete");
            else if (check.unconfirmed == 0) label = tr("accept", check.missing);
            else if (check.missing == 0) label = tr("acceptUnconfirmed", check.unconfirmed);
            else label = tr("acceptMixed", check.missing, check.unconfirmed);
            rows.add(new Row((accepted ? "[✓] " : "[  ] ") + label, tr("loss"),
                accepted ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_GOLD,
                () -> { accepted = !accepted; refresh.run(); }, "", null));
        } else if (hasWorld && check.needsReview()) {
            rows.add(new Row(tr("review"), tr("manual"), UiChrome.ACCENT_GOLD, null, "", null));
        }
    }
}
