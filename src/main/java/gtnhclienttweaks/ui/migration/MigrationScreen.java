package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupCatalog;
import gtnhclienttweaks.migration.transfer.BackupRestore;
import gtnhclienttweaks.migration.transfer.RecoveryNoticeState;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import gtnhclienttweaks.ui.shared.DesktopActions;
import gtnhclienttweaks.ui.shared.SingleClickScreen;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.HomePage.Task;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.input.Mouse;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/**
 * Unified migration and backup flow built on UiChrome. Only final confirmation writes files.
 */
public final class MigrationScreen extends SingleClickScreen {
    private boolean wheelHandled, mouseReady;

    private final GuiScreen parent;
    private MigrationPage page = MigrationPage.HOME;
    private Task task;
    private HomePage home;
    private MigrationPreview reviewed;
    private MigrationSelection choices;
    private MigrationPlan plan;
    // A separate, read-only-for-display copy of the frozen selection; execution never uses this list.
    private List<MigrationItem> reviewItems = Collections.emptyList();
    private long statsRevision = -1;
    private FooterStats selectionStats, reviewStats;
    private boolean recommendAvailable, worldsAvailable, ordinaryAvailable, ordinaryExclusions;
    final ItemList list = new ItemList();
    final ExportForm exportForm = new ExportForm();
    private final SourceBrowser browser = new SourceBrowser();
    private boolean screenClosed;
    private List<String> diskFooterLines = Collections.emptyList();
    private int sourceOffset, backupOffset;
    private List<Path> diskOptions = Collections.emptyList();
    private final Set<Path> selectedDisks = new LinkedHashSet<>();
    private int diskSourceOffset;
    private List<Path> backups = Collections.emptyList();
    private Map<Path, BackupCatalog.BackupInfo> backupInfos = Collections.emptyMap();
    private RecoveryNoticeState acknowledgedRecords;

    PageLayout frame;
    private boolean importHadWarnings;
    private GuiButton confirmBtn, loadBtn;
    private Path backup, resultDir, restoreSourceDir, restoreUndoDir;
    private String instance, currentPackVersion, title, hint, input = "", result;
    private List<String> notes;
    private final SelectionView selection, reviewView;
    private int importPathScroll;
    private List<String> countFooterLines = Collections.emptyList();
    private GuiTextField field;
    final TaskActivity activity = new TaskActivity();
    private int fieldX, fieldY, fieldW;
    private String error = "";
    private boolean readingError, readingLegacy;
    private int legacyDetailScroll;
    private int errorOffset, readingOffset;

    private ModCheckRows modRows;
    private boolean pendingRecoveryOpen, prioritizeBackups;

    public MigrationScreen(GuiScreen parent) { this(parent, System::nanoTime); }

    /** Explicit notice action; the ordinary RESTORE worker starts once on the first screen tick. */
    public static MigrationScreen forRecovery(GuiScreen parent) {
        MigrationScreen screen = new MigrationScreen(parent);
        screen.pendingRecoveryOpen = true;
        return screen;
    }

    public boolean recoveryRequested() { return pendingRecoveryOpen || task == Task.RESTORE; }

    MigrationScreen(GuiScreen parent, java.util.function.LongSupplier clock) {
        this.parent = parent;
        this.selection = new SelectionView(this::refresh, clock);
        this.reviewView = new SelectionView(this::refresh, clock, true);
    }

    private Path gameDir() { return this.mc.mcDataDir.toPath().toAbsolutePath().normalize(); }

    private String playerUuid() {
        try { return SourceInfo.normalizeUuid(this.mc.getSession().getPlayerID()); }
        catch (RuntimeException e) { return ""; }
    }

    private boolean exporting() { return task == Task.EXPORT; }

    private static final class FooterStats {
        final int count, legacySelected, legacyTotal;
        final DetailContent.SelectionCounts counts;

        FooterStats(List<MigrationItem> items) {
            counts = DetailContent.SelectionCounts.of(items);
            count = counts.selectedItems;
            legacySelected = items.stream().mapToInt(MigrationItem::selectedSummaryLegacyCount).sum();
            legacyTotal = items.stream().mapToInt(MigrationItem::summaryLegacyCount).sum();
        }
    }

    private void clearReview() {
        plan = null;
        reviewItems = Collections.emptyList();
        reviewStats = null;
        importPathScroll = 0;
    }

    /** One successful scan is the only entry point into a new selection session. */
    void bindPreview(MigrationPreview preview) {
        if (task == null || task == Task.RESTORE || task.mode() != preview.mode())
            throw new IllegalArgumentException("Preview mode differs from the current task");
        if (choices != null) choices.cancelPendingRisk();
        clearReview();
        reviewed = preview;
        choices = new MigrationSelection(preview.items);
        modRows = new ModCheckRows(preview.mods);
        selection.reset();
        reviewView.reset();
        list.clearInspected();
        statsRevision = -1;
        selectionStats = null;
        recommendAvailable = preview.items.stream().anyMatch(i -> i.recommended() && i.ordinaryAvailable());
        worldsAvailable = preview.items.stream().anyMatch(i -> i.category == Category.WORLD && !i.empty && !i.hasRisk());
        ordinaryAvailable = preview.items.stream().anyMatch(MigrationItem::ordinaryAvailable);
        ordinaryExclusions = preview.items.stream().anyMatch(i -> !i.empty && (i.legacyDefaultCount() > 0 || i.hasRisk()));
        if (exporting()) {
            input = "";
            exportForm.reset();
        }
        go(MigrationPage.SELECT);
    }

    private boolean currentSelection(MigrationSelection session) {
        return page == MigrationPage.SELECT && choices == session;
    }

    private void refreshSelectionStats() {
        if (selectionStats == null || statsRevision != choices.revision()) {
            selectionStats = new FooterStats(reviewed.items);
            statsRevision = choices.revision();
        }
    }

    private void beginReview() {
        importPathScroll = 0;
        plan = new MigrationPlan(reviewed.items, exporting() && modRows.include);
        reviewItems = Collections.unmodifiableList(plan.selection());
        reviewStats = new FooterStats(reviewItems);
        if (exporting()) exportForm.ensureDefault(gameDir());
        go(MigrationPage.REVIEW);
    }

    private void toggleConfirmation(MigrationPlan expected, boolean source) {
        if (page != MigrationPage.REVIEW || plan != expected) return;
        if (source && reviewed.requiresClosedSource(plan))
            plan = plan.withConfirmations(!plan.sourceClosed, plan.modRiskAccepted);
        else if (!source && reviewed.requiresModRisk(plan))
            plan = plan.withConfirmations(plan.sourceClosed, !plan.modRiskAccepted);
        else return;
        refresh();
    }

    private void cancelTreeClick() {
        selection.cancelClick();
        reviewView.cancelClick();
    }

    private void go(MigrationPage next) { go(next, 0); }

    private void go(MigrationPage next, int scroll) {
        if (page == MigrationPage.SELECT && (next == MigrationPage.WARNING || next == MigrationPage.REVIEW)) selection.remember(list);
        if (page == MigrationPage.REVIEW && next != page) clearReview();
        if (next != page) list.clearInspected();
        page = next;
        list.offset = scroll;
        error = "";
        initGui();
    }

    @SuppressWarnings("unchecked")
    private GuiButton button(int id, int x, int y, int width, String text, boolean enabled) {
        GuiButton b = new GuiButton(id, x, y, width, 20, text);
        b.enabled = enabled;
        if (id == 0 && activity.cancellable()) activity.cancelBusyBtn = b;
        this.buttonList.add(b);
        return b;
    }

    private void info(String name, String desc) {
        list.rows.add(new Row(name, desc, UiChrome.TEXT_PRIMARY, null));
    }

    private void textField(int boxX, int boxY, int boxW) {
        fieldX = boxX + 2;
        fieldY = boxY + 2;
        fieldW = Math.max(16, boxW - 4);
        field = new GuiTextField(this.fontRendererObj, fieldX, fieldY, fieldW, 16);
        field.setMaxStringLength(1024);
        field.setText(input);
    }

    private String currentClientLabel() {
        String label = SourceInfo.formatPackOrigin(currentPackVersion, instance);
        return !label.isEmpty() ? label : (instance == null ? "" : instance);
    }

    private String selectSourceLabel() {
        DiscoveredSource source = reviewed.source;
        String label = SourceInfo.formatPackOrigin(source.modpackVersion, source.sourceInstance);
        return label.isEmpty() ? source.displayName : label;
    }

    @SuppressWarnings("unchecked")
    public void initGui() {
        cancelTreeClick();
        if (page == MigrationPage.REVIEW && frame != null && frame.importReviewCard != null)
            importPathScroll = frame.importReviewCard.scrollY;
        countFooterLines = Collections.emptyList();
        screenClosed = false;
        if (!mouseReady) {
            Mouse.getDWheel();
            mouseReady = true;
        }
        list.clearForInit();
        exportForm.clearWidgets();
        this.buttonList.clear();
        field = null;
        confirmBtn = null;
        loadBtn = null;
        activity.cancelBusyBtn = null;
        home = null;

        frame = new PageLayout(page, this.width, this.height, exporting(),
            this.mc.theWorld != null);
        if (instance == null) {
            instance = SourceInfo.readGameInstanceName(gameDir());
            currentPackVersion = SourceInfo.detectModpackVersion(gameDir(), currentWindowTitle());
        } else if (currentPackVersion == null && this.mc != null && this.mc.mcDataDir != null) {
            currentPackVersion = SourceInfo.detectModpackVersion(gameDir(), currentWindowTitle());
        }
        if (this.mc.theWorld != null) {
            title = L10n.tr("gtnhclienttweaks.migration.inWorld.title");
            hint = L10n.tr("gtnhclienttweaks.migration.inWorld.hint");
            DetailRenderer.DetailCard card = PageCards.inWorld();
            frame.pageCards.add(card);
            int compactFooterY = frame.compact(this.fontRendererObj, list);
            button(0, frame.left, compactFooterY, 76, L10n.tr("gtnhclienttweaks.migration.btn.back"), true);
            return;
        }

        if (readingError || readingLegacy) {
            title = L10n.tr(readingError ? "gtnhclienttweaks.migration.err.details"
                : "gtnhclienttweaks.migration.legacy.title");
            hint = "";
            if (readingError) frame.pageCards.add(new DetailRenderer.DetailCard("", UiChrome.ACCENT_RED)
                .addText(currentError(), UiChrome.ACCENT_RED));
            else frame.pageCards.add(legacyDetails(page == MigrationPage.REVIEW ? plan.legacyDefaults
                : MigrationPlan.defaultChoices(reviewed.items)));
            int footer = frame.compact(this.fontRendererObj, list);
            button(0, frame.left, footer, 76, frame.backLabel, true);
            return;
        }
        switch (page) {
            case HOME: homePage(); return;
            case SOURCE: sourcePage(); break;
            case DISKS: disksPage(); break;
            case SELECT: selectPage(); break;
            case WARNING: warningPage(); return;
            case REVIEW: reviewPage(); break;
            case BACKUPS: backupsPage(); break;
            case RESTORE: restorePage(); return;
            case DONE: donePage(); return;
            default: throw new AssertionError(page);
        }
        finishListPage();
    }

    private void finishListPage() {
        int detailTop = page == MigrationPage.SELECT ? frame.panelTop + (exporting() ? 46 : 42) : frame.listY;
        list.setBounds(frame.left, frame.right, frame.listY, frame.rowH, frame.useSidePanel, frame.detailLeft, frame.detailRight, detailTop, frame.listEnd);
        list.finishInit(frame.listEnd, this.fontRendererObj);
        boolean scanningDetail = page == MigrationPage.SOURCE && list.fullDetail && browser.scanning();
        int backY = frame.reviewFooter == null ? frame.footerY : frame.reviewFooter.backY;
        int nextY = frame.reviewFooter == null ? frame.footerY : frame.reviewFooter.nextY;
        button(0, frame.left, backY, frame.backWidth, frame.backLabel, !activity.busy() || scanningDetail);
        if (scanningDetail && activity.cancellable())
            activity.cancelBusyBtn = button(16, frame.actionRight - 94, frame.footerY, 94,
                L10n.tr("gtnhclienttweaks.migration.btn.stopDiskScan"), true);
        if (!frame.next.isEmpty() && !list.fullDetail) {
            boolean nextEnabled = !activity.busy() && (page != MigrationPage.SELECT || selectionStats.count > 0)
                && (page != MigrationPage.DISKS || !selectedDisks.isEmpty());
            if (page == MigrationPage.REVIEW && exporting()) {
                nextEnabled = exportForm.canConfirm(activity.busy());
            }
            if (page == MigrationPage.REVIEW && pendingConfirmation() != null) nextEnabled = false;
            confirmBtn = button(3, frame.actionRight - frame.nextWidth, nextY, frame.nextWidth, frame.next, nextEnabled);
        }
    }

    @SuppressWarnings("unchecked")
    private void homePage() {
        home = new HomePage(this.width, this.height);
        home.addActions(this.buttonList, this.fontRendererObj, activity.busy(), task);
        button(0, home.left, home.footerY, UiChrome.ENTRY_WIDTH,
            L10n.tr("gtnhclienttweaks.migration.home.done"), !activity.busy());
        list.capacity = 1;
        list.offset = 0;
    }

    private void sourcePage() {
        title = L10n.tr(task == Task.ZIP
            ? "gtnhclienttweaks.migration.source.zipTitle"
            : "gtnhclienttweaks.migration.source.dirTitle");
        hint = browser.hint(task == Task.ZIP);
        if (task == Task.INSTANCE) {
            frame.instanceSourceList();
            list.fullDetail = false;
        }
        list.interaction = task == Task.INSTANCE && !browser.sources.isEmpty()
            ? ItemList.Interaction.INSTANCE : ItemList.Interaction.ENTRY;
        if (!browser.sources.isEmpty()) {
            frame.rowH = task == Task.ZIP ? browser.zipRows(list.rows, frame.useSidePanel, this::scan)
                : browser.instanceRows(list.rows, this.fontRendererObj, frame.innerW, this::chooseFoundInstance);
        }
        if (list.rows.isEmpty()) info(L10n.tr("gtnhclienttweaks.migration.source.noneTitle"),
            L10n.tr(task == Task.ZIP
                ? "gtnhclienttweaks.migration.source.noneZipDesc"
                : "gtnhclienttweaks.migration.source.noneDirDesc"));
        if (list.fullDetail && !frame.useSidePanel) {
            if (browser.scanning()) frame.listEnd -= 10;
            return;
        }
        // Both source modes use an independent path row, including at 320 px.
        boolean oldClient = task == Task.INSTANCE;
        int pathY = frame.footerY - 24;
        int srcFieldX = frame.left;
        // Both rows share their actual column edges; the instance scan label needs the wider first column.
        int primaryWidth = oldClient ? 96 : 56, secondaryWidth = 48;
        int refreshX = frame.actionRight - secondaryWidth;
        int srcBrowseX = refreshX - 6 - primaryWidth;
        frame.listEnd -= 24;
        textField(srcFieldX, pathY, srcBrowseX - 6 - srcFieldX);
        button(12, srcBrowseX, pathY, primaryWidth, L10n.tr("gtnhclienttweaks.migration.btn.browse"), !activity.busy());
        loadBtn = button(10, refreshX, pathY, secondaryWidth,
            L10n.tr("gtnhclienttweaks.migration.btn.load"), !activity.busy() && !input.trim().isEmpty());
        button(11, refreshX, frame.footerY, secondaryWidth, L10n.tr("gtnhclienttweaks.migration.btn.refresh"), !activity.busy());
        if (oldClient) {
            button(13, srcBrowseX, frame.footerY, primaryWidth,
                L10n.tr("gtnhclienttweaks.migration.btn.scanDisks"), !activity.busy());
            diskFooterLines = browser.wrapDiskNotes(this.fontRendererObj, frame.actionRight - frame.left);
            frame.listEnd -= 10 * (browser.scanning() ? 1 : diskFooterLines.size());
        }
    }

    private void disksPage() {
        title = L10n.tr("gtnhclienttweaks.migration.disks.title");
        hint = L10n.tr("gtnhclienttweaks.migration.disks.hint", selectedDisks.size(), diskOptions.size());
        frame.rowH = 24;
        frame.listY = frame.layoutListNote(this.fontRendererObj, L10n.tr("gtnhclienttweaks.migration.disks.readOnly"),
            frame.listY, frame.innerW);
        for (Path root : diskOptions) {
            boolean selected = selectedDisks.contains(root);
            list.rows.add(new Row(root.toString(), "",
                selected ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY, () -> {
                    if (!selectedDisks.remove(root)) selectedDisks.add(root);
                    refresh();
                }).mark(selected, false));
        }
        frame.backWidth = frame.nextWidth = Math.min(94, (frame.innerW - 12) / 3);
        button(14, frame.left + (frame.innerW - frame.backWidth) / 2, frame.footerY, frame.backWidth,
            L10n.tr(selectedDisks.size() == diskOptions.size()
                ? "gtnhclienttweaks.migration.preset.clear" : "gtnhclienttweaks.migration.preset.selectAll"), !activity.busy());
        frame.backLabel = L10n.tr("gtnhclienttweaks.migration.btn.cancel");
        frame.next = L10n.tr("gtnhclienttweaks.migration.btn.startDiskScan");
    }

    private String importHint() {
        String from = selectSourceLabel(), to = currentClientLabel();
        String key = "gtnhclienttweaks.migration.select.importHint";
        int room = frame.panelRight - frame.panelLeft - 16 - this.fontRendererObj.getStringWidth(L10n.tr(key, "", ""));
        int left = this.fontRendererObj.getStringWidth(from), right = this.fontRendererObj.getStringWidth(to);
        if (left + right <= room) return L10n.tr(key, from, to);
        int share = Math.min(left, Math.max(room / 2, room - right));
        return L10n.tr(key, UiChrome.shortenFileName(this.fontRendererObj, from, share),
            UiChrome.shortenFileName(this.fontRendererObj, to, room - share));
    }

    private void selectPage() {
        title = L10n.tr(exporting()
            ? "gtnhclienttweaks.migration.select.exportTitle"
            : "gtnhclienttweaks.migration.select.importTitle");
        hint = exporting()
            ? L10n.tr("gtnhclienttweaks.migration.select.exportHint", currentClientLabel())
            : importHint();
        boolean editing = list.fullDetail && !frame.useSidePanel;
        refreshSelectionStats();
        if (legacyTotal() > 0) frame.listEnd -= 13;
        layoutCountFooter(selectionStats);
        List<Row> roots = new ArrayList<>();
        MigrationSelection session = choices;
        Runnable refreshSelection = () -> { if (currentSelection(session)) refresh(); };
        SelectionTree.render(session, roots, exporting(), reviewed.coverage,
            refreshSelection, it -> {
                if (currentSelection(session) && session.pendingRisk() == it) go(MigrationPage.WARNING);
            });
        modRows.select(roots, exporting(), refreshSelection);
        selection.bind(list, roots);
        if (!editing) {
            String controls = L10n.tr("gtnhclienttweaks.migration.select.controls");
            String guided = hint + "  |  " + controls;
            boolean combined = this.fontRendererObj.getStringWidth(guided) <= frame.panelRight - frame.panelLeft - 16;
            if (combined) hint = guided;
            presetBar(frame.listY, frame.innerW);
            frame.next = L10n.tr("gtnhclienttweaks.migration.btn.next");
            frame.listY += 24;
            if (!combined) {
                int afterNote = frame.layoutListNote(this.fontRendererObj, controls, frame.listY, frame.innerW);
                if (afterNote + frame.rowH <= frame.listEnd) frame.listY = afterNote;
                else frame.listNoteLines.clear();
            }
        } else frame.listY += 24;
    }

    private void warningPage() {
        title = L10n.tr("gtnhclienttweaks.migration.warning.title");
        MigrationItem detail = Objects.requireNonNull(choices.pendingRisk(), "No pending selection risk");
        hint = detail.category.tag();
        DetailRenderer.DetailCard warnCard = PageCards.warning(detail, exporting());
        frame.pageCards.add(warnCard);
        int warnFooterY = frame.compact(this.fontRendererObj, list);
        button(0, frame.left, warnFooterY, 76, L10n.tr("gtnhclienttweaks.migration.btn.cancel"), !activity.busy());
        confirmBtn = button(3, frame.right - frame.nextWidth, warnFooterY, frame.nextWidth,
            L10n.tr("gtnhclienttweaks.migration.btn.confirmPick"), !activity.busy());
    }

    private void reviewPage() {
        title = L10n.tr(exporting()
            ? "gtnhclienttweaks.migration.review.exportTitle"
            : "gtnhclienttweaks.migration.review.importTitle");
        hint = L10n.tr(exporting()
            ? "gtnhclienttweaks.migration.review.exportHint"
            : "gtnhclienttweaks.migration.review.importHint");
        list.interaction = ItemList.Interaction.REVIEW;
        boolean reading = list.fullDetail && !frame.useSidePanel;
        MigrationPlan current = Objects.requireNonNull(plan, "Review must begin with a frozen plan");
        frame.next = L10n.tr(exporting()
            ? "gtnhclienttweaks.migration.btn.confirmExport"
            : "gtnhclienttweaks.migration.btn.confirmImport");
        if (!exporting()) {
            frame.layoutImportReviewFooter(this.fontRendererObj, reading, reviewed.requiresClosedSource(current),
                reviewed.requiresModRisk(current), legacyTotal() > 0, reading ? reviewStats.counts.label(false) : "");
        } else {
            if (legacyTotal() > 0) frame.listEnd -= 13;
            if (reading || pendingConfirmation() == null) layoutCountFooter(reviewStats);
        }
        if (exporting()) {
            if (!reading) {
                button(31, frame.actionRight - 8 - ExportForm.PICK_WIDTH, frame.cardTop + 7, ExportForm.PICK_WIDTH,
                    L10n.tr(exportForm.destination == null ? "gtnhclienttweaks.migration.btn.chooseLoc"
                        : "gtnhclienttweaks.migration.btn.changeLoc"), !activity.busy());
                frame.listY = exportForm.layoutReview(this.fontRendererObj, frame.left, frame.actionRight, frame.cardTop,
                    frame.listEnd - 30);
            }
            Row destination = new Row(L10n.tr("gtnhclienttweaks.migration.review.locLabel"),
                L10n.tr("gtnhclienttweaks.migration.review.destinationHint"), UiChrome.TEXT_PRIMARY, null);
            destination.inspectKey = "review:destination";
            destination.detailCard = exportForm.destinationDetail();
            list.rows.add(destination);
        } else if (!reading) {
            DetailRenderer.DetailCard paths = importPaths(reviewed.source, gameDir(),
                selectSourceLabel(), currentClientLabel());
            paths.scrollY = importPathScroll;
            frame.layoutImportPaths(this.fontRendererObj, paths);
        }
        // The review plan and its display copy exist only within the review lifecycle.
        List<Row> roots = new ArrayList<>(list.rows);
        List<Row> modNotices = new ArrayList<>();
        modRows.review(modNotices, exporting(), current);
        list.rows.clear();
        if (exporting()) roots.addAll(modNotices);
        new ReviewRows(roots).render(reviewed.items, reviewItems, current, exporting(), reviewStats.counts);
        if (!exporting()) roots.addAll(Math.min(1, roots.size()), modNotices);
        reviewView.bind(list, roots);
    }

    /** Route only actual marks to the frozen permission plan. */
    private boolean clickReviewConsent(int x, int y, int button) {
        if (button != 0 || frame.reviewFooter == null || activity.busy() || list.fullDetail) return false;
        for (ReviewFooter.Consent c : frame.reviewFooter.consents) if (c.hit(x, y)) {
            toggleConfirmation(plan, c.source);
            return true;
        }
        return false;
    }

    private void backupsPage() {
        list.interaction = ItemList.Interaction.ENTRY;
        title = L10n.tr("gtnhclienttweaks.migration.backups.title");
        hint = L10n.tr(prioritizeBackups ? "gtnhclienttweaks.migration.backups.hintAttention"
            : "gtnhclienttweaks.migration.backups.hint");
        if (!backups.isEmpty()) frame.rowH = 42;
        for (Path p : backups) {
            BackupCatalog.BackupInfo info = backupInfo(p);
            Row r = PageCards.backupRow(p, info, () -> {
                backupOffset = list.offset;
                backup = p;
                go(MigrationPage.RESTORE);
            });
            if (info.notice != null && info.notice.fingerprint != null) {
                String prefix = "gtnhclienttweaks.migration.recoveryNotice.";
                if (acknowledgedRecords != null && acknowledgedRecords.acknowledged(p, info.notice))
                    r.detailCard.addText(L10n.tr(prefix + "acknowledged"), UiChrome.TEXT_SUB);
                else r.detailCard.addLink("", L10n.tr(prefix + "acknowledge"), UiChrome.ACCENT_BLUE,
                    () -> acknowledgeBackup(p, info.notice));
            }
            list.rows.add(r);
        }
        if (list.rows.isEmpty()) info(L10n.tr("gtnhclienttweaks.migration.backups.emptyTitle"),
            L10n.tr("gtnhclienttweaks.migration.backups.emptyDesc"));
        if (!list.fullDetail || frame.useSidePanel)
            button(30, frame.actionRight - 96, frame.footerY, 96, L10n.tr("gtnhclienttweaks.migration.btn.openBackups"), !activity.busy());
    }

    private void acknowledgeBackup(Path selected, BackupCatalog.NoticeSnapshot snapshot) {
        if (page != MigrationPage.BACKUPS || activity.busy() || this.mc.theWorld != null
                || list.inspectedRow == null || !selected.toString().equals(list.inspectedRow.inspectKey)) return;
        Path game = gameDir();
        String label = L10n.tr("gtnhclienttweaks.migration.recoveryNotice.savingAck");
        worker(label, listener -> {
            final RecoveryNoticeState state;
            try {
                state = RecoveryNoticeState.acknowledge(game, selected, snapshot);
            } catch (java.io.IOException | SecurityException failure) {
                String changed = L10n.tr("gtnhclienttweaks.migration.recoveryNotice.ackChanged");
                if (changed.equals(failure.getMessage())) throw failure;
                throw new java.io.IOException(L10n.tr("gtnhclienttweaks.migration.recoveryNotice.ackFailed"), failure);
            }
            return () -> {
                acknowledgedRecords = state;
                refresh();
            };
        });
    }

    private void restorePage() {
        title = L10n.tr("gtnhclienttweaks.migration.restore.title");
        hint = L10n.tr("gtnhclienttweaks.migration.restore.hint", stamp(backup), currentClientLabel());
        BackupCatalog.BackupInfo restoreInfo = backupInfo(backup);
        PageCards.restore(frame.pageCards, backup, restoreInfo);
        int restoreFooterY = frame.compact(this.fontRendererObj, list);
        button(0, frame.left, restoreFooterY, 76, frame.backLabel, !activity.busy());
        confirmBtn = button(3, frame.right - frame.nextWidth, restoreFooterY, frame.nextWidth,
            L10n.tr("gtnhclienttweaks.migration.btn.confirmRestore"), !activity.busy() && !restoreInfo.invalid);
    }

    private void donePage() {
        title = result;
        boolean restart = !exporting() && (task == Task.RESTORE ? restoreUndoDir != null : resultDir != null);
        hint = L10n.tr(exporting() ? "gtnhclienttweaks.migration.done.exportHint"
            : restart ? "gtnhclienttweaks.migration.done.importHint"
            : "gtnhclienttweaks.migration.done.noRestartHint");
        DetailRenderer.DetailCard doneCard = PageCards.done(exporting(), exportForm, importHadWarnings, notes, resultDir,
            task == Task.RESTORE ? restoreSourceDir : null, task == Task.RESTORE ? restoreUndoDir : null);
        frame.pageCards.add(doneCard);
        int doneFooterY = frame.compact(this.fontRendererObj, list);
        button(0, frame.left, doneFooterY, 76, frame.backLabel, true);
        if (resultDir != null) {
            button(30, frame.right - 84 - 6 - 96, doneFooterY, 96,
                L10n.tr("gtnhclienttweaks.migration.btn.openResultDir"), true);
        }
        if (!restart) {
            button(33, frame.right - 84, doneFooterY, 84, L10n.tr("gtnhclienttweaks.migration.btn.home"), true);
        } else {
            button(32, frame.right - 84, doneFooterY, 84, L10n.tr("gtnhclienttweaks.migration.btn.quitGame"), true);
        }
    }

    private BackupCatalog.BackupInfo backupInfo(Path p) {
        BackupCatalog.BackupInfo cached = backupInfos.get(p);
        return cached != null ? cached : BackupCatalog.inspect(p);
    }

    private String pendingConfirmation() {
        MigrationPlan.PendingConfirmation pending = reviewed.pendingConfirmation(plan);
        if (pending == MigrationPlan.PendingConfirmation.SOURCE_CLOSED) return "gtnhclienttweaks.migration.status.closeSource";
        if (pending == MigrationPlan.PendingConfirmation.MOD_RISK) return "gtnhclienttweaks.migration.status.modRisk";
        return null;
    }

    private void presetBar(int y, int width) {
        int[] ids = {20, 24, 23, 22, 21};
        String[] keys = {"recommended", "worlds", "all", "none", "collapseAll"};
        boolean[] enabled = {recommendAvailable, worldsAvailable, ordinaryAvailable,
            selectionStats.count > 0 || modRows.include, selection.hasExpanded()};
        int gap = 4;
        int available = width - (keys.length - 1) * gap;
        int[] widths = new int[keys.length];
        int spare = available, widest = 0;
        for (int i = 0; i < keys.length; i++) {
            keys[i] = L10n.tr("gtnhclienttweaks.migration.preset." + keys[i]);
            widths[i] = this.fontRendererObj.getStringWidth(keys[i]) + 6;
            widest = Math.max(widest, widths[i]);
            spare -= widths[i];
        }
        // Prefer equal widths. Reserve more space for longer translations when necessary.
        int x = frame.left;
        for (int i = 0; i < keys.length; i++) {
            int w = available * (i + 1) / keys.length - available * i / keys.length;
            if (widest > available / keys.length) {
                w = widths[i] + spare * (i + 1) / keys.length - spare * i / keys.length;
            }
            button(ids[i], x, y, w, keys[i], !activity.busy() && enabled[i]);
            x += w + gap;
        }
    }

    private void preset(MigrationPlan.Preset preset) {
        if (preset != MigrationPlan.Preset.ALL) modRows.include = false;
        choices.apply(preset);
        refresh();
    }

    private void refresh() {
        // Repaint the current page without triggering a navigation transition or replacing its business state.
        error = "";
        initGui();
    }

    private void closeListDetail() {
        list.fullDetail = false;
        if (page != MigrationPage.SELECT) list.offset = readingOffset;
        initGui();
    }

    private void back() {
        if (activity.busy()) return;
        if (readingError || readingLegacy) {
            boolean wasLegacy = readingLegacy;
            readingError = readingLegacy = false;
            list.offset = errorOffset;
            initGui();
            if (wasLegacy && list.inspectedRow != null && list.inspectedRow.detailCard != null)
                list.inspectedRow.detailCard.scrollY = legacyDetailScroll;
            return;
        }
        if (list.fullDetail && !frame.useSidePanel) {
            closeListDetail();
            return;
        }
        switch (page) {
            case HOME:
            case DONE:
                this.mc.displayGuiScreen(parent);
                break;
            case SELECT:
                if (exporting()) go(MigrationPage.HOME);
                else go(MigrationPage.SOURCE, sourceOffset);
                break;
            case DISKS:
                returnToSources();
                break;
            case WARNING:
                choices.cancelPendingRisk();
                go(MigrationPage.SELECT);
                break;
            case REVIEW:
                go(MigrationPage.SELECT);
                break;
            case RESTORE:
                go(MigrationPage.BACKUPS, backupOffset);
                break;
            default:
                go(MigrationPage.HOME);
        }
    }

    private void worker(String label, BackgroundJob.Work work) {
        worker(label, label, false, true, work);
    }

    private void worker(String taskTitle, String initialProgress, boolean cancellable, boolean immediate, BackgroundJob.Work work) {
        if (activity.busy() || screenClosed) return;
        BackgroundJob job = new BackgroundJob(initialProgress, work, failure -> {
            if (browser.scanning()) browser.failed();
            refresh();
            String message = failure.getMessage();
            if (message == null || message.trim().isEmpty()) message = failure.getClass().getSimpleName();
            error = L10n.tr(failure instanceof MigrationPreview.PreflightFailure
                ? "gtnhclienttweaks.migration.worker.preflightFailed"
                : "gtnhclienttweaks.migration.worker.failed", message);
        });
        activity.attach(job, taskTitle, cancellable, immediate);
        refresh();
        job.start();
    }

    private void cancelBusy() {
        stopBusy(false);
    }

    @Override
    public void onGuiClosed() {
        screenClosed = true;
        if (activity.cancellable()) {
            stopBusy(true);
        } else {
            // A committed import/export must finish; its completion must not touch a closed screen.
            activity.detach();
        }
        super.onGuiClosed();
    }

    private void stopBusy(boolean closing) {
        if (!activity.busy() || !activity.cancellable()) return;
        if (browser.scanning()) browser.stop(gameDir(), closing);
        activity.detach();
        if (!closing) refresh();
    }

    private void drawBusyStatus(int x, int y, int width) {
        activity.draw(this.fontRendererObj, x, y, width, browser.scanning(),
            page == MigrationPage.HOME && task == Task.INSTANCE);
    }

    @Override
    public void updateScreen() {
        if (screenClosed) return;
        if (pendingRecoveryOpen) {
            pendingRecoveryOpen = false;
            if (this.mc.theWorld == null) start(Task.RESTORE, true);
        }
        if (page == MigrationPage.SELECT && !activity.busy()) selection.tick(list);
        if (page == MigrationPage.REVIEW && !activity.busy()) {
            int previous = list.offset;
            boolean wasDetail = list.fullDetail;
            reviewView.tick(list);
            if (!wasDetail && list.fullDetail) readingOffset = previous;
        }
        if (browser.tick() && page == MigrationPage.SOURCE) refresh();
        activity.tick();
    }

    private void start(Task action) { start(action, false); }

    private void start(Task action, boolean prioritize) {
        task = action;
        if (page != MigrationPage.SOURCE) input = "";
        Path game = gameDir();
        if (exporting()) { scan(game); return; }
        if (task == Task.RESTORE) {
            String findingBackups = L10n.tr("gtnhclienttweaks.migration.worker.findingBackups");
            worker(findingBackups, findingBackups, true, false, listener -> {
                List<Path> found = BackupCatalog.list(game);
                RecoveryNoticeState known = RecoveryNoticeState.read(game);
                Map<Path, BackupCatalog.BackupInfo> infoMap = new LinkedHashMap<>();
                int idx = 0;
                for (Path p : found) {
                    MigrationProgress.checkCancelled();
                    idx++;
                    listener.onProgress(findingBackups, idx, found.size());
                    infoMap.put(p, BackupCatalog.inspect(p));
                }
                if (prioritize) found.sort(Comparator.comparingInt(p -> PageCards.backupAttentionRank(infoMap.get(p))));
                return () -> {
                    backups = found;
                    backupInfos = infoMap;
                    acknowledgedRecords = known;
                    prioritizeBackups = prioritize;
                    go(MigrationPage.BACKUPS);
                };
            });
            return;
        }
        final boolean wantZips = task == Task.ZIP;
        String findTitle = L10n.tr(wantZips
            ? "gtnhclienttweaks.migration.worker.findingZips"
            : "gtnhclienttweaks.migration.worker.recheckingClients");
        worker(findTitle, findTitle, true, false, listener -> {
            InstanceDiscovery.Result instances = wantZips ? null : InstanceDiscovery.quick(game);
            List<DiscoveredSource> found = wantZips
                ? MigrationEngine.discoverSources(game, false, true, listener) : instances.sources;
            return () -> {
                browser.replace(found, instances);
                go(MigrationPage.SOURCE, page == MigrationPage.SOURCE ? list.offset : 0);
            };
        });
    }

    private void scan(Path path) {
        scan(path, "");
    }

    private boolean canChooseDuringScan() {
        return page == MigrationPage.SOURCE && task == Task.INSTANCE && browser.scanning() && activity.cancellable();
    }

    private void chooseFoundInstance(Path path, String label) {
        if (activity.busy()) {
            if (!canChooseDuringScan()) return;
            stopBusy(false); // seal accepted rows before detaching the old worker
        }
        scan(path, label);
    }

    private void scan(Path path, String targetLabel) {
        if (activity.busy() || screenClosed) return;
        Path game = gameDir();
        String uuid = playerUuid();
        final String targetVersion = currentPackVersion;
        final Task scanTask = task;
        String scanTitle;
        if (exporting()) {
            scanTitle = L10n.tr("gtnhclienttweaks.migration.worker.scanningCurrent");
        } else {
            String label = targetLabel == null || targetLabel.isEmpty()
                ? (path.getFileName() != null ? path.getFileName().toString() : path.toString())
                : targetLabel;
            scanTitle = L10n.tr("gtnhclienttweaks.migration.worker.scanningTarget", label);
        }
        worker(scanTitle, L10n.tr("gtnhclienttweaks.migration.worker.scanning"), true, false, listener -> {
            MigrationPreview preview = MigrationPreview.read(scanTask.mode(), path, game, uuid, targetVersion, listener);
            return () -> {
                sourceOffset = list.offset;
                bindPreview(preview);
            };
        });
    }

    private Path enteredPath() {
        String text = input.trim().replaceAll("^\"|\"$", "");
        if (text.isEmpty()) { error = L10n.tr("gtnhclienttweaks.migration.err.emptyPath"); return null; }
        try { return Paths.get(text).toAbsolutePath().normalize(); }
        catch (InvalidPathException e) { error = L10n.tr("gtnhclienttweaks.migration.err.invalidPath"); return null; }
    }

    private void confirm() {
        if (readingError || readingLegacy || list.fullDetail) return;
        if (page == MigrationPage.REVIEW && pendingConfirmation() != null) return;
        final MigrationPlan execution = plan;
        Path game = gameDir();
        String uuid = playerUuid();
        if (page == MigrationPage.RESTORE) {
            if (backupInfo(backup).invalid) return;
            Path restoreFrom = backup;
            String restoring = L10n.tr("gtnhclienttweaks.migration.worker.restoring");
            worker(restoring, listener -> {
                BackupRestore.RestoreResult restored = BackupRestore.restoreResult(game, restoreFrom, listener);
                return () -> {
                    result = L10n.tr("gtnhclienttweaks.migration.done.restoredTitle");
                    restoreSourceDir = restoreFrom;
                    restoreUndoDir = restored.undoBackup;
                    resultDir = restoreUndoDir != null ? restoreUndoDir : restoreSourceDir;
                    importHadWarnings = false;
                    notes = Collections.singletonList(restored.summary);
                    go(MigrationPage.DONE);
                };
            });
            return;
        }
        final Path targetZip = exporting()
            ? exportForm.resolveDestination(msg -> error = msg) : null;
        if (exporting() && targetZip == null) return;
        final boolean overwrite = exporting() && targetZip.equals(exportForm.approvedOverwrite);
        final String windowTitle = exporting() ? currentWindowTitle() : "";
        final String noteText = exporting() ? SourceInfo.normalizeNote(exportForm.exportNote) : "";
        String runTitle = L10n.tr(exporting()
            ? "gtnhclienttweaks.migration.worker.exporting"
            : "gtnhclienttweaks.migration.worker.importing");
        MigrationPreview preview = reviewed;
        String instanceName = instance;
        String targetVersion = currentPackVersion;
        worker(runTitle, listener -> {
            // Real destination checks may block on external disks. Do them in the existing
            // export worker, with ArchiveWriter still checking again at actual publication.
            final String packVer;
            if (targetZip != null) {
                String issue = ExportDestination.validatePicked(targetZip, overwrite ? targetZip : null);
                if (issue != null) throw new java.io.IOException(issue);
                packVer = SourceInfo.detectModpackVersion(game, windowTitle);
            } else packVer = "";
            MigrationReport report = targetZip == null
                ? preview.importInto(game, uuid, targetVersion, execution, listener)
                : preview.exportTo(game, targetZip, overwrite, instanceName, packVer, noteText, execution, listener);
            long doneBytes = targetZip == null ? 0L : ExportDestination.size(targetZip);
            return () -> {
                String titleKey = exporting() ? "gtnhclienttweaks.migration.done.exportTitle"
                    : !report.warnings.isEmpty() ? "gtnhclienttweaks.migration.done.importWarnTitle"
                    : report.filesWritten == 0 ? "gtnhclienttweaks.migration.done.noChangeTitle"
                    : "gtnhclienttweaks.migration.done.importTitle";
                result = L10n.tr(titleKey, report.filesWritten);
                notes = new ArrayList<>();
                if (exporting()) {
                    resultDir = targetZip.getParent();
                    exportForm.recordDone(targetZip, doneBytes, packVer, instance, noteText, execution.selection());
                    importHadWarnings = false;
                } else {
                    resultDir = report.backupDir;
                    importHadWarnings = !report.warnings.isEmpty();
                    notes.add(report.toSummaryText());
                    notes.addAll(report.importedWorlds);
                    notes.addAll(report.warnings);
                }
                go(MigrationPage.DONE);
            };
        });
    }

    @Override
    protected void onButton(GuiButton b) {
        if (activity.busy()) {
            if (b == activity.cancelBusyBtn && b.enabled) cancelBusy();
            else if (b.id == 0 && page == MigrationPage.SOURCE && browser.scanning() && list.fullDetail)
                closeListDetail();
            return;
        }
        if (this.mc.theWorld != null) { this.mc.displayGuiScreen(parent); return; }
        if (b instanceof HomePage.Action) {
            start(((HomePage.Action) b).task);
            return;
        }
        int id = b.id;
        if ((readingError || readingLegacy) && id != 0) return;
        switch (id) {
            case 0: back(); break;
            case 3:
                if (page == MigrationPage.DISKS) {
                    startSelectedDisks();
                } else if (page == MigrationPage.SELECT) {
                    beginReview();
                } else if (page == MigrationPage.WARNING) {
                    choices.acceptPendingRisk();
                    back();
                } else {
                    confirm();
                }
                break;
            case 10:
                Path path = enteredPath();
                if (path != null) scan(path);
                break;
            case 11: start(task); break;
            case 12:
                pickSource();
                break;
            case 13:
                if (page == MigrationPage.SOURCE && task == Task.INSTANCE) openDiskPicker();
                break;
            case 14:
                if (page == MigrationPage.DISKS) {
                    if (selectedDisks.size() == diskOptions.size()) selectedDisks.clear();
                    else selectedDisks.addAll(diskOptions);
                    refresh();
                }
                break;
            case 20: preset(MigrationPlan.Preset.RECOMMENDED); break;
            case 21: selection.collapseAll(list); break;
            case 22: preset(MigrationPlan.Preset.CLEAR); break;
            case 24: preset(MigrationPlan.Preset.WORLDS); break;
            case 23: preset(MigrationPlan.Preset.ALL); break;
            case 31: pickExportDestination(); break;
            case 32: this.mc.shutdown(); break;
            case 33: go(MigrationPage.HOME); break;
            case 30:
                Path dir = page == MigrationPage.BACKUPS ? ClientTweaksPaths.backups(gameDir()) : resultDir;
                if (!DesktopActions.openDirectory(dir)) error = dir.toString();
                break;
        }
    }

    // Some input hooks consume individual events. Use the accumulated delta only
    // when no wheel event was delivered during this input pass.
    @Override
    public void handleInput() {
        int accumulated = Mouse.getDWheel();
        wheelHandled = false;
        super.handleInput();
        if (!wheelHandled) wheel(accumulated, Mouse.getX(), Mouse.getY());
    }

    @Override
    public void handleMouseInput() {
        int delta = Mouse.getEventDWheel();
        super.handleMouseInput();
        if (delta != 0) {
            wheelHandled = true;
            wheel(delta, Mouse.getEventX(), Mouse.getEventY());
        }
    }

    private void wheel(int delta, int nativeX, int nativeY) {
        if (delta == 0) return;
        cancelTreeClick();
        int dw = this.mc.displayWidth, dh = this.mc.displayHeight;
        if (dw <= 0 || dh <= 0 || nativeX < 0 || nativeY < 0 || nativeX >= dw || nativeY >= dh) return;
        int x = nativeX * this.width / dw;
        int y = this.height - nativeY * this.height / dh - 1;
        if (canBrowseRows() && !frame.wheel(delta, x, y)) list.wheel(delta, x, y, true);
    }

    private boolean canBrowseRows() { return !activity.busy() || browser.scanning(); }

    protected void mouseClickMove(int x, int y, int button, long held) {
        if (!frame.drag(y, button) && !list.mouseDrag(y, button)) super.mouseClickMove(x, y, button, held);
    }

    protected void mouseMovedOrUp(int x, int y, int button) {
        frame.release();
        list.mouseReleased();
        super.mouseMovedOrUp(x, y, button);
    }

    protected void mouseClicked(int x, int y, int button) {
        if (!activity.busy() && button == 0 && legacyActionHit(x, y)) {
            readingLegacy = true;
            errorOffset = list.offset;
            legacyDetailScroll = list.inspectedRow == null || list.inspectedRow.detailCard == null
                ? 0 : list.inspectedRow.detailCard.scrollY;
            initGui();
            return;
        }
        if (!activity.busy() && button == 0 && errorActionHit(x, y)) {
            readingError = true;
            errorOffset = list.offset;
            initGui();
            return;
        }
        if (canBrowseRows() && frame.press(x, y, button)) { cancelTreeClick(); return; }
        if (list.handleScrollbarClick(x, y, button, canBrowseRows())) { cancelTreeClick(); return; }
        if (activity.busy()) {
            cancelTreeClick();
            boolean reading = list.fullDetail;
            int priorOffset = list.offset;
            if (browser.scanning() && list.handleRowClick(x, y, button, canChooseDuringScan())) {
                if (!reading && list.fullDetail) {
                    readingOffset = priorOffset;
                    initGui();
                }
                return;
            }
            if (activity.cancellable()) super.mouseClicked(x, y, button); // onButton allows only the existing Stop/Cancel control.
            return;
        }
        if (field != null) field.mouseClicked(x, y, button);
        if (page == MigrationPage.REVIEW && exporting() && !list.fullDetail && !readingError && !readingLegacy
                && exportForm.mouseClicked(x, y, button, frame.left, frame.actionRight, frame.cardTop, this::pickExportDestination)) {
            cancelTreeClick();
            return;
        }
        if (readingError || readingLegacy) { super.mouseClicked(x, y, button); return; }
        if (clickReviewConsent(x, y, button)) { cancelTreeClick(); return; }
        boolean editing = list.fullDetail;
        int priorOffset = list.offset;
        if (list.handleRowClick(x, y, button)) {
            if (!editing && list.fullDetail) {
                readingOffset = priorOffset;
                initGui();
            }
            return;
        }
        cancelTreeClick();
        super.mouseClicked(x, y, button);
    }

    protected void keyTyped(char key, int code) {
        cancelTreeClick();
        if (activity.busy()) {
            if (code == 1 && browser.scanning() && list.fullDetail) closeListDetail();
            else if (code == 1 && activity.cancellable()) cancelBusy();
            else if (browser.scanning()) list.scrollKey(code);
            return;
        }
        if (code == 1) { back(); return; }
        if (readingError || readingLegacy) {
            if (code == 200 || code == 201) frame.pageCards.get(0).scroll(1);
            if (code == 208 || code == 209) frame.pageCards.get(0).scroll(-1);
            return;
        }
        if (exportForm.keyTyped(key, code, activity.busy(), confirmBtn, () -> error = "")) {
            for (Row row : list.rows) if ("review:destination".equals(row.inspectKey))
                row.detailCard = exportForm.destinationDetail();
            return;
        }
        if (field != null && field.isFocused()) {
            field.textboxKeyTyped(key, code);
            input = field.getText();
            if (loadBtn != null) loadBtn.enabled = !activity.busy() && !input.trim().isEmpty();
            if (page == MigrationPage.SOURCE && (code == 28 || code == 156)) {
                Path path = enteredPath();
                if (path != null) scan(path);
            }
            return;
        }
        list.scrollKey(code);
    }

    private static String currentWindowTitle() {
        try {
            Class<?> display = Class.forName("org.lwjgl.opengl.Display");
            Object winTitle = display.getMethod("getTitle").invoke(null);
            return winTitle != null ? winTitle.toString() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public void drawScreen(int mx, int my, float dt) {
        drawDefaultBackground();
        if (home != null) {
            home.draw(this.fontRendererObj, currentClientLabel(), "");
            if (!activity.busy() && !currentError().isEmpty()) drawErrorStatus(home.left, home.statusY, home.left + UiChrome.ENTRY_WIDTH);
            if (activity.busy()) drawBusyStatus(home.left, home.statusY, UiChrome.ENTRY_WIDTH);
            super.drawScreen(mx, my, dt);
            return;
        }
        UiChrome.drawHeader(this.fontRendererObj, frame.panelLeft, frame.panelTop, frame.panelRight, title, hint);
        frame.drawCards(this.fontRendererObj, mx, my);
        if (frame.compactLayout) {
            int statusY = Math.min(this.height - 10, frame.panelBottom + 4);
            if (activity.busy()) {
                drawBusyStatus(frame.left, statusY, frame.right - frame.left);
            } else if (!readingError && !readingLegacy && !currentError().isEmpty()) {
                drawErrorStatus(frame.left, statusY, frame.right);
            }
            super.drawScreen(mx, my, dt);
            return;
        }

        if (page == MigrationPage.REVIEW && exporting() && !list.fullDetail) {
            exportForm.drawReview(this.fontRendererObj, frame.left, frame.actionRight, frame.cardTop);
        }

        frame.drawListNote(this.fontRendererObj);
        list.draw(this.fontRendererObj, mx, my, canBrowseRows(), page == MigrationPage.REVIEW);

        if (field != null) {
            field.drawTextBox();
            if (input.isEmpty() && !field.isFocused()) {
                String ph = "";
                if (page == MigrationPage.SOURCE) {
                    ph = L10n.tr(task == Task.ZIP
                        ? "gtnhclienttweaks.migration.source.zipPlaceholder"
                        : "gtnhclienttweaks.migration.source.dirPlaceholder");
                }
                if (!ph.isEmpty()) {
                    int phW = Math.max(12, fieldW - 8);
                    UiChrome.drawTrimmed(this.fontRendererObj, UiChrome.ellipsis(this.fontRendererObj, ph, phW),
                        fieldX + 4, fieldY + 4, phW, 0x6e6e6e);
                }
            }
        }

        if (frame.reviewFooter != null) {
            frame.reviewFooter.draw(this.fontRendererObj, mx, my, list.rangeText(), plan, activity,
                legacyTotal() > 0 ? legacyStatus(legacySelected(), legacyTotal()) : "", currentError());
        } else drawListFooter();
        super.drawScreen(mx, my, dt);
        if (page == MigrationPage.SELECT && ordinaryExclusions && !activity.busy()) {
            // A disabled regular-all button can still explain why optional choices are not automatic.
            for (Object obj : this.buttonList) {
                GuiButton b = (GuiButton) obj;
                if (b.id != 23 || !b.visible || mx < b.xPosition
                        || mx >= b.xPosition + b.width || my < b.yPosition
                        || my >= b.yPosition + b.height) continue;
                int width = Math.min(196, this.width - 32);
                String hint = L10n.tr("gtnhclienttweaks.migration.select.allRegularHint");
                List<String> lines = new ArrayList<>();
                for (String line : UiChrome.wrapText(this.fontRendererObj, hint, width))
                    if (this.fontRendererObj.getStringWidth(line) <= width) lines.add(line);
                    else lines.addAll(UiChrome.wrapPath(this.fontRendererObj, line, width));
                func_146283_a(lines, mx, my);
                return;
            }
        }
        if (page == MigrationPage.SELECT && (list.useSidePanel || list.fullDetail) && list.inspectedRow != null) {
            String key = list.inspectedRow.detailCard.hoveredKey;
            if (!key.isEmpty()) func_146283_a(UiChrome.wrapText(this.fontRendererObj, key, this.width / 2 - 24), mx, my);
        }
    }

    private void layoutCountFooter(FooterStats totals) {
        if (totals == null || (page == MigrationPage.SELECT && totals.count == 0)) return;
        int width = frame.actionRight - frame.left;
        List<String> lines = new ArrayList<>();
        for (String line : UiChrome.wrapText(this.fontRendererObj, totals.counts.label(false), width)) {
            if (this.fontRendererObj.getStringWidth(line) <= width) lines.add(line);
            else lines.addAll(UiChrome.wrapPath(this.fontRendererObj, line, width));
        }
        countFooterLines = lines;
        frame.listEnd -= countFooterExtra();
    }

    private int countFooterExtra() { return Math.max(0, countFooterLines.size() - 1) * 10; }

    private void drawListFooter() {
        int statusRight = list.useSidePanel ? list.detailRight : frame.right;
        boolean oldClientSources = page == MigrationPage.SOURCE && task == Task.INSTANCE && !list.fullDetail;
        int statusY = statusY();
        if (!activity.busy() && legacyTotal() > 0) drawLegacyStatus(statusY - countFooterExtra() - 12, statusRight);
        if (!activity.busy() && !currentError().isEmpty()) {
            drawErrorStatus(frame.left, statusY, statusRight);
            return;
        }
        if (activity.busy()) {
            drawBusyStatus(frame.left, statusY, frame.right - frame.left);
        } else {
            String status = oldClientSources ? browser.diskSearchNotice : "";
            int selected = 0;
            if (page == MigrationPage.SELECT || (page == MigrationPage.REVIEW && !countFooterLines.isEmpty())) {
                FooterStats totals = page == MigrationPage.SELECT ? selectionStats : reviewStats;
                selected = totals.count;
                status = totals.counts.label(false);
            }
            // Narrow full-page reading hides the consent controls. Show the frozen totals
            // until the player returns to the actual confirmation screen, not a hidden-box instruction.
            String pending = page == MigrationPage.REVIEW && !(list.fullDetail && !frame.useSidePanel)
                ? pendingConfirmation() : null;
            if (pending != null) status = L10n.tr(pending);
            if (page == MigrationPage.SELECT && selected == 0)
                status = L10n.tr(reviewed.items.isEmpty() ? "gtnhclienttweaks.migration.status.noChanges"
                    : "gtnhclienttweaks.migration.status.choose");
            if ((page == MigrationPage.SELECT || page == MigrationPage.REVIEW) && pending == null && !countFooterLines.isEmpty()) {
                int firstY = statusY - countFooterExtra();
                for (int i = 0; i < countFooterLines.size(); i++)
                    UiChrome.drawTrimmed(this.fontRendererObj, countFooterLines.get(i), frame.left, firstY + i * 10,
                        statusRight - frame.left, UiChrome.TEXT_SUB);
                String range = page == MigrationPage.SELECT ? "" : list.rangeText();
                int rangeX = statusRight - this.fontRendererObj.getStringWidth(range);
                if (countFooterLines.size() == 1 && !range.isEmpty()
                        && rangeX >= frame.left + this.fontRendererObj.getStringWidth(countFooterLines.get(0)) + 10)
                    this.fontRendererObj.drawStringWithShadow(range, rangeX, firstY, UiChrome.TEXT_MUTED);
                return;
            }
            String range = page == MigrationPage.SELECT ? "" : list.rangeText();
            boolean onlyRange = status.isEmpty();
            if (onlyRange) status = range;
            int statusColor = onlyRange ? UiChrome.TEXT_MUTED
                : oldClientSources && browser.diskSearchHasResults
                ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GOLD;
            List<String> footerNotes = oldClientSources && error.isEmpty() ? diskFooterLines : Collections.emptyList();
            int primaryY = statusY - footerNotes.size() * 10;
            int rangeX = statusRight - this.fontRendererObj.getStringWidth(range);
            if (!onlyRange && !oldClientSources && !range.isEmpty() && error.isEmpty()
                    && rangeX >= frame.left + this.fontRendererObj.getStringWidth(status) + 10) {
                this.fontRendererObj.drawStringWithShadow(range, rangeX, primaryY, UiChrome.TEXT_MUTED);
            }
            UiChrome.drawTrimmed(this.fontRendererObj, status, frame.left, primaryY, statusRight - frame.left, statusColor);
            for (int i = 0; i < footerNotes.size(); i++) {
                UiChrome.drawTrimmed(this.fontRendererObj, footerNotes.get(i), frame.left, primaryY + (i + 1) * 10,
                    statusRight - frame.left, UiChrome.TEXT_MUTED);
            }
        }
    }

    private int legacyTotal() {
        if (page == MigrationPage.SELECT && selectionStats != null) return selectionStats.legacyTotal;
        if (page == MigrationPage.REVIEW && plan != null) return plan.legacyTotal;
        return 0;
    }

    private int legacySelected() {
        if (page == MigrationPage.SELECT && selectionStats != null) return selectionStats.legacySelected;
        return page == MigrationPage.REVIEW && plan != null ? plan.legacySelected : 0;
    }

    private int legacyActionX(int right) {
        return right - this.fontRendererObj.getStringWidth(L10n.tr("gtnhclienttweaks.migration.legacy.view"));
    }

    private boolean legacyActionHit(int x, int y) {
        if (readingError || readingLegacy || legacyTotal() == 0 || frame.compactLayout) return false;
        if (frame.reviewFooter != null) return frame.reviewFooter.legacyHit(x, y);
        int right = frame.actionRight;
        int top = statusY() - countFooterExtra() - 12;
        return x >= legacyActionX(right) && x < right && y >= top && y < top + 10;
    }

    private void drawLegacyStatus(int y, int right) {
        int action = legacyActionX(right);
        UiChrome.drawTrimmed(this.fontRendererObj, legacyStatus(legacySelected(), legacyTotal()), frame.left,
            y, Math.max(0, action - frame.left - 5), UiChrome.TEXT_PRIMARY);
        this.fontRendererObj.drawStringWithShadow(L10n.tr("gtnhclienttweaks.migration.legacy.view"), action, y, UiChrome.ACCENT_BLUE);
    }

    private String currentError() {
        if (!error.isEmpty()) return error;
        if (page == MigrationPage.REVIEW && exporting()) return exportForm.exportNameError;
        return "";
    }

    private int statusY() {
        if (home != null) return home.statusY;
        if (frame.compactLayout) return Math.min(this.height - 10, frame.panelBottom + 4);
        if (frame.reviewFooter != null) return frame.reviewFooter.feedbackY;
        return frame.panelBottom - (page == MigrationPage.SOURCE && !list.fullDetail ? 73 : 49);
    }

    private int errorRight() { return home != null ? home.left + UiChrome.ENTRY_WIDTH : frame.compactLayout ? frame.right : frame.actionRight; }

    private int errorActionX(int right) {
        return right - this.fontRendererObj.getStringWidth(L10n.tr("gtnhclienttweaks.migration.err.details"));
    }

    private boolean errorActionHit(int x, int y) {
        if (readingError || readingLegacy || currentError().isEmpty()) return false;
        if (frame.reviewFooter != null) return frame.reviewFooter.errorHit(x, y);
        return x >= errorActionX(errorRight()) && x < errorRight() && y >= statusY() && y < statusY() + 10;
    }

    private void drawErrorStatus(int left, int y, int right) {
        int action = errorActionX(right);
        UiChrome.drawTrimmed(this.fontRendererObj, currentError(), left, y, Math.max(0, action - left - 5), UiChrome.ACCENT_RED);
        this.fontRendererObj.drawStringWithShadow(L10n.tr("gtnhclienttweaks.migration.err.details"), action, y, UiChrome.ACCENT_BLUE);
    }

    private void pickExportDestination() {
        String suggested = exportForm.suggestedFileName(gameDir());
        Path initialDir = exportForm.destination != null ? exportForm.destination.getParent() : null;
        worker(L10n.tr("gtnhclienttweaks.migration.worker.pickingSave"), listener -> {
            try {
                Path chosen = DesktopActions.chooseSaveZip(suggested, initialDir);
                Path exact = chosen == null ? null : chosen.toAbsolutePath().normalize();
                Path normalized = exact == null ? null : ExportDestination.fromDialog(exact);
                Path approved = exact == null ? null : ExportDestination.approvedReplacement(exact, normalized);
                String pickedError = normalized == null ? null : ExportDestination.validatePicked(normalized, approved);
                return () -> {
                    if (exact != null) exportForm.applyPicked(exact, approved);
                    refresh();
                    if (pickedError != null) error = pickedError;
                };
            } catch (UnsupportedOperationException ex) {
                return () -> {
                    exportForm.enterManualFallback();
                    refresh();
                    error = L10n.tr("gtnhclienttweaks.migration.err.saveDialogUnavailable");
                };
            }
        });
    }

    private void pickSource() {
        boolean archive = task == Task.ZIP;
        worker(L10n.tr(archive ? "gtnhclienttweaks.migration.worker.pickingOpen"
            : "gtnhclienttweaks.migration.worker.pickingDir"), listener -> {
            try {
                Path chosen = archive ? DesktopActions.chooseOpenZip(null) : DesktopActions.chooseDirectory(null);
                return () -> {
                    if (chosen != null) {
                        input = chosen.toString();
                        scan(chosen);
                    } else {
                        refresh();
                    }
                };
            } catch (UnsupportedOperationException ex) {
                return () -> {
                    refresh();
                    error = L10n.tr(archive ? "gtnhclienttweaks.migration.err.openDialogUnavailable"
                        : "gtnhclienttweaks.migration.err.dirDialogUnavailable");
                };
            }
        });
    }

    private void openDiskPicker() {
        String progress = L10n.tr("gtnhclienttweaks.migration.worker.listingDrives");
        worker(progress, progress, true, false, listener -> {
            List<Path> drives = InstanceDiscovery.fixedDisks();
            return () -> showDiskPicker(drives);
        });
    }

    private void showDiskPicker(List<Path> drives) {
        if (drives.isEmpty()) {
            refresh();
            error = L10n.tr("gtnhclienttweaks.migration.source.scanNoDisks");
            return;
        }
        diskSourceOffset = list.offset;
        diskOptions = new ArrayList<>(drives);
        selectedDisks.clear();
        go(MigrationPage.DISKS);
    }

    private void returnToSources() {
        diskOptions = Collections.emptyList();
        selectedDisks.clear();
        go(MigrationPage.SOURCE, diskSourceOffset);
    }

    private List<Path> selectedDriveRoots() {
        List<Path> roots = new ArrayList<>();
        for (Path disk : diskOptions) if (selectedDisks.contains(disk)) roots.add(disk);
        return roots;
    }

    private void startSelectedDisks() {
        List<Path> selected = selectedDriveRoots();
        if (selected.isEmpty()) return;
        returnToSources();
        scanFixedDisks(selected);
    }

    private void scanFixedDisks(List<Path> selected) {
        Path game = gameDir();
        String status = L10n.tr("gtnhclienttweaks.migration.worker.diskScan");
        SourceBrowser.DiskScan scan = browser.begin();
        worker(status, status, true, false, listener -> {
            InstanceDiscovery.Result result = scan.run(game, selected, listener);
            return () -> {
                browser.finish(result);
                refresh();
            };
        });
    }

}
