package gtnhclienttweaks.ui;

import gtnhclienttweaks.migration.*;
import gtnhclienttweaks.migration.MigrationItem.Category;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;

/** One task per page. Only the final confirmation may write files. */
public final class MigrationScreen extends GuiScreen {
    private enum Page { HOME, SOURCE, SELECT, GROUP, DETAIL, WARNING, REVIEW, BACKUPS, RESTORE, DONE }
    private enum Task { EXPORT, INSTANCE, ZIP, RESTORE }
    private static final int BLUE = 0xbadffc, GREEN = 0x8de6ac, GOLD = 0xffd280;
    private static final Method WHEEL = wheelMethod();
    private final GuiScreen parent;
    private Page page = Page.HOME;
    private Task task;
    private List<MigrationItem> items = Collections.emptyList();
    private final List<Row> rows = new ArrayList<>();
    private final List<MigrationItem.DiscoveredSource> sources = new ArrayList<>();
    private List<Path> backups = Collections.emptyList();
    private List<MigrationItem> group, history;
    private String groupName;
    private MigrationItem detail;
    private boolean dragging, experimental;
    private GuiButton up, down;
    private Path source, destination, backup, resultDir;
    private String instance, sourceName, title, hint, input = "", result;
    private List<String> notes;
    private int left, right, top, bottom, listY, rowH, capacity, offset, savedOffset, groupOffset;
    private GuiTextField field;
    private boolean busy, editPath;
    private volatile String progress = "";
    private volatile Runnable completed;
    private String error = "";

    private static final class Row {
        final String name, description, action;
        final int color;
        final Runnable click, more;
        Row(String name, String description, int color, Runnable click, String action, Runnable more) {
            this.name = name;
            this.description = description;
            this.color = color;
            this.click = click;
            this.action = action;
            this.more = more;
        }
    }

    public MigrationScreen(GuiScreen parent) { this.parent = parent; }

    private static Method wheelMethod() {
        try { return Class.forName("org.lwjgl.input.Mouse").getMethod("getEventDWheel"); }
        catch (ReflectiveOperationException e) { return null; }
    }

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
        b.field_146124_l = enabled && !busy;
        field_146292_n.add(b);
        return b;
    }

    private void row(String name, String desc, Runnable click) {
        rows.add(new Row(name, desc, 0xffffff, click, click == null ? "" : "进入 >", null));
    }

    private void info(String name, String desc) { row(name, desc, null); }

    private void pathRows(String label, String path) {
        while (!path.isEmpty()) {
            String part = field_146289_q.func_78269_a(path, right-left-44);
            if (part.isEmpty()) break;
            info(label, part);
            path = path.substring(part.length());
            label = "（续）";
        }
    }

    private void textField(int width) {
        field = new GuiTextField(field_146289_q, left+3, bottom-57, width-6, 16);
        field.func_146203_f(1024);
        field.func_146180_a(input);
    }

    public void func_73866_w_() {
        dragging = false;
        field_146292_n.clear();
        field = null;
        rows.clear();
        int w = Math.min(page == Page.HOME ? 390 : 520, field_146294_l-22);
        left = (field_146294_l-w)/2;
        right = left+w;
        int h = Math.min(page == Page.HOME ? 224 : 414, field_146295_m-16);
        top = (field_146295_m-h)/2;
        bottom = top+h;
        listY = top+34;
        rowH = page == Page.HOME ? 35 : 27;
        int listEnd = bottom-43;
        if (instance == null) instance = DataSource.readInstanceName(gameDir().getParent(), gameDir().getFileName().toString());
        if (field_146297_k.field_71441_e != null) {
            title = "请先退出世界或服务器";
            hint = "返回主菜单后再迁移数据";
            button(0, left, bottom-20, 64, "返回", true);
            return;
        }
        String next = "";
        switch (page) {
            case HOME:
                title = "数据迁移与备份";
                hint = "当前游戏：" + instance + "  ·  升级时请在新版中选择旧客户端";
                row("从旧客户端迁移（推荐）", "直接读取旧游戏文件夹，旧版无需安装本模组", () -> start(Task.INSTANCE));
                row("导出当前游戏的设置和数据", "将当前游戏的设置或地图打包为 ZIP，方便带到其他电脑", () -> start(Task.EXPORT));
                row("导入 ZIP 迁移包", "读取之前导出的 ZIP 迁移包并合并进「" + instance + "」", () -> start(Task.ZIP));
                row("恢复备份（撤销导入）", "查看导入前的自动备份，随时还原文件改动", () -> start(Task.RESTORE));
                break;
            case SOURCE:
                title = task == Task.ZIP ? "第 1 步：选择 ZIP 迁移包" : "第 1 步：选择旧版本游戏";
                hint = task == Task.ZIP ? "只导入可信来源的文件。也可在下方粘贴 ZIP 路径" : "点击下方发现的旧游戏，或直接粘贴旧游戏文件夹路径";
                for (MigrationItem.DiscoveredSource s : sources) row(s.displayName, s.subtitle, () -> scan(s.path));
                if (rows.isEmpty()) info("没有自动找到来源", "请在下方粘贴路径，再点「读取」");
                textField(w-104);
                button(10, right-99, bottom-59, 48, "读取", true);
                button(11, right-48, bottom-59, 48, "刷新", true);
                listEnd -= 22;
                break;
            case SELECT:
                title = exporting() ? "第 1 步：选择要导出的内容" : "第 2 步：选择要迁移的内容";
                hint = exporting()
                    ? "当前游戏：" + instance + "  ·  点左侧勾选，点右侧「明细」单独挑选"
                    : sourceName + "  →  " + instance + " · 默认跳过风险项";
                String[] labels = {"恢复推荐选择", "仅个人设置", "清空"};
                int bw = (w - 6) / 3;
                for (int i = 0; i < 3; i++)
                    button(20 + i, left + i * (bw + 3), listY, bw, labels[i], true);
                listY += 24;
                selectionRows();
                next = "下一步";
                break;
            case GROUP:
                title = groupName;
                hint = experimental ? "默认跳过。逐项查看风险并确认，无法保证兼容性"
                    : group.get(0).category == Category.SERVERS_DAT ? "这里只选择服务器地址，地图与矿脉在上一级单独选择"
                    : "点左侧勾选，右侧查看详情。探索记录保留原目录";
                groupRows();
                if (!experimental) button(25, left+72, bottom-20, 58, "全选本组", true);
                button(26, left+134, bottom-20, 58, "清空本组", true);
                next = "选好了";
                break;
            case DETAIL:
                title = name(detail);
                hint = detail.detailSummary;
                if (history != null) {
                    hint = "同一世界的历史记录分别保留，点击单独选择";
                    for (MigrationItem record : history) {
                        row((record.selected ? "[✓] " : "[  ] ") + friendly(record.sourceKey),
                            record.detailSummary, () -> { record.choose(!record.selected); refresh(); });
                    }
                    next = "完成";
                    break;
                }
                pathRows("来源位置", detail.sourceRelDir);
                if (detail.worldId != null) pathRows("世界编号", detail.worldId);
                if (detail.playerUuid != null) pathRows("玩家编号", detail.playerUuid);
                if (detail.risk() != null) info("请留意", detail.risk());
                else pathRows("处理方式", exporting() ? "打包选中的数据" : policy(detail));
                next = "完成";
                break;
            case WARNING:
                title = "确认选择实验性项目";
                hint = name(detail);
                pathRows("可能的影响", detail.risk());
                info("兼容性未经保证", "原文件会先备份。无法判断时，建议取消。");
                info("此步只更改选择", "点击最终的「确认导入」后才会写入文件。");
                next = "仍然选择";
                break;
            case REVIEW:
                title = exporting() ? "第 2 步：确认导出 ZIP" : "第 3 步：确认导入";
                hint = exporting() ? "分享前请检查服务器地址、地图和私人数据" : "导入前自动备份。完成后请直接退出并重启游戏";
                if (exporting()) {
                    button(31, left+72, bottom-20, 82, editPath ? "查看完整路径" : "更改保存路径", true);
                    if (editPath) {
                        textField(w);
                        listEnd -= 22;
                        info("在下方输入新的保存路径", "请包含文件名和 .zip 后缀");
                    } else pathRows("保存到", input);
                } else {
                    info("来源  ·  "+sourceName, "目标  ·  "+instance);
                }
                for (MigrationItem item : items) if (item.selected && item.risk() != null)
                    pathRows("§6已确认风险 · " + name(item), item.risk());
                for (MigrationItem item : items) if (item.selected && item.risk() == null) {
                    if (item.category == Category.JM_MP || item.category == Category.SERVERS_DAT) continue;
                    pathRows(name(item), exporting() ? item.detailSummary : policy(item));
                }
                for (Category cat : new Category[]{Category.SERVERS_DAT, Category.JM_MP}) {
                    int number = 0;
                    for (MigrationItem item : items)
                        if (item.selected && item.category == cat && item.risk() == null) number++;
                    if (number > 0) info(cat.tag + " · " + number + " 份", cat == Category.JM_MP
                        ? "保留原地图目录，历史记录不自动拼接" : "包含服务器地址，分享前请检查");
                }
                next = exporting() ? "确认导出" : "确认导入";
                break;
            case BACKUPS:
                title = "恢复备份";
                hint = "按备份时间从新到旧排列。选择后还需确认";
                for (Path p : backups) row(stamp(p), p.getFileName().toString(), () -> { backup = p; go(Page.RESTORE); });
                if (rows.isEmpty()) info("这里还没有备份", "导入改变文件时会自动创建备份");
                button(30, right-96, bottom-20, 96, "打开备份文件夹", true);
                break;
            case RESTORE:
                title = "确认恢复备份";
                hint = stamp(backup) + "  ·  " + instance;
                info("还原被替换的文件", "会覆盖备份之后的更改。当前文件会先另存为新备份");
                info("撤销新增文件", "仅移除未改动的新增文件，保留之后修改过的文件");
                info("请确认备份时间", "建议从最新备份开始。完成后请直接退出并重启");
                next = "确认恢复";
                break;
            case DONE:
                title = result;
                hint = exporting() ? "迁移包已保存。可用「导入 ZIP 迁移包」读取" : "请直接退出并重启游戏，让设置和数据生效";
                if (!exporting()) button(32, left+72, bottom-20, 80, "退出游戏", true);
                for (String note : notes) pathRows("处理结果", note);
                if (resultDir != null) button(30, right-96, bottom-20, 96, "打开所在文件夹", true);
                break;
        }
        capacity = Math.max(1, (listEnd-listY)/rowH);
        offset = Math.min(Math.max(0, offset), Math.max(0, rows.size()-capacity));
        if (rows.size() > capacity) {
            up = button(1, right-19, listY, 19, "▲", offset > 0);
            down = button(2, right-19, listY+capacity*rowH-21, 19, "▼", offset+capacity < rows.size());
        }
        button(0, left, bottom-20, 65, page == Page.DONE ? "回到首页" : page == Page.WARNING ? "取消" : "返回", true);
        if (!next.isEmpty()) button(3, right-80, bottom-20, 80, next, page != Page.SELECT || count(items) > 0);
    }

    private static String stamp(Path path) {
        return path.getFileName().toString().replaceFirst(
            "(....)(..)(..)-(..)(..)(..).*", "$1-$2-$3  $4:$5:$6");
    }

    private static String policy(MigrationItem it) {
        if (it.importSummary != null) return it.importSummary;
        if (it.risk() != null) return it.risk();
        if (it.category.extra() || it.category == Category.SERVERS_DAT) return it.detailSummary;
        if (it.category == Category.NEI_GLOBAL) return "保留原有分组，相同文件跳过";
        return "保留原目录，不更改玩家和世界编号";
    }

    private static String friendly(String key) {
        String clean = key.replaceFirst("(?i)_?[0-9a-f]{8}[-~][0-9a-f]{4}[-~][0-9a-f]{4}[-~][0-9a-f]{4}[-~][0-9a-f]{12}$", "")
            .replace('~', ' ').replaceAll("\\s+", " ").trim();
        return clean.isEmpty() ? "未命名世界" : clean;
    }

    private static String name(MigrationItem it) {
        if (it.category == Category.SERVERS_DAT) return it.serverLabel;
        if (it.category == Category.NEI_GLOBAL)
            return it.sourceKey.endsWith("bookmarks.ini") ? "NEI 书签" : "NEI 收藏";
        if (it.category.personal() || it.category.extra()) return it.category.tag;
        String label = it.serverLabel != null ? it.serverLabel : friendly(it.sourceKey);
        return label + " · " + it.category.tag;
    }

    private void selectionRows() {
        List<MigrationItem> personal = new ArrayList<>(), servers = new ArrayList<>(), maps = new ArrayList<>();
        List<MigrationItem> other = new ArrayList<>(), warnings = new ArrayList<>(), nei = new ArrayList<>();
        for (MigrationItem it : items) {
            if (it.risk() != null) warnings.add(it);
            else if (it.category.personal()) personal.add(it);
            else if (it.category == Category.SERVERS_DAT) servers.add(it);
            else if (it.category == Category.NEI_GLOBAL) nei.add(it);
            else if (it.category.extra() || it.category == Category.TC_NODES) other.add(it);
            else maps.add(it);
        }
        groupRow("个人设置与按键", "游戏、快捷键、小地图和模组界面偏好", personal, false);
        groupRow("NEI 书签与收藏", "所有服务器共用的物品书签与收藏配方", nei, false);
        groupRow("服务器列表", "保留名称和地址，点明细选择服务器", servers, false);
        groupRow("多人探索记录", "地图、路标和勘探记录按原目录保留，不猜测归属", maps, false);
        groupRow("可选内容", "按需选择，额外文件不会覆盖已有同名文件", other, false);
        groupRow("实验性迁移", "有冲突或归属不确定，点这里逐项查看风险", warnings, true);
        if (rows.isEmpty()) info("未找到支持的数据", "请检查来源，或先在旧游戏中保存设置");
    }

    private void groupRow(String label, String desc, List<MigrationItem> list, boolean risky) {
        if (list.isEmpty()) return;
        if (list.get(0).category == Category.JM_MP || list.get(0).category == Category.VP_CLIENT) sortGroup(list);
        int n = count(list);
        Runnable open = () -> {
            group = list;
            groupName = label;
            experimental = risky;
            savedOffset = offset;
            go(Page.GROUP);
        };
        String prefix = n == 0 ? "[  ] " : (n == list.size() ? "[✓] " : "[-] ");
        Runnable toggle = () -> {
            for (MigrationItem it : list) it.choose(n < list.size());
            refresh();
        };
        rows.add(new Row((risky ? "" : prefix) + label + "  ·  " + n + "/" + list.size(),
            desc, risky ? GOLD : n > 0 ? GREEN : 0xffffff, risky ? open : toggle, "明细 >", open));
    }

    private void groupRows() {
        // Group only maps with the same JourneyMap ID. VP has an independent ID namespace.
        Map<String, List<MigrationItem>> maps = new LinkedHashMap<>();
        for (MigrationItem it : group) {
            if (!experimental && it.category == Category.JM_MP && it.worldId != null)
                maps.computeIfAbsent(it.worldId, k -> new ArrayList<>()).add(it);
        }
        for (MigrationItem it : group) {
            List<MigrationItem> same = it.category == Category.JM_MP ? maps.get(it.worldId) : null;
            if (same == null || same.size() == 1) {
                itemRow(it);
                continue;
            }
            if (same.get(0) != it) continue;
            int n = count(same);
            String prefix = n == 0 ? "[  ] " : n == same.size() ? "[✓] " : "[-] ";
            rows.add(new Row(prefix + name(it), "同一世界 · 已选 " + n + "/" + same.size() + " 份历史地图，分别保存",
                n == 0 ? 0xffffff : GREEN, () -> {
                    for (MigrationItem record : same) record.choose(n < same.size());
                    refresh();
                }, "明细 >", () -> { history = same; detail = it; groupOffset = offset; go(Page.DETAIL); }));
        }
    }

    private static void sortGroup(List<MigrationItem> list) {
        Map<String, Integer> maxScore = new HashMap<>();
        for (MigrationItem it : list) {
            if (it.worldId != null) {
                int prev = maxScore.getOrDefault(it.worldId, 0);
                if (it.dataScore > prev) maxScore.put(it.worldId, it.dataScore);
            }
        }
        list.sort((a, b) -> {
            int sa = a.worldId != null ? maxScore.getOrDefault(a.worldId, a.dataScore) : a.dataScore;
            int sb = b.worldId != null ? maxScore.getOrDefault(b.worldId, b.dataScore) : b.dataScore;
            if (sa != sb) return Integer.compare(sb, sa);
            if (a.worldId != null && b.worldId == null) return -1;
            if (a.worldId == null && b.worldId != null) return 1;
            if (a.worldId != null && !a.worldId.equals(b.worldId)) return a.worldId.compareTo(b.worldId);
            if (a.dataScore != b.dataScore) return Integer.compare(b.dataScore, a.dataScore);
            return friendly(a.sourceKey).compareToIgnoreCase(friendly(b.sourceKey));
        });
    }

    private void itemRow(MigrationItem it) {
        String title = (it.selected ? "[✓] " : "[  ] ") + name(it);
        String desc = it.detailSummary;
        if (it.risk() != null) desc = it.risk();
        rows.add(new Row(title, desc, it.selected ? GREEN : it.risk() == null ? 0xffffff : GOLD,
            () -> {
                if (!it.selected && it.risk() != null) {
                    detail = it;
                    groupOffset = offset;
                    go(Page.WARNING);
                } else {
                    it.choose(!it.selected);
                    refresh();
                }
            }, "详情 >", () -> { detail = it; groupOffset = offset; go(Page.DETAIL); }));
    }

    private static int count(List<MigrationItem> list) {
        int n = 0;
        for (MigrationItem it : list) if (it.selected) n++;
        return n;
    }

    private static String size(long bytes) {
        if (bytes < 1024) return bytes+" B";
        if (bytes < 1048576) return (bytes+1023)/1024+" KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    private void refresh() { go(page, offset); }

    private void back() {
        if (busy) return;
        switch (page) {
            case HOME: field_146297_k.func_147108_a(parent); break;
            case SELECT: go(exporting() ? Page.HOME : Page.SOURCE); break;
            case WARNING: case DETAIL: history = null; go(Page.GROUP, groupOffset); break;
            case GROUP: go(Page.SELECT, savedOffset); break;
            case REVIEW:
                if (exporting()) destination = enteredPath();
                go(Page.SELECT, savedOffset);
                break;
            case RESTORE: go(Page.BACKUPS); break;
            default: go(Page.HOME);
        }
    }

    private interface Work { Runnable run() throws Exception; }

    private void worker(String label, Work work) {
        busy = true;
        progress = label;
        refresh();
        Thread thread = new Thread(() -> {
            try { completed = work.run(); }
            catch (Exception e) {
                System.err.println("[GTNH-ClientTweaks] Migration: " + e);
                String detailMsg = e.getMessage();
                if (detailMsg == null || detailMsg.trim().isEmpty()) detailMsg = e.getClass().getSimpleName();
                final String finalMsg = detailMsg;
                completed = () -> {
                    refresh();
                    error = (page == Page.REVIEW && !exporting() || page == Page.RESTORE
                        ? "操作中断，请检查备份。 " : "操作失败。 ") + finalMsg;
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
        resultDir = null;
        editPath = false;
        Path game = gameDir();
        if (exporting()) { scan(game); return; }
        if (task == Task.RESTORE) {
            worker("查找备份...", () -> {
                List<Path> found = MigrationBackup.list(game);
                return () -> { backups = found; go(Page.BACKUPS); };
            });
            return;
        }
        worker("查找旧游戏和迁移包...", () -> {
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
        worker("正在读取个人设置、服务器和探索记录...", () -> {
            Path actual = DataSource.resolveSourcePath(path);
            if (!Files.exists(actual)) throw new IOException("找不到该路径，请检查文件或文件夹");
            if (!exporting() && Files.isSameFile(game, actual)) throw new IOException("请选择其他游戏目录");
            if (task == Task.ZIP && !Files.isRegularFile(actual)) throw new IOException("请选择 ZIP 文件");
            if (task == Task.INSTANCE && !Files.isDirectory(actual)) throw new IOException("请选择旧游戏文件夹");
            try (DataSource src = DataSource.open(actual)) {
                String label = src.displayName();
                List<MigrationItem> list = MigrationEngine.scanSource(src, game, uuid);
                list.removeIf(it -> it.empty);
                return () -> {
                    items = list;
                    source = actual;
                    sourceName = label;
                    destination = null;
                    go(Page.SELECT);
                };
            }
        });
    }

    private Path enteredPath() {
        String text = input.trim().replaceAll("^\"|\"$", "");
        if (text.isEmpty()) { error = "请先粘贴路径"; return null; }
        try { return Paths.get(text).toAbsolutePath().normalize(); }
        catch (InvalidPathException e) { error = "路径无效，请检查后重试"; return null; }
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
            destination = enteredPath();
            if (destination == null) return;
            if (!destination.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                error = "请填写完整路径，文件名以 .zip 结尾";
                return;
            }
        }
        worker(exporting() ? "正在创建迁移包..." : "正在备份并导入...", () -> {
            MigrationItem.Report report;
            if (exporting()) {
                report = MigrationEngine.executeExport(game, items, destination, instance, s -> progress = s);
            } else {
                try (DataSource src = DataSource.open(source)) {
                    report = MigrationEngine.executeImport(src, items, game, uuid, s -> progress = s);
                }
            }
            return () -> {
                result = (exporting() ? "导出完成" : !report.warnings.isEmpty() ? "导入结束，请检查提示" : report.filesWritten == 0 ? "没有需要更新的文件" : "导入完成") + "  ·  写入 " + report.filesWritten + " 个文件";
                notes = new ArrayList<>();
                if (exporting()) {
                    resultDir = destination.getParent();
                    notes.add(destination.toString());
                } else {
                    resultDir = report.backupDir;
                    notes.add(report.toSummaryText());
                    if (resultDir != null) notes.add("备份位置  " + resultDir);
                }
                notes.addAll(report.warnings);
                go(Page.DONE);
            };
        });
    }

    protected void func_146284_a(GuiButton b) {
        if (busy) return;
        if (field_146297_k.field_71441_e != null) { field_146297_k.func_147108_a(parent); return; }
        int id = b.field_146127_k;
        switch (id) {
            case 0: back(); break;
            case 1: go(page, offset-1); break;
            case 2: go(page, offset+1); break;
            case 3:
                if (page == Page.SELECT) {
                    savedOffset = offset;
                    if (exporting()) {
                        if (destination == null) destination = MigrationEngine.defaultExportPath(gameDir());
                        input = destination.toString();
                    }
                    go(Page.REVIEW);
                } else if (page == Page.WARNING) { detail.acceptRisk(); back(); }
                else if (page == Page.GROUP || page == Page.DETAIL) back();
                else confirm();
                break;
            case 10:
                Path path = enteredPath();
                if (path != null) scan(path);
                break;
            case 11: start(task); break;
            case 20:
                for (MigrationItem it : items) it.choose(it.recommended());
                refresh();
                break;
            case 21:
                for (MigrationItem it : items) it.choose(it.category.personal());
                refresh();
                break;
            case 22:
                for (MigrationItem it : items) it.choose(false);
                refresh();
                break;
            case 25: case 26:
                for (MigrationItem it : group) it.choose(id == 25);
                refresh();
                break;
            case 31: editPath = !editPath; refresh(); break;
            case 32: field_146297_k.func_71400_g(); break;
            case 30:
                Path dir = page == Page.BACKUPS ? gameDir().resolve(MigrationEngine.BACKUPS_DIR_NAME) : resultDir;
                if (!DesktopActions.openDirectory(dir)) error = dir.toString();
                break;
        }
    }

    private int listRight() { return right - (rows.size() > capacity ? 23 : 0); }

    public void func_146274_d() {
        super.func_146274_d();
        if (busy || WHEEL == null || rows.size() <= capacity) return;
        try {
            int delta = (Integer) WHEEL.invoke(null);
            if (delta != 0) scroll(offset - Integer.signum(delta));
        } catch (ReflectiveOperationException ignored) {}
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
        scroll(Math.round((y - listY - 23 - thumb()/2) * (rows.size()-capacity) / (float)span));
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
        if (button == 0 && rows.size() > capacity && track() > 8 && x >= right-19 && x < right
            && y >= listY+23 && y < listY+23+track()) {
            dragging = true;
            drag(y);
            return;
        }
        if (field != null) field.func_146192_a(x,y,button);
        if (button == 0 && x >= left && x < listRight() && y >= listY && y < listY+capacity*rowH) {
            int index = offset+(y-listY)/rowH;
            if (index < rows.size()) {
                Row r = rows.get(index);
                if (x >= listRight()-55 && r.more != null) r.more.run();
                else if (r.click != null) r.click.run();
                return;
            }
        }
        super.func_73864_a(x,y,button);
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

    private void text(String s, int x, int y, int width, int color) {
        func_73731_b(field_146289_q, field_146289_q.func_78269_a(s, Math.max(1,width)), x,y,color);
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        func_73734_a(left-7, top-5, right+7, bottom+5, 0xb810151c);
        int w = right-left;
        text(title, left,top+2,w,0xffffff);
        text(hint,left,top+17,w,BLUE);
        int end = listRight();
        for (int i=0; i<capacity && i+offset<rows.size(); i++) {
            Row row = rows.get(i+offset);
            int y = listY+i*rowH;
            boolean hover = !busy && row.click != null && mx>=left && mx<end && my>=y && my<y+rowH;
            func_73734_a(left,y,end,y+rowH-2,hover ? 0xe337516b : 0xb8222c38);
            int accent = row.color == GREEN ? GREEN : hover ? GOLD : 0x6587a1;
            func_73734_a(left,y,left+2,y+rowH-2,0xff000000 | accent);
            int tw = end-left-(row.action.isEmpty() ? 12 : 66);
            int ty = y+(rowH-21)/2;
            text(row.name,left+7,ty,tw,row.color);
            text(row.description,left+7,ty+11,tw,BLUE);
            if (row.more != null && hover && mx>=end-55) func_73734_a(end-55,y,end,y+rowH-2,0x604ba6e6);
            text(row.action,end-51,ty+5,50,row.click == null ? BLUE : GOLD);
        }
        if (rows.size() > capacity && track() > 8) {
            int start = listY + 23;
            int y = start + offset * (track()-thumb()) / (rows.size()-capacity);
            func_73734_a(right-13,start,right-6,start+track(),0x90253240);
            func_73734_a(right-13,y,right-6,y+thumb(),dragging ? 0xffffd280 : 0xff95b4ca);
        }
        if (field != null) field.func_146194_f();
        String status = "";
        if (page == Page.SELECT || page == Page.GROUP || page == Page.REVIEW) {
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
            status = page == Page.GROUP ? "本组已选 " + count(group) + "/" + group.size()
                : "已选 " + count(items) + " 项  ·  源文件约 " + size(bytes);
        }
        if (rows.size() > capacity) status += "    " + (offset+1) + "-" + (offset+capacity) + " / " + rows.size();
        if (busy) status = progress;
        else if (!error.isEmpty()) status = error;
        text(status,left,bottom-(field == null ? 35 : 38),w,error.isEmpty() ? GOLD : 0xff918b);
        super.func_73863_a(mx,my,dt);
    }
}
