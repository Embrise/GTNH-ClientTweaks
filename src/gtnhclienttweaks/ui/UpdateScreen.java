package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

/**
 * In-game update status, startup auto-check toggle, release notes, download progress,
 * and safe apply-on-exit UI styled consistently with UiChrome.
 */
public final class UpdateScreen extends GuiScreen {
    private final GuiScreen parent;
    private String localFeedback = "";
    private boolean autoCheck = true;

    private GuiButton btnCheck;
    private GuiButton btnAction;
    private GuiButton btnOpenRelease;
    private GuiButton btnAutoCheck;
    private GuiButton btnBack;

    private int left, top, right, bottom;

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
        field_146292_n.clear();
        int w = Math.min(440, field_146294_l - 20);
        int h = Math.min(290, field_146295_m - 20);
        left = (field_146294_l - w) / 2;
        top = (field_146295_m - h) / 2;
        right = left + w;
        bottom = top + h;

        try {
            autoCheck = ConfigStore.checkUpdatesEnabled(ConfigStore.load());
        } catch (IOException | IllegalArgumentException e) {
            autoCheck = true;
        }

        int innerW = w - 24;
        int halfW = (innerW - 8) / 2;
        int secY = bottom - 59;
        btnAutoCheck = addBtn(5, left + 12, secY, halfW, autoCheckLabel());
        btnOpenRelease = addBtn(3, left + 12 + halfW + 8, secY, halfW, "打开发布页");

        int footerY = bottom - 29;
        btnBack = addBtn(4, left + 12, footerY, 76, "返回");
        int actionW = 124;
        int checkW = 76;
        btnAction = addBtn(2, right - 12 - actionW, footerY, actionW, "暂无可用更新");
        btnCheck = addBtn(1, right - 12 - actionW - 6 - checkW, footerY, checkW, "立即检查");

        syncButtonState();
    }

    private String autoCheckLabel() {
        return "启动时检查更新  " + (autoCheck ? "§a开" : "§7关");
    }

    private void syncButtonState() {
        if (btnCheck == null) return;
        UpdateManager.State st = UpdateManager.getState();
        boolean inWorld = field_146297_k != null && field_146297_k.field_71441_e != null;
        boolean hasJar = UpdateManager.getActiveRunningJar() != null;

        btnCheck.field_146124_l = st != UpdateManager.State.CHECKING && st != UpdateManager.State.DOWNLOADING;

        if (st == UpdateManager.State.READY_TO_APPLY) {
            btnAction.field_146126_j = inWorld ? "请先退回主菜单" : "退出并应用更新";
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

        if (btnAutoCheck != null) btnAutoCheck.field_146126_j = autoCheckLabel();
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
            case 5:
                try {
                    Properties p = ConfigStore.load();
                    ConfigStore.setCheckUpdates(p, !autoCheck);
                    ConfigStore.write(p);
                    autoCheck = !autoCheck;
                    localFeedback = autoCheck ? "已开启启动时自动检查正式版更新" : "已关闭启动时自动检查更新";
                    syncButtonState();
                } catch (IOException | IllegalArgumentException ex) {
                    localFeedback = "未保存，请检查配置文件权限";
                }
                break;
        }
    }

    private void openReleasePage(String url) {
        String target = (url == null || (!url.startsWith("https://") && !url.startsWith("http://")))
            ? UpdateManifest.FALLBACK_RELEASE_URL : url;
        localFeedback = DesktopActions.openUrl(target) ? "已在浏览器中打开发布页" : "发布页地址: " + target;
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) field_146297_k.func_147108_a(parent);
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        syncButtonState();

        UiChrome.drawPanel(left, top, right, bottom);
        UiChrome.drawHeader(field_146289_q, left, top, right, "检查更新", "v" + BuildVersion.VALUE,
            "自动检查仅推送正式版更新，下载前会校验 SHA-256");

        int boxLeft = left + 12;
        int boxRight = right - 12;
        int boxTop = top + 46;
        int boxBottom = bottom - 67;
        Gui.func_73734_a(boxLeft, boxTop, boxRight, boxBottom, UiChrome.CARD_BG);
        Gui.func_73734_a(boxLeft, boxTop, boxRight, boxTop + 1, UiChrome.DIVIDER);
        Gui.func_73734_a(boxLeft, boxBottom - 1, boxRight, boxBottom, UiChrome.DIVIDER);
        Gui.func_73734_a(boxLeft, boxTop, boxLeft + 1, boxBottom, UiChrome.DIVIDER);
        Gui.func_73734_a(boxRight - 1, boxTop, boxRight, boxBottom, UiChrome.DIVIDER);

        int textX = boxLeft + 10;
        int innerW = (boxRight - boxLeft) - 20;
        int y = boxTop + 9;

        UpdateManager.State st = UpdateManager.getState();
        UpdateManifest m = UpdateManager.getLatestManifest();

        UiChrome.drawTrimmed(field_146289_q, stateLabel(st), textX, y, innerW, stateColor(st));
        y += 13;

        String targetVer = UpdateManager.getEffectiveTargetVersion();
        if (!targetVer.isEmpty()) {
            String range = (m != null && !m.gtnhRange.isEmpty()) ? ("  (适用 GTNH " + m.gtnhRange + ")") : "";
            UiChrome.drawTrimmed(field_146289_q, "目标版本: v" + targetVer + range, textX, y, innerW, UiChrome.TEXT_SUB);
            y += 13;
        }

        if (st == UpdateManager.State.DOWNLOADING) {
            long dl = UpdateManager.getDownloadedBytes();
            long tot = UpdateManager.getTotalBytes();
            Gui.func_73734_a(textX, y + 2, textX + innerW, y + 10, 0xff22303c);
            if (tot > 0L) {
                int fill = (int) Math.min(innerW, (innerW * dl) / tot);
                Gui.func_73734_a(textX, y + 2, textX + fill, y + 10, 0xff44cc88);
            }
            String prog = tot > 0L
                ? String.format(Locale.ROOT, "%.1f / %.1f KB", dl / 1024.0, tot / 1024.0)
                : String.format(Locale.ROOT, "%.1f KB", dl / 1024.0);
            UiChrome.drawTrimmed(field_146289_q, prog, textX, y + 13, innerW, UiChrome.ACCENT_GOLD);
            y += 26;
        } else if (st == UpdateManager.State.READY_TO_APPLY) {
            UiChrome.drawTrimmed(field_146289_q, "正常退出游戏也会自动替换，无需重复下载", textX, y, innerW, UiChrome.ACCENT_GREEN);
            y += 13;
        }

        String summary = (m != null && !m.summary.isEmpty()) ? m.summary : "";
        if (!summary.isEmpty() && y + 16 < boxBottom) {
            UiChrome.drawTrimmed(field_146289_q, "更新内容:", textX, y + 2, innerW, UiChrome.TEXT_PRIMARY);
            y += 14;
            for (String line : wrapText(field_146289_q, summary, innerW)) {
                if (y + 12 > boxBottom - 16) break;
                UiChrome.drawTrimmed(field_146289_q, line, textX, y, innerW, UiChrome.TEXT_SUB);
                y += 11;
            }
        }

        String bottomNote = !localFeedback.isEmpty() ? localFeedback : UpdateManager.getStatusDetail();
        if (bottomNote != null && !bottomNote.isEmpty()) {
            int noteColor = (st == UpdateManager.State.ERROR || st == UpdateManager.State.INCOMPATIBLE_UPDATE)
                ? UiChrome.ACCENT_RED : UiChrome.ACCENT_GOLD;
            UiChrome.drawTrimmed(field_146289_q, bottomNote, textX, boxBottom - 14, innerW, noteColor);
        }

        UiChrome.drawFooterDivider(left, right, bottom - 29);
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
