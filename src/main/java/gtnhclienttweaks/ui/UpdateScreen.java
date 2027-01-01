package gtnhclienttweaks.ui;

import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.shared.DesktopActions;
import gtnhclienttweaks.ui.shared.SingleClickScreen;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.update.UpdateManager.State;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.IntUnaryOperator;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Mouse;

import static gtnhclienttweaks.ui.UpdateNotes.BOLD;
import static gtnhclienttweaks.ui.UpdateNotes.NOTE_INSET;
import static gtnhclienttweaks.ui.UpdateNotes.NOTE_STEP;

/**
 * Single-page version status, release notes, download, and prerelease opt-in screen.
 */
public final class UpdateScreen extends SingleClickScreen {
    private static final int BTN_DOWNLOAD = 1;
    private static final int BTN_CHECK = 2;
    private static final int BTN_RELEASE = 3;
    private static final int BTN_BACK = 4;
    private static final int BTN_PREVIEW = 5;
    private static final int BTN_FAILURE_DETAIL = 6;

    private enum Action { NONE, DOWNLOAD_STABLE, CONFIRM_PREVIEW, APPLY }

    private Action primary = Action.NONE;
    private final GuiScreen parent;
    private boolean readingFailure;
    private UpdateManager.View view;
    private UpdateManifest confirmation;
    private static final int CONFIRM_DELAY_TICKS = 12;
    private int confirmDelay;
    private String localFeedback = "";
    private static final int PANEL_GAP = 8;
    private static final int TRACK_WIDTH = 4;
    private final UpdateNotes notes = new UpdateNotes();
    private int lastWidth, lastHeight;
    private int top, center, capacity, offset, notesTop, notesBottom, notesWidth;
    private int notesPixels, maxOffset;
    private int notesDrag = -1;
    private int statusY, progressY, detailY, rangeY, feedbackY;
    private boolean combinedVersions;
    private String currentLabel, buildInfo;
    private String displayedRelease;
    private String targetText = "", statusText = "", detailText = "", rangeText = "";
    private List<String> detailLines = Collections.emptyList();
    private int targetColor, statusColor, detailColor;

    private final boolean restart;

    public UpdateScreen(GuiScreen parent) {
        super(true);
        this.restart = UpdateManager.canRestart();
        this.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private GuiButton addBtn(int id, int bx, int by, int bw, String text) {
        GuiButton b = new GuiButton(id, bx, by, bw, 20, text);
        b.enabled = true;
        this.buttonList.add(b);
        return b;
    }

    public void initGui() {
        view = null;
        refresh();
        Mouse.getDWheel();
    }

    private void refresh() {
        UpdateManager.View next = UpdateManager.view();
        State state = next.state();
        State previous = view == null ? null : view.state();
        // A recheck clears the manager's manifests. Keep the last layout and scroll position
        // until the result arrives, but never let a stale action use the previous manifest.
        if (state == State.CHECKING && previous != null && !previous.isError() && !readingFailure && confirmation == null
                && this.width == lastWidth && this.height == lastHeight) {
            if (previous != State.CHECKING) {
                UpdateManifest retained = view.notesSource();
                notesDrag = -1;
                view = next;
                localFeedback = detailText = rangeText = "";
                statusText = retained != null && capacity > 0
                    ? L10n.tr("gtnhclienttweaks.update.state.checkingNotes", ModVersion.displayVersion(retained.version))
                    : L10n.tr("gtnhclienttweaks.update.state.checking");
                statusColor = UiChrome.TEXT_SUB;
                for (Object entry : this.buttonList) {
                    GuiButton button = (GuiButton) entry;
                    int id = button.id;
                    button.enabled = id == BTN_RELEASE || id == BTN_BACK;
                }
            }
            return;
        }
        UpdateManifest stable = next.stable();
        UpdateManifest preview = next.preview();
        UpdateManifest active = next.active();
        if (confirmation != null && (!next.canOfferPreview() || confirmation != preview)) {
            confirmation = null;
        }
        boolean sameRelease = state == previous && stable == view.stable()
            && preview == view.preview() && active == view.active();
        if (sameRelease && java.util.Objects.equals(view.detail(), next.detail())
                && java.util.Objects.equals(view.conflict(), next.conflict())
                && java.util.Objects.equals(view.pending(), next.pending())
                && java.util.Objects.equals(view.current(), next.current())
                && view.canReplace() == next.canReplace()
                && view.applying() == next.applying()
                && this.width == lastWidth && this.height == lastHeight) {
            view = next;
            return;
        }
        if (!sameRelease) {
            readingFailure = false;
            localFeedback = "";
            offset = 0;
        }
        if (state == State.READY_TO_APPLY && previous != null && previous != state) {
            confirmDelay = CONFIRM_DELAY_TICKS;
        }
        view = next;
        lastWidth = this.width;
        lastHeight = this.height;
        rebuild();
    }

    private void rebuild() {
        notesDrag = -1;
        center = this.width / 2;
        notesWidth = Math.min(380, this.width - 20);
        if (readingFailure && view.state().isError()) {
            rebuildFailureReader();
            return;
        }
        // During a recheck the old notes remain on screen. Keep their actual link as well.
        displayedRelease = confirmation != null ? confirmation.releaseUrl : view.getEffectiveReleaseUrl();
        UpdateManifest stable = view.stable();
        UpdateManifest preview = view.preview();
        boolean trackedOk = confirmation == null && view.hasTrackedPrereleaseUpdate();
        boolean trackedBad = confirmation == null && view.hasTrackedIncompatiblePrerelease();
        boolean upToDateMain = confirmation == null && view.state() == State.UP_TO_DATE && !trackedOk && !trackedBad;
        boolean showStableLine = confirmation == null && !upToDateMain && stable != null
            && view.state() != State.CHECKING && view.state() != State.NO_MANIFEST && view.state() != State.IDLE
            && !view.state().isError();
        resolveTargetLine(stable, showStableLine);
        resolveStatusAndDetail(stable, preview, trackedOk, trackedBad, upToDateMain);

        UpdateManifest notesSource = confirmation != null ? confirmation : view.notesSource();
        rangeText = notesSource == null || notesSource.gtnhRange.isEmpty() ? ""
            : L10n.tr("gtnhclienttweaks.update.packRange", notesSource.gtnhRange);
        if (confirmation == null && view.showManualInstall()) {
            notes.plainText(this.fontRendererObj, L10n.tr("gtnhclienttweaks.update.runtimeManualApply"),
                notesWidth - 2 * NOTE_INSET);
        } else {
            notes.release(this.fontRendererObj, notesSource, view.updateBase(), notesWidth - 2 * NOTE_INSET);
        }

        primary = primaryAction();
        boolean showPreviewEntry = confirmation == null && view.canOfferPreview();
        boolean hasActionRow = primary != Action.NONE || showPreviewEntry || view.state().isError();
        boolean downloading = confirmation == null && view.state() == State.DOWNLOADING;
        detailLines = UiChrome.wrapText(this.fontRendererObj, detailText, notesWidth - 12);
        int visibleDetails = Math.min(view.state().isError() ? 1 : 2, detailLines.size());

        int statusOffset = headerHeight();
        int cursor = statusOffset + 14;
        int progressOffset = cursor;
        if (downloading) cursor += 24;
        int detailOffset = cursor;
        if (visibleDetails > 0) cursor += 12 * visibleDetails + 2;

        int rangeOffset = cursor;
        if (!rangeText.isEmpty()) cursor += 12;
        int footerY = layoutReader(cursor, hasActionRow);
        rangeY = top + rangeOffset;
        statusY = top + statusOffset;
        progressY = top + progressOffset;
        detailY = top + detailOffset;

        this.buttonList.clear();
        buildActions(footerY - 26, showPreviewEntry);
        buildFooter(footerY);
    }

    // Center the actual content and its actions together. Long notes use the available
    // viewport instead; the action area stays immediately below the reader.
    private int layoutReader(int header, boolean actionRow) {
        int actionHeight = 20 + (actionRow ? 26 : 0);
        int readerRoom = this.height - 2 * PANEL_GAP - 13 - header - 2 * PANEL_GAP - actionHeight - 7;
        notesPixels = 0;
        for (int row = 0; row < notes.size(); row++) notesPixels += notes.height(row);
        int pixels = Math.max(0, Math.min(notesPixels, readerRoom));
        int readerOffset = header + PANEL_GAP;
        int readerHeight = pixels >= NOTE_STEP ? pixels + 7 : 0;
        int beforeActions = readerHeight > 0 ? readerOffset + readerHeight : header;
        int footerOffset = beforeActions + PANEL_GAP + (actionRow ? 26 : 0);
        top = Math.max(PANEL_GAP, (this.height - footerOffset - 20) / 2);
        notesTop = top + readerOffset;
        notesBottom = notesTop + readerHeight;
        maxOffset = readerHeight > 0 && pixels < notesPixels ? Layout.firstVisible(notes.size(), pixels, notes::height) : 0;
        setNotesOffset(offset);
        int footerY = top + footerOffset;
        feedbackY = footerY + 24;
        return footerY;
    }

    private int headerHeight() {
        ModVersion.Header header = ModVersion.header(view.current(), view.updateBase());
        currentLabel = L10n.tr("gtnhclienttweaks.update.current", header.version());
        buildInfo = header.detail();
        combinedVersions = buildInfo.isEmpty() && !targetText.isEmpty() && targetColor == UiChrome.TEXT_SUB
            && this.fontRendererObj.getStringWidth(currentLabel + "  →  " + targetText) <= notesWidth;
        return (targetText.isEmpty() || combinedVersions ? 28 : 42) + (buildInfo.isEmpty() ? 0 : 12);
    }

    /** A failed download's active manifest is display-only, never a new download action. */
    private UpdateManifest failedTarget() {
        return view.state() == State.DOWNLOAD_FAILED ? view.active() : null;
    }

    private String failedTargetLabel() {
        UpdateManifest target = failedTarget();
        return target == null ? "" : L10n.tr("gtnhclienttweaks.update.failure.target",
            ModVersion.stageName(target.version), ModVersion.displayVersion(target.version));
    }

    private void resolveTargetLine(UpdateManifest stable, boolean showStable) {
        targetText = "";
        targetColor = UiChrome.TEXT_SUB;
        if (confirmation != null) {
            targetText = L10n.tr("gtnhclienttweaks.update.previewTarget",
                ModVersion.stageName(confirmation.version), ModVersion.displayVersion(confirmation.version));
        } else if (failedTarget() != null) {
            targetText = failedTargetLabel();
            targetColor = UiChrome.ACCENT_GOLD;
        } else if (view.showManualInstall()) {
            targetText = L10n.tr("gtnhclienttweaks.update.retained", ModVersion.displayVersion(view.pending()));
            targetColor = UiChrome.ACCENT_GOLD;
        } else if (view.state() == State.DOWNLOADING || view.state() == State.READY_TO_APPLY) {
            String version = view.getEffectiveTargetVersion();
            if (version != null && !version.isEmpty()) targetText = L10n.tr("gtnhclienttweaks.update.target",
                ModVersion.stageName(version), ModVersion.displayVersion(version));
        } else if (showStable && stable != null) {
            targetText = L10n.tr("gtnhclienttweaks.update.latest", ModVersion.displayVersion(stable.version));
        }
    }

    private void rebuildFailureReader() {
        primary = Action.NONE;
        resolveTargetLine(null, false);
        notes.plainText(this.fontRendererObj, detailText, notesWidth - 2 * NOTE_INSET);
        int footerY = layoutReader(headerHeight(), false);
        this.buttonList.clear();
        addBtn(BTN_BACK, center - 50, footerY, 100, L10n.tr("gtnhclienttweaks.update.btn.back"));
    }

    private void resolveStatusAndDetail(
        UpdateManifest stable,
        UpdateManifest preview,
        boolean trackedOk,
        boolean trackedBad,
        boolean upToDateMain
    ) {
        statusText = "";
        statusColor = UiChrome.TEXT_SUB;
        detailText = "";
        detailColor = UiChrome.ACCENT_GOLD;

        if (confirmation != null) {
            String stage = ModVersion.stageName(confirmation.version);
            String conflict = view.conflict();
            if (conflict != null) {
                statusText = L10n.tr("gtnhclienttweaks.update.state.previewIncompatible",
                    stage, ModVersion.displayVersion(confirmation.version));
                statusColor = UiChrome.ACCENT_RED;
                detailText = conflict;
                detailColor = UiChrome.ACCENT_RED;
            } else {
                statusText = L10n.tr("gtnhclienttweaks.update.previewWarning", stage);
                statusColor = UiChrome.ACCENT_GOLD;
                detailText = downloadHint(confirmation);
            }
            return;
        }

        if (upToDateMain) {
            String current = view.current();
            if (stable == null) {
                statusText = L10n.tr("gtnhclienttweaks.update.state.noNewerVersion");
            } else if (VersionRules.isSameStableRelease(stable.version, current)) {
                statusText = L10n.tr("gtnhclienttweaks.update.onLatestStable");
                statusColor = UiChrome.ACCENT_GREEN;
            } else {
                statusText = L10n.tr("gtnhclienttweaks.update.currentUpToDate", ModVersion.displayVersion(stable.version));
            }
            return;
        }
        if (trackedOk) {
            String stage = ModVersion.stageName(preview.version);
            statusText = L10n.tr("gtnhclienttweaks.update.state.previewAvailable", stage,
                ModVersion.displayVersion(preview.version));
            statusColor = UiChrome.ACCENT_GOLD;
            detailText = downloadHint(preview);
            return;
        }
        if (trackedBad) {
            statusText = L10n.tr("gtnhclienttweaks.update.state.previewIncompatible",
                ModVersion.stageName(preview.version), ModVersion.displayVersion(preview.version));
            statusColor = UiChrome.ACCENT_RED;
            detailText = view.conflict() != null ? view.conflict() : "";
            detailColor = UiChrome.ACCENT_RED;
            return;
        }

        switch (view.state()) {
            case CHECKING:
                statusText = L10n.tr("gtnhclienttweaks.update.state.checking");
                break;
            case NO_MANIFEST:
                statusText = L10n.tr("gtnhclienttweaks.update.state.noManifest");
                break;
            case UPDATE_AVAILABLE:
                statusText = L10n.tr("gtnhclienttweaks.update.state.available");
                statusColor = UiChrome.ACCENT_GREEN;
                detailText = downloadHint(stable);
                break;
            case INCOMPATIBLE_UPDATE:
                statusText = L10n.tr("gtnhclienttweaks.update.state.incompatible");
                statusColor = UiChrome.ACCENT_RED;
                detailText = view.detail();
                detailColor = UiChrome.ACCENT_RED;
                break;
            case DOWNLOADING:
                statusText = L10n.tr("gtnhclienttweaks.update.state.downloading");
                break;
            case READY_TO_APPLY:
                statusText = L10n.tr(view.applying() ? "gtnhclienttweaks.update.state.applying"
                    : "gtnhclienttweaks.update.state.ready");
                statusColor = UiChrome.ACCENT_GREEN;
                break;
            case MANUAL_INSTALL:
                statusText = L10n.tr("gtnhclienttweaks.update.state.manual");
                statusColor = UiChrome.ACCENT_GOLD;
                break;
            case EXITING:
                statusText = L10n.tr("gtnhclienttweaks.update.state.exiting");
                break;
            case CHECK_FAILED:
            case DOWNLOAD_FAILED:
            case RECOVERY_FAILED:
                statusText = L10n.tr(view.state() == State.RECOVERY_FAILED ? "gtnhclienttweaks.update.state.recoveryError"
                    : view.state() == State.DOWNLOAD_FAILED ? "gtnhclienttweaks.update.state.downloadError"
                    : "gtnhclienttweaks.update.state.checkError");
                statusColor = UiChrome.ACCENT_RED;
                detailText = view.detail();
                detailColor = UiChrome.ACCENT_RED;
                break;
            default:
                statusText = L10n.tr(!view.canCheck(true) ? "gtnhclienttweaks.update.manualOnly"
                    : VersionRules.isTrackedRelease(view.updateBase()) ? "gtnhclienttweaks.update.state.idle"
                    : "gtnhclienttweaks.update.mgr.internalReadOnly");
        }
    }

    private String downloadHint(UpdateManifest target) {
        if (!VersionRules.isTrackedRelease(view.updateBase())) return L10n.tr("gtnhclienttweaks.update.mgr.internalReadOnly");
        return L10n.tr(view.canDownload(target) ? "gtnhclienttweaks.update.installOnExit"
            : "gtnhclienttweaks.update.manualDownloadHint");
    }

    private Action primaryAction() {
        if (confirmation != null) return view.canDownload(confirmation) ? Action.CONFIRM_PREVIEW : Action.NONE;
        if (view.canApply()) return Action.APPLY;
        return view.canDownload(view.stable()) ? Action.DOWNLOAD_STABLE : Action.NONE;
    }

    static final class Layout {
        // Both rows reserve ten pixels for gaps. GuiButton draws two equal halves.
        static int rowButtonWidth(int notesWidth, int count) {
            return (Math.min(300, notesWidth - 10) / count) & ~1;
        }

        // Measure the preceding page, whose headings and gaps may differ from the current one.
        static int firstVisible(int end, int pixels, IntUnaryOperator height) {
            if (pixels < NOTE_STEP) return end;
            int start = end;
            while (start > 0) {
                pixels -= height.applyAsInt(start - 1);
                // A single heading fits without its trailing space.
                if (pixels < 0 && start < end) break;
                start--;
            }
            return start;
        }
    }

    private void buildFooter(int y) {
        int width = Layout.rowButtonWidth(notesWidth, 3);
        int left = center - (3 * width + 10) / 2;
        addBtn(BTN_RELEASE, left, y, width, L10n.tr("gtnhclienttweaks.update.btn.openRelease"));
        addBtn(BTN_CHECK, left + width + 5, y, width, L10n.tr(view.state().isError()
            ? "gtnhclienttweaks.update.btn.recheck" : "gtnhclienttweaks.update.btn.checkNow"))
            .enabled = confirmation == null && view.canCheck(true);
        addBtn(BTN_BACK, left + 2 * (width + 5), y, width, L10n.tr("gtnhclienttweaks.update.btn.back"))
            .enabled = !view.applying();
    }

    private void buildActions(int y, boolean offerPreview) {
        if (view.state().isError()) {
            addBtn(BTN_FAILURE_DETAIL, center - 100, y, 200,
                L10n.tr("gtnhclienttweaks.update.btn.failureDetail")).enabled = !detailText.isEmpty();
            return;
        }
        boolean pair = primary != Action.NONE && offerPreview;
        int width = pair ? Layout.rowButtonWidth(notesWidth, 2) : 200;
        if (primary != Action.NONE) {
            String label;
            boolean enabled;
            switch (primary) {
                case CONFIRM_PREVIEW:
                    label = L10n.tr("gtnhclienttweaks.update.btn.confirmPreview");
                    enabled = confirmDelay == 0;
                    break;
                case APPLY:
                    label = L10n.tr(restart ? "gtnhclienttweaks.update.btn.restart"
                        : "gtnhclienttweaks.update.btn.apply");
                    enabled = confirmDelay == 0;
                    break;
                default:
                    label = L10n.tr("gtnhclienttweaks.update.btn.downloadVersion",
                        ModVersion.displayVersion(view.stable().version));
                    enabled = true;
            }
            GuiButton action = addBtn(BTN_DOWNLOAD, center - (pair ? width + 5 : width / 2), y, width, label);
            action.enabled = enabled;
        }
        if (offerPreview) {
            addBtn(BTN_PREVIEW, center + (pair ? 5 : -width / 2), y, width,
                L10n.tr("gtnhclienttweaks.update.btn.viewVersion", ModVersion.displayVersion(view.preview().version)));
        }
    }

    // A second download click must not confirm a preview or quit the game.
    public void updateScreen() {
        if (confirmDelay > 0 && --confirmDelay == 0) rebuild();
    }

    private void back() {
        if (view.applying()) return;
        if (readingFailure) {
            readingFailure = false;
            offset = 0;
            rebuild();
        } else if (confirmation != null) {
            confirmation = null;
            confirmDelay = 0;
            offset = 0;
            rebuild();
        } else {
            this.mc.displayGuiScreen(parent);
        }
    }

    @Override
    protected void onButton(GuiButton b) {
        if (!b.enabled) return;
        int id = b.id;
        if (id == BTN_BACK) {
            back();
            return;
        }
        if (id == BTN_RELEASE) {
            openReleasePage(displayedRelease);
            return;
        }
        // Dispatch only the action the player saw, even if a background check just finished.
        UpdateManager.View live = UpdateManager.view();
        if (view.state() != live.state() || !this.buttonList.contains(b)) return;
        if (id == BTN_FAILURE_DETAIL && view.state().isError() && !detailText.isEmpty()) {
            readingFailure = true;
            offset = 0;
            rebuild();
            return;
        }
        if (id == BTN_CHECK && confirmation == null && live.canCheck(true)) {
            localFeedback = "";
            UpdateManager.checkAsync(true);
            refresh();
            return;
        }
        if (id != BTN_DOWNLOAD && id != BTN_PREVIEW) return;
        localFeedback = "";
        if (id == BTN_PREVIEW) {
            if (!live.canOfferPreview() || view.preview() != live.preview()) return;
            confirmation = view.preview();
            confirmDelay = CONFIRM_DELAY_TICKS;
            offset = 0;
            rebuild();
            return;
        }
        switch (primary) {
            case CONFIRM_PREVIEW:
                if (confirmDelay > 0 || !live.canDownload(confirmation)) return;
                UpdateManager.downloadAsync(confirmation);
                confirmation = null;
                break;
            case APPLY:
                if (confirmDelay > 0 || !live.canApply()) return;
                UpdateManager.applyAsync(view, restart);
                refresh();
                break;
            case DOWNLOAD_STABLE:
                UpdateManager.downloadAsync(view.stable());
                break;
        }
    }

    private void openReleasePage(String url) {
        String target = (url == null || (!url.startsWith("https://") && !url.startsWith("http://")))
            ? UpdateManifest.FALLBACK_RELEASE_URL : url;
        localFeedback = DesktopActions.openUrl(target)
            ? L10n.tr("gtnhclienttweaks.update.openedRelease")
            : L10n.tr("gtnhclienttweaks.update.releaseUrlFallback", target);
    }

    protected void keyTyped(char key, int code) {
        if (code == 1) back();
        else if (notesMaxOffset() > 0) {
            if (code == 201) setNotesOffset(previousPage());
            else if (code == 200) moveNotes(-1);
            else if (code == 208 || code == 209) moveNotes(code == 209 ? capacity : 1);
            else if (code == 199) setNotesOffset(0);
            else if (code == 207) setNotesOffset(notesMaxOffset());
        }
    }

    public void drawScreen(int mx, int my, float dt) {
        drawDefaultBackground();
        refresh();
        if (readingFailure) {
            line(L10n.tr("gtnhclienttweaks.update.failure.details"), 0, UiChrome.TEXT_PRIMARY);
            drawHeader();
            drawNotes();
            super.drawScreen(mx, my, dt);
            return;
        }
        line(BOLD + L10n.tr("gtnhclienttweaks.update.title"), 0, UiChrome.TEXT_PRIMARY);
        drawHeader();

        UiChrome.centered(this.fontRendererObj, statusText, center, statusY, this.width - 12, statusColor);

        if (confirmation == null && view.state() == State.DOWNLOADING) {
            long dl = view.downloaded(), total = view.total();
            int cur = total > 0 ? (int) Math.min(1000L, 1000L * dl / total) : -1;
            UiChrome.drawActivityBar(center - notesWidth / 2 + NOTE_INSET, progressY,
                center + notesWidth / 2 - NOTE_INSET, progressY + 6,
                cur, 1000, System.currentTimeMillis());
            String progressText = total > 0
                ? String.format(Locale.ROOT, "%d%% (%.1f / %.1f KB)",
                    (int) Math.min(100L, 100L * dl / total), dl / 1024.0, total / 1024.0)
                : String.format(Locale.ROOT, "%.1f KB", dl / 1024.0);
            UiChrome.centered(this.fontRendererObj, progressText, center, progressY + 10, this.width - 12, UiChrome.TEXT_SUB);
        }

        if (!detailText.isEmpty()) {
            int visibleDetails = Math.min(view.state().isError() ? 1 : 2, detailLines.size());
            for (int i = 0; i < visibleDetails; i++) {
                String text = detailLines.get(i);
                if (i + 1 == visibleDetails && detailLines.size() > visibleDetails) text += "...";
                UiChrome.centered(this.fontRendererObj, UiChrome.ellipsis(this.fontRendererObj, text, notesWidth - 12),
                    center, detailY + i * 12, notesWidth - 12, detailColor);
            }
        }
        if (!rangeText.isEmpty()) {
            UiChrome.centered(this.fontRendererObj, UiChrome.ellipsis(this.fontRendererObj, rangeText, notesWidth - 12),
                center, rangeY, notesWidth - 12, UiChrome.TEXT_SUB);
        }
        drawNotes();
        if (!localFeedback.isEmpty()) {
            UiChrome.centered(this.fontRendererObj, localFeedback, center, feedbackY, this.width - 12, UiChrome.ACCENT_GOLD);
        }
        super.drawScreen(mx, my, dt);
    }

    private void drawNotes() {
        if (capacity == 0) return;
        int left = center - notesWidth / 2;
        UiChrome.drawFrame(left, notesTop, left + notesWidth, notesBottom,
            UiChrome.LIST_EDGE, readingFailure ? UiChrome.CARD_BG : UiChrome.LIST_BG);
        notes.draw(this.fontRendererObj, left, notesTop + 5, notesWidth, offset, capacity);
        if (notesMaxOffset() > 0) {
            int x = notesTrackX(), thumbY = notesThumbY();
            drawRect(x, notesTrackY(), x + TRACK_WIDTH, notesTrackY() + notesTrackHeight(), 0xff383838);
            drawRect(x, thumbY, x + TRACK_WIDTH, thumbY + notesThumbHeight(), 0xffbdbdbd);
        }
    }

    private void drawHeader() {
        if (combinedVersions) {
            String current = currentLabel + "  →  ";
            int currentWidth = this.fontRendererObj.getStringWidth(current);
            int targetWidth = this.fontRendererObj.getStringWidth(targetText);
            int x = center - (currentWidth + targetWidth) / 2;
            UiChrome.drawTrimmed(this.fontRendererObj, current, x, top + 16, currentWidth, 0xdddddd);
            UiChrome.drawTrimmed(this.fontRendererObj, targetText, x + currentWidth, top + 16, targetWidth, UiChrome.TEXT_PRIMARY);
            return;
        }
        UiChrome.versionLine(this.fontRendererObj, currentLabel, center, top + 16, this.width - 12, UiChrome.TEXT_SUB);
        if (!buildInfo.isEmpty())
            UiChrome.versionLine(this.fontRendererObj, buildInfo, center, top + 28, this.width - 12, UiChrome.TEXT_MUTED);
        if (!targetText.isEmpty()) line(targetText, buildInfo.isEmpty() ? 28 : 40,
            targetColor == UiChrome.TEXT_SUB ? UiChrome.TEXT_PRIMARY : targetColor);
    }

    private void line(String text, int dy, int color) {
        UiChrome.centered(this.fontRendererObj, text, center, top + dy, this.width - 12, color);
    }

    @Override
    protected void onWheel(int delta, int x, int y) {
        if (capacity == 0 || x < 0 || y < 0) return;
        int left = center - notesWidth / 2;
        if (x >= left && x < left + notesWidth && y >= notesTop && y < notesBottom) {
            if (delta > 0) setNotesOffset(Math.max(offset - 3, previousPage()));
            if (delta < 0) moveNotes(Math.min(3, capacity));
        }
    }

    private int notesMaxOffset() { return maxOffset; }

    private int previousPage() {
        return Layout.firstVisible(offset, notesTrackHeight(), notes::height);
    }

    private void setNotesOffset(int value) {
        offset = Math.max(0, Math.min(maxOffset, value));
        capacity = 0;
        int remaining = notesTrackHeight();
        while (offset + capacity < notes.size() && notes.height(offset + capacity) <= remaining)
            remaining -= notes.height(offset + capacity++);
        if (capacity == 0 && remaining >= NOTE_STEP && offset < notes.size()) capacity = 1;
    }
    private int notesTrackX() { return center - notesWidth / 2 + notesWidth - 7; }
    private int notesTrackY() { return notesTop + 3; }
    private int notesTrackHeight() { return Math.max(0, notesBottom - notesTop - 7); }
    private int notesThumbHeight() {
        int height = notesTrackHeight();
        return Math.max(6, (int) ((long) height * height / notesPixels));
    }
    private int notesThumbTravel() { return notesTrackHeight() - notesThumbHeight(); }
    private int notesThumbY() { return notesTrackY() + notesThumbTravel() * offset / notesMaxOffset(); }

    private void dragNotes(int y) {
        int travel = notesThumbTravel();
        if (travel <= 0) return;
        int position = Math.max(0, Math.min(travel, y - notesTrackY() - notesDrag));
        setNotesOffset((int) (((long) position * notesMaxOffset() + travel / 2) / travel));
    }

    @Override
    protected void mouseClicked(int x, int y, int button) {
        if (button == 0) {
            notesDrag = -1;
            if (notesMaxOffset() > 0 && x >= notesTrackX() - 2 && x < notesTrackX() + TRACK_WIDTH + 2
                    && y >= notesTrackY() && y < notesTrackY() + notesTrackHeight()) {
                int thumbY = notesThumbY();
                if (y >= thumbY && y < thumbY + notesThumbHeight()) {
                    notesDrag = y - thumbY;
                } else {
                    notesDrag = notesThumbHeight() / 2;
                    dragNotes(y);
                }
                return;
            }
        }
        super.mouseClicked(x, y, button);
    }

    @Override
    protected void mouseClickMove(int x, int y, int button, long held) {
        if (button == 0 && notesDrag >= 0 && notesMaxOffset() > 0) dragNotes(y);
        else super.mouseClickMove(x, y, button, held);
    }

    @Override
    protected void mouseMovedOrUp(int x, int y, int button) {
        if (button == 0) notesDrag = -1;
        super.mouseMovedOrUp(x, y, button);
    }

    private void moveNotes(int rows) {
        setNotesOffset(offset + rows);
    }

}
