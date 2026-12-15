package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;

final class UiChrome {
    static final int CARD_BG = 0x70000000;
    static final int CARD_HOVER = 0x99555555;
    static final int TEXT_PRIMARY = 0xffffff;
    static final int TEXT_SUB = 0xcccccc;
    static final int TEXT_MUTED = 0x999999;
    static final int ACCENT_GREEN = 0x55ff55;
    static final int ACCENT_GOLD = 0xffff55;
    static final int ACCENT_RED = 0xff5555;

    private UiChrome() {}

    static String settingsTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.settings");
    }

    static String migrationTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.migration");
    }

    static int firstRow(int height) {
        return Math.max(68, height / 6 + 32);
    }

    static void entryTitle(FontRenderer fr, int width, String title) {
        centered(fr, title, width / 2, 15, width - 12, TEXT_PRIMARY);
        String credit = L10n.tr("gtnhclienttweaks.chrome.credit", BuildVersion.VALUE);
        if (fr.func_78256_a(credit) <= width - 12) {
            centered(fr, credit, width / 2, 30, width - 12, TEXT_SUB);
        } else {
            centered(fr, L10n.tr("gtnhclienttweaks.chrome.creditShort"), width / 2, 28, width - 12, TEXT_SUB);
            centered(fr, "v" + BuildVersion.VALUE, width / 2, 39, width - 12, TEXT_SUB);
        }
    }

    static void drawHeader(FontRenderer fr, int left, int top, int right, String title, String subtitle) {
        centered(fr, title, (left + right) / 2, top + 6, right - left - 16, TEXT_PRIMARY);
        centered(fr, subtitle, (left + right) / 2, top + 23, right - left - 16, TEXT_SUB);
    }

    static void centered(FontRenderer fr, String text, int center, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        String line = fr.func_78269_a(text, Math.max(1, maxWidth));
        fr.func_78261_a(line, center - fr.func_78256_a(line) / 2, y, color);
    }

    static void drawTrimmed(FontRenderer fr, String text, int x, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        fr.func_78261_a(fr.func_78269_a(text, Math.max(1, maxWidth)), x, y, color);
    }

    static String ellipsis(FontRenderer fr, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(text) <= limit) return text;
        int dotsW = fr.func_78256_a("...");
        if (limit <= dotsW) return fr.func_78269_a("...", limit);
        String prefix = fr.func_78269_a(text, limit - dotsW);
        return prefix + "...";
    }

    static String shortenFileName(FontRenderer fr, String name, int maxWidth) {
        if (name == null || name.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(name) <= limit) return name;
        int dot = name.lastIndexOf('.');
        String ext = (dot > 0 && name.length() - dot <= 8) ? name.substring(dot) : "";
        String stem = ext.isEmpty() ? name : name.substring(0, dot);
        if (!ext.isEmpty()) {
            if (stem.length() > 10) {
                String tail = "..." + stem.substring(stem.length() - 6) + ext;
                int tailW = fr.func_78256_a(tail);
                if (tailW + 24 <= limit) {
                    return fr.func_78269_a(stem, limit - tailW) + tail;
                }
            }
            String tail = "..." + ext;
            int tailW = fr.func_78256_a(tail);
            if (tailW + 12 <= limit) {
                return fr.func_78269_a(stem, limit - tailW) + tail;
            }
        }
        return ellipsis(fr, name, limit);
    }

    static String shortenPath(FontRenderer fr, String path, int maxWidth) {
        if (path == null || path.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(path) <= limit) return path;

        String sep = path.indexOf('\\') >= 0 ? "\\" : "/";
        String prefix = "";
        String body = path;
        if (path.length() >= 3 && path.charAt(1) == ':' && (path.charAt(2) == '\\' || path.charAt(2) == '/')) {
            prefix = path.substring(0, 3);
            body = path.substring(3);
        } else if (path.startsWith("\\\\")) {
            int next = path.indexOf('\\', 2);
            int share = next > 0 ? path.indexOf('\\', next + 1) : -1;
            if (share > 0) {
                prefix = path.substring(0, share + 1);
                body = path.substring(share + 1);
            }
        } else if (path.startsWith("/")) {
            prefix = "/";
            body = path.substring(1);
        }

        String[] rawParts = body.split("[\\\\/]+");
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String p : rawParts) {
            if (!p.isEmpty()) parts.add(p);
        }
        if (parts.isEmpty()) {
            return tailEllipsis(fr, path, limit);
        }

        String ellipsis = prefix + "...";
        String tail = parts.get(parts.size() - 1);
        for (int i = parts.size() - 2; i >= 0; i--) {
            String candidateTail = parts.get(i) + sep + tail;
            if (fr.func_78256_a(ellipsis + sep + candidateTail) <= limit) {
                tail = candidateTail;
            } else {
                break;
            }
        }
        String joined = ellipsis + sep + tail;
        if (fr.func_78256_a(joined) <= limit) return joined;

        String noPrefix = "..." + sep + parts.get(parts.size() - 1);
        if (fr.func_78256_a(noPrefix) <= limit) return noPrefix;
        return tailEllipsis(fr, path, limit);
    }

    private static String tailEllipsis(FontRenderer fr, String text, int limit) {
        if (fr.func_78256_a(text) <= limit) return text;
        for (int i = 1; i < text.length(); i++) {
            String candidate = "..." + text.substring(i);
            if (fr.func_78256_a(candidate) <= limit) return candidate;
        }
        return fr.func_78269_a("...", limit);
    }

    static final class DetailEntry {
        final String label, value;
        final int color;
        final boolean isPath;
        final int gapBefore;
        final boolean dividerBefore;

        DetailEntry(String label, String value, int color, boolean isPath, int gapBefore) {
            this(label, value, color, isPath, gapBefore, false);
        }

        DetailEntry(String label, String value, int color, boolean isPath, int gapBefore, boolean dividerBefore) {
            this.label = label == null ? "" : label;
            this.value = value;
            this.color = color;
            this.isPath = isPath;
            this.gapBefore = gapBefore;
            this.dividerBefore = dividerBefore;
        }
    }

    static final class DetailCard {
        final String heading;
        final int headingColor;
        int accentBorder;
        final List<DetailEntry> entries = new ArrayList<>();
        private boolean pendingDivider;

        DetailCard(String heading, int headingColor) {
            this.heading = heading == null ? "" : heading;
            this.headingColor = headingColor;
        }

        DetailCard divide() {
            if (!entries.isEmpty() || !heading.isEmpty()) pendingDivider = true;
            return this;
        }

        DetailCard add(String label, String value, int color) {
            return addSpaced(label, value, color, false, entries.isEmpty() ? 0 : 4);
        }

        DetailCard addPath(String label, String path, int color) {
            return addSpaced(label, path, color, true, entries.isEmpty() ? 0 : 4);
        }

        DetailCard addText(String text, int color) {
            return addSpaced("", text, color, false, entries.isEmpty() ? 0 : 4);
        }

        DetailCard addSpaced(String label, String value, int color, boolean isPath, int gapBefore) {
            if (value == null || value.isEmpty()) return this;
            entries.add(new DetailEntry(label, value, color, isPath, gapBefore, pendingDivider));
            pendingDivider = false;
            return this;
        }

        boolean isEmpty() {
            return heading.isEmpty() && entries.isEmpty();
        }
    }

    static void drawFrame(int left, int top, int right, int bottom, int border, int fill) {
        GuiScreen.func_73734_a(left + 1, top + 1, right - 1, bottom - 1, fill);
        GuiScreen.func_73734_a(left, top, right, top + 1, border);
        GuiScreen.func_73734_a(left, bottom - 1, right, bottom, border);
        GuiScreen.func_73734_a(left, top, left + 1, bottom, border);
        GuiScreen.func_73734_a(right - 1, top, right, bottom, border);
    }

    /** Wraps file paths preferentially after separator characters ('\\' or '/'). */
    static List<String> wrapPath(FontRenderer fr, String path, int maxWidth) {
        if (path == null || path.isEmpty()) return Collections.emptyList();
        int limit = Math.max(24, maxWidth);
        List<String> segments = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '\\' || c == '/') {
                segments.add(path.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < path.length()) segments.add(path.substring(start));

        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String seg : segments) {
            if (cur.length() > 0 && fr.func_78256_a(cur.toString() + seg) <= limit) {
                cur.append(seg);
                continue;
            }
            if (cur.length() > 0) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (fr.func_78256_a(seg) <= limit) {
                cur.append(seg);
            } else {
                String rem = seg;
                while (!rem.isEmpty()) {
                    if (fr.func_78256_a(rem) <= limit) {
                        cur.append(rem);
                        break;
                    }
                    String piece = fr.func_78269_a(rem, limit);
                    int take = Math.max(1, piece.length());
                    lines.add(rem.substring(0, take));
                    rem = rem.substring(take);
                }
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    static List<String> wrapText(FontRenderer fr, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        int limit = Math.max(24, maxWidth);
        List<String> lines = new ArrayList<>();
        for (String part : text.split("\n")) {
            if (part.isEmpty()) {
                lines.add("");
                continue;
            }
            for (Object line : fr.func_78271_c(part, limit)) {
                lines.add(String.valueOf(line));
            }
        }
        return lines;
    }

    static void drawDetailTooltip(FontRenderer fr, DetailCard card, int mx, int my, int screenW, int screenH) {
        if (card == null || card.isEmpty()) return;
        int maxContentW = Math.max(120, Math.min(280, screenW - 28));
        List<String> headingLines = wrapText(fr, card.heading, maxContentW);
        List<List<String>> entryLines = new ArrayList<>(card.entries.size());
        int contentW = 0;
        int contentH = 0;

        for (String hl : headingLines) {
            contentW = Math.max(contentW, Math.min(maxContentW, fr.func_78256_a(hl)));
            contentH += 11;
        }
        boolean hasHeading = !headingLines.isEmpty();
        if (hasHeading && !card.entries.isEmpty()) contentH += 6;

        for (int i = 0; i < card.entries.size(); i++) {
            DetailEntry e = card.entries.get(i);
            if (e.dividerBefore && (i > 0 || hasHeading)) {
                contentH += 6;
            } else {
                int gap = (i == 0 && !hasHeading) ? 0 : e.gapBefore;
                contentH += gap;
            }
            if (!e.label.isEmpty()) {
                contentW = Math.max(contentW, Math.min(maxContentW, fr.func_78256_a(e.label)));
                contentH += 10;
            }
            List<String> wrapped = e.isPath
                ? wrapPath(fr, e.value, maxContentW)
                : wrapText(fr, e.value, maxContentW);
            entryLines.add(wrapped);
            for (String line : wrapped) {
                contentW = Math.max(contentW, Math.min(maxContentW, fr.func_78256_a(line)));
                contentH += 11;
            }
        }
        if (contentH <= 0) return;

        int padX = 8, padY = 7;
        int boxW = Math.max(40, contentW + padX * 2);
        int boxH = Math.max(20, contentH + padY * 2 - 2);
        int bx = Math.max(8, Math.min(mx + 10, screenW - boxW - 8));
        int by = (my + 14 + boxH <= screenH - 8) ? my + 14 : Math.max(8, my - boxH - 10);
        int border = card.accentBorder != 0 ? card.accentBorder : 0xff5a5a5a;
        drawFrame(bx, by, bx + boxW, by + boxH, border, 0xf2141418);

        int x = bx + padX;
        int cy = by + padY;
        for (String hl : headingLines) {
            fr.func_78261_a(ellipsis(fr, hl, maxContentW), x, cy, card.headingColor);
            cy += 11;
        }
        if (hasHeading && !card.entries.isEmpty()) {
            GuiScreen.func_73734_a(x, cy + 1, bx + boxW - padX, cy + 2, 0x30ffffff);
            cy += 6;
        }
        for (int i = 0; i < card.entries.size(); i++) {
            DetailEntry e = card.entries.get(i);
            if (e.dividerBefore && (i > 0 || hasHeading)) {
                GuiScreen.func_73734_a(x, cy + 1, bx + boxW - padX, cy + 2, 0x30ffffff);
                cy += 6;
            } else {
                cy += (i == 0 && !hasHeading) ? 0 : e.gapBefore;
            }
            if (!e.label.isEmpty()) {
                drawTrimmed(fr, e.label, x, cy, maxContentW, 0x8c8c8c);
                cy += 10;
            }
            for (String line : entryLines.get(i)) {
                fr.func_78261_a(ellipsis(fr, line, maxContentW), x, cy, e.color);
                cy += 11;
            }
        }
    }

    static void drawDetailPanel(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2,
            String panelTitle, String emptyHint) {
        if (x2 - x1 < 40 || y2 - y1 < 30) return;
        int border = (card != null && card.accentBorder != 0) ? card.accentBorder : 0xff3e3e3e;
        drawFrame(x1, y1, x2, y2, border, 0x84000000);

        int padX = 9, padY = 8;
        int x = x1 + padX;
        int contentW = Math.max(40, (x2 - x1) - padX * 2);
        int bottomLimit = y2 - 8;

        drawTrimmed(fr, panelTitle, x, y1 + padY, contentW, 0x8c8c8c);
        GuiScreen.func_73734_a(x, y1 + padY + 11, x + contentW, y1 + padY + 12, 0x28ffffff);
        int cy = y1 + padY + 16;

        if (card == null || card.isEmpty()) {
            for (String line : wrapText(fr, emptyHint, contentW)) {
                if (cy + 9 > bottomLimit) break;
                drawTrimmed(fr, line, x, cy, contentW, 0x707070);
                cy += 11;
            }
            return;
        }

        renderCardBody(fr, card, x, cy, contentW, bottomLimit);
    }

    static int measureDetailCard(FontRenderer fr, DetailCard card, int cardWidth) {
        if (card == null || card.isEmpty()) return 28;
        int padX = 10, padY = 8;
        int contentW = Math.max(40, cardWidth - padX * 2);
        List<String> headingLines = wrapText(fr, card.heading, contentW);
        int contentH = headingLines.size() * 11;
        boolean hasHeading = !headingLines.isEmpty();
        if (hasHeading && !card.entries.isEmpty()) contentH += 6;
        for (int i = 0; i < card.entries.size(); i++) {
            DetailEntry e = card.entries.get(i);
            if (e.dividerBefore && (i > 0 || hasHeading)) {
                contentH += 6;
            } else {
                contentH += (i == 0 && !hasHeading) ? 0 : e.gapBefore;
            }
            if (!e.label.isEmpty()) contentH += 10;
            List<String> lines = e.isPath ? wrapPath(fr, e.value, contentW) : wrapText(fr, e.value, contentW);
            contentH += lines.size() * 11;
        }
        return Math.max(28, contentH + padY * 2 - 2);
    }

    static void drawStaticDetailCard(FontRenderer fr, DetailCard card, int x1, int y1, int x2, int y2) {
        if (card == null || x2 - x1 < 40 || y2 - y1 < 24) return;
        int border = card.accentBorder != 0 ? card.accentBorder : 0xff424242;
        drawFrame(x1, y1, x2, y2, border, 0x88000000);
        int padX = 10, padY = 8;
        renderCardBody(fr, card, x1 + padX, y1 + padY, Math.max(40, (x2 - x1) - padX * 2), y2 - 6);
    }

    private static void renderCardBody(FontRenderer fr, DetailCard card, int x, int cy, int contentW, int bottomLimit) {
        List<String> headingLines = wrapText(fr, card.heading, contentW);
        for (String hl : headingLines) {
            if (cy + 9 > bottomLimit) return;
            drawTrimmed(fr, hl, x, cy, contentW, card.headingColor);
            cy += 11;
        }
        boolean hasHeading = !headingLines.isEmpty();
        if (hasHeading && !card.entries.isEmpty() && cy + 6 <= bottomLimit) {
            GuiScreen.func_73734_a(x, cy + 1, x + contentW, cy + 2, 0x28ffffff);
            cy += 6;
        }

        for (int idx = 0; idx < card.entries.size(); idx++) {
            DetailEntry e = card.entries.get(idx);
            if (e.dividerBefore && (idx > 0 || hasHeading)) {
                if (cy + 6 > bottomLimit) return;
                GuiScreen.func_73734_a(x, cy + 1, x + contentW, cy + 2, 0x28ffffff);
                cy += 6;
            } else {
                cy += (idx == 0 && !hasHeading) ? 0 : e.gapBefore;
            }
            if (cy + 10 > bottomLimit) return;
            if (!e.label.isEmpty()) {
                drawTrimmed(fr, e.label, x, cy, contentW, 0x8c8c8c);
                cy += 10;
            }
            List<String> lines = e.isPath ? wrapPath(fr, e.value, contentW) : wrapText(fr, e.value, contentW);
            for (int i = 0; i < lines.size(); i++) {
                if (cy + 9 > bottomLimit) return;
                boolean truncatedNext = (cy + 20 > bottomLimit)
                    && (i + 1 < lines.size() || idx + 1 < card.entries.size());
                String drawnLine = truncatedNext ? ellipsis(fr, lines.get(i) + "...", contentW) : lines.get(i);
                drawTrimmed(fr, drawnLine, x, cy, contentW, e.color);
                if (truncatedNext) return;
                cy += 11;
            }
        }
    }

    static void drawProgressBar(int left, int top, int right, int bottom, int current, int total, long nowMs) {
        if (right - left < 8 || bottom - top < 4) return;
        drawFrame(left, top, right, bottom, 0xff4a5562, 0xff222830);
        int innerLeft = left + 1;
        int innerTop = top + 1;
        int innerRight = right - 1;
        int innerBottom = bottom - 1;
        int span = innerRight - innerLeft;
        if (span <= 0 || innerBottom <= innerTop) return;

        if (total > 0 && current >= 0) {
            int clamped = Math.min(total, current);
            int fillW = (int) ((long) span * clamped / total);
            if (clamped > 0 && fillW < 2) fillW = Math.min(span, 2);
            if (fillW > 0) {
                int fillRight = innerLeft + fillW;
                GuiScreen.func_73734_a(innerLeft, innerTop, fillRight, innerBottom, 0xff6fa8c8);
                if (innerBottom - innerTop >= 2) {
                    GuiScreen.func_73734_a(innerLeft, innerTop, fillRight, innerTop + 1, 0xff8bc4e4);
                }
            }
            return;
        }

        int barW = Math.max(18, (int) (span * 0.28f));
        if (barW >= span) barW = span;
        int travel = span - barW;
        long cycle = 1400L;
        long phase = ((nowMs % cycle) + cycle) % cycle;
        float norm = phase < cycle / 2 ? (phase / (float) (cycle / 2)) : ((cycle - phase) / (float) (cycle / 2));
        float eased = norm * norm * (3.0f - 2.0f * norm);
        int bx = innerLeft + Math.round(travel * eased);
        int bx2 = Math.min(innerRight, bx + barW);
        GuiScreen.func_73734_a(bx, innerTop, bx2, innerBottom, 0xff6fa8c8);
        if (innerBottom - innerTop >= 2) {
            GuiScreen.func_73734_a(bx, innerTop, bx2, innerTop + 1, 0xff8bc4e4);
        }
    }

    static int[] busyCardBounds(int screenW, int screenH, boolean hasCancelButton) {
        int w = Math.min(320, Math.max(180, screenW - 24));
        int h = hasCancelButton ? 92 : 68;
        int left = (screenW - w) / 2;
        int top = Math.max(8, (screenH - h) / 2);
        return new int[]{left, top, left + w, top + h};
    }

    static void drawBusyOverlay(
        FontRenderer fr,
        int screenW,
        int screenH,
        String title,
        String message,
        int current,
        int total,
        long nowMs,
        boolean hasCancelButton
    ) {
        GuiScreen.func_73734_a(0, 0, screenW, screenH, 0x9c000000);
        int[] bounds = busyCardBounds(screenW, screenH, hasCancelButton);
        int left = bounds[0], top = bounds[1], right = bounds[2], bottom = bounds[3];
        drawFrame(left, top, right, bottom, 0xff6fa8c8, 0xf214181e);

        int centerX = (left + right) / 2;
        int maxW = Math.max(40, (right - left) - 24);
        String header = (title != null && !title.isEmpty()) ? title : message;
        centered(fr, header, centerX, top + 12, maxW, TEXT_PRIMARY);

        int barLeft = left + 16;
        int barRight = right - 16;
        int barTop = top + 28;
        drawProgressBar(barLeft, barTop, barRight, barTop + 6, current, total, nowMs);

        String shownMsg = message == null || message.equals(header) ? "" : message;
        if (total > 0 && current >= 0 && !shownMsg.contains("%")) {
            int pct = Math.min(100, (int) (100L * current / total));
            shownMsg = shownMsg.isEmpty() ? pct + "%" : shownMsg + " (" + pct + "%)";
        }
        if (!shownMsg.isEmpty()) {
            centered(fr, shownMsg, centerX, top + 43, maxW, TEXT_SUB);
        }
    }
}
