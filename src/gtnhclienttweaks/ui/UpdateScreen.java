package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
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
        UpdateManifest latest = UpdateManager.getLatestManifest();
        if (state == shown && manifest == latest) return;
        shown = state;
        manifest = latest;
        localFeedback = "";
        center = field_146294_l / 2;
        notesWidth = Math.min(400, field_146294_l - 16);
        notes = manifest != null && !manifest.summary.isEmpty() &&
            (shown == State.UPDATE_AVAILABLE || shown == State.INCOMPATIBLE_UPDATE || shown == State.READY_TO_APPLY)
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
        switch (shown) {
            case CHECKING: action = "正在检查..."; enabled = false; break;
            case DOWNLOADING: action = "正在下载..."; enabled = false; break;
            case READY_TO_APPLY:
                enabled = field_146297_k.field_71441_e == null;
                action = enabled ? "退出并应用更新" : "请先退出世界";
                break;
            case UPDATE_AVAILABLE:
                action = UpdateManager.getActiveRunningJar() != null ? "下载更新" : "重新检查";
                break;
            case ERROR: action = "重试"; break;
            case IDLE: action = "立即检查"; break;
            default: action = "重新检查";
        }
        addBtn(1, center - 155, row, 150, action).field_146124_l = enabled;
        addBtn(3, center + 5, row, 150, "打开发布页").field_146124_l = true;
        addBtn(4, center - 100, row + 26, 200, "返回").field_146124_l = true;
    }

    protected void func_146284_a(GuiButton b) {
        if (!b.field_146124_l) return;
        if (b.field_146127_k == 4) field_146297_k.func_147108_a(parent);
        else if (b.field_146127_k == 3) openReleasePage(UpdateManager.getEffectiveReleaseUrl());
        else if (b.field_146127_k == 1 && shown == UpdateManager.getState()) {
            localFeedback = "";
            if (shown == State.READY_TO_APPLY) {
                if (field_146297_k.field_71441_e == null && !UpdateManager.applyAndShutdownMinecraft())
                    localFeedback = "启动更新程序失败，请前往发布页手动下载";
            } else if (shown == State.UPDATE_AVAILABLE && UpdateManager.getActiveRunningJar() != null) {
                UpdateManager.downloadAsync();
            } else UpdateManager.checkAsync(true);
        }
    }

    private void openReleasePage(String url) {
        String target = (url == null || (!url.startsWith("https://") && !url.startsWith("http://")))
            ? UpdateManifest.FALLBACK_RELEASE_URL : url;
        localFeedback = DesktopActions.openUrl(target) ? "已在浏览器中打开发布页" : "发布页：" + target;
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) field_146297_k.func_147108_a(parent);
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        refresh();
        line("版本与更新", 0, UiChrome.TEXT_PRIMARY);
        line("当前版本 v" + BuildVersion.VALUE, 21, UiChrome.TEXT_SUB);
        String target = UpdateManager.getEffectiveTargetVersion();
        if (!target.isEmpty() && shown != State.ERROR && shown != State.NO_MANIFEST && shown != State.CHECKING) {
            String range = manifest != null && !manifest.gtnhRange.isEmpty() ? "  ·  GTNH " + manifest.gtnhRange : "";
            line("最新版本 v" + target + range, 35, UiChrome.TEXT_SUB);
        }
        line(stateLabel(target), 54, stateColor(shown));
        String detail = localFeedback;
        if (detail.isEmpty() && (shown == State.ERROR || shown == State.INCOMPATIBLE_UPDATE))
            detail = UpdateManager.getStatusDetail();
        if (detail.isEmpty() && shown == State.UPDATE_AVAILABLE && UpdateManager.getActiveRunningJar() == null)
            detail = "请前往发布页手动下载";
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
            String range = notes.size() > capacity ? "  " + (offset + 1) + "–" + (offset + capacity) + " / " + notes.size() : "";
            line("更新内容" + range, 67, UiChrome.TEXT_PRIMARY);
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
            case CHECKING: return "正在检查更新...";
            case UP_TO_DATE:
                if (BuildVersion.VALUE.contains("-dev") && !target.isEmpty() &&
                        UpdateVersion.compareVersion(BuildVersion.VALUE, target) > 0)
                    return "当前开发版领先于已发布版本";
                return "当前已是最新版本";
            case NO_MANIFEST: return "发布页尚未提供自动更新信息";
            case UPDATE_AVAILABLE: return "发现新版本";
            case INCOMPATIBLE_UPDATE: return "新版本与当前整合包不兼容";
            case DOWNLOADING: return "正在下载并校验文件...";
            case READY_TO_APPLY: return "更新已就绪，退出游戏后自动安装";
            case ERROR: return "检查或下载失败";
            default: return "尚未检查更新";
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
