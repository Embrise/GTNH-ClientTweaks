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
    private boolean open;
    boolean include, accepted;

    void reset(ModCheck result) {
        check = result;
        include = accepted = open = false;
    }

    private boolean hasRisk() {
        return check.incomplete || check.missing > 0 || check.unconfirmed > 0;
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
        if (check.differences.isEmpty()) return;
        String summaryTitle = check.unconfirmed > 0
            ? tr("summaryUnconfirmed", check.differences.size(), check.missing, check.unconfirmed)
            : tr("summary", check.differences.size(), check.missing);
        int summaryColor = hasRisk()
            ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
        Runnable toggle = () -> { open = !open; refresh.run(); };
        Row summary = new Row(summaryTitle, tr("manual"), summaryColor,
            toggle, open ? "\u25bc" : "\u25c0", toggle);
        summary.inspectKey = "mods:summary";
        summary.sideOnlyDetail = true;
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
        for (ModCheck.Difference d : check.differences) {
            String state = tr(d.state.name().toLowerCase(Locale.ROOT));
            String versions = d.before + " → " + d.after;
            int color = d.state == ModCheck.State.SAME ? UiChrome.ACCENT_GREEN
                : d.state == ModCheck.State.MISSING ? UiChrome.ACCENT_RED : UiChrome.ACCENT_GOLD;
            Row row = new Row(state + "  " + d.label(),
                (d.replacement ? tr("replacement") + "  " : "") + versions,
                color, null, "", null);
            row.depth = 1;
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
            row.detailCard.addText(tr("manual"), UiChrome.ACCENT_GOLD);
            rows.add(row);
        }
    }

    void review(List<Row> rows, boolean export, boolean hasWorld, Runnable refresh) {
        if (export) {
            if (include) rows.add(new Row(tr("include"), tr("privacy"), UiChrome.TEXT_PRIMARY, null, "", null));
            return;
        }
        if (check == null) return;
        if (hasWorld && hasRisk()) {
            String label;
            if (check.incomplete && check.missing == 0 && check.unconfirmed == 0) label = tr("acceptIncomplete");
            else if (check.unconfirmed == 0) label = tr("accept", check.missing);
            else if (check.missing == 0) label = tr("acceptUnconfirmed", check.unconfirmed);
            else label = tr("acceptMixed", check.missing, check.unconfirmed);
            rows.add(new Row((accepted ? "[✓] " : "[  ] ") + label, tr("loss"),
                accepted ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_GOLD,
                () -> { accepted = !accepted; refresh.run(); }, "", null));
        } else if (check.missing > 0 || check.unconfirmed > 0
                || (hasWorld && (!check.differences.isEmpty() || check.unavailable
                    || check.incomplete || check.unknownPack))) {
            rows.add(new Row(tr("review"), tr("manual"), UiChrome.ACCENT_GOLD, null, "", null));
        }
    }
}
