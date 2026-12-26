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
    private static final int ROW = 10, GAP = 3, FEEDBACK = 18, LEGACY = 12, GROUP_NAV_GAP = 6;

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
    final List<String> headingLines, summaryLines;
    final int left, right, rangeRight, rangeY, headingX, headingY, headingWidth;
    final int feedbackY, barY, legacyY, listEnd, backY, nextY;
    final int statusRight, errorActionX, legacyActionX;
    final boolean inline;

    ReviewFooter(PageLayout frame, FontRenderer font, int screenHeight, boolean reading,
                 boolean needsSource, boolean needsRisk, boolean hasLegacy, String summary) {
        left = frame.left;
        right = frame.actionRight;
        rangeRight = frame.right;
        int room = right - left;
        frame.backWidth = Math.min(room, Math.max(76, font.func_78256_a(frame.backLabel) + 10));
        frame.nextWidth = Math.min(room, Math.max(84, font.func_78256_a(frame.next) + 10));
        boolean splitNav = !reading && frame.backWidth + frame.nextWidth + 6 > room;
        int navHeight = splitNav ? 23 : 0;
        String heading = L10n.tr("gtnhclienttweaks.migration.review.confirmations");
        String source = L10n.tr("gtnhclienttweaks.migration.world.closed");
        String risk = L10n.tr("gtnhclienttweaks.mods.confirmRisk");
        needsSource &= !reading;
        needsRisk &= !reading;
        boolean permits = needsSource || needsRisk;
        int labelsWidth = (needsSource ? font.func_78256_a(source) + 16 : 0)
            + (needsRisk ? font.func_78256_a(risk) + 16 : 0) + (needsSource && needsRisk ? 8 : 0);
        int centerRoom = room - frame.backWidth - frame.nextWidth - 12;
        int rightRoom = right - rangeRight - 6;
        boolean wide = frame.useSidePanel && !splitNav && rightRoom >= 100;
        // A wide consent group is a right-aligned measured block, not the whole detail column.
        // Its labels are left-aligned and may wrap inside the right lane if the font is wide.
        int naturalWidth = Math.max(font.func_78256_a(heading), Math.max(
            needsSource ? font.func_78256_a(source) + 16 : 0,
            needsRisk ? font.func_78256_a(risk) + 16 : 0));
        // Compact navigation is possible only when the complete controls and heading fit the center.
        inline = permits && !wide && !splitNav && labelsWidth <= centerRoom
            && font.func_78256_a(heading) <= centerRoom;
        headingWidth = wide ? Math.min(naturalWidth, rightRoom) : inline ? centerRoom : room;
        headingX = wide ? right - headingWidth : inline ? left + frame.backWidth + 6 : left;
        statusRight = wide ? rangeRight : right;
        headingLines = permits ? wrap(font, heading, headingWidth) : Collections.emptyList();
        summaryLines = reading ? wrap(font, summary, room) : Collections.emptyList();
        boolean horizontal = permits && !wide && labelsWidth <= headingWidth;
        List<Consent> marks = new ArrayList<>();
        if (needsSource) marks.add(new Consent(font, true, source,
            horizontal ? font.func_78256_a(source) + 16 : headingWidth));
        if (needsRisk) marks.add(new Consent(font, false, risk,
            horizontal ? font.func_78256_a(risk) + 16 : headingWidth));
        consents = Collections.unmodifiableList(marks);
        int markHeight = horizontal ? marks.stream().mapToInt(c -> c.height).max().orElse(0)
            : marks.stream().mapToInt(c -> c.height).sum();
        int headingHeight = headingLines.size() * ROW;
        int groupHeight = permits && !inline ? headingHeight + 2 + markHeight : 0;
        int countHeight = reading ? summaryLines.size() * ROW : ROW;
        // On wide review the left range/error/defaults lane and the right consent group
        // share one band. On compact review they are arranged in independent rows.
        int leftHeight = GAP + FEEDBACK + (hasLegacy ? LEGACY : 0) + GAP + countHeight;
        int contentHeight = wide ? Math.max(leftHeight, permits ? GROUP_NAV_GAP + groupHeight : 0)
            : leftHeight + (inline ? headingHeight + GAP : groupHeight > 0 ? GAP + groupHeight : 0);
        int reserved = navHeight + contentHeight + GAP;
        int required = frame.cardTop + (reading ? frame.rowH : 24 + 6 + frame.rowH);
        // Small logical windows can use the outer bottom margin and the spare space below the header.
        // Selection, confirmation state, progress and failures do not affect this calculation.
        int extra = Math.max(0, required - (frame.footerY - reserved));
        frame.footerY = Math.min(screenHeight - 22, frame.footerY + extra);
        int remaining = Math.max(0, required - (frame.footerY - reserved));
        frame.cardTop = Math.max(frame.panelTop + 34, frame.cardTop - remaining);
        frame.listY = frame.cardTop;
        nextY = frame.footerY;
        backY = nextY - navHeight;
        int navTop = backY;
        int feedbackEnd = navTop - GAP - (inline ? headingHeight + GAP : 0);
        feedbackY = feedbackEnd - FEEDBACK;
        barY = feedbackY + 11;
        legacyY = hasLegacy ? feedbackY - LEGACY : -1;
        int contentTop = navTop - contentHeight;
        rangeY = contentTop;
        headingY = wide ? navTop - GROUP_NAV_GAP - groupHeight
            : inline ? navTop - headingHeight - 1 : contentTop + countHeight + GAP;
        int x = headingX, y = inline ? navTop + 4 : headingY + headingHeight + 2;
        for (Consent mark : marks) {
            mark.x = x;
            mark.y = y;
            if (horizontal) x += mark.width + 8;
            else y += mark.height;
        }
        listEnd = contentTop - GAP;
        errorActionX = statusRight - font.func_78256_a(L10n.tr("gtnhclienttweaks.migration.err.details"));
        legacyActionX = statusRight - font.func_78256_a(L10n.tr("gtnhclienttweaks.migration.legacy.view"));
    }

    private static List<String> wrap(FontRenderer font, String text, int width) {
        List<String> lines = new ArrayList<>();
        for (String line : UiChrome.wrapText(font, text, width)) {
            if (font.func_78256_a(line) <= width) lines.add(line);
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
            font.func_78261_a(range, rangeRight - font.func_78256_a(range), rangeY, UiChrome.TEXT_MUTED);
        }
        // Keep the measured geometry and frozen plan, but replace the idle controls
        // with the single activity feedback while the transaction is running.
        if (activity.busy()) {
            activity.drawImportProgress(font, left, feedbackY, barY, right - left);
            return;
        }
        for (int i = 0; i < headingLines.size(); i++)
            UiChrome.drawTrimmed(font, headingLines.get(i), headingX, headingY + i * ROW,
                headingWidth, UiChrome.TEXT_PRIMARY);
        for (Consent mark : consents) {
            boolean checked = mark.source ? plan.sourceClosed : plan.modRiskAccepted;
            UiChrome.drawChoiceMark(mark.x, mark.y, checked, false, mark.hit(mx, my));
            for (int i = 0; i < mark.lines.size(); i++)
                UiChrome.drawTrimmed(font, mark.lines.get(i), mark.x + 16, mark.y + 1 + i * ROW,
                    mark.width - 16, checked ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GOLD);
        }
        if (legacyY >= 0 && !legacy.isEmpty()) {
            UiChrome.drawTrimmed(font, legacy, left, legacyY, Math.max(0, legacyActionX - left - 5), UiChrome.TEXT_PRIMARY);
            font.func_78261_a(L10n.tr("gtnhclienttweaks.migration.legacy.view"), legacyActionX, legacyY, UiChrome.ACCENT_BLUE);
        }
        if (!error.isEmpty()) {
            UiChrome.drawTrimmed(font, error, left, feedbackY, Math.max(0, errorActionX - left - 5), UiChrome.ACCENT_RED);
            font.func_78261_a(L10n.tr("gtnhclienttweaks.migration.err.details"), errorActionX, feedbackY, UiChrome.ACCENT_BLUE);
        }
    }
}
