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
    private int[] pageCardHeights;
    private int compactTop;
    private DetailRenderer.DetailCard hovered, dragging;

    PageLayout(Page page, int width, int height, boolean exporting, boolean inWorld) {
        this.width = width;
        this.height = height;
        // Keep the frame and navigation fixed across all three import steps.
        boolean importReview = page == Page.REVIEW && !exporting;
        boolean widePanel = width >= 640
            && (page == Page.SOURCE || page == Page.SELECT || page == Page.BACKUPS || importReview)
            && !inWorld;
        useSidePanel = widePanel && !importReview;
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
            int listInnerW = page == Page.SELECT ? Math.min(400, available - 276)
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
        int maxCardsH = Math.max(48, height - 20 - headerH - footerH - gaps);
        int fittedSum = rawSum;
        if (rawSum > maxCardsH && count > 0) {
            fittedSum = 0;
            for (int i = 0; i < count; i++) {
                heights[i] = Math.max(42, Math.min(maxCardsH - 42 * (count - 1), heights[i] * maxCardsH / rawSum));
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
        hovered = null;
        boolean overflow = false;
        if (compactLayout) {
            int y = compactTop;
            for (int i = 0; i < pageCards.size(); i++) {
                drawCard(font, pageCards.get(i), y, pageCardHeights[i], mx, my);
                overflow |= pageCards.get(i).maxScroll > 0;
                y += pageCardHeights[i] + GAP;
            }
        } else if (importReviewCard != null) {
            drawCard(font, importReviewCard, cardTop, importCardHeight, mx, my);
            overflow = importReviewCard.maxScroll > 0;
        }
        if (overflow) UiChrome.drawTrimmed(font, L10n.tr("gtnhclienttweaks.migration.diff.scroll"),
            left, (compactLayout ? compactTop : cardTop) - 11, right - left, 0x9ebacc);
    }

    private void drawCard(FontRenderer font, DetailRenderer.DetailCard card, int y, int h, int mx, int my) {
        DetailRenderer.drawStaticDetailCard(font, card, left, y, right, y + h);
        if (card.maxScroll <= 0) return;
        if (mx >= left && mx < right && my >= y && my < y + h) hovered = card;
    }

    boolean wheel(int delta) {
        if (hovered == null) return false;
        hovered.scroll(delta);
        return true;
    }

    boolean press(int x, int y, int button) {
        if (button != 0 || x < right - 10 || x >= right) return false;
        if (compactLayout) {
            int top = compactTop;
            for (int i = 0; i < pageCards.size(); i++) {
                if (y >= top && y < top + pageCardHeights[i]) dragging = pageCards.get(i);
                top += pageCardHeights[i] + GAP;
            }
        } else if (y >= cardTop && y < cardTop + importCardHeight) dragging = importReviewCard;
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
