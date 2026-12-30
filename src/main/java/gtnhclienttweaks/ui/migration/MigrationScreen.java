package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupCatalog;
import gtnhclienttweaks.migration.transfer.RecoveryNoticeState;
import gtnhclienttweaks.migration.source.ArchiveDiscovery;
import gtnhclienttweaks.ui.shared.DesktopActions;
import gtnhclienttweaks.ui.shared.SingleClickScreen;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.HomePage.Task;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.migration.MigrationReview.FooterStats;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Mouse;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/**
 * Unified migration and backup flow built on UiChrome. Only final confirmation writes files.
 */
public final class MigrationScreen extends SingleClickScreen {
    private boolean mouseReady;

    private final GuiScreen parent;
    private final MigrationFlow flow;
    private HomePage home;

    final ItemList list = new ItemList();
    private final SourceBrowser browser;
    private boolean screenClosed;

    PageLayout frame;
    private PageControls controls;
    private String instance, currentPackVersion;
    final TaskActivity activity = new TaskActivity();
    private String error = "";
    private enum Overlay { NONE, ERROR, LEGACY }
    private Overlay overlay = Overlay.NONE;
    private int legacyDetailScroll;
    private int overlayOffset, readingOffset;

    private boolean pendingRecoveryOpen;

    public MigrationScreen(GuiScreen parent) { this(parent, System::nanoTime); }

    /** Explicit notice action; the ordinary RESTORE worker starts once on the first screen tick. */
    public static MigrationScreen forRecovery(GuiScreen parent) {
        MigrationScreen screen = new MigrationScreen(parent);
        screen.pendingRecoveryOpen = true;
        return screen;
    }

    public boolean recoveryRequested() { return pendingRecoveryOpen || flow.task() == Task.RESTORE; }

    MigrationScreen(GuiScreen parent, java.util.function.LongSupplier clock) {
        super(true);
        this.parent = parent;
        this.flow = new MigrationFlow(this::refresh, clock);
        this.browser = new SourceBrowser(new SourceBrowser.Commands() {
            public void choose(Path path, String label) {
                if (flow.task() == Task.INSTANCE) chooseFoundInstance(path, label);
                else scan(path, label);
            }
            public void browse() { pickSource(); }
            public void refreshSources() { start(flow.task()); }
            public void pickDisks() { openDiskPicker(); }
            public void redraw() { refresh(); }
            public void error(String message) { error = message; }
        });
    }

    private Path gameDir() { return this.mc.mcDataDir.toPath().toAbsolutePath().normalize(); }

    private String playerUuid() {
        try { return SourceInfo.normalizeUuid(this.mc.getSession().getPlayerID()); }
        catch (RuntimeException e) { return ""; }
    }

    private boolean exporting() { return flow.exporting(); }

    /** One successful scan is the only entry point into a new selection session. */
    void bindPreview(MigrationPreview preview) {
        list.clearInspected();
        if (exporting()) browser.setInput("");
        go(MigrationPage.SELECT, 0, () -> flow.bindPreview(preview));
    }

    private boolean currentSelection(MigrationSelection session) {
        return flow.page() == MigrationPage.SELECT && flow.review().choices == session;
    }

    private void beginReview() {
        MigrationReview review = flow.review();
        review.freeze(exporting() && review.mods.include);
        if (exporting()) review.form.ensureDefault(gameDir());
        go(MigrationPage.REVIEW);
    }

    private void toggleConfirmation(MigrationPlan expected, boolean source) {
        if (flow.page() == MigrationPage.REVIEW && flow.review().toggleConfirmation(expected, source)) refresh();
    }

    private void cancelTreeClick() {
        if (flow.review() != null) flow.review().cancelClicks();
    }

    private void go(MigrationPage next) { go(next, 0); }

    private void go(MigrationPage next, int scroll) {
        go(next, scroll, () -> flow.navigate(next));
    }

    private void go(MigrationPage next, int scroll, Runnable transition) {
        MigrationPage previous = flow.page();
        if (previous == MigrationPage.SELECT && (next == MigrationPage.WARNING || next == MigrationPage.REVIEW)) flow.review().selection.remember(list);
        if (next != previous) {
            list.clearInspected();
            overlay = Overlay.NONE;
        }
        transition.run();
        list.offset = scroll;
        error = "";
        initGui();
    }

    private String currentClientLabel() {
        String label = SourceInfo.formatPackOrigin(currentPackVersion, instance);
        return !label.isEmpty() ? label : (instance == null ? "" : instance);
    }

    @SuppressWarnings("unchecked")
    public void initGui() {
        MigrationPage page = flow.page();
        cancelTreeClick();
        if (page == MigrationPage.REVIEW) flow.review().captureScroll(frame);
        screenClosed = false;
        if (!mouseReady) {
            Mouse.getDWheel();
            mouseReady = true;
        }
        list.clearForInit();
        if (flow.review() != null && flow.review().form != null) flow.review().form.clearWidgets();
        this.buttonList.clear();
        controls = new PageControls(this.buttonList, activity, this::back);
        browser.clearWidgets();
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
            frame.title = L10n.tr("gtnhclienttweaks.migration.inWorld.title");
            frame.hint = L10n.tr("gtnhclienttweaks.migration.inWorld.hint");
            DetailRenderer.DetailCard card = PageCards.inWorld();
            frame.pageCards.add(card);
            int compactFooterY = frame.compact(this.fontRendererObj, list);
            controls.back(frame.left, compactFooterY, 76, L10n.tr("gtnhclienttweaks.migration.btn.back"), true);
            return;
        }

        if (overlay != Overlay.NONE) {
            frame.title = L10n.tr(overlay == Overlay.ERROR ? "gtnhclienttweaks.migration.err.details"
                : "gtnhclienttweaks.migration.legacy.title");
            frame.hint = "";
            if (overlay == Overlay.ERROR) frame.pageCards.add(new DetailRenderer.DetailCard("", UiChrome.ACCENT_RED)
                .addText(currentError(), UiChrome.ACCENT_RED));
            else frame.pageCards.add(legacyDetails(page == MigrationPage.REVIEW ? flow.review().plan.legacyDefaults
                : MigrationPlan.defaultChoices(flow.review().preview.items)));
            int footer = frame.compact(this.fontRendererObj, list);
            controls.back(frame.left, footer, 76, frame.backLabel, true);
            return;
        }
        switch (page) {
            case HOME: homePage(); return;
            case SOURCE: browser.renderSources(frame, list, this.fontRendererObj, controls, flow.task() == Task.ZIP); break;
            case DISKS: browser.renderDisks(frame, list, this.fontRendererObj, controls); break;
            case SELECT: selectPage(); break;
            case WARNING: flow.review().renderWarning(frame, list, this.fontRendererObj, controls, this::back); return;
            case REVIEW: flow.review().renderReview(frame, list, this.fontRendererObj, controls, gameDir(), currentClientLabel(), this::pickExportDestination); break;
            case BACKUPS: flow.backups().renderList(frame, list, controls, () -> go(MigrationPage.RESTORE),
                this::acknowledgeBackup, () -> openDirectory(ClientTweaksPaths.backups(gameDir()))); break;
            case RESTORE: flow.backups().renderRestore(frame, list, this.fontRendererObj, controls, currentClientLabel(), this::confirm); return;
            case DONE: PageCards.renderResult(frame, list, this.fontRendererObj, controls, flow.task(), flow.outcome(),
                this::openDirectory, () -> go(MigrationPage.HOME), this.mc::shutdown); return;
            default: throw new AssertionError(page);
        }
        finishListPage();
    }

    private void finishListPage() {
        int detailTop = flow.page() == MigrationPage.SELECT ? frame.panelTop + (exporting() ? 46 : 42) : frame.listY;
        list.setBounds(frame.left, frame.right, frame.listY, frame.rowH, frame.useSidePanel, frame.detailLeft, frame.detailRight, detailTop, frame.listEnd);
        list.finishInit(frame.listEnd, this.fontRendererObj);
        boolean scanningDetail = flow.page() == MigrationPage.SOURCE && list.fullDetail && browser.scanning();
        int backY = frame.reviewFooter == null ? frame.footerY : frame.reviewFooter.backY;
        int nextY = frame.reviewFooter == null ? frame.footerY : frame.reviewFooter.nextY;
        controls.back(frame.left, backY, frame.backWidth, frame.backLabel, !activity.busy() || scanningDetail);
        if (scanningDetail && activity.cancellable())
            activity.cancelBusyBtn = controls.add(frame.actionRight - 94, frame.footerY, 94,
                L10n.tr("gtnhclienttweaks.migration.btn.stopDiskScan"), true, this::cancelBusy);
        if (!frame.next.isEmpty() && !list.fullDetail) {
            boolean nextEnabled = !activity.busy() && (flow.page() != MigrationPage.SELECT || flow.review().selectionStats().count > 0)
                && (flow.page() != MigrationPage.DISKS || browser.hasSelectedDisks());
            if (flow.page() == MigrationPage.REVIEW && exporting()) {
                nextEnabled = flow.review().form.canConfirm(activity.busy());
            }
            if (flow.page() == MigrationPage.REVIEW && pendingConfirmation() != null) nextEnabled = false;
            Runnable next = switch (flow.page()) {
                case DISKS -> this::startSelectedDisks;
                case SELECT -> this::beginReview;
                default -> this::confirm;
            };
            controls.next(frame.actionRight - frame.nextWidth, nextY, frame.nextWidth, frame.next, nextEnabled, next);
        }
    }

    @SuppressWarnings("unchecked")
    private void homePage() {
        home = new HomePage(this.width, this.height);
        home.addActions(this.buttonList, this.fontRendererObj, activity.busy(), flow.task());
        controls.back(home.left, home.footerY, UiChrome.ENTRY_WIDTH,
            L10n.tr("gtnhclienttweaks.migration.home.done"), !activity.busy());
        list.capacity = 1;
        list.offset = 0;
    }

    private void selectPage() {
        MigrationReview review = flow.review();
        Runnable redraw = () -> { if (currentSelection(review.choices)) refresh(); };
        review.renderSelection(frame, list, this.fontRendererObj, controls, currentClientLabel(), redraw,
            item -> { if (currentSelection(review.choices) && review.choices.pendingRisk() == item) go(MigrationPage.WARNING); });
    }

    /** Route only actual marks to the frozen permission plan. */
    private boolean clickReviewConsent(int x, int y, int button) {
        if (button != 0 || frame.reviewFooter == null || activity.busy() || list.fullDetail) return false;
        for (ReviewFooter.Consent c : frame.reviewFooter.consents) if (c.hit(x, y)) {
            toggleConfirmation(flow.review().plan, c.source);
            return true;
        }
        return false;
    }

    private void acknowledgeBackup(Path selected, BackupCatalog.NoticeSnapshot snapshot) {
        if (flow.page() != MigrationPage.BACKUPS || activity.busy() || this.mc.theWorld != null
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
                flow.backups().acknowledged = state;
                refresh();
            };
        });
    }

    private String pendingConfirmation() { return flow.review().pendingConfirmation(); }

    private void refresh() {
        // Repaint the current page without triggering a navigation transition or replacing its business state.
        error = "";
        initGui();
    }

    private void closeListDetail() {
        list.fullDetail = false;
        if (flow.page() != MigrationPage.SELECT) list.offset = readingOffset;
        initGui();
    }

    private void back() {
        if (activity.busy()) return;
        if (overlay != Overlay.NONE) {
            boolean wasLegacy = overlay == Overlay.LEGACY;
            overlay = Overlay.NONE;
            list.offset = overlayOffset;
            initGui();
            if (wasLegacy && list.inspectedRow != null && list.inspectedRow.detailCard != null)
                list.inspectedRow.detailCard.scrollY = legacyDetailScroll;
            return;
        }
        if (list.fullDetail && !frame.useSidePanel) {
            closeListDetail();
            return;
        }
        switch (flow.page()) {
            case HOME:
            case DONE:
                this.mc.displayGuiScreen(parent);
                break;
            case SELECT:
                if (exporting()) go(MigrationPage.HOME);
                else go(MigrationPage.SOURCE, browser.sourceOffset());
                break;
            case DISKS:
                returnToSources();
                break;
            case WARNING:
                flow.review().choices.cancelPendingRisk();
                go(MigrationPage.SELECT);
                break;
            case REVIEW:
                go(MigrationPage.SELECT);
                break;
            case RESTORE:
                go(MigrationPage.BACKUPS, flow.backups().offset);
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
            if (flow.page() == MigrationPage.HOME) flow.navigate(MigrationPage.HOME);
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
        if (flow.page() == MigrationPage.HOME) flow.navigate(MigrationPage.HOME);
        if (!closing) refresh();
    }

    private void drawBusyStatus(int x, int y, int width) {
        activity.draw(this.fontRendererObj, x, y, width, browser.scanning(),
            flow.page() == MigrationPage.HOME && flow.task() == Task.INSTANCE);
    }

    @Override
    public void updateScreen() {
        if (screenClosed) return;
        if (pendingRecoveryOpen) {
            pendingRecoveryOpen = false;
            if (this.mc.theWorld == null) start(Task.RESTORE, true);
        }
        if (flow.page() == MigrationPage.SELECT && !activity.busy()) flow.review().selection.tick(list);
        if (flow.page() == MigrationPage.REVIEW && !activity.busy()) {
            int previous = list.offset;
            boolean wasDetail = list.fullDetail;
            flow.review().inspection.tick(list);
            if (!wasDetail && list.fullDetail) readingOffset = previous;
        }
        if (browser.tick() && flow.page() == MigrationPage.SOURCE) refresh();
        activity.tick();
    }

    private void start(Task action) { start(action, false); }

    private void start(Task action, boolean prioritize) {
        flow.start(action);
        if (flow.page() != MigrationPage.SOURCE) browser.setInput("");
        Path game = gameDir();
        if (exporting()) { scan(game); return; }
        if (flow.task() == Task.RESTORE) {
            String findingBackups = L10n.tr("gtnhclienttweaks.migration.worker.findingBackups");
            worker(findingBackups, findingBackups, true, false, listener -> {
                BackupBrowser found = BackupBrowser.scan(game, prioritize, findingBackups, listener);
                return () -> {
                    go(MigrationPage.BACKUPS, 0, () -> flow.bindBackups(found));
                };
            });
            return;
        }
        final boolean wantZips = flow.task() == Task.ZIP;
        String findTitle = L10n.tr(wantZips
            ? "gtnhclienttweaks.migration.worker.findingZips"
            : "gtnhclienttweaks.migration.worker.recheckingClients");
        worker(findTitle, findTitle, true, false, listener -> {
            InstanceDiscovery.Result instances = wantZips ? null : InstanceDiscovery.quick(game);
            List<DiscoveredSource> found = wantZips
                ? ArchiveDiscovery.find(game, listener) : instances.sources;
            return () -> {
                browser.replace(found, instances);
                go(MigrationPage.SOURCE, flow.page() == MigrationPage.SOURCE ? list.offset : 0);
            };
        });
    }

    private void scan(Path path) {
        scan(path, "");
    }

    private boolean canChooseDuringScan() {
        return flow.page() == MigrationPage.SOURCE && flow.task() == Task.INSTANCE && browser.scanning() && activity.cancellable();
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
        final Task scanTask = flow.task();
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
                browser.rememberOffset(list.offset);
                bindPreview(preview);
            };
        });
    }

    private void confirm() {
        if (overlay != Overlay.NONE || list.fullDetail) return;
        Path game = gameDir();
        if (flow.page() == MigrationPage.RESTORE) {
            BackupCatalog.BackupInfo backup = flow.backups().selected;
            if (!backup.invalid)
                worker(L10n.tr("gtnhclienttweaks.migration.worker.restoring"),
                    MigrationJobs.restore(game, backup.path, this::finish));
            return;
        }
        if (flow.page() != MigrationPage.REVIEW || pendingConfirmation() != null) return;
        if (exporting()) {
            ExportForm form = flow.review().form;
            Path target = form.resolveDestination(msg -> error = msg);
            if (target == null) return;
            worker(L10n.tr("gtnhclienttweaks.migration.worker.exporting"),
                MigrationJobs.export(flow.review().preview, flow.review().plan, game, instance, target, currentWindowTitle(),
                    target.equals(form.approvedOverwrite), form.exportNote, this::finish));
        } else {
            worker(L10n.tr("gtnhclienttweaks.migration.worker.importing"),
                MigrationJobs.importData(flow.review().preview, flow.review().plan, game, playerUuid(), currentPackVersion, this::finish));
        }
    }

    private void finish(MigrationJobs.Outcome completed) {
        go(MigrationPage.DONE, 0, () -> flow.complete(completed));
    }

    @Override
    protected void onButton(GuiButton b) {
        if (activity.busy()) {
            if (b == activity.cancelBusyBtn && b.enabled) cancelBusy();
            else if (b == controls.back && flow.page() == MigrationPage.SOURCE && browser.scanning() && list.fullDetail)
                closeListDetail();
            return;
        }
        if (this.mc.theWorld != null) { this.mc.displayGuiScreen(parent); return; }
        if (b instanceof HomePage.Action action) {
            if (this.buttonList.contains(action)) start(action.task);
            return;
        }
        if (overlay != Overlay.NONE && b != controls.back) return;
        controls.activate(b);
    }

    private void openDirectory(Path dir) {
        if (!DesktopActions.openDirectory(dir)) error = dir.toString();
    }

    @Override
    protected void onWheel(int delta, int x, int y) {
        cancelTreeClick();
        if (x < 0 || y < 0) return;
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
            overlay = Overlay.LEGACY;
            overlayOffset = list.offset;
            legacyDetailScroll = list.inspectedRow == null || list.inspectedRow.detailCard == null
                ? 0 : list.inspectedRow.detailCard.scrollY;
            initGui();
            return;
        }
        if (!activity.busy() && button == 0 && errorActionHit(x, y)) {
            overlay = Overlay.ERROR;
            overlayOffset = list.offset;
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
        browser.mouseClicked(x, y, button);
        if (flow.page() == MigrationPage.REVIEW && exporting() && !list.fullDetail && overlay == Overlay.NONE
                && flow.review().form.mouseClicked(x, y, button, frame.left, frame.actionRight, frame.cardTop, this::pickExportDestination)) {
            cancelTreeClick();
            return;
        }
        if (overlay != Overlay.NONE) { super.mouseClicked(x, y, button); return; }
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
        if (overlay != Overlay.NONE) {
            if (code == 200 || code == 201) frame.pageCards.get(0).scroll(1);
            if (code == 208 || code == 209) frame.pageCards.get(0).scroll(-1);
            return;
        }
        if (flow.page() == MigrationPage.REVIEW && exporting()
                && flow.review().form.keyTyped(key, code, activity.busy(), controls.next, () -> error = "")) {
            for (Row row : list.rows) if ("review:destination".equals(row.inspectKey))
                row.detailCard = flow.review().form.destinationDetail();
            return;
        }
        if (browser.keyTyped(key, code)) return;
        list.scrollKey(code);
    }

    private static String currentWindowTitle() {
        try {
            String title = org.lwjgl.opengl.Display.getTitle();
            return title != null ? title : "";
        } catch (RuntimeException | LinkageError ignored) {
            return "";
        }
    }

    public void drawScreen(int mx, int my, float dt) {
        MigrationPage page = flow.page();
        drawDefaultBackground();
        if (home != null) {
            home.draw(this.fontRendererObj, currentClientLabel(), "");
            if (!activity.busy() && !currentError().isEmpty()) drawErrorStatus(home.left, home.statusY, home.left + UiChrome.ENTRY_WIDTH);
            if (activity.busy()) drawBusyStatus(home.left, home.statusY, UiChrome.ENTRY_WIDTH);
            super.drawScreen(mx, my, dt);
            return;
        }
        UiChrome.drawHeader(this.fontRendererObj, frame.panelLeft, frame.panelTop, frame.panelRight, frame.title, frame.hint);
        frame.drawCards(this.fontRendererObj, mx, my);
        if (frame.compactLayout) {
            int statusY = Math.min(this.height - 10, frame.panelBottom + 4);
            if (activity.busy()) {
                drawBusyStatus(frame.left, statusY, frame.right - frame.left);
            } else if (overlay == Overlay.NONE && !currentError().isEmpty()) {
                drawErrorStatus(frame.left, statusY, frame.right);
            }
            super.drawScreen(mx, my, dt);
            return;
        }

        if (page == MigrationPage.REVIEW && exporting() && !list.fullDetail) {
            flow.review().form.drawReview(this.fontRendererObj, frame.left, frame.actionRight, frame.cardTop);
        }

        frame.drawListNote(this.fontRendererObj);
        list.draw(this.fontRendererObj, mx, my, canBrowseRows());

        browser.drawInput(this.fontRendererObj, flow.task() == Task.ZIP);

        if (frame.reviewFooter != null) {
            frame.reviewFooter.draw(this.fontRendererObj, mx, my, list.rangeText(), flow.review().plan, activity,
                legacyTotal() > 0 ? legacyStatus(legacySelected(), legacyTotal()) : "", currentError());
        } else drawListFooter();
        super.drawScreen(mx, my, dt);
        if (page == MigrationPage.SELECT && flow.review().ordinaryExclusions && !activity.busy()) {
            // A disabled regular-all button can still explain why optional choices are not automatic.
            for (Object obj : this.buttonList) {
                GuiButton b = (GuiButton) obj;
                if (b != controls.regularAll || !b.visible || mx < b.xPosition
                        || mx >= b.xPosition + b.width || my < b.yPosition
                        || my >= b.yPosition + b.height) continue;
                int width = Math.min(196, this.width - 32);
                String hint = L10n.tr("gtnhclienttweaks.migration.select.allRegularHint");
                List<String> lines = UiChrome.wrapTextWithPathFallback(this.fontRendererObj, hint, width);
                func_146283_a(lines, mx, my);
                return;
            }
        }
        if (page == MigrationPage.SELECT && (list.useSidePanel || list.fullDetail) && list.inspectedRow != null) {
            String key = list.inspectedRow.detailCard.hoveredKey;
            if (!key.isEmpty()) func_146283_a(UiChrome.wrapText(this.fontRendererObj, key, this.width / 2 - 24), mx, my);
        }
    }

    private void drawListFooter() {
        int statusRight = list.useSidePanel ? list.detailRight : frame.right;
        boolean oldClientSources = flow.page() == MigrationPage.SOURCE && flow.task() == Task.INSTANCE && !list.fullDetail;
        int statusY = statusY();
        if (!activity.busy() && legacyTotal() > 0) drawLegacyStatus(statusY - frame.countFooterExtra() - 12, statusRight);
        if (!activity.busy() && !currentError().isEmpty()) {
            drawErrorStatus(frame.left, statusY, statusRight);
            return;
        }
        if (activity.busy()) {
            drawBusyStatus(frame.left, statusY, frame.right - frame.left);
        } else {
            String status = oldClientSources ? browser.diskSearchNotice : "";
            int selected = 0;
            if (flow.page() == MigrationPage.SELECT || (flow.page() == MigrationPage.REVIEW && !frame.countFooterLines.isEmpty())) {
                FooterStats totals = flow.page() == MigrationPage.SELECT ? flow.review().selectionStats() : flow.review().frozenStats;
                selected = totals.count;
                status = totals.counts.label(false);
            }
            // Narrow full-page reading hides the consent controls. Show the frozen totals
            // until the player returns to the actual confirmation screen, not a hidden-box instruction.
            String pending = flow.page() == MigrationPage.REVIEW && !(list.fullDetail && !frame.useSidePanel)
                ? pendingConfirmation() : null;
            if (pending != null) status = L10n.tr(pending);
            if (flow.page() == MigrationPage.SELECT && selected == 0)
                status = L10n.tr(flow.review().preview.items.isEmpty() ? "gtnhclienttweaks.migration.status.noChanges"
                    : "gtnhclienttweaks.migration.status.choose");
            if ((flow.page() == MigrationPage.SELECT || flow.page() == MigrationPage.REVIEW) && pending == null && !frame.countFooterLines.isEmpty()) {
                int firstY = statusY - frame.countFooterExtra();
                for (int i = 0; i < frame.countFooterLines.size(); i++)
                    UiChrome.drawTrimmed(this.fontRendererObj, frame.countFooterLines.get(i), frame.left, firstY + i * 10,
                        statusRight - frame.left, UiChrome.TEXT_SUB);
                String range = flow.page() == MigrationPage.SELECT ? "" : list.rangeText();
                int rangeX = statusRight - this.fontRendererObj.getStringWidth(range);
                if (frame.countFooterLines.size() == 1 && !range.isEmpty()
                        && rangeX >= frame.left + this.fontRendererObj.getStringWidth(frame.countFooterLines.get(0)) + 10)
                    this.fontRendererObj.drawStringWithShadow(range, rangeX, firstY, UiChrome.TEXT_MUTED);
                return;
            }
            String range = flow.page() == MigrationPage.SELECT ? "" : list.rangeText();
            boolean onlyRange = status.isEmpty();
            if (onlyRange) status = range;
            int statusColor = onlyRange ? UiChrome.TEXT_MUTED
                : oldClientSources && browser.diskSearchHasResults
                ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GOLD;
            List<String> footerNotes = oldClientSources && error.isEmpty() ? browser.footerLines() : Collections.emptyList();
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
        if (flow.page() == MigrationPage.SELECT) return flow.review().selectionStats().legacyTotal;
        if (flow.page() == MigrationPage.REVIEW && flow.review().plan != null) return flow.review().plan.legacyTotal;
        return 0;
    }

    private int legacySelected() {
        if (flow.page() == MigrationPage.SELECT) return flow.review().selectionStats().legacySelected;
        return flow.page() == MigrationPage.REVIEW && flow.review().plan != null ? flow.review().plan.legacySelected : 0;
    }

    private int legacyActionX(int right) {
        return right - this.fontRendererObj.getStringWidth(L10n.tr("gtnhclienttweaks.migration.legacy.view"));
    }

    private boolean legacyActionHit(int x, int y) {
        if (overlay != Overlay.NONE || legacyTotal() == 0 || frame.compactLayout) return false;
        if (frame.reviewFooter != null) return frame.reviewFooter.legacyHit(x, y);
        int right = frame.actionRight;
        int top = statusY() - frame.countFooterExtra() - 12;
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
        if (flow.page() == MigrationPage.REVIEW && exporting()) return flow.review().form.exportNameError;
        return "";
    }

    private int statusY() {
        if (home != null) return home.statusY;
        if (frame.compactLayout) return Math.min(this.height - 10, frame.panelBottom + 4);
        if (frame.reviewFooter != null) return frame.reviewFooter.feedbackY;
        return frame.panelBottom - (flow.page() == MigrationPage.SOURCE && !list.fullDetail ? 73 : 49);
    }

    private int errorRight() { return home != null ? home.left + UiChrome.ENTRY_WIDTH : frame.compactLayout ? frame.right : frame.actionRight; }

    private int errorActionX(int right) {
        return right - this.fontRendererObj.getStringWidth(L10n.tr("gtnhclienttweaks.migration.err.details"));
    }

    private boolean errorActionHit(int x, int y) {
        if (overlay != Overlay.NONE || currentError().isEmpty()) return false;
        if (frame.reviewFooter != null) return frame.reviewFooter.errorHit(x, y);
        return x >= errorActionX(errorRight()) && x < errorRight() && y >= statusY() && y < statusY() + 10;
    }

    private void drawErrorStatus(int left, int y, int right) {
        int action = errorActionX(right);
        UiChrome.drawTrimmed(this.fontRendererObj, currentError(), left, y, Math.max(0, action - left - 5), UiChrome.ACCENT_RED);
        this.fontRendererObj.drawStringWithShadow(L10n.tr("gtnhclienttweaks.migration.err.details"), action, y, UiChrome.ACCENT_BLUE);
    }

    private void pickExportDestination() {
        ExportForm form = flow.review().form;
        String suggested = form.suggestedFileName(gameDir());
        Path initialDir = form.destination != null ? form.destination.getParent() : null;
        worker(L10n.tr("gtnhclienttweaks.migration.worker.pickingSave"), listener -> {
            try {
                Path chosen = DesktopActions.chooseSaveZip(suggested, initialDir);
                Path exact = chosen == null ? null : chosen.toAbsolutePath().normalize();
                Path normalized = exact == null ? null : ExportDestination.fromDialog(exact);
                Path approved = exact == null ? null : ExportDestination.approvedReplacement(exact, normalized);
                String pickedError = normalized == null ? null : ExportDestination.validatePicked(normalized, approved);
                return () -> {
                    if (exact != null) form.applyPicked(exact, approved);
                    refresh();
                    if (pickedError != null) error = pickedError;
                };
            } catch (UnsupportedOperationException ex) {
                return () -> {
                    form.enterManualFallback();
                    refresh();
                    error = L10n.tr("gtnhclienttweaks.migration.err.saveDialogUnavailable");
                };
            }
        });
    }

    private void pickSource() {
        boolean archive = flow.task() == Task.ZIP;
        worker(L10n.tr(archive ? "gtnhclienttweaks.migration.worker.pickingOpen"
            : "gtnhclienttweaks.migration.worker.pickingDir"), listener -> {
            try {
                Path chosen = archive ? DesktopActions.chooseOpenZip(null) : DesktopActions.chooseDirectory(null);
                return () -> {
                    if (chosen != null) {
                        browser.setInput(chosen.toString());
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
        browser.openDisks(drives, list.offset);
        go(MigrationPage.DISKS);
    }

    private void returnToSources() {
        go(MigrationPage.SOURCE, browser.leaveDisks());
    }

    private void startSelectedDisks() {
        List<Path> selected = browser.selectedDriveRoots();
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
