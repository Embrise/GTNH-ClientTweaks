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
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.input.Mouse;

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

    private enum Action { NONE, DOWNLOAD_STABLE, REVIEW_PREVIEW, CONFIRM_PREVIEW, APPLY }

    private Action primary = Action.NONE;
    private final GuiScreen parent;
    private final Runnable recheck;
    private boolean readingFailure;
    private State shown;
    private UpdateManager.View view;
    private UpdateManifest shownStable;
    private UpdateManifest shownPreview;
    private UpdateManifest shownActive;
    private UpdateManifest confirmation;
    private static final int CONFIRM_DELAY_TICKS = 12;
    private int confirmDelay;
    private String localFeedback = "";
    private static final int NOTE_STEP = 12;
    private static final int HEADING_STEP = 15;
    private static final int ITEM_GAP = 4;
    private static final int PARAGRAPH_GAP = 5;
    private static final int TOPIC_GAP = 8;
    private static final String BOLD = "\u00a7l";
    private static final int NOTE_INSET = 14;
    private static final int LIST_INDENT = 5;
    private static final int LABEL_GAP = 5;
    private static final int BADGE_PADDING = 17;
    private static final int PANEL_GAP = 8;
    private static final int TRACK_WIDTH = 4;
    private static final int BODY_COLOR = 0xf7f7f7;

    // Authored note markers. Draw small pixel icons without relying on font coverage.
    private enum Badge {
        IMPORTANT(0xff293e59, 0xffadceff, 0x407e7e7c404040L, new String(new char[]{'重', '要'}), "Important"),
        NEW(0xff30452a, 0xffbce69e, 0x0008083e080800L, new String(new char[]{'新', '增'}), "New"),
        IMPROVED(0xff1c404d, 0xff91ddf4, 0x000f0305091020L, new String(new char[]{'优', '化'}), "Improved"),
        FIXED(0xff1d443b, 0xff91e6c6, 0x00010244281000L, new String(new char[]{'修', '复'}), "Fixed"),
        TIP(0xff3e3356, 0xffd7bcff, 0x0800180808081cL, new String(new char[]{'提', '示'}), "Tip");

        final int color, ink;
        final long icon;
        final String[] markers;

        Badge(int color, int ink, long icon, String... markers) {
            this.color = color;
            this.ink = ink;
            this.icon = icon;
            this.markers = markers;
        }

        static Badge find(String marker) {
            for (Badge badge : values())
                for (String name : badge.markers)
                    if (name.equals(marker)) return badge;
            return null;
        }
    }

    // One line of the real reader (or a small vertical gap), including its own
    // layout. No parallel text/indent/heading arrays to keep synchronized.
    static final class NoteLine {
        final String text, label;
        final int indent, height, color;
        final boolean heading;

        NoteLine(String text, int indent, int height, int color, boolean heading, String label) {
            this.text = text;
            this.indent = indent;
            this.height = height;
            this.color = color;
            this.heading = heading;
            this.label = label;
        }
    }

    private List<NoteLine> notes = Collections.emptyList();
    private int labelColumn;
    private int lastWidth, lastHeight;
    private int top, center, capacity, offset, notesTop, notesBottom, notesWidth;
    private int notesPixels, maxOffset;
    private int notesDrag = -1;
    private int statusY, progressY, detailY, feedbackY;
    private boolean wheelHandled, combinedVersions;
    private String targetText = "", statusText = "", detailText = "";
    private List<String> detailLines = Collections.emptyList();
    private int targetColor, statusColor, detailColor;

    private final boolean restart;

    public UpdateScreen(GuiScreen parent) {
        this(parent, UpdateManager.canRestart());
    }

    UpdateScreen(GuiScreen parent, boolean restart) {
        this(parent, restart, () -> UpdateManager.checkAsync(true));
    }

    // Rechecking always goes through the manager (the synthetic UI tests use its loopback endpoint).
    UpdateScreen(GuiScreen parent, boolean restart, Runnable recheck) {
        this.restart = restart;
        this.parent = parent;
        this.recheck = recheck;
    }

    @SuppressWarnings("unchecked")
    private GuiButton addBtn(int id, int bx, int by, int bw, String text) {
        GuiButton b = new GuiButton(id, bx, by, bw, 20, text);
        b.enabled = true;
        this.buttonList.add(b);
        return b;
    }

    public void initGui() {
        shown = null;
        refresh();
        Mouse.getDWheel();
    }

    private void refresh() {
        UpdateManager.View next = UpdateManager.view();
        State state = next.state;
        // A recheck clears the manager's manifests. Keep the last layout and scroll position
        // until the result arrives, but never let a stale action use the previous manifest.
        if (state == State.CHECKING && shown != null && shown != State.ERROR && !readingFailure && confirmation == null
                && this.width == lastWidth && this.height == lastHeight) {
            if (shown != State.CHECKING) {
                UpdateManifest retained = resolveNotesSource(shownStable, shownPreview, shownActive,
                    view.hasTrackedPrereleaseUpdate(), view.hasTrackedIncompatiblePrerelease());
                notesDrag = -1;
                shown = state;
                view = next;
                localFeedback = detailText = "";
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
        UpdateManifest stable = next.stable;
        UpdateManifest preview = next.preview;
        UpdateManifest active = next.active;
        if (confirmation != null && (!next.canOfferPreview() || confirmation != preview)) {
            confirmation = null;
        }
        if (state == shown && stable == shownStable && preview == shownPreview && active == shownActive
                && view != null && java.util.Objects.equals(view.detail, next.detail)
                && java.util.Objects.equals(view.conflict, next.conflict)
                && java.util.Objects.equals(view.pending, next.pending)
                && java.util.Objects.equals(view.current, next.current)
                && view.canReplace == next.canReplace
                && view.automaticReplacementSupported == next.automaticReplacementSupported
                && view.downloadError == next.downloadError && view.recoveryError == next.recoveryError
                && this.width == lastWidth && this.height == lastHeight) {
            view = next;
            return;
        }
        if (state != shown || stable != shownStable || preview != shownPreview || active != shownActive) {
            readingFailure = false;
            localFeedback = "";
            offset = 0;
        }
        if (state == State.READY_TO_APPLY && shown != null && shown != state) {
            confirmDelay = CONFIRM_DELAY_TICKS;
        }
        shown = state;
        view = next;
        shownStable = stable;
        shownPreview = preview;
        shownActive = active;
        lastWidth = this.width;
        lastHeight = this.height;
        rebuild();
    }

    private void rebuild() {
        notesDrag = -1;
        center = this.width / 2;
        notesWidth = Math.min(380, this.width - 20);
        if (readingFailure && shown == State.ERROR) {
            rebuildFailureReader();
            return;
        }
        UpdateManifest stable = shownStable;
        UpdateManifest preview = shownPreview;
        UpdateManifest active = shownActive;
        boolean trackedOk = confirmation == null && view.hasTrackedPrereleaseUpdate();
        boolean trackedBad = confirmation == null && view.hasTrackedIncompatiblePrerelease();
        boolean upToDateMain = confirmation == null && shown == State.UP_TO_DATE && !trackedOk && !trackedBad;
        boolean showStableLine = confirmation == null && !upToDateMain && stable != null
            && shown != State.CHECKING && shown != State.NO_MANIFEST && shown != State.IDLE
            && shown != State.ERROR;
        resolveTargetLine(stable, showStableLine);
        resolveStatusAndDetail(stable, preview, trackedOk, trackedBad, upToDateMain);

        UpdateManifest notesSource = resolveNotesSource(stable, preview, active, trackedOk, trackedBad);
        notes = notesSource != null && !notesSource.summary.isEmpty()
            ? wrapNotes(notesSource, notesWidth - 2 * NOTE_INSET)
            : Collections.emptyList();

        primary = primaryAction(trackedOk);
        boolean showPreviewEntry = confirmation == null && view.canOfferPreview() && !trackedOk && !trackedBad;
        boolean hasActionRow = primary != Action.NONE || showPreviewEntry || shown == State.ERROR;
        boolean downloading = confirmation == null && shown == State.DOWNLOADING;
        detailLines = UiChrome.wrapText(this.fontRendererObj, detailText, notesWidth - 12);
        int visibleDetails = Math.min(shown == State.ERROR ? 1 : 2, detailLines.size());

        int statusOffset = headerHeight();
        int cursor = statusOffset + 14;
        int progressOffset = cursor;
        if (downloading) cursor += 24;
        int detailOffset = cursor;
        if (visibleDetails > 0) cursor += 12 * visibleDetails + 2;

        int footerY = layoutReader(cursor, hasActionRow);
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
        for (int row = 0; row < notes.size(); row++) notesPixels += noteHeight(row);
        int pixels = Math.max(0, Math.min(notesPixels, readerRoom));
        int readerOffset = header + PANEL_GAP;
        int readerHeight = pixels >= NOTE_STEP ? pixels + 7 : 0;
        int beforeActions = readerHeight > 0 ? readerOffset + readerHeight : header;
        int footerOffset = beforeActions + PANEL_GAP + (actionRow ? 26 : 0);
        top = Math.max(PANEL_GAP, (this.height - footerOffset - 20) / 2);
        notesTop = top + readerOffset;
        notesBottom = notesTop + readerHeight;
        maxOffset = 0;
        if (readerHeight > 0 && pixels < notesPixels) {
            int remaining = pixels;
            maxOffset = notes.size();
            while (maxOffset > 0 && noteHeight(maxOffset - 1) <= remaining)
                remaining -= noteHeight(--maxOffset);
        }
        setNotesOffset(offset);
        int footerY = top + footerOffset;
        feedbackY = footerY + 24;
        return footerY;
    }

    private String currentLabel() {
        return L10n.tr("gtnhclienttweaks.update.current", ModVersion.displayVersion(view.current));
    }

    private String versionTransition() {
        return currentLabel() + "  →  " + targetText;
    }

    private int headerHeight() {
        combinedVersions = !targetText.isEmpty() && targetColor == UiChrome.TEXT_SUB
            && this.fontRendererObj.getStringWidth(versionTransition()) <= notesWidth;
        return targetText.isEmpty() || combinedVersions ? 28 : 42;
    }

    /** A failed download's active manifest is display-only, never a new download action. */
    private UpdateManifest failedTarget() {
        return shown == State.ERROR && view.downloadError ? shownActive : null;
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
        } else if (shown == State.DOWNLOADING || shown == State.READY_TO_APPLY) {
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
        notes = new ArrayList<>();
        int maxWidth = notesWidth - 2 * NOTE_INSET;
        // Keep even unbroken paths/error tokens readable. Do not interpret the error as release notes.
        for (String line : UiChrome.wrapText(this.fontRendererObj, detailText, maxWidth)) {
            if (this.fontRendererObj.getStringWidth(line) > maxWidth) {
                for (String part : UiChrome.wrapPath(this.fontRendererObj, line, maxWidth))
                    notes.add(new NoteLine(part, 0, NOTE_STEP, BODY_COLOR, false, null));
            } else notes.add(new NoteLine(line, 0, NOTE_STEP, BODY_COLOR, false, null));
        }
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
            String conflict = view.conflict;
            if (conflict != null) {
                statusText = L10n.tr("gtnhclienttweaks.update.state.previewIncompatible",
                    stage, ModVersion.displayVersion(confirmation.version));
                statusColor = UiChrome.ACCENT_RED;
                detailText = conflict;
                detailColor = UiChrome.ACCENT_RED;
            } else {
                statusText = L10n.tr("gtnhclienttweaks.update.previewWarning", stage);
                statusColor = UiChrome.ACCENT_GOLD;
                if (!view.canReplace) {
                    detailText = L10n.tr("gtnhclienttweaks.update.manualDownloadHint");
                }
            }
            return;
        }

        if (upToDateMain) {
            String current = view.current;
            if (stable == null || VersionRules.isSameStableRelease(stable.version, current)) {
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
            if (!view.canReplace) {
                detailText = L10n.tr("gtnhclienttweaks.update.manualDownloadHint");
            }
            return;
        }
        if (trackedBad) {
            statusText = L10n.tr("gtnhclienttweaks.update.state.previewIncompatible",
                ModVersion.stageName(preview.version), ModVersion.displayVersion(preview.version));
            statusColor = UiChrome.ACCENT_RED;
            detailText = view.conflict != null ? view.conflict : "";
            detailColor = UiChrome.ACCENT_RED;
            return;
        }

        switch (shown) {
            case CHECKING:
                statusText = L10n.tr("gtnhclienttweaks.update.state.checking");
                break;
            case NO_MANIFEST:
                statusText = L10n.tr("gtnhclienttweaks.update.state.noManifest");
                break;
            case UPDATE_AVAILABLE:
                statusText = L10n.tr("gtnhclienttweaks.update.state.available");
                statusColor = UiChrome.ACCENT_GREEN;
                if (VersionRules.isDevelopment(view.current)) {
                    detailText = L10n.tr("gtnhclienttweaks.update.mgr.internalReadOnly");
                } else if (!view.canReplace) {
                    detailText = L10n.tr("gtnhclienttweaks.update.manualDownloadHint");
                }
                break;
            case INCOMPATIBLE_UPDATE:
                statusText = L10n.tr("gtnhclienttweaks.update.state.incompatible");
                statusColor = UiChrome.ACCENT_RED;
                detailText = view.detail;
                detailColor = UiChrome.ACCENT_RED;
                break;
            case DOWNLOADING:
                statusText = L10n.tr("gtnhclienttweaks.update.state.downloading");
                break;
            case READY_TO_APPLY:
                statusText = L10n.tr("gtnhclienttweaks.update.state.ready");
                statusColor = UiChrome.ACCENT_GREEN;
                if (!view.automaticReplacementSupported) {
                    detailText = L10n.tr("gtnhclienttweaks.update.runtimeManualApply");
                } else if (!view.canReplace) {
                    detailText = L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable");
                }
                break;
            case ERROR:
                statusText = L10n.tr(view.recoveryError ? "gtnhclienttweaks.update.state.recoveryError"
                    : view.downloadError ? "gtnhclienttweaks.update.state.downloadError"
                    : "gtnhclienttweaks.update.state.checkError");
                statusColor = UiChrome.ACCENT_RED;
                detailText = view.detail;
                detailColor = UiChrome.ACCENT_RED;
                break;
            default:
                statusText = L10n.tr(VersionRules.isDevelopment(view.current)
                    ? "gtnhclienttweaks.update.mgr.internalReadOnly" : "gtnhclienttweaks.update.state.idle");
        }
    }

    private UpdateManifest resolveNotesSource(
        UpdateManifest stable,
        UpdateManifest preview,
        UpdateManifest active,
        boolean trackedOk,
        boolean trackedBad
    ) {
        if (confirmation != null) return confirmation;
        if (trackedOk || trackedBad) return preview;
        if (shown == State.UPDATE_AVAILABLE || shown == State.INCOMPATIBLE_UPDATE) return stable;
        if (shown == State.DOWNLOADING || shown == State.READY_TO_APPLY)
            return active != null && active.version.equals(view.getEffectiveTargetVersion()) ? active : null;
        return null;
    }

    private Action primaryAction(boolean trackedPreview) {
        if (VersionRules.isDevelopment(view.current)) return Action.NONE;
        if (confirmation != null) return Action.CONFIRM_PREVIEW;
        if (shown == State.READY_TO_APPLY) return view.automaticReplacementSupported && view.canReplace ? Action.APPLY : Action.NONE;
        if (trackedPreview) return Action.REVIEW_PREVIEW;
        if (shown == State.UPDATE_AVAILABLE) return Action.DOWNLOAD_STABLE;
        return Action.NONE;
    }

    private boolean canCheck() {
        return confirmation == null && shown != State.CHECKING
            && shown != State.DOWNLOADING && shown != State.READY_TO_APPLY;
    }

    private void buildFooter(int y) {
        int width = Math.min(100, (notesWidth - 10) / 3);
        int left = center - (3 * width + 10) / 2;
        addBtn(BTN_RELEASE, left, y, width, L10n.tr("gtnhclienttweaks.update.btn.openRelease"));
        addBtn(BTN_CHECK, left + width + 5, y, width, L10n.tr(shown == State.ERROR
            ? "gtnhclienttweaks.update.btn.recheck" : "gtnhclienttweaks.update.btn.checkNow"))
            .enabled = canCheck();
        addBtn(BTN_BACK, left + 2 * (width + 5), y, width, L10n.tr("gtnhclienttweaks.update.btn.back"));
    }

    private void buildActions(int y, boolean offerPreview) {
        if (shown == State.ERROR) {
            addBtn(BTN_FAILURE_DETAIL, center - 100, y, 200,
                L10n.tr("gtnhclienttweaks.update.btn.failureDetail")).enabled = !detailText.isEmpty();
            return;
        }
        boolean pair = primary != Action.NONE && offerPreview;
        int width = pair ? Math.min(150, (notesWidth - 10) / 2) : 200;
        if (primary != Action.NONE) {
            String label;
            boolean enabled;
            switch (primary) {
                case CONFIRM_PREVIEW:
                    label = L10n.tr("gtnhclienttweaks.update.btn.confirmPreview");
                    enabled = confirmDelay == 0 && view.conflict == null
                        && view.canReplace;
                    break;
                case APPLY:
                    label = L10n.tr(restart ? "gtnhclienttweaks.update.btn.restart"
                        : "gtnhclienttweaks.update.btn.apply");
                    enabled = confirmDelay == 0;
                    break;
                default:
                    UpdateManifest target = primary == Action.REVIEW_PREVIEW ? shownPreview : shownStable;
                    label = L10n.tr(primary == Action.REVIEW_PREVIEW
                        ? "gtnhclienttweaks.update.btn.viewVersion" : "gtnhclienttweaks.update.btn.downloadVersion",
                        ModVersion.displayVersion(target.version));
                    enabled = view.canReplace;
            }
            GuiButton action = addBtn(BTN_DOWNLOAD, center - (pair ? width + 5 : width / 2), y, width, label);
            action.enabled = enabled;
        }
        if (offerPreview) {
            addBtn(BTN_PREVIEW, center + (pair ? 5 : -width / 2), y, width,
                L10n.tr("gtnhclienttweaks.update.btn.viewVersion", ModVersion.displayVersion(shownPreview.version)));
        }
    }

    // A second download click must not confirm a preview or quit the game.
    public void updateScreen() {
        if (confirmDelay > 0 && --confirmDelay == 0) rebuild();
    }

    private void back() {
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
            openReleasePage(confirmation != null ? confirmation.releaseUrl : view.getEffectiveReleaseUrl());
            return;
        }
        // Dispatch only the action the player saw, even if a background check just finished.
        UpdateManager.View live = UpdateManager.view();
        if (shown != live.state || !this.buttonList.contains(b)) return;
        if (id == BTN_FAILURE_DETAIL && shown == State.ERROR && !detailText.isEmpty()) {
            readingFailure = true;
            offset = 0;
            rebuild();
            return;
        }
        if (id == BTN_CHECK && canCheck()) {
            localFeedback = "";
            recheck.run();
            refresh();
            return;
        }
        if (id != BTN_DOWNLOAD && id != BTN_PREVIEW) return;
        localFeedback = "";
        switch (id == BTN_PREVIEW ? Action.REVIEW_PREVIEW : primary) {
            case REVIEW_PREVIEW:
                if (!live.canOfferPreview() || shownPreview != live.preview) return;
                confirmation = shownPreview;
                confirmDelay = CONFIRM_DELAY_TICKS;
                offset = 0;
                rebuild();
                break;
            case CONFIRM_PREVIEW:
                if (confirmDelay > 0 || confirmation != live.preview) return;
                UpdateManager.downloadAsync(confirmation);
                confirmation = null;
                break;
            case APPLY:
                if (confirmDelay > 0 || !live.automaticReplacementSupported || !live.canReplace) return;
                if (UpdateManager.applyAndShutdownMinecraft(restart)) {
                    b.enabled = false;
                } else {
                    localFeedback = L10n.tr("gtnhclienttweaks.update.launchApplierFailed");
                }
                break;
            case DOWNLOAD_STABLE:
                UpdateManager.downloadAsync(shownStable);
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
            if (code == 200 || code == 201) moveNotes(code == 201 ? -capacity : -1);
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

        if (confirmation == null && shown == State.DOWNLOADING) {
            long dl = view.downloaded, total = view.total;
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
            int visibleDetails = Math.min(shown == State.ERROR ? 1 : 2, detailLines.size());
            for (int i = 0; i < visibleDetails; i++) {
                String text = detailLines.get(i);
                if (i + 1 == visibleDetails && detailLines.size() > visibleDetails) text += "...";
                UiChrome.centered(this.fontRendererObj, UiChrome.ellipsis(this.fontRendererObj, text, notesWidth - 12),
                    center, detailY + i * 12, notesWidth - 12, detailColor);
            }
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
        int y = notesTop + 5;
        for (int i = 0; i < capacity; i++) {
            NoteLine row = notes.get(offset + i);
            if (!row.text.isEmpty()) {
                int x = left + NOTE_INSET + row.indent;
                if (row.label != null) {
                    drawBadge(row.label, x - labelColumn, y);
                }
                UiChrome.drawTrimmed(this.fontRendererObj, (row.heading ? BOLD : "") + row.text,
                    x, y, notesWidth - (x - left) - NOTE_INSET, row.color);
            }
            y += row.height;
        }
        if (notesMaxOffset() > 0) {
            int x = notesTrackX(), thumbY = notesThumbY();
            drawRect(x, notesTrackY(), x + TRACK_WIDTH, notesTrackY() + notesTrackHeight(), 0xff383838);
            drawRect(x, thumbY, x + TRACK_WIDTH, thumbY + notesThumbHeight(), 0xffbdbdbd);
        }
    }

    private void drawHeader() {
        if (combinedVersions) {
            String current = currentLabel() + "  →  ";
            int currentWidth = this.fontRendererObj.getStringWidth(current);
            int targetWidth = this.fontRendererObj.getStringWidth(targetText);
            int x = center - (currentWidth + targetWidth) / 2;
            UiChrome.drawTrimmed(this.fontRendererObj, current, x, top + 16, currentWidth, 0xdddddd);
            UiChrome.drawTrimmed(this.fontRendererObj, targetText, x + currentWidth, top + 16, targetWidth, UiChrome.TEXT_PRIMARY);
            return;
        }
        UiChrome.versionLine(this.fontRendererObj, currentLabel(), center, top + 16, this.width - 12);
        if (!targetText.isEmpty()) line(targetText, 28, targetColor == UiChrome.TEXT_SUB ? UiChrome.TEXT_PRIMARY : targetColor);
    }

    private void line(String text, int dy, int color) {
        UiChrome.centered(this.fontRendererObj, text, center, top + dy, this.width - 12, color);
    }

    public void handleInput() {
        int accumulated = Mouse.getDWheel();
        wheelHandled = false;
        super.handleInput();
        if (!wheelHandled) wheel(accumulated, Mouse.getX(), Mouse.getY());
    }

    public void handleMouseInput() {
        int delta = Mouse.getEventDWheel();
        super.handleMouseInput();
        if (delta != 0) {
            wheelHandled = true;
            wheel(delta, Mouse.getEventX(), Mouse.getEventY());
        }
    }

    private void wheel(int delta, int nativeX, int nativeY) {
        int dw = this.mc.displayWidth, dh = this.mc.displayHeight;
        if (delta == 0 || capacity == 0 || dw <= 0 || dh <= 0
                || nativeX < 0 || nativeY < 0 || nativeX >= dw || nativeY >= dh) return;
        int x = nativeX * this.width / dw;
        int y = this.height - nativeY * this.height / dh - 1;
        int left = center - notesWidth / 2;
        if (x >= left && x < left + notesWidth && y >= notesTop && y < notesBottom)
            moveNotes(-3 * Integer.signum(delta));
    }

    private int noteHeight(int row) { return notes.get(row).height; }

    private int notesMaxOffset() { return maxOffset; }

    private void setNotesOffset(int value) {
        offset = Math.max(0, Math.min(maxOffset, value));
        capacity = 0;
        int remaining = notesTrackHeight();
        while (offset + capacity < notes.size() && noteHeight(offset + capacity) <= remaining)
            remaining -= noteHeight(offset + capacity++);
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

    private List<NoteLine> wrapNotes(UpdateManifest source, int maxWidth) {
        FontRenderer fr = this.fontRendererObj;
        Map<String, String> groups = source.notesSince(view.current);
        labelColumn = 0;
        for (String text : groups.values()) {
            for (Badge badge : Badge.values()) {
                for (String marker : badge.markers) {
                    if (text.contains("【" + marker + "】"))
                        labelColumn = Math.max(labelColumn, fr.getStringWidth(marker));
                }
            }
        }
        labelColumn += BADGE_PADDING + LABEL_GAP;
        List<NoteLine> lines = new ArrayList<>();
        for (Map.Entry<String, String> group : groups.entrySet()) {
            if (groups.size() > 1) {
                if (!lines.isEmpty()) lines.add(new NoteLine("", 0, TOPIC_GAP, 0, false, null));
                lines.add(new NoteLine(ModVersion.displayVersion(group.getKey()), 0, HEADING_STEP,
                    UiChrome.TEXT_PRIMARY, true, null));
            }
            appendText(lines, fr, group.getValue(), maxWidth);
        }
        return lines;
    }

    private void drawBadge(String marker, int x, int y) {
        Badge badge = Badge.find(marker);
        int width = labelColumn - LABEL_GAP;
        drawRect(x, y - 1, x + width, y + 9, badge.color);
        for (int row = 0; row < 7; row++) {
            int bits = (int) (badge.icon >> (8 * (6 - row)));
            for (int col = 0; col < 7; col++) {
                if ((bits & (64 >> col)) != 0)
                    drawRect(x + 3 + col, y + 1 + row, x + 4 + col, y + 2 + row, badge.ink);
            }
        }
        UiChrome.centered(this.fontRendererObj, marker, x + 14 + (width - BADGE_PADDING) / 2, y,
            width - BADGE_PADDING, badge.ink);
    }

    private void appendText(List<NoteLine> lines, FontRenderer fr, String text, int maxWidth) {
        boolean paragraph = false;
        BreakIterator breaks = BreakIterator.getLineInstance(Locale.ROOT);
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                paragraph = true;
                continue;
            }
            String para = line.replaceFirst("^[-*+\\u2022\\u00b7]\\s+", "");
            boolean item = !para.equals(line) || para.matches("^\\d+[.)]\\s+.*");
            boolean topic = !item && para.length() > 2 && para.startsWith("【")
                && para.indexOf('】') == para.length() - 1;
            if (!lines.isEmpty()) {
                NoteLine previous = lines.get(lines.size() - 1);
                int gap = topic ? TOPIC_GAP : paragraph ? PARAGRAPH_GAP : item ? ITEM_GAP : 0;
                if (gap > 0 && !previous.heading && !previous.text.isEmpty())
                    lines.add(new NoteLine("", 0, gap, 0, false, null));
            }
            paragraph = false;
            int indent = item ? LIST_INDENT * (Character.isWhitespace(raw.charAt(0)) ? 2 : 1) : 0;
            if (topic) para = para.substring(1, para.length() - 1);
            String label = null;
            if (!topic && para.startsWith("【")) {
                int close = para.indexOf('】');
                if (close > 1 && close + 1 < para.length()) {
                    String marker = para.substring(1, close);
                    String body = para.substring(close + 1).trim();
                    if (Badge.find(marker) != null && !body.isEmpty()
                            && maxWidth - indent - labelColumn >= fr.getStringWidth(marker)) {
                        label = marker;
                        indent = Math.max(0, indent - LIST_INDENT) + labelColumn;
                        para = body;
                    }
                }
            }
            int available = Math.max(1, maxWidth - indent);
            // Respect legal Unicode line breaks. Only rebalance a short final
            // fragment; do not force per-version line breaks into the source.
            breaks.setText(para);
            String style = topic ? BOLD : "";
            for (int from = 0; from < para.length();) {
                int fit = from;
                while (fit < para.length()) {
                    int next = fit + Character.charCount(para.codePointAt(fit));
                    if (fit > from && fr.getStringWidth(style + para.substring(from, next)) > available) break;
                    fit = next;
                }
                int end = fit == para.length() ? fit : breaks.preceding(fit + 1);
                if (end <= from) end = fit;
                while (end < para.length() && para.length() - end < available
                        && fr.getStringWidth(style + para.substring(end)) < Math.min(36, available / 4)) {
                    int earlier = breaks.preceding(end);
                    if (earlier <= from || fr.getStringWidth(style + para.substring(from, earlier)) < available * 2 / 3
                            || fr.getStringWidth(style + para.substring(earlier)) > available) break;
                    end = earlier;
                }
                lines.add(new NoteLine(para.substring(from, end), indent, topic ? HEADING_STEP : NOTE_STEP,
                    topic ? UiChrome.ACCENT_BLUE : BODY_COLOR, topic, from == 0 ? label : null));
                from = end;
            }
        }
    }
}
