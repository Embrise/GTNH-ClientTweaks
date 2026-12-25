package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.MigrationScreen.Page;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.FontRenderer;

/** Geometry and input for one layout pass. The navigation stays outside all scroll regions. */
final class PageLayout {
    private static final int GAP = 8;
    private final int width, height;
    int panelLeft, panelTop, panelRight, panelBottom, cardTop, importCardHeight, left, right;
    int actionRight, listY, rowH, innerW, footerY, listEnd, detailLeft, detailRight;
    int backWidth = 76, nextWidth = 84;
    String backLabel = L10n.tr("gtnhclienttweaks.migration.btn.back"), next = "";
    boolean useSidePanel, compactLayout;
    final List<DetailRenderer.DetailCard> pageCards = new ArrayList<>();
    DetailRenderer.DetailCard importReviewCard;
    int importPathTop;
    private String importFrom = "", importTo = "", importWarning = "";
    private boolean importOnOneLine;
    private int[] pageCardHeights;
    private int compactTop;
    private DetailRenderer.DetailCard dragging;

    PageLayout(Page page, int width, int height, boolean exporting, boolean inWorld) {
        this.width = width;
        this.height = height;
        // Keep the frame and navigation fixed across all three import steps.
        boolean importReview = page == Page.REVIEW && !exporting;
        boolean widePanel = width >= 640
            && (page == Page.SOURCE || page == Page.SELECT || page == Page.BACKUPS || page == Page.REVIEW)
            && !inWorld;
        useSidePanel = widePanel;
        int maxW = widePanel ? 720 : (page == Page.DISKS ? 360 : page == Page.REVIEW && exporting ? 640 : 500);
        int panelW = Math.min(maxW, width - (widePanel ? 24 : 20));
        int panelH = Math.min(360, height - 20);
        panelLeft = (width - panelW) / 2;
        panelTop = (height - panelH) / 2;
        panelRight = panelLeft + panelW;
        panelBottom = panelTop + panelH;
        left = panelLeft + 12;

        if (useSidePanel) {
            // Give the tree about 60%, retaining room for both values on smaller screens.
            int available = panelW - 42;
            int listInnerW = (page == Page.SELECT || page == Page.REVIEW) ? Math.min(400, available - 276)
                : Math.min(440, available - 210);
            right = left + listInnerW;
            detailLeft = right + 18;
            detailRight = panelRight - 12;
        } else {
            right = panelRight - 12;
        }
        actionRight = useSidePanel ? detailRight : right;
        listY = panelTop + 46;
        cardTop = importReview ? listY : panelTop + 42;
        rowH = 28;
        innerW = right - left;
        footerY = panelBottom - 29;
        listEnd = panelBottom - 53;
    }

    /** Instance sources have no second detail surface; keep the full original panel width. */
    void instanceSourceList() {
        useSidePanel = false;
        right = panelRight - 12;
        actionRight = right;
        innerW = right - left;
        detailLeft = detailRight = 0;
    }

    /** Names remain pinned above the scrollable, complete paths even in a short window. */
    void layoutImportPaths(FontRenderer fr, DetailRenderer.DetailCard paths, String from, String to, String warning) {
        importReviewCard = paths;
        importFrom = from;
        importTo = to;
        importWarning = warning;
        int room = actionRight - left;
        int warningH = warning.isEmpty() ? 0 : 11;
        importOnOneLine = fr.func_78256_a(from) + fr.func_78256_a(to) + 12 <= room
            || listEnd - cardTop - warningH < 22 + 24 + 6 + rowH;
        int namesH = importOnOneLine ? 11 : 22;
        importPathTop = cardTop + namesH + warningH + 3;
        int available = Math.max(0, listEnd - importPathTop - 6 - rowH);
        importCardHeight = Math.min(DetailRenderer.measureDetailCard(fr, paths, room), available);
        listY = importPathTop + importCardHeight + 6;
    }

    int compact(FontRenderer font, ItemList list) {
        int cardW = Math.min(560, width - 24);
        int headerH = 48;
        int footerH = 32;
        int count = pageCards.size();
        int[] heights = new int[count];
        int rawSum = 0;
        for (int i = 0; i < count; i++) {
            heights[i] = DetailRenderer.measureDetailCard(font, pageCards.get(i), cardW);
            rawSum += heights[i];
        }
        int gaps = Math.max(0, (count - 1) * GAP);
        int maxCardsH = Math.max(0, height - 20 - headerH - footerH - gaps);
        int fittedSum = rawSum;
        if (rawSum > maxCardsH && count > 0) {
            int floor = Math.min(24, maxCardsH / count);
            int budget = maxCardsH - floor * count;
            int weight = rawSum - floor * count;
            int cumulative = 0, allocated = 0;
            fittedSum = 0;
            for (int i = 0; i < count; i++) {
                cumulative += heights[i] - floor;
                int share = (int) ((long) budget * cumulative / weight);
                heights[i] = floor + share - allocated;
                allocated = share;
                fittedSum += heights[i];
            }
        }
        pageCardHeights = heights;
        int cardsBlockH = fittedSum + gaps;
        compactLayout = true;
        int blockH = headerH + cardsBlockH + footerH;
        panelTop = Math.max(10, (height - blockH) / 2);
        panelBottom = panelTop + blockH;
        panelLeft = (width - cardW) / 2;
        panelRight = panelLeft + cardW;
        left = panelLeft;
        right = panelRight;
        compactTop = panelTop + headerH;
        list.capacity = 1;
        list.offset = 0;
        return compactTop + cardsBlockH + 12;
    }

    void drawCards(FontRenderer font, int mx, int my) {
        boolean overflow = false;
        if (compactLayout) {
            int y = compactTop;
            for (int i = 0; i < pageCards.size(); i++) {
                drawCard(font, pageCards.get(i), y, pageCardHeights[i], right);
                overflow |= pageCards.get(i).maxScroll > 0;
                y += pageCardHeights[i] + GAP;
            }
        } else if (importReviewCard != null) {
            int room = actionRight - left, y = cardTop;
            if (importOnOneLine) {
                int fromW = Math.min(font.func_78256_a(importFrom), Math.max(room / 2 - 6,
                    room - font.func_78256_a(importTo) - 12));
                UiChrome.drawTrimmed(font, UiChrome.shortenFileName(font, importFrom, fromW),
                    left, y, fromW, UiChrome.TEXT_PRIMARY);
                int toX = left + fromW + 12;
                UiChrome.drawTrimmed(font, UiChrome.shortenFileName(font, importTo, actionRight - toX),
                    toX, y, actionRight - toX, UiChrome.ACCENT_BLUE);
                y += 11;
            } else {
                UiChrome.drawTrimmed(font, UiChrome.shortenFileName(font, importFrom, room), left, y, room, UiChrome.TEXT_PRIMARY);
                UiChrome.drawTrimmed(font, UiChrome.shortenFileName(font, importTo, room), left, y + 11, room, UiChrome.ACCENT_BLUE);
                y += 22;
            }
            if (!importWarning.isEmpty()) UiChrome.drawTrimmed(font, importWarning, left, y, room, UiChrome.ACCENT_GOLD);
            if (importCardHeight > 0) drawCard(font, importReviewCard, importPathTop, importCardHeight, actionRight);
        }
        if (overflow && compactLayout) UiChrome.drawTrimmed(font, L10n.tr("gtnhclienttweaks.migration.diff.scroll"),
            left, compactTop - 11, right - left, 0x9ebacc);
    }

    private void drawCard(FontRenderer font, DetailRenderer.DetailCard card, int y, int h, int end) {
        DetailRenderer.drawStaticDetailCard(font, card, left, y, end, y + h);
    }

    private DetailRenderer.DetailCard cardAt(int x, int y, boolean scrollbar) {
        int end = compactLayout ? right : actionRight;
        if (x < (scrollbar ? end - 10 : left) || x >= end) return null;
        if (compactLayout && pageCardHeights != null) {
            int top = compactTop;
            for (int i = 0; i < pageCards.size(); i++) {
                if (y >= top && y < top + pageCardHeights[i]) return pageCards.get(i);
                top += pageCardHeights[i] + GAP;
            }
        } else if (importReviewCard != null && y >= importPathTop && y < importPathTop + importCardHeight) return importReviewCard;
        return null;
    }

    boolean wheel(int delta, int x, int y) {
        DetailRenderer.DetailCard card = cardAt(x, y, false);
        if (card == null) return false;
        card.scroll(delta);
        return true;
    }

    boolean press(int x, int y, int button) {
        if (button != 0) return false;
        dragging = cardAt(x, y, true);
        if (dragging != null && dragging.maxScroll <= 0) dragging = null;
        return drag(y, button);
    }

    boolean drag(int y, int button) {
        if (dragging == null || button != 0) return false;
        dragging.drag(y);
        return true;
    }

    void release() { dragging = null; }
}
