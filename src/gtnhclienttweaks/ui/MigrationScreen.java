package gtnhclienttweaks.ui;

import gtnhclienttweaks.migration.*;
import gtnhclienttweaks.migration.MigrationItem.Category;
import java.io.IOException;
import org.lwjgl.input.Mouse;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;

/**
 * Unified migration and backup flow built on UiChrome. Only final confirmation writes files.
 */
public final class MigrationScreen extends GuiScreen {
    private enum Page { HOME, SOURCE, SELECT, WARNING, REVIEW, BACKUPS, RESTORE, DONE }
    private enum Task { EXPORT, INSTANCE, ZIP, RESTORE }

    private boolean wheelHandled, mouseReady;

    private final GuiScreen parent;
    private Page page = Page.HOME;
    private Task task;
    private List<MigrationItem> items = Collections.emptyList();
    private final List<Row> rows = new ArrayList<>();
    private final List<MigrationItem.DiscoveredSource> sources = new ArrayList<>();
    private List<Path> backups = Collections.emptyList();
    private final Set<String> expanded = new HashSet<>();
    private static final Category[] ONLINE = {Category.SERVERS_DAT, Category.JM_MP, Category.VP_CLIENT};
    private Row hovered;
    private long hoverStart;
    private MigrationItem detail;
    private boolean dragging;
    private static final int CARD_HEIGHT = 38;
    private static final int PICK_WIDTH = 72;
    private GuiButton up, down;
    private Path source, destination, backup, resultDir;
    private String instance, sourceName, title, hint, input = "", result;
    private List<String> notes;
    private int panelLeft, panelTop, panelRight, panelBottom, cardTop;
    private int left, right, top, bottom, listY, rowH, capacity, offset, savedOffset;
    private GuiTextField field;
    private boolean busy, editPath, destinationFromDialog;
    private volatile String progress = "";
    private volatile Runnable completed;
    private String error = "";

    private static final class Row {
        final String name, description, action;
        final int color;
        final Runnable click, more;
        int depth;
        String tooltip;

        Row(String name, String description, int color,
                Runnable click, String action, Runnable more) {
            this.name = name;
            this.description = description;
            this.color = color;
            this.click = click;
            this.action = action == null ? "" : action;
            this.more = more;
        }
    }

    public MigrationScreen(GuiScreen parent) { this.parent = parent; }

    private Path gameDir() { return field_146297_k.field_71412_D.toPath().toAbsolutePath().normalize(); }

    private String playerUuid() {
        try { return MigrationEngine.normalizeUuid(field_146297_k.func_110432_I().func_148255_b()); }
        catch (RuntimeException e) { return ""; }
    }

    private boolean exporting() { return task == Task.EXPORT; }

    private void go(Page next) { go(next, 0); }

    private void go(Page next, int scroll) {
        page = next;
        offset = scroll;
        error = "";
        func_73866_w_();
    }

    @SuppressWarnings("unchecked")
    private GuiButton button(int id, int x, int y, int width, String text, boolean enabled) {
        GuiButton b = new GuiButton(id, x, y, width, 20, text);
        b.field_146124_l = enabled;
        field_146292_n.add(b);
        return b;
    }

    private void row(String name, String desc, Runnable click) {
        row(name, desc, UiChrome.TEXT_PRIMARY, click, "", null);
    }

    private void row(String name, String desc, int color, Runnable click, String action, Runnable more) {
        rows.add(new Row(name, desc, color, click, action, more));
    }

    private void info(String name, String desc) {
        rows.add(new Row(name, desc, UiChrome.TEXT_PRIMARY, null, "", null));
    }

    private void pathInfo(String name, String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) return;
        String shown = UiChrome.shortenPath(field_146289_q, rawPath, Math.max(100, (right - left) - 36));
        Row row = new Row(name, shown, UiChrome.TEXT_PRIMARY, null, "", null);
        row.tooltip = rawPath;
        rows.add(row);
    }

    @SuppressWarnings("unchecked")
    private void pathRows(String name, String text) {
        int wrapW = Math.max(100, (right - left) - 36);
        List<String> lines = new ArrayList<>();
        for (Object line : field_146289_q.func_78271_c(text, wrapW)) {
            lines.add(String.valueOf(line));
        }
        if (lines.isEmpty()) return;
        info(name, lines.get(0));
        for (int i = 1; i < lines.size(); i += 2) {
            String first = lines.get(i);
            String second = (i + 1 < lines.size()) ? lines.get(i + 1) : "";
            rows.add(new Row(first, second, UiChrome.TEXT_SUB, null, "", null));
        }
    }

    private void textField(int width) {
        field = new GuiTextField(field_146289_q, left + 2, panelBottom - 71, width - 4, 16);
        field.func_146203_f(1024);
        field.func_146180_a(input);
    }

    public void func_73866_w_() {
        if (!mouseReady) {
            Mouse.getDWheel();
            mouseReady = true;
        }
        dragging = false;
        field_146292_n.clear();
        field = null;
        rows.clear();

        int w = Math.min(500, field_146294_l - 20);
        int h = Math.min(360, field_146295_m - 20);
        panelLeft = (field_146294_l - w) / 2;
        panelTop = (field_146295_m - h) / 2;
        panelRight = panelLeft + w;
        panelBottom = panelTop + h;

        left = panelLeft + 12;
        right = panelRight - 12;
        top = panelTop;
        bottom = panelBottom;
        listY = panelTop + 46;
        cardTop = panelTop + 42;
        rowH = 28;
        int innerW = right - left;
        int footerY = panelBottom - 29;
        int listEnd = panelBottom - 53;

        if (instance == null) {
            instance = DataSource.readInstanceName(gameDir().getParent(), gameDir().getFileName().toString());
        }
        if (field_146297_k.field_71441_e != null) {
            title = "请先退出世界或服务器";
            hint = "迁移与备份需要在主菜单进行";
            info("当前位于游戏中", "请先保存并退回主菜单");
            button(0, left, footerY, 76, "返回", true);
            return;
        }

        String next = "";
        int nextWidth = 84;
        String backLabel = "返回";

        switch (page) {
            case HOME:
                int mid = field_146294_l / 2;
                int first = UiChrome.firstRow(field_146295_m);
                button(50, mid - 100, first, 200, "从旧客户端迁移...", !busy);
                button(51, mid - 155, first + 46, 150, "导出迁移包...", !busy);
                button(52, mid + 5, first + 46, 150, "导入迁移包...", !busy);
                button(53, mid - 100, first + 88, 200, "恢复备份...", !busy);
                button(0, mid - 100, first + 134, 200, "完成", !busy);
                capacity = 1;
                offset = 0;
                return;

            case SOURCE:
                title = task == Task.ZIP ? "第 1 步：选择迁移包" : "第 1 步：选择旧客户端";
                hint = task == Task.ZIP
                    ? "点击下方迁移包、点「浏览...」挑选文件，或粘贴路径"
                    : "点击下方旧客户端，或粘贴客户端目录路径";
                for (MigrationItem.DiscoveredSource s : sources) row(s.displayName, s.subtitle, () -> scan(s.path));
                if (rows.isEmpty()) info("未自动找到来源",
                    task == Task.ZIP ? "可点击下方「浏览...」，或粘贴 .zip 路径后点击「读取」" : "请在下方粘贴路径后点击「读取」");
                if (task == Task.ZIP) {
                    textField(innerW - 156);
                    button(12, right - 152, panelBottom - 73, 50, "浏览...", !busy);
                } else {
                    textField(innerW - 104);
                }
                button(10, right - 99, panelBottom - 73, 48, "读取", !busy);
                button(11, right - 48, panelBottom - 73, 48, "刷新", !busy);
                listEnd = panelBottom - 76;
                break;

            case SELECT:
                title = exporting() ? "第 1 步：选择导出内容" : "第 2 步：选择迁移内容";
                hint = (exporting() ? "当前客户端：" + instance : sourceName + "  →  " + instance)
                    + "  ·  勾选方框，点击名称展开";
                String[] labels = {"恢复推荐", "仅设置和书签", "清空"};
                int bw = (innerW - 8) / 3;
                for (int i = 0; i < 3; i++) {
                    button(20 + i, left + i * (bw + 4), listY, bw, labels[i], true);
                }
                listY += 24;
                selectionRows();
                next = "下一步";
                break;

            case WARNING:
                title = "确认勾选此项";
                hint = name(detail);
                pathRows("位置", detail.sourceRelDir);
                pathRows("注意事项", detail.risk());
                info("操作提示", "如不确定可先取消，不影响其他已选内容");
                backLabel = "取消";
                next = "确认勾选";
                break;

            case REVIEW:
                title = exporting() ? "第 2 步：确认导出" : "第 3 步：确认导入";
                hint = exporting()
                    ? "选择保存位置并确认下方打包内容"
                    : "导入前会自动备份当前文件，完成后请重启游戏";
                if (exporting()) {
                    listY = cardTop + CARD_HEIGHT + 6;
                    button(31, right - 6 - PICK_WIDTH, cardTop + 9, PICK_WIDTH,
                        destination == null ? "选择位置..." : "更改位置...", !busy);
                    if (editPath) {
                        textField(innerW);
                        listEnd = panelBottom - 76;
                    }
                } else {
                    info("来源  ·  " + sourceName, "目标  ·  " + instance);
                }
                for (MigrationItem item : items) if (item.selected && item.risk() != null) {
                    pathRows("§6已确认 · " + name(item), item.risk());
                }
                for (Category cat : ONLINE) {
                    List<MigrationItem> records = records(items, cat);
                    if (records.isEmpty()) continue;
                    int number = count(records);
                    info(cat.tag + "  ·  已选 " + number + "/" + records.size(),
                        number == 0 ? "本次跳过" : onlinePolicy(cat));
                }
                for (Category cat : Category.values()) if (cat.extra()) {
                    List<MigrationItem> list = records(items, cat);
                    int selected = count(list);
                    if (selected > 0) info(cat.tag + "  ·  已选 " + selected + "/" + list.size(),
                        exporting() ? "打包所选文件和目录" : "仅补充缺失文件，不覆盖已有文件");
                }
                for (MigrationItem item : items) if (item.selected && item.risk() == null
                        && !online(item.category) && !item.category.extra()) {
                    pathRows(name(item), exporting() ? item.detailSummary : policy(item));
                }
                next = exporting() ? "确认导出" : "确认导入";
                break;

            case BACKUPS:
                title = "恢复备份";
                hint = "按时间从新到旧排列，恢复前会先备份当前文件";
                for (Path p : backups) {
                    row(stamp(p), p.getFileName().toString(), () -> { backup = p; go(Page.RESTORE); });
                }
                if (rows.isEmpty()) info("暂无备份", "导入并改动文件时会自动创建备份");
                button(30, right - 96, footerY, 96, "打开备份文件夹", true);
                break;

            case RESTORE:
                title = "确认恢复备份";
                hint = stamp(backup) + "  ·  " + instance;
                info("还原备份文件", "恢复当时覆盖的文件，当前文件会先另存为新备份");
                info("清理新增文件", "移除导入时新增且未修改过的文件");
                info("完成后请重启游戏", "让恢复后的设置和数据正确加载");
                next = "确认恢复";
                break;

            case DONE:
                title = result;
                hint = exporting() ? "迁移包已保存，可在新客户端通过「导入迁移包」读取" : "请退出并重启游戏，让设置和数据生效";
                if (exporting() && destination != null) {
                    info("迁移包文件", destination.getFileName().toString());
                    if (destination.getParent() != null) {
                        pathInfo("保存位置", destination.getParent().toString());
                    }
                } else {
                    for (String note : notes) pathRows("结果", note);
                    if (resultDir != null) {
                        pathInfo("备份位置", resultDir.toString());
                    }
                }
                backLabel = "返回选项";
                if (resultDir != null) {
                    button(30, right - 84 - 6 - 96, footerY, 96, "打开所在文件夹", true);
                }
                if (exporting()) {
                    button(33, right - 84, footerY, 84, "迁移首页", true);
                } else {
                    button(32, right - 84, footerY, 84, "退出游戏", true);
                }
                break;
        }

        capacity = Math.max(1, (listEnd - listY) / rowH);
        offset = Math.min(Math.max(0, offset), Math.max(0, rows.size() - capacity));
        if (rows.size() > capacity) {
            up = button(1, right - 19, listY, 19, "▲", offset > 0);
            down = button(2, right - 19, listY + capacity * rowH - 21, 19, "▼", offset + capacity < rows.size());
        }
        button(0, left, footerY, 76, backLabel, true);
        if (!next.isEmpty()) {
            boolean nextEnabled = !busy && (page != Page.SELECT || count(items) > 0);
            if (page == Page.REVIEW && exporting()) {
                nextEnabled = !busy && (destination != null || (editPath && !input.trim().isEmpty()));
            }
            button(3, right - nextWidth, footerY, nextWidth, next, nextEnabled);
        }
    }

    private static String stamp(Path path) {
        return path.getFileName().toString().replaceFirst(
            "(....)(..)(..)-(..)(..)(..).*", "$1-$2-$3  $4:$5:$6");
    }

    private static String formatRecentDate(long millis) {
        if (millis <= 0L) return "";
        Calendar now = Calendar.getInstance();
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(millis);
        String pattern = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) ? "MM-dd" : "yyyy-MM-dd";
        return new SimpleDateFormat(pattern, Locale.ROOT).format(new Date(millis));
    }

    private static String formatFullDate(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(millis));
    }

    private static boolean online(Category cat) {
        return cat == Category.SERVERS_DAT || cat == Category.JM_MP || cat == Category.VP_CLIENT;
    }

    private static List<MigrationItem> records(List<MigrationItem> list, Category cat) {
        List<MigrationItem> matches = new ArrayList<>();
        for (MigrationItem it : list) if (it.category == cat) matches.add(it);
        return matches;
    }

    private String onlinePolicy(Category cat) {
        if (cat == Category.SERVERS_DAT) return exporting() ? "打包所选服务器地址" : "补充缺少的服务器地址";
        if (cat == Category.JM_MP) return exporting() ? "打包所选地图与路标" : "按原目录补充地图与路标";
        return exporting() ? "打包所选矿脉与地下流体" : "按原目录合并矿脉与地下流体";
    }

    private static String policy(MigrationItem it) {
        if (it.importSummary != null) return it.importSummary;
        if (it.risk() != null) return it.risk();
        if (it.category == Category.NEI_GLOBAL) return "合并书签与收藏，保留原有分组";
        return "按原目录合并";
    }

    private static String name(MigrationItem it) {
        if (it.category == Category.SERVERS_DAT) return it.serverLabel;
        if (it.category == Category.NEI_GLOBAL) {
            return it.sourceKey.endsWith("bookmarks.ini") ? "NEI 书签" : "NEI 收藏";
        }
        if (it.category.personal()) return it.category.tag;
        return it.sourceKey;
    }

    private void selectionRows() {
        List<MigrationItem> personal = new ArrayList<>(), multiplayer = new ArrayList<>();
        List<MigrationItem> extras = new ArrayList<>(), warnings = new ArrayList<>();
        for (MigrationItem it : items) {
            if (it.risk() != null) {
                warnings.add(it);
            } else if (it.category.personal() || it.category == Category.NEI_GLOBAL) {
                personal.add(it);
            } else if (online(it.category)) {
                multiplayer.add(it);
            } else {
                extras.add(it);
            }
        }

        if (branch("个人设置与书签", "游戏选项、按键、模组设置与 NEI 书签", personal, 0, false)) leaves(personal, 1);
        if (branch("多人联机数据", "服务器列表、地图路标与矿脉记录", multiplayer, 0, false)) {
            for (Category cat : ONLINE) {
                List<MigrationItem> list = records(multiplayer, cat);
                if (branch(cat.tag, onlinePolicy(cat), list, 1, false)) leaves(list, 2);
            }
        }
        row("单人存档与数据", "单人世界、地图与矿脉记录", UiChrome.TEXT_MUTED, null, "暂未开放", null);
        if (branch("附加资源文件", "蓝图、截图、资源包与光影", extras, 0, false)) {
            for (Category cat : Category.values()) if (cat.extra()) {
                List<MigrationItem> list = records(extras, cat);
                if (branch(cat.tag, "按文件或目录选择", list, 1, false)) leaves(list, 2);
            }
        }
        if (branch("需手动确认", "存在冲突或差异，展开后按需勾选", warnings, 0, true)) leaves(warnings, 1);
        if (items.isEmpty()) info("未找到可迁移的数据", "请检查所选路径是否正确");
    }

    private boolean branch(String label, String desc, List<MigrationItem> list, int depth, boolean risky) {
        if (list.isEmpty()) return false;
        int n = count(list);
        boolean open = expanded.contains(label);
        int index = rows.size();
        Runnable expand = () -> {
            if (open) expanded.remove(label);
            else {
                expanded.add(label);
                // Reveal the first child even when expanding the last visible row.
                offset = Math.max(offset, index + 2 - capacity);
            }
            refresh();
        };
        Runnable toggle = () -> {
            for (MigrationItem it : list) it.choose(n < list.size());
            refresh();
        };
        String prefix = n == 0 ? "[  ] " : n == list.size() ? "[✓] " : "[-] ";
        int color = risky ? UiChrome.ACCENT_GOLD : n > 0 ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY;
        Row row = new Row((risky ? "" : prefix) + label + "  ·  " + n + "/" + list.size(),
            desc, color, risky ? expand : toggle, open ? "收起 ▲" : "展开 ▼", expand);
        row.depth = depth;
        rows.add(row);
        return open;
    }

    private void leaves(List<MigrationItem> list, int depth) {
        for (MigrationItem it : list) {
            boolean risk = it.risk() != null;
            String label = name(it);
            if (risk && !it.category.personal() && it.category != Category.NEI_GLOBAL)
                label = it.category.tag + "  ·  " + label;
            String desc = risk ? it.risk() : !exporting() && it.importSummary != null ? it.importSummary : it.detailSummary;
            boolean file = it.category.extra() || it.category == Category.JM_MP
                || it.category == Category.VP_CLIENT || it.category == Category.TC_NODES;
            if (it.category == Category.SERVERS_DAT) desc = it.sourceKey;
            if (file && !risk) {
                desc = size(it.bytes) + (it.lastModified > 0 ? "  ·  " + formatRecentDate(it.lastModified) : "");
                if (!it.category.extra()) desc += "  ·  " + it.detailSummary;
            }
            int color = it.selected ? UiChrome.ACCENT_GREEN : risk ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
            Row row = new Row((it.selected ? "[✓] " : "[  ] ") + label, desc, color, () -> {
                if (!it.selected && risk) {
                    detail = it;
                    savedOffset = offset;
                    go(Page.WARNING);
                } else {
                    it.choose(!it.selected);
                    refresh();
                }
            }, "", null);
            row.depth = depth;
            row.tooltip = it.sourceRelDir + "\n" + (it.category == Category.SERVERS_DAT ? it.sourceKey : it.detailSummary);
            if (it.lastModified > 0) row.tooltip += "\n" + formatFullDate(it.lastModified) + "  ·  " + size(it.bytes);
            rows.add(row);
        }
    }

    private static int count(List<MigrationItem> list) {
        int n = 0;
        for (MigrationItem it : list) if (it.selected) n++;
        return n;
    }

    private static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return (bytes + 1023) / 1024 + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    private void refresh() { go(page, offset); }

    private void back() {
        if (busy) return;
        switch (page) {
            case HOME:
            case DONE:
                field_146297_k.func_147108_a(parent);
                break;
            case SELECT:
                go(exporting() ? Page.HOME : Page.SOURCE);
                break;
            case WARNING:
                go(Page.SELECT, savedOffset);
                break;
            case REVIEW:
                go(Page.SELECT, savedOffset);
                break;
            case RESTORE:
                go(Page.BACKUPS);
                break;
            default:
                go(Page.HOME);
        }
    }

    private interface Work { Runnable run() throws Exception; }

    private void worker(String label, Work work) {
        busy = true;
        progress = label;
        refresh();
        Thread thread = new Thread(() -> {
            try {
                completed = work.run();
            } catch (Exception e) {
                System.err.println("[GTNH-ClientTweaks] Migration: " + e);
                String detailMsg = e.getMessage();
                if (detailMsg == null || detailMsg.trim().isEmpty()) detailMsg = e.getClass().getSimpleName();
                final String finalMsg = detailMsg;
                completed = () -> {
                    refresh();
                    error = (page == Page.REVIEW && !exporting() || page == Page.RESTORE
                        ? "操作中断，请检查备份：" : "操作失败：") + finalMsg;
                };
            }
        }, "GTNH-Migration");
        thread.setDaemon(true);
        thread.start();
    }

    public void func_73876_c() {
        Runnable ui = completed;
        if (ui != null) {
            completed = null;
            busy = false;
            ui.run();
        }
    }

    private void start(Task action) {
        task = action;
        input = "";
        destination = null;
        destinationFromDialog = false;
        resultDir = null;
        editPath = false;
        Path game = gameDir();
        if (exporting()) { scan(game); return; }
        if (task == Task.RESTORE) {
            worker("正在查找备份...", () -> {
                List<Path> found = MigrationBackup.list(game);
                return () -> { backups = found; go(Page.BACKUPS); };
            });
            return;
        }
        worker("正在查找旧客户端和迁移包...", () -> {
            List<MigrationItem.DiscoveredSource> found = MigrationEngine.discoverSources(game);
            return () -> {
                sources.clear();
                for (MigrationItem.DiscoveredSource s : found) if (s.isZip == (task == Task.ZIP)) sources.add(s);
                go(Page.SOURCE);
            };
        });
    }

    private void scan(Path path) {
        Path game = gameDir();
        String uuid = playerUuid();
        worker("正在读取设置与联机数据...", () -> {
            Path actual = DataSource.resolveSourcePath(path);
            if (!Files.exists(actual)) throw new IOException("找不到该路径，请检查后重试");
            if (!exporting() && Files.isSameFile(game, actual)) throw new IOException("请选择其他客户端目录");
            if (task == Task.ZIP && !Files.isRegularFile(actual)) throw new IOException("请选择 .zip 迁移包文件");
            if (task == Task.INSTANCE && !Files.isDirectory(actual)) throw new IOException("请选择旧客户端目录");
            try (DataSource src = DataSource.open(actual)) {
                String label = src.displayName();
                List<MigrationItem> list = MigrationEngine.scanSource(src, game, uuid);
                list.removeIf(it -> it.empty);
                return () -> {
                    expanded.clear();
                    items = list;
                    source = actual;
                    sourceName = label;
                    destination = null;
                    destinationFromDialog = false;
                    editPath = false;
                    go(Page.SELECT);
                };
            }
        });
    }

    private Path enteredPath() {
        String text = input.trim().replaceAll("^\"|\"$", "");
        if (text.isEmpty()) { error = "请输入路径"; return null; }
        try { return Paths.get(text).toAbsolutePath().normalize(); }
        catch (InvalidPathException e) { error = "路径格式无效，请检查后重试"; return null; }
    }

    private void confirm() {
        Path game = gameDir();
        String uuid = playerUuid();
        if (page == Page.RESTORE) {
            worker("正在恢复备份...", () -> {
                String summary = MigrationBackup.restore(game, backup);
                return () -> {
                    result = "备份已恢复";
                    resultDir = backup;
                    notes = Arrays.asList(summary, backup.toString());
                    go(Page.DONE);
                };
            });
            return;
        }
        if (exporting()) {
            if (editPath) {
                destination = enteredPath();
                destinationFromDialog = false;
            }
            if (destination == null) {
                error = "请先选择保存位置";
                return;
            }
            if (!destination.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                error = "请填写以 .zip 结尾的完整文件路径";
                return;
            }
        }
        worker(exporting() ? "正在导出迁移包..." : "正在备份并导入...", () -> {
            MigrationItem.Report report;
            if (exporting()) {
                report = MigrationEngine.executeExport(game, items, destination, instance, destinationFromDialog, s -> progress = s);
            } else {
                try (DataSource src = DataSource.open(source)) {
                    report = MigrationEngine.executeImport(src, items, game, uuid, s -> progress = s);
                }
            }
            return () -> {
                result = (exporting() ? "导出完成" : !report.warnings.isEmpty() ? "导入完成，请查看提示"
                    : report.filesWritten == 0 ? "没有需要更新的文件" : "导入完成") + "  ·  写入 " + report.filesWritten + " 个文件";
                notes = new ArrayList<>();
                if (exporting()) {
                    resultDir = destination.getParent();
                } else {
                    resultDir = report.backupDir;
                    notes.add(report.toSummaryText());
                    notes.addAll(report.warnings);
                }
                go(Page.DONE);
            };
        });
    }

    protected void func_146284_a(GuiButton b) {
        if (busy) return;
        if (field_146297_k.field_71441_e != null) { field_146297_k.func_147108_a(parent); return; }
        int id = b.field_146127_k;
        switch (id) {
            case 50: start(Task.INSTANCE); break;
            case 51: start(Task.EXPORT); break;
            case 52: start(Task.ZIP); break;
            case 53: start(Task.RESTORE); break;
            case 0: back(); break;
            case 1: go(page, offset - 1); break;
            case 2: go(page, offset + 1); break;
            case 3:
                if (page == Page.SELECT) {
                    savedOffset = offset;
                    go(Page.REVIEW);
                } else if (page == Page.WARNING) {
                    detail.acceptRisk();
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
            case 12: pickImportZip(); break;
            case 20:
                for (MigrationItem it : items) it.choose(it.recommended());
                refresh();
                break;
            case 21:
                for (MigrationItem it : items) it.choose(it.category.personal() || it.category == Category.NEI_GLOBAL);
                refresh();
                break;
            case 22:
                for (MigrationItem it : items) it.choose(false);
                refresh();
                break;
            case 31: pickExportDestination(); break;
            case 32: field_146297_k.func_71400_g(); break;
            case 33: go(Page.HOME); break;
            case 30:
                Path dir = page == Page.BACKUPS ? gameDir().resolve(MigrationEngine.BACKUPS_DIR_NAME) : resultDir;
                if (!DesktopActions.openDirectory(dir)) error = dir.toString();
                break;
        }
    }

    private int rowLeft(Row row) { return left + 16 * row.depth; }

    private void tooltip(Row row, int mx, int my) {
        if (row != hovered) {
            hovered = row;
            hoverStart = System.nanoTime();
        }
        if (row == null || row.tooltip == null || System.nanoTime() - hoverStart < 400000000L) return;
        List<String> lines = new ArrayList<>();
        int limit = Math.min(390, field_146294_l - 24);
        int width = 0;
        for (String part : row.tooltip.split("\n")) {
            for (Object value : field_146289_q.func_78271_c(part, limit)) {
                String line = value.toString();
                lines.add(line);
                width = Math.max(width, field_146289_q.func_78256_a(line));
            }
        }
        int height = lines.size() * 11;
        int x = Math.max(8, Math.min(mx + 10, field_146294_l - width - 8));
        int y = my + height + 22 < field_146295_m ? my + 14 : Math.max(8, my - height - 10);
        func_73734_a(x - 5, y - 5, x + width + 5, y + height + 4, 0xff553388);
        func_73734_a(x - 4, y - 4, x + width + 4, y + height + 3, 0xff100010);
        for (String line : lines) {
            field_146289_q.func_78261_a(line, x, y, UiChrome.TEXT_PRIMARY);
            y += 11;
        }
    }

    private int listRight() { return right - (rows.size() > capacity ? 23 : 0); }

    private int actionWidth(Row r) {
        return r.action.isEmpty() ? 10 : Math.max(58, field_146289_q.func_78256_a(r.action) + 14);
    }

    // Some input hooks consume individual events. Use the accumulated delta only
    // when no wheel event was delivered during this input pass.
    @Override
    public void func_146269_k() {
        int accumulated = Mouse.getDWheel();
        wheelHandled = false;
        super.func_146269_k();
        if (!wheelHandled) wheel(accumulated);
    }

    @Override
    public void func_146274_d() {
        int delta = Mouse.getEventDWheel();
        super.func_146274_d();
        if (delta != 0) {
            wheelHandled = true;
            wheel(delta);
        }
    }

    private void wheel(int delta) {
        if (!busy && delta != 0 && rows.size() > capacity) scroll(offset - Integer.signum(delta));
    }

    private void scroll(int position) {
        offset = Math.max(0, Math.min(rows.size() - capacity, position));
        up.field_146124_l = offset > 0;
        down.field_146124_l = offset + capacity < rows.size();
    }

    private int track() { return capacity * rowH - 46; }
    private int thumb() { return Math.max(8, track() * capacity / rows.size()); }

    private void drag(int y) {
        int span = Math.max(1, track() - thumb());
        scroll(Math.round((y - listY - 23 - thumb() / 2) * (rows.size() - capacity) / (float) span));
    }

    protected void func_146273_a(int x, int y, int button, long held) {
        if (dragging && button == 0) drag(y);
        else super.func_146273_a(x, y, button, held);
    }

    protected void func_146286_b(int x, int y, int button) {
        dragging = false;
        super.func_146286_b(x, y, button);
    }

    protected void func_73864_a(int x, int y, int button) {
        if (busy) return;
        if (button == 0 && rows.size() > capacity && track() > 8 && x >= right - 19 && x < right
                && y >= listY + 23 && y < listY + 23 + track()) {
            dragging = true;
            drag(y);
            return;
        }
        if (field != null) field.func_146192_a(x, y, button);
        if (button == 0 && page == Page.REVIEW && exporting() && destination == null && !editPath
                && x >= left && x < right - 6 - PICK_WIDTH && y >= cardTop && y < cardTop + CARD_HEIGHT) {
            pickExportDestination();
            return;
        }
        int end = listRight();
        if (button == 0 && x >= left && x < end && y >= listY && y < listY + capacity * rowH) {
            int index = offset + (y - listY) / rowH;
            if (index < rows.size()) {
                Row r = rows.get(index);
                if (x < rowLeft(r)) return;
                if (r.more != null && x >= rowLeft(r) + 8 + field_146289_q.func_78256_a("[✓] ")) r.more.run();
                else if (r.click != null) r.click.run();
                return;
            }
        }
        super.func_73864_a(x, y, button);
    }

    protected void func_73869_a(char key, int code) {
        if (busy) return;
        if (code == 1) { back(); return; }
        if (field != null && field.func_146206_l()) {
            field.func_146201_a(key, code);
            input = field.func_146179_b();
            if (page == Page.SOURCE && (code == 28 || code == 156)) {
                Path path = enteredPath();
                if (path != null) scan(path);
            }
        }
    }

    private void homeLine(String text, int y) {
        UiChrome.centered(field_146289_q, text, field_146294_l / 2, y, field_146294_l - 12, UiChrome.TEXT_SUB);
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        if (page == Page.HOME && field_146297_k.field_71441_e == null) {
            UiChrome.entryTitle(field_146289_q, field_146294_l, UiChrome.MIGRATION);
            int y = UiChrome.firstRow(field_146295_m);
            homeLine("当前客户端  " + instance, y - 15);
            homeLine("旧客户端无需安装本模组", y + 24);
            homeLine("用 ZIP 文件备份或转移设置和联机数据", y + 70);
            homeLine("恢复导入前的自动备份", y + 112);
            String note = busy ? progress : error;
            if (!note.isEmpty()) {
                UiChrome.centered(field_146289_q, note, field_146294_l / 2, y + 158, field_146294_l - 12,
                    error.isEmpty() ? UiChrome.TEXT_SUB : UiChrome.ACCENT_RED);
            }
            super.func_73863_a(mx, my, dt);
            return;
        }
        UiChrome.drawHeader(field_146289_q, panelLeft, panelTop, panelRight, title, hint);

        Row pathCardTooltip = null;
        if (page == Page.REVIEW && exporting()) {
            boolean chosen = destination != null;
            int borderColor = chosen ? 0xff55aa55 : 0xffaa8833;
            func_73734_a(left, cardTop, right, cardTop + CARD_HEIGHT, borderColor);
            func_73734_a(left + 1, cardTop + 1, right - 1, cardTop + CARD_HEIGHT - 1, 0x88000000);
            int textX = left + 8;
            int textW = (right - 6 - PICK_WIDTH) - textX - 8;
            if (chosen) {
                String dirStr = destination.getParent() != null ? destination.getParent().toString() : destination.toString();
                UiChrome.drawTrimmed(field_146289_q, destination.getFileName().toString(), textX, cardTop + 7, textW, UiChrome.ACCENT_GREEN);
                UiChrome.drawTrimmed(field_146289_q, UiChrome.shortenPath(field_146289_q, dirStr, textW),
                    textX, cardTop + 21, textW, UiChrome.TEXT_SUB);
                if (!busy && mx >= left && mx < right - 6 - PICK_WIDTH && my >= cardTop && my < cardTop + CARD_HEIGHT) {
                    pathCardTooltip = new Row("", "", 0, null, "", null);
                    pathCardTooltip.tooltip = destination.toString();
                }
            } else {
                UiChrome.drawTrimmed(field_146289_q, "保存位置  ·  尚未选择", textX, cardTop + 7, textW, UiChrome.ACCENT_GOLD);
                UiChrome.drawTrimmed(field_146289_q, editPath ? "请在下方输入框填写完整 .zip 路径" : "点击右侧按钮选择 .zip 保存位置",
                    textX, cardTop + 21, textW, UiChrome.TEXT_SUB);
            }
        }

        int end = listRight();
        Row highlight = null;
        for (int i = 0; i < capacity && i + offset < rows.size(); i++) {
            Row row = rows.get(i + offset);
            int y = listY + i * rowH;
            int startX = rowLeft(row);
            for (int level = 0; level < row.depth; level++) {
                int x = left + level * 16 + 7;
                func_73734_a(x, y - 1, x + 1, y + rowH, 0xff999999);
            }
            if (row.depth > 0) func_73734_a(startX - 9, y + rowH / 2, startX, y + rowH / 2 + 1, 0xff999999);
            boolean hover = !busy && row.click != null
                && mx >= startX && mx < end && my >= y && my < y + rowH - 2;
            if (hover) highlight = row;
            boolean disabled = row.click == null && row.more == null && !row.action.isEmpty();
            if (hover) func_73734_a(startX, y, end, y + rowH - 2, 0xff808080);
            int inset = hover ? 1 : 0;
            func_73734_a(startX + inset, y + inset, end - inset, y + rowH - 2 - inset,
                disabled ? 0x44000000 : hover ? 0xff222222 : UiChrome.CARD_BG);

            int aw = actionWidth(row);
            int tw = end - startX - 10 - aw;
            int ty = y + (rowH - 20) / 2;
            UiChrome.drawTrimmed(field_146289_q, row.name, startX + 8, ty, tw, row.color);
            UiChrome.drawTrimmed(field_146289_q, row.description, startX + 8, ty + 11, tw,
                disabled ? UiChrome.TEXT_MUTED : UiChrome.TEXT_SUB);

            if (!row.action.isEmpty()) {
                if (row.more != null && hover && mx >= end - aw) {
                    func_73734_a(end - aw, y, end, y + rowH - 2, 0x44ffffff);
                }
                int actionColor = disabled ? UiChrome.TEXT_MUTED : UiChrome.ACCENT_GOLD;
                int actionW = field_146289_q.func_78256_a(row.action);
                UiChrome.drawTrimmed(field_146289_q, row.action, end - actionW - 7, ty + 5, aw - 8, actionColor);
            }
        }

        if (rows.size() > capacity && track() > 8) {
            int start = listY + 23;
            int y = start + offset * (track() - thumb()) / (rows.size() - capacity);
            func_73734_a(right - 13, start, right - 6, start + track(), 0xff000000);
            func_73734_a(right - 13, y, right - 6, y + thumb(), dragging ? 0xffffffff : 0xffc0c0c0);
        }
        if (field != null) field.func_146194_f();

        String status = "";
        if (page == Page.SELECT || page == Page.REVIEW) {
            long bytes = 0;
            boolean options = false, servers = false;
            for (MigrationItem it : items) if (it.selected) {
                if (it.category == Category.GAME || it.category == Category.KEYS) {
                    if (options) continue;
                    options = true;
                }
                if (it.category == Category.SERVERS_DAT) {
                    if (servers) continue;
                    servers = true;
                }
                bytes += it.bytes;
            }
            status = "已选 " + count(items) + " 项  ·  源文件约 " + size(bytes);
        }
        if (rows.size() > capacity) status += "    " + (offset + 1) + "-" + (offset + capacity) + " / " + rows.size();
        if (busy) status = progress;
        else if (!error.isEmpty()) status = error;

        UiChrome.drawTrimmed(field_146289_q, status, left, panelBottom - 49, right - left,
            error.isEmpty() ? UiChrome.ACCENT_GOLD : UiChrome.ACCENT_RED);
        super.func_73863_a(mx, my, dt);
        tooltip(pathCardTooltip != null ? pathCardTooltip : highlight, mx, my);
    }

    private void pickExportDestination() {
        String suggested = MigrationEngine.defaultExportFileName(gameDir());
        Path initialDir = destination != null ? destination.getParent() : null;
        worker("请在系统窗口中选择保存位置...", () -> {
            try {
                Path chosen = DesktopActions.chooseSaveZip(suggested, initialDir);
                return () -> {
                    if (chosen != null) {
                        destination = chosen;
                        input = chosen.toString();
                        destinationFromDialog = true;
                        editPath = false;
                        error = "";
                    }
                    refresh();
                };
            } catch (UnsupportedOperationException ex) {
                return () -> {
                    editPath = true;
                    refresh();
                    error = "无法打开系统文件窗口，请在下方输入 .zip 路径";
                };
            }
        });
    }

    private void pickImportZip() {
        worker("请在系统窗口中选择迁移包...", () -> {
            try {
                Path chosen = DesktopActions.chooseOpenZip(null);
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
                    error = "无法打开系统文件窗口，请在下方粘贴 ZIP 路径";
                };
            }
        });
    }
}
