package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.update.UpdateManager.State;
import gtnhclienttweaks.update.UpdateVersion;
import org.lwjgl.input.Mouse;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Collections;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

public final class UpdateScreen extends GuiScreen {
    private final GuiScreen parent;
    private State shown;
    private UpdateManifest confirmation;
    private UpdateManifest manifest;
    private String localFeedback = "";
    private List<String> notes = Collections.emptyList();
    private int top, center, capacity, offset, notesTop, notesWidth;
    private boolean wheelHandled;

    public UpdateScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private GuiButton addBtn(int id, int bx, int by, int bw, String text) {
        GuiButton b = new GuiButton(id, bx, by, bw, 20, text);
        field_146292_n.add(b);
        return b;
    }

    public void func_73866_w_() {
        shown = null;
        refresh();
        Mouse.getDWheel();
    }

    private void refresh() {
        State state = UpdateManager.getState();
        if (confirmation != null && (!UpdateManager.canOfferPreview() || confirmation != UpdateManager.getPreview()))
            confirmation = null;
        UpdateManifest latest = confirmation != null ? confirmation : UpdateManager.getLatestManifest();
        if (state == shown && manifest == latest) return;
        shown = state;
        manifest = latest;
        localFeedback = "";
        center = field_146294_l / 2;
        notesWidth = Math.min(400, field_146294_l - 16);
        notes = manifest != null && !manifest.summary.isEmpty() &&
            (confirmation != null || shown == State.UPDATE_AVAILABLE || shown == State.INCOMPATIBLE_UPDATE || shown == State.READY_TO_APPLY)
            ? wrapText(field_146289_q, manifest.summary, notesWidth - 22) : Collections.emptyList();
        offset = 0;
        capacity = Math.min(notes.size(), Math.max(1, Math.min(12, (field_146295_m - 180) / 11)));
        int height = 144 + (capacity == 0 ? 0 : 26 + capacity * 11);
        top = (field_146295_m - height) / 2;
        notesTop = top + 78;
        int row = top + height - 46;
        field_146292_n.clear();
        String action;
        boolean enabled = true;
        if (confirmation != null) {
            action = L10n.tr("gtnhclienttweaks.update.btn.confirmPreview");
            enabled = UpdateManager.getPreviewConflict() == null && UpdateManager.getActiveRunningJar() != null;
        } else switch (shown) {
            case CHECKING: action = L10n.tr("gtnhclienttweaks.update.btn.checking"); enabled = false; break;
            case DOWNLOADING: action = L10n.tr("gtnhclienttweaks.update.btn.downloading"); enabled = false; break;
            case READY_TO_APPLY:
                enabled = field_146297_k.field_71441_e == null;
                action = L10n.tr(enabled ? "gtnhclienttweaks.update.btn.apply" : "gtnhclienttweaks.update.btn.exitWorld");
                break;
            case UPDATE_AVAILABLE:
                action = L10n.tr(UpdateManager.getActiveRunningJar() != null
                    ? "gtnhclienttweaks.update.btn.download" : "gtnhclienttweaks.update.btn.recheck");
                break;
            case ERROR: action = L10n.tr("gtnhclienttweaks.update.btn.retry"); break;
            case IDLE: action = L10n.tr("gtnhclienttweaks.update.btn.checkNow"); break;
            default: action = L10n.tr("gtnhclienttweaks.update.btn.recheck");
        }
        addBtn(1, center - 155, row, 150, action).field_146124_l = enabled;
        addBtn(3, center + 5, row, 150, L10n.tr("gtnhclienttweaks.update.btn.openRelease")).field_146124_l = true;
        boolean offer = confirmation == null && UpdateManager.canOfferPreview();
        if (offer) {
            addBtn(5, center - 155, row + 26, 206,
                L10n.tr("gtnhclienttweaks.update.btn.preview", UpdateManager.getPreview().version)).field_146124_l = true;
        }
        addBtn(4, center + (offer ? 55 : -100), row + 26, offer ? 100 : 200,
            L10n.tr(confirmation == null ? "gtnhclienttweaks.update.btn.back" : "gtnhclienttweaks.update.btn.cancel")).field_146124_l = true;
    }

    private void back() {
        if (confirmation == null) field_146297_k.func_147108_a(parent);
        else {
            confirmation = null;
            refresh();
        }
    }

    protected void func_146284_a(GuiButton b) {
        if (!b.field_146124_l) return;
        if (b.field_146127_k == 4) back();
        else if (b.field_146127_k == 5 && UpdateManager.canOfferPreview()) {
            confirmation = UpdateManager.getPreview();
            refresh();
        }
        else if (b.field_146127_k == 3) openReleasePage(confirmation == null ? UpdateManager.getEffectiveReleaseUrl() : confirmation.releaseUrl);
        else if (b.field_146127_k == 1 && shown == UpdateManager.getState()) {
            localFeedback = "";
            if (confirmation != null) {
                UpdateManager.downloadAsync(confirmation);
                refresh();
            } else if (shown == State.READY_TO_APPLY) {
                if (field_146297_k.field_71441_e == null && !UpdateManager.applyAndShutdownMinecraft())
                    localFeedback = L10n.tr("gtnhclienttweaks.update.launchApplierFailed");
            } else if (shown == State.UPDATE_AVAILABLE && UpdateManager.getActiveRunningJar() != null) {
                UpdateManager.downloadAsync(manifest);
            } else UpdateManager.checkAsync(true);
        }
    }

    private void openReleasePage(String url) {
        String target = (url == null || (!url.startsWith("https://") && !url.startsWith("http://")))
            ? UpdateManifest.FALLBACK_RELEASE_URL : url;
        localFeedback = DesktopActions.openUrl(target)
            ? L10n.tr("gtnhclienttweaks.update.openedRelease")
            : L10n.tr("gtnhclienttweaks.update.releaseUrlFallback", target);
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) back();
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        refresh();
        line(L10n.tr("gtnhclienttweaks.update.title"), 0, UiChrome.TEXT_PRIMARY);
        line(L10n.tr("gtnhclienttweaks.update.current", UpdateManager.getCurrentVersion()), 21, UiChrome.TEXT_SUB);
        String target = confirmation == null ? UpdateManager.getEffectiveTargetVersion() : confirmation.version;
        if (!target.isEmpty() && shown != State.ERROR && shown != State.NO_MANIFEST && shown != State.CHECKING) {
            String latestText = (manifest != null && !manifest.gtnhRange.isEmpty())
                ? L10n.tr("gtnhclienttweaks.update.latestRange", target, manifest.gtnhRange)
                : L10n.tr("gtnhclienttweaks.update.latest", target);
            if (UpdateVersion.isPrerelease(target))
                latestText = L10n.tr("gtnhclienttweaks.update.previewTarget", target);
            line(latestText, 35, UiChrome.TEXT_SUB);
        }
        if (confirmation != null) {
            line(L10n.tr("gtnhclienttweaks.update.previewWarning"), 54, UiChrome.ACCENT_GOLD);
        } else line(stateLabel(target), 54, stateColor(shown));
        String detail = localFeedback;
        if (confirmation != null && detail.isEmpty()) {
            if (UpdateManager.getPreviewConflict() != null) detail = UpdateManager.getPreviewConflict();
            else if (UpdateManager.getActiveRunningJar() == null) detail = L10n.tr("gtnhclienttweaks.update.manualDownloadHint");
            else detail = L10n.tr("gtnhclienttweaks.update.previewExit");
        }
        if (detail.isEmpty() && (shown == State.ERROR || shown == State.INCOMPATIBLE_UPDATE))
            detail = UpdateManager.getStatusDetail();
        if (detail.isEmpty() && shown == State.UPDATE_AVAILABLE && UpdateManager.getActiveRunningJar() == null)
            detail = L10n.tr("gtnhclienttweaks.update.manualDownloadHint");
        if (shown == State.DOWNLOADING) {
            long dl = UpdateManager.getDownloadedBytes(), total = UpdateManager.getTotalBytes();
            int y = top + 70;
            func_73734_a(center - 150, y, center + 150, y + 5, 0xff404040);
            if (total > 0) {
                int fill = (int) Math.min(300, 300.0 * dl / total);
                func_73734_a(center - 150, y, center - 150 + fill, y + 5, 0xff80ff20);
            }
            detail = String.format(Locale.ROOT, "%.1f KB", dl / 1024.0)
                + (total > 0 ? String.format(Locale.ROOT, " / %.1f KB", total / 1024.0) : "");
        }
        if (capacity > 0) {
            int left = center - notesWidth / 2;
            String notesTitle = notes.size() > capacity
                ? L10n.tr("gtnhclienttweaks.update.notesRange", offset + 1, offset + capacity, notes.size())
                : L10n.tr("gtnhclienttweaks.update.notes");
            line(notesTitle, 67, UiChrome.TEXT_PRIMARY);
            func_73734_a(left, notesTop, left + notesWidth, notesTop + capacity * 11 + 7, UiChrome.CARD_BG);
            for (int i = 0; i < capacity; i++)
                UiChrome.drawTrimmed(field_146289_q, notes.get(offset + i), left + 8, notesTop + 4 + i * 11,
                    notesWidth - 22, UiChrome.TEXT_SUB);
            if (notes.size() > capacity) {
                int h = capacity * 11;
                int thumb = Math.max(6, h * capacity / notes.size());
                int y = notesTop + 3 + (h - thumb) * offset / (notes.size() - capacity);
                func_73734_a(left + notesWidth - 5, y, left + notesWidth - 2, y + thumb, 0xffaaaaaa);
            }
        }
        line(detail, 84 + (capacity == 0 ? 0 : 26 + capacity * 11), UiChrome.ACCENT_GOLD);
        super.func_73863_a(mx, my, dt);
    }

    private void line(String text, int dy, int color) {
        UiChrome.centered(field_146289_q, text, center, top + dy, field_146294_l - 12, color);
    }

    public void func_146269_k() {
        int accumulated = Mouse.getDWheel();
        wheelHandled = false;
        super.func_146269_k();
        if (!wheelHandled) wheel(accumulated);
    }

    public void func_146274_d() {
        int delta = Mouse.getEventDWheel();
        super.func_146274_d();
        if (delta != 0) {
            wheelHandled = true;
            wheel(delta);
        }
    }

    private void wheel(int delta) {
        offset = Math.max(0, Math.min(notes.size() - capacity, offset - Integer.signum(delta)));
    }

    private String stateLabel(String target) {
        switch (shown) {
            case CHECKING: return L10n.tr("gtnhclienttweaks.update.state.checking");
            case UP_TO_DATE:
                if (UpdateVersion.isPrerelease(UpdateManager.getCurrentVersion()))
                    return L10n.tr("gtnhclienttweaks.update.state.noNewStable");
                if (UpdateManager.getCurrentVersion().contains("-dev") && !target.isEmpty() &&
                        UpdateVersion.compareVersion(UpdateManager.getCurrentVersion(), target) > 0)
                    return L10n.tr("gtnhclienttweaks.update.state.devAhead");
                return L10n.tr("gtnhclienttweaks.update.state.upToDate");
            case NO_MANIFEST: return L10n.tr("gtnhclienttweaks.update.state.noManifest");
            case UPDATE_AVAILABLE: return L10n.tr("gtnhclienttweaks.update.state.available");
            case INCOMPATIBLE_UPDATE: return L10n.tr("gtnhclienttweaks.update.state.incompatible");
            case DOWNLOADING: return L10n.tr("gtnhclienttweaks.update.state.downloading");
            case READY_TO_APPLY: return L10n.tr("gtnhclienttweaks.update.state.ready");
            case ERROR: return L10n.tr("gtnhclienttweaks.update.state.error");
            default: return L10n.tr("gtnhclienttweaks.update.state.idle");
        }
    }

    private static int stateColor(UpdateManager.State st) {
        switch (st) {
            case UP_TO_DATE:
            case READY_TO_APPLY: return UiChrome.ACCENT_GREEN;
            case UPDATE_AVAILABLE:
            case DOWNLOADING: return UiChrome.ACCENT_GOLD;
            case INCOMPATIBLE_UPDATE:
            case ERROR: return UiChrome.ACCENT_RED;
            default: return UiChrome.TEXT_SUB;
        }
    }

    private static List<String> wrapText(FontRenderer fr, String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        for (String para : text.split("\\r?\\n")) {
            if (para.isEmpty()) {
                lines.add("");
                continue;
            }
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < para.length(); i++) {
                char c = para.charAt(i);
                if (fr.func_78256_a(cur.toString() + c) > maxWidth && cur.length() > 0) {
                    lines.add(cur.toString());
                    cur.setLength(0);
                }
                cur.append(c);
            }
            if (cur.length() > 0) lines.add(cur.toString());
        }
        return lines;
    }
}
