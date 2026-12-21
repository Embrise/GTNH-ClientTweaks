package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.ui.MigrationScreen.Row;
import java.util.List;
import java.util.Locale;

/** Informational rows are never MigrationItems, even when selecting everything. */
final class ModCheckRows {
    private ModCheck check;
    private boolean open;
    boolean include, accepted, world;

    void reset(ModCheck result) {
        check = result;
        include = accepted = world = open = false;
    }

    boolean needsConfirmation() {
        return check != null && check.missing > 0 && !accepted;
    }

    private static String tr(String key, Object... args) {
        return L10n.tr("gtnhclienttweaks.mods." + key, args);
    }

    void select(List<Row> rows, boolean export, Runnable refresh) {
        if (export) {
            rows.add(new Row((include ? "[✓] " : "[  ] ") + tr("include"), tr("privacy"),
                UiChrome.TEXT_PRIMARY, () -> { include = !include; refresh.run(); }, "", null));
            return;
        }
        if (check == null) return;
        if (check.unavailable || check.incomplete || check.unknownPack) {
            rows.add(new Row(tr(check.unavailable ? "unavailable" : check.unknownPack ? "unknownPack" : "incomplete"),
                tr("manual"), UiChrome.ACCENT_GOLD, null, "", null));
        }
        if (check.differences.isEmpty()) return;
        rows.add(new Row((open ? "[-] " : "[+] ") + tr("summary", check.differences.size(), check.missing),
            tr("manual"), check.missing > 0 ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY,
            () -> { open = !open; refresh.run(); }, "", null));
        if (!open) return;
        for (ModCheck.Difference d : check.differences) {
            String state = tr(d.state.name().toLowerCase(Locale.ROOT));
            String versions = d.before + " → " + d.after;
            int color = d.state == ModCheck.State.SAME ? UiChrome.ACCENT_GREEN :
                d.state == ModCheck.State.MISSING ? 0xff8888 : UiChrome.ACCENT_GOLD;
            Row row = new Row(state + "  " + d.id, (d.replacement ? tr("replacement") + "  " : "") + versions,
                color, null, "", null);
            row.depth = 1;
            row.inspectKey = "mods/" + rows.size();
            row.detailCard = new UiChrome.DetailCard(state, color);
            row.detailCard.addText(d.id, UiChrome.TEXT_PRIMARY);
            row.detailCard.addText(versions, UiChrome.TEXT_SUB);
            if (!d.sourceFile.isEmpty()) row.detailCard.addPath(tr("source"), d.sourceFile, UiChrome.TEXT_SUB);
            if (!d.targetFile.isEmpty()) row.detailCard.addPath(tr("target"), d.targetFile, UiChrome.TEXT_SUB);
            row.detailCard.addText(tr("manual"), UiChrome.ACCENT_GOLD);
            rows.add(row);
        }
    }

    void review(List<Row> rows, boolean export, Runnable refresh) {
        if (export) {
            if (include) rows.add(new Row(tr("include"), tr("privacy"), UiChrome.TEXT_PRIMARY, null, "", null));
            return;
        }
        if (check == null) return;
        if (check.missing > 0 && world) {
            rows.add(new Row((accepted ? "[✓] " : "[  ] ") + tr("accept", check.missing), tr("loss"),
                UiChrome.ACCENT_GOLD, () -> { accepted = !accepted; refresh.run(); }, "", null));
        } else if (check.missing > 0 || (world && (!check.differences.isEmpty() || check.unavailable
                || check.incomplete || check.unknownPack))) {
            rows.add(new Row(tr("review"), tr("manual"), UiChrome.ACCENT_GOLD, null, "", null));
        }
    }
}
