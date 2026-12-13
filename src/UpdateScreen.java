package gtnhclienttweaks;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

/**
 * In-game update status, release notes, download progress, and safe apply-on-exit UI.
 */
public final class UpdateScreen extends GuiScreen {
    private final GuiScreen parent;
    private String localFeedback = "";

    private GuiButton btnCheck;
    private GuiButton btnAction;
    private GuiButton btnOpenRelease;
    private GuiButton btnBack;

    private int panelLeft;
    private int panelWidth;
    private int panelTop;
    private int panelBottom;

    public UpdateScreen(GuiScreen parent) {
        this.parent = parent;
    }

    @SuppressWarnings("unchecked")
    private GuiButton addBtn(int id, int x, int y, int w, int h, String text) {
        GuiButton b = new GuiButton(id, x, y, w, h, text);
        field_146292_n.add(b);
        return b;
    }

    public void func_73866_w_() {
        field_146292_n.clear();
        panelWidth = Math.min(Math.max(300, field_146294_l - 20), 460);
        panelLeft = (field_146294_l - panelWidth) / 2;
        panelTop = 14;
        panelBottom = field_146295_m - 12;

        int row1Y = panelBottom - 44;
        int row2Y = panelBottom - 20;
        int w1 = 72;
        int w3 = 76;
        int gap = 6;
        int w2 = Math.max(100, panelWidth - w1 - w3 - gap * 2);

        btnCheck = addBtn(1, panelLeft, row1Y, w1, 20, "立即检查");
        btnAction = addBtn(2, panelLeft + w1 + gap, row1Y, w2, 20, "下载更新");
        btnOpenRelease = addBtn(3, panelLeft + w1 + gap + w2 + gap, row1Y, w3, 20, "打开发布页");
        btnBack = addBtn(4, (field_146294_l - 90) / 2, row2Y, 90, 20, "返回");

        syncButtonState();
    }

    private void syncButtonState() {
        if (btnCheck == null) return;
        UpdateManager.State st = UpdateManager.getState();
        boolean inWorld = field_146297_k != null && field_146297_k.field_71441_e != null;
        boolean hasJar = UpdateManager.getActiveRunningJar() != null;

        btnCheck.field_146124_l = st != UpdateManager.State.CHECKING && st != UpdateManager.State.DOWNLOADING;

        if (st == UpdateManager.State.READY_TO_APPLY) {
            btnAction.field_146126_j = inWorld ? "请先退回主菜单应用" : "退出并应用更新";
            btnAction.field_146124_l = !inWorld;
        } else if (st == UpdateManager.State.DOWNLOADING) {
            btnAction.field_146126_j = "正在下载...";
            btnAction.field_146124_l = false;
        } else if (st == UpdateManager.State.UPDATE_AVAILABLE) {
            btnAction.field_146126_j = hasJar ? "下载更新" : "请手动下载";
            btnAction.field_146124_l = hasJar;
        } else if (st == UpdateManager.State.INCOMPATIBLE_UPDATE) {
            btnAction.field_146126_j = "版本不兼容";
            btnAction.field_146124_l = false;
        } else {
            btnAction.field_146126_j = "暂无可用更新";
            btnAction.field_146124_l = false;
        }

        btnOpenRelease.field_146124_l = true;
        btnBack.field_146124_l = true;
    }

    public void func_73876_c() {
        syncButtonState();
    }

    protected void func_146284_a(GuiButton b) {
        switch (b.field_146127_k) {
            case 1:
                localFeedback = "";
                UpdateManager.checkAsync(true);
                syncButtonState();
                break;
            case 2:
                localFeedback = "";
                if (UpdateManager.getState() == UpdateManager.State.READY_TO_APPLY) {
                    if (field_146297_k.field_71441_e != null) {
                        localFeedback = "请先保存并退回主菜单再应用更新";
                        return;
                    }
                    if (!UpdateManager.applyAndShutdownMinecraft()) {
                        localFeedback = "启动替换进程失败，请手动下载更新";
                    }
                } else if (UpdateManager.getState() == UpdateManager.State.UPDATE_AVAILABLE) {
                    UpdateManager.downloadAsync();
                }
                syncButtonState();
                break;
            case 3:
                openReleasePage(UpdateManager.getEffectiveReleaseUrl());
                break;
            case 4:
                field_146297_k.func_147108_a(parent);
                break;
        }
    }

    private void openReleasePage(String url) {
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://"))) {
            url = UpdateManager.FALLBACK_RELEASE_URL;
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                localFeedback = "已在浏览器中打开发布页";
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            } else {
                new ProcessBuilder(os.contains("mac") ? "open" : "xdg-open", url).start();
            }
            localFeedback = "已在浏览器中打开发布页";
        } catch (IOException e) {
            localFeedback = "发布页地址: " + url;
        }
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) field_146297_k.func_147108_a(parent);
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        syncButtonState();

        func_73732_a(field_146289_q, "GTNH-ClientTweaks · 检查更新", field_146294_l / 2, panelTop, 0xffffff);

        int boxTop = panelTop + 16;
        int boxBottom = panelBottom - 50;
        int boxRight = panelLeft + panelWidth;
        func_73734_a(panelLeft, boxTop, boxRight, boxBottom, 0x80000000);

        int y = boxTop + 8;
        int innerW = panelWidth - 16;
        int textX = panelLeft + 8;

        func_73731_b(field_146289_q, "当前版本: " + BuildVersion.VALUE, textX, y, 0xffffff);
        y += 12;

        UpdateManager.State st = UpdateManager.getState();
        UpdateManager.UpdateManifest m = UpdateManager.getLatestManifest();

        String statusLine = stateLabel(st);
        int statusColor = stateColor(st);
        func_73731_b(field_146289_q, field_146289_q.func_78269_a(statusLine, innerW), textX, y, statusColor);
        y += 12;

        String targetVer = UpdateManager.getEffectiveTargetVersion();
        if (!targetVer.isEmpty()) {
            String range = (m != null && !m.gtnhRange.isEmpty()) ? ("  (适用 GTNH " + m.gtnhRange + ")") : "";
            func_73731_b(field_146289_q, field_146289_q.func_78269_a("目标版本: v" + targetVer + range, innerW), textX, y, 0xbadffc);
            y += 12;
        }

        if (st == UpdateManager.State.DOWNLOADING) {
            long dl = UpdateManager.getDownloadedBytes();
            long tot = UpdateManager.getTotalBytes();
            int barW = innerW;
            func_73734_a(textX, y + 2, textX + barW, y + 10, 0xff22303c);
            if (tot > 0L) {
                int fill = (int) Math.min(barW, (barW * dl) / tot);
                func_73734_a(textX, y + 2, textX + fill, y + 10, 0xff44cc88);
            }
            String prog = tot > 0L
                ? String.format(Locale.ROOT, "%.1f / %.1f KB", dl / 1024.0, tot / 1024.0)
                : String.format(Locale.ROOT, "%.1f KB", dl / 1024.0);
            func_73731_b(field_146289_q, prog, textX, y + 13, 0xffdb91);
            y += 26;
        } else if (st == UpdateManager.State.READY_TO_APPLY) {
            func_73731_b(field_146289_q, field_146289_q.func_78269_a("正常退出游戏也会自动替换，无需重复下载", innerW), textX, y, 0x77ff99);
            y += 12;
        }

        String summary = (m != null && !m.summary.isEmpty()) ? m.summary : "";
        if (!summary.isEmpty() && y + 14 < boxBottom) {
            func_73731_b(field_146289_q, "更新内容:", textX, y + 2, 0xdddddd);
            y += 14;
            for (String line : wrapText(field_146289_q, summary, innerW)) {
                if (y + 11 > boxBottom - 14) break;
                func_73731_b(field_146289_q, line, textX, y, 0xcccccc);
                y += 11;
            }
        }

        String bottomNote = !localFeedback.isEmpty() ? localFeedback : UpdateManager.getStatusDetail();
        if (bottomNote != null && !bottomNote.isEmpty()) {
            func_73731_b(field_146289_q, field_146289_q.func_78269_a(bottomNote, innerW), textX, boxBottom - 12,
                st == UpdateManager.State.ERROR || st == UpdateManager.State.INCOMPATIBLE_UPDATE ? 0xff8888 : 0xffdb91);
        }

        super.func_73863_a(mx, my, dt);
    }

    private static String stateLabel(UpdateManager.State st) {
        switch (st) {
            case CHECKING: return "状态: 正在从 GitHub Pages 检查更新...";
            case UP_TO_DATE: return "状态: 已是最新版本";
            case NO_MANIFEST: return "状态: 线上尚未发布正式更新清单";
            case UPDATE_AVAILABLE: return "状态: 发现兼容的新版本";
            case INCOMPATIBLE_UPDATE: return "状态: 发现新版本，但与当前整合包不兼容";
            case DOWNLOADING: return "状态: 正在下载并校验 SHA-256...";
            case READY_TO_APPLY: return "状态: 新版本已准备就绪";
            case ERROR: return "状态: 检查或下载失败";
            default: return "状态: 待检查";
        }
    }

    private static int stateColor(UpdateManager.State st) {
        switch (st) {
            case UP_TO_DATE:
            case READY_TO_APPLY: return 0x77ff99;
            case UPDATE_AVAILABLE:
            case DOWNLOADING: return 0xffdb91;
            case INCOMPATIBLE_UPDATE:
            case ERROR: return 0xff7777;
            default: return 0xbadffc;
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
