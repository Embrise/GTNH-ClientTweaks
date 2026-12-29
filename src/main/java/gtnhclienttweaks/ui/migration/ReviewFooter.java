package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;

/** One measured footer for import review. It owns geometry, not permission or worker state. */
final class ReviewFooter {
    private static final int ROW = 10, GAP = 3, FEEDBACK = 18, LEGACY = 12;

    static final class Consent {
        final boolean source;
        final List<String> lines;
        final int width, height;
        int x, y;

        Consent(FontRenderer font, boolean source, String text, int width) {
            this.source = source;
            this.width = width;
            lines = wrap(font, text, width - 16);
            height = Math.max(12, lines.size() * ROW + 2);
        }

        boolean hit(int mx, int my) { return mx >= x && mx < x + width && my >= y && my < y + height; }
    }

    final List<Consent> consents;
    final List<String> summaryLines;
    final int left, right, rangeRight, rangeY, buttonWidth;
    final int feedbackY, barY, legacyY, listEnd, cardTop, backY, nextY;
    final int statusRight, errorActionX, legacyActionX;

    ReviewFooter(FontRenderer font, int left, int right, int rangeRight, int panelTop, int initialCardTop,
                 int rowH, int footerY, int screenHeight, int backWidth, int nextWidth, boolean useSidePanel,
                 boolean reading, boolean needsSource, boolean needsRisk, boolean hasLegacy, String summary) {
        this.left = left;
        this.right = right;
        this.rangeRight = rangeRight;
        int room = right - left;
        boolean splitNav = !reading && backWidth + nextWidth + 6 > room;
        int navHeight = splitNav ? 23 : 0;
        String source = L10n.tr("gtnhclienttweaks.migration.world.closed");
        String risk = L10n.tr("gtnhclienttweaks.mods.confirmRisk");
        needsSource &= !reading;
        needsRisk &= !reading;
        boolean permits = needsSource || needsRisk;
        int sourceWidth = needsSource ? font.getStringWidth(source) + 16 : 0;
        int riskWidth = needsRisk ? font.getStringWidth(risk) + 16 : 0;
        int labelsWidth = sourceWidth + riskWidth + (needsSource && needsRisk ? 8 : 0);
        int centerRoom = room - backWidth - nextWidth - 12;
        int rightRoom = right - rangeRight - 6;
        boolean wide = useSidePanel && !splitNav && rightRoom >= nextWidth;
        // Let long labels widen Import within the detail lane. Wrap any excess.
        buttonWidth = wide ? Math.max(nextWidth, Math.min(rightRoom, Math.max(sourceWidth, riskWidth))) : nextWidth;
        boolean inline = permits && !wide && !splitNav && labelsWidth <= centerRoom;
        int groupWidth = wide ? buttonWidth : inline ? centerRoom : room;
        statusRight = wide ? rangeRight : right;
        summaryLines = reading ? wrap(font, summary, room) : Collections.emptyList();
        boolean horizontal = permits && !wide && labelsWidth <= groupWidth;
        List<Consent> marks = new ArrayList<>();
        if (needsSource) marks.add(new Consent(font, true, source,
            Math.min(sourceWidth, groupWidth)));
        if (needsRisk) marks.add(new Consent(font, false, risk,
            Math.min(riskWidth, groupWidth)));
        consents = Collections.unmodifiableList(marks);
        int markHeight = horizontal ? marks.stream().mapToInt(c -> c.height).max().orElse(0)
            : marks.stream().mapToInt(c -> c.height).sum();
        int groupHeight = permits && !inline ? GAP + markHeight : 0;
        int countHeight = reading ? summaryLines.size() * ROW : ROW;
        // On wide review the left range/error/defaults lane and the right consent group
        // share one band. On compact review they are arranged in independent rows.
        int leftHeight = GAP + FEEDBACK + (hasLegacy ? LEGACY : 0) + GAP + countHeight;
        int contentHeight = wide ? Math.max(leftHeight, groupHeight) : leftHeight + groupHeight;
        int reserved = navHeight + contentHeight + GAP;
        int required = initialCardTop + (reading ? rowH : 24 + 6 + rowH);
        // Small logical windows can use the outer bottom margin and the spare space below the header.
        // Selection, confirmation state, progress and failures do not affect this calculation.
        int extra = Math.max(0, required - (footerY - reserved));
        nextY = Math.min(screenHeight - 22, footerY + extra);
        int remaining = Math.max(0, required - (nextY - reserved));
        cardTop = Math.max(panelTop + 34, initialCardTop - remaining);
        backY = nextY - navHeight;
        int navTop = backY;
        feedbackY = navTop - GAP - FEEDBACK;
        barY = feedbackY + 11;
        legacyY = hasLegacy ? feedbackY - LEGACY : -1;
        int contentTop = navTop - contentHeight;
        rangeY = contentTop;
        int x = wide ? right - buttonWidth : inline ? left + backWidth + 6 : left;
        int y = wide ? navTop - groupHeight : inline ? navTop + 4 : contentTop + countHeight + GAP;
        for (Consent mark : marks) {
            mark.x = x;
            mark.y = y;
            if (horizontal) x += mark.width + 8;
            else y += mark.height;
        }
        listEnd = contentTop - GAP;
        errorActionX = statusRight - font.getStringWidth(L10n.tr("gtnhclienttweaks.migration.err.details"));
        legacyActionX = statusRight - font.getStringWidth(L10n.tr("gtnhclienttweaks.migration.legacy.view"));
    }

    private static List<String> wrap(FontRenderer font, String text, int width) {
        List<String> lines = new ArrayList<>();
        for (String line : UiChrome.wrapText(font, text, width)) {
            if (font.getStringWidth(line) <= width) lines.add(line);
            else lines.addAll(UiChrome.wrapPath(font, line, width));
        }
        return Collections.unmodifiableList(lines);
    }

    private static boolean actionHit(int x, int y, int left, int right, int top) {
        return top >= 0 && x >= left && x < right && y >= top && y < top + ROW;
    }

    boolean errorHit(int x, int y) { return actionHit(x, y, errorActionX, statusRight, feedbackY); }
    boolean legacyHit(int x, int y) { return actionHit(x, y, legacyActionX, statusRight, legacyY); }

    void draw(FontRenderer font, int mx, int my, String range, MigrationPlan plan, TaskActivity activity,
              String legacy, String error) {
        if (!summaryLines.isEmpty()) {
            for (int i = 0; i < summaryLines.size(); i++)
                UiChrome.drawTrimmed(font, summaryLines.get(i), left, rangeY + i * ROW, right - left, UiChrome.TEXT_SUB);
        } else if (!range.isEmpty()) {
            // Range is always anchored to the actual tree viewport, not the detail panel.
            font.drawStringWithShadow(range, rangeRight - font.getStringWidth(range), rangeY, UiChrome.TEXT_MUTED);
        }
        // Keep the measured geometry and frozen plan, but replace the idle controls
        // with the single activity feedback while the transaction is running.
        if (activity.busy()) {
            activity.drawImportProgress(font, left, feedbackY, barY, right - left);
            return;
        }
        for (Consent mark : consents) {
            boolean checked = mark.source ? plan.sourceClosed : plan.modRiskAccepted;
            UiChrome.drawChoiceMark(mark.x, mark.y + 1, checked, false, mark.hit(mx, my));
            for (int i = 0; i < mark.lines.size(); i++)
                UiChrome.drawTrimmed(font, mark.lines.get(i), mark.x + 16, mark.y + 1 + i * ROW,
                    mark.width - 16, checked ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GOLD);
        }
        if (legacyY >= 0 && !legacy.isEmpty()) {
            UiChrome.drawTrimmed(font, legacy, left, legacyY, Math.max(0, legacyActionX - left - 5), UiChrome.TEXT_PRIMARY);
            font.drawStringWithShadow(L10n.tr("gtnhclienttweaks.migration.legacy.view"), legacyActionX, legacyY, UiChrome.ACCENT_BLUE);
        }
        if (!error.isEmpty()) {
            UiChrome.drawTrimmed(font, error, left, feedbackY, Math.max(0, errorActionX - left - 5), UiChrome.ACCENT_RED);
            font.drawStringWithShadow(L10n.tr("gtnhclienttweaks.migration.err.details"), errorActionX, feedbackY, UiChrome.ACCENT_BLUE);
        }
    }
}
