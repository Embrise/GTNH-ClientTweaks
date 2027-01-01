package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationPlan.Confirmation;
import gtnhclienttweaks.ui.shared.UiChrome;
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
    String title = "", hint = "";
    String backLabel = L10n.tr("gtnhclienttweaks.migration.btn.back"), next = "";
    boolean useSidePanel, compactLayout;
    final List<DetailRenderer.DetailCard> pageCards = new ArrayList<>();
    DetailRenderer.DetailCard importReviewCard;
    ReviewFooter reviewFooter;
    int importPathTop;
    private int[] pageCardTops;
    private DetailRenderer.DetailCard dragging;
    final List<String> listNoteLines = new ArrayList<>();
    List<String> countFooterLines = java.util.Collections.emptyList();
    int listNoteY, listNoteWidth;

    void layoutCountFooter(FontRenderer font, String text) {
        countFooterLines = UiChrome.wrapTextWithPathFallback(font, text, actionRight - left);
        listEnd -= countFooterExtra();
    }

    int countFooterExtra() { return Math.max(0, countFooterLines.size() - 1) * 10; }
    int layoutListNote(FontRenderer font, String text, int y, int width) {
        listNoteLines.clear();
        listNoteY = y;
        listNoteWidth = width;
        listNoteLines.addAll(UiChrome.wrapTextWithPathFallback(font, text, width));
        return y + 10 * listNoteLines.size() + 4;
    }

    void drawListNote(FontRenderer font) {
        for (int i = 0; i < listNoteLines.size(); i++)
            UiChrome.drawTrimmed(font, listNoteLines.get(i), left, listNoteY + i * 10,
                listNoteWidth, UiChrome.TEXT_MUTED);
    }

    PageLayout(MigrationPage page, int width, int height, boolean exporting, boolean inWorld) {
        this.width = width;
        this.height = height;
        // Keep the frame and navigation fixed across all three import steps.
        boolean importReview = page == MigrationPage.REVIEW && !exporting;
        boolean widePanel = width >= 640
            && (page == MigrationPage.SOURCE || page == MigrationPage.SELECT || page == MigrationPage.BACKUPS || page == MigrationPage.REVIEW)
            && !inWorld;
        useSidePanel = widePanel;
        int maxW = widePanel ? 720 : (page == MigrationPage.DISKS ? 360 : page == MigrationPage.REVIEW && exporting ? 640 : 500);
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
            int listInnerW = (page == MigrationPage.SELECT || page == MigrationPage.REVIEW) ? Math.min(400, available - 276)
                : Math.min(440, available - 210);
            right = left + listInnerW;
            detailLeft = right + 18;
            detailRight = panelRight - 12;
        } else {
            right = panelRight - 12;
        }
        actionRight = useSidePanel ? detailRight : right;
        // Import steps share a ten-pixel gap below the subtitle's actual glyphs.
        boolean importStep = !exporting && (page == MigrationPage.SOURCE || page == MigrationPage.SELECT || page == MigrationPage.REVIEW);
        listY = panelTop + (importStep ? 42 : 46);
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

    /** Measure the entire import footer before fitting the identity card and tree. */
    void layoutImportReviewFooter(FontRenderer font, boolean reading, List<Confirmation> required,
                                 boolean hasDefaultChanges, String summary) {
        int room = actionRight - left;
        backWidth = Math.min(room, Math.max(76, font.getStringWidth(backLabel) + 10));
        nextWidth = Math.min(room, Math.max(84, font.getStringWidth(next) + 10));
        reviewFooter = new ReviewFooter(font, left, actionRight, right, panelTop, cardTop, rowH,
            footerY, height, backWidth, nextWidth, useSidePanel, reading, required, hasDefaultChanges, summary);
        nextWidth = reviewFooter.buttonWidth;
        footerY = reviewFooter.nextY;
        cardTop = reviewFooter.cardTop;
        listY = cardTop;
        listEnd = reviewFooter.listEnd;
    }

    /** One measured full-width card contains identities, complete paths, and source metadata. */
    void layoutImportPaths(FontRenderer fr, DetailRenderer.DetailCard paths) {
        importReviewCard = paths;
        importPathTop = cardTop;
        int available = Math.max(0, listEnd - importPathTop - 6 - rowH);
        importCardHeight = Math.min(DetailRenderer.measureDetailCard(fr, paths, actionRight - left), available);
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
        int cardsBlockH = fittedSum + gaps;
        compactLayout = true;
        int blockH = headerH + cardsBlockH + footerH;
        panelTop = Math.max(10, (height - blockH) / 2);
        panelBottom = panelTop + blockH;
        panelLeft = (width - cardW) / 2;
        panelRight = panelLeft + cardW;
        left = panelLeft;
        right = panelRight;
        int compactTop = panelTop + headerH;
        pageCardTops = new int[count + 1];
        pageCardTops[0] = compactTop;
        for (int i = 0; i < count; i++)
            pageCardTops[i + 1] = pageCardTops[i] + heights[i] + GAP;
        list.capacity = 1;
        list.offset = 0;
        return compactTop + cardsBlockH + 12;
    }

    void drawCards(FontRenderer font, int mx, int my) {
        boolean overflow = false;
        if (compactLayout) {
            for (int i = 0; i < pageCards.size(); i++) {
                DetailRenderer.DetailCard card = pageCards.get(i);
                DetailRenderer.drawStaticDetailCard(font, card, left, pageCardTops[i], right, pageCardBottom(i));
                overflow |= card.maxScroll > 0;
            }
        } else if (importReviewCard != null && importCardHeight > 0) {
            DetailRenderer.drawStaticDetailCard(font, importReviewCard, left, importPathTop,
                actionRight, importPathTop + importCardHeight, true);
        }
        if (overflow && compactLayout) UiChrome.drawTrimmed(font, L10n.tr("gtnhclienttweaks.migration.diff.scroll"),
            left, pageCardTops[0] - 11, right - left, 0x9ebacc);
    }

    private int pageCardBottom(int index) { return pageCardTops[index + 1] - GAP; }

    private DetailRenderer.DetailCard cardAt(int x, int y, boolean scrollbar) {
        int end = compactLayout ? right : actionRight;
        if (x < (scrollbar ? end - 10 : left) || x >= end) return null;
        if (compactLayout && pageCardTops != null) {
            for (int i = 0; i < pageCards.size(); i++) {
                if (y >= pageCardTops[i] && y < pageCardBottom(i)) return pageCards.get(i);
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
