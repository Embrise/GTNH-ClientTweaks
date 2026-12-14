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
    private enum Page { HOME, SOURCE, SELECT, GROUP, DETAIL, WARNING, REVIEW, BACKUPS, RESTORE, DONE }
    private enum Task { EXPORT, INSTANCE, ZIP, RESTORE }

    private boolean wheelHandled, mouseReady;

    private final GuiScreen parent;
    private Page page = Page.HOME;
    private Task task;
    private List<MigrationItem> items = Collections.emptyList();
    private final List<Row> rows = new ArrayList<>();
    private final List<MigrationItem.DiscoveredSource> sources = new ArrayList<>();
    private List<Path> backups = Collections.emptyList();
    private List<MigrationItem> group, history;
    private Category activeTab;
    private List<MigrationItem> visibleGroup;
    private static final String[] TAB_NAMES = {"服务器", "地图路标", "矿脉流体"};
    private static final Category[] ONLINE = {Category.SERVERS_DAT, Category.JM_MP, Category.VP_CLIENT};
    private String groupName;
    private MigrationItem detail;
    private boolean dragging, experimental;
    private GuiButton up, down;
    private Path source, destination, backup, resultDir;
    private String instance, sourceName, title, hint, input = "", result;
    private List<String> notes;
    private int panelLeft, panelTop, panelRight, panelBottom;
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

    private void pathRows(String name, String text) {
        for (Object line : field_146289_q.func_78271_c(text, Math.max(100, (right - left) - 46))) {
            info(name, String.valueOf(line));
            name = "";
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
        rowH = 28;
        int innerW = right - left;
        int footerY = panelBottom - 29;
        int listEnd = panelBottom - 53;

        if (instance == null) {
            instance = DataSource.readInstanceName(gameDir().getParent(), gameDir().getFileName().toString());
        }
        if (field_146297_k.field_71441_e != null) {
            title = "请先退出世界或服务器";
            hint = "数据迁移与备份只能从主菜单进入";
            info("当前处于游戏中", "请先保存并退回主菜单后再操作");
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
                title = task == Task.ZIP ? "第 1 步：选择 ZIP 迁移包" : "第 1 步：选择旧版本游戏";
                hint = task == Task.ZIP ? "只导入可信来源的包；也可在下方粘贴完整 ZIP 路径" : "点击下方旧实例，或粘贴旧实例 / .minecraft 文件夹路径";
                for (MigrationItem.DiscoveredSource s : sources) row(s.displayName, s.subtitle, () -> scan(s.path));
                if (rows.isEmpty()) info("没有自动找到来源", "请在下方粘贴路径，然后点击「读取」");
                textField(innerW - 104);
                button(10, right - 99, panelBottom - 73, 48, "读取", true);
                button(11, right - 48, panelBottom - 73, 48, "刷新", true);
                listEnd = panelBottom - 76;
                break;

            case SELECT:
                title = exporting() ? "第 1 步：选择导出内容" : "第 2 步：选择迁移内容";
                hint = exporting()
                    ? "当前游戏：" + instance + "  ·  左侧勾选整类，右侧单独挑选"
                    : sourceName + "  →  " + instance + "  ·  默认跳过冲突与风险项";
                String[] labels = {"恢复推荐选择", "仅设置和书签", "清空"};
                int bw = (innerW - 8) / 3;
                for (int i = 0; i < 3; i++) {
                    button(20 + i, left + i * (bw + 4), listY, bw, labels[i], true);
                }
                listY += 24;
                selectionRows();
                next = "下一步";
                break;

            case GROUP:
                title = groupName;
                if (experimental) {
                    hint = "默认跳过。请逐项查看风险后决定是否确认选择，兼容性未经保证";
                } else if (online(group.get(0).category)) {
                    title += "  /  " + activeTab.tag;
                    hint = "三类独立选择，勾选服务器地址不会联动地图或矿脉。";
                } else {
                    hint = "点击勾选，详情可查看来源。最后确认后才会写入。";
                }
                groupRows(innerW);
                if (!experimental) {
                    button(25, left + 82, footerY, 64, activeTab != null ? "全选本类" : "全选本组", true);
                    button(26, left + 150, footerY, 64, activeTab != null ? "清空本类" : "清空本组", true);
                } else {
                    button(26, left + 82, footerY, 64, "清空本组", true);
                }
                break;

            case DETAIL:
                title = name(detail);
                hint = detail.detailSummary;
                if (history != null) {
                    hint = "同一世界的多份历史地图独立保存，点击可单独勾选";
                    for (MigrationItem record : history) {
                        row((record.selected ? "[✓] " : "[  ] ") + friendly(record.sourceKey),
                            withRecentDate(record.detailSummary, record.lastModified),
                            record.selected ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                            () -> { record.choose(!record.selected); refresh(); }, "", null);
                    }
                    break;
                }
                pathRows("来源位置", detail.sourceRelDir);
                if (detail.worldId != null) pathRows("世界编号", detail.worldId);
                if (detail.playerUuid != null) pathRows("玩家编号", detail.playerUuid);
                if (detail.lastModified > 0) info("最近修改", formatFullDate(detail.lastModified));
                if (detail.risk() != null) pathRows("请留意", detail.risk());
                else pathRows("处理方式", exporting() ? "打包选中的数据" : policy(detail));
                break;

            case WARNING:
                title = "确认选择风险项目";
                hint = name(detail);
                pathRows("可能的影响", detail.risk());
                info("兼容性未经保证", "无法判断时，建议取消。");
                info("仅修改本次选择", exporting() ? "确认导出后才会生成 ZIP。" : "确认导入后才会备份并写入。");
                backLabel = "取消";
                next = "确认选择";
                break;

            case REVIEW:
                title = exporting() ? "第 2 步：确认导出 ZIP" : "第 3 步：确认导入";
                hint = exporting()
                    ? "打包范围如下，分享前请核对服务器地址与个人数据"
                    : "导入前会自动备份；完成后请直接退出并重启游戏";
                if (exporting()) {
                    button(31, left + 82, footerY, 86, editPath ? "查看完整路径" : "更改保存路径", true);
                    if (editPath) {
                        textField(innerW);
                        listEnd = panelBottom - 76;
                        info("请在下方输入新的保存路径", "需包含完整文件名和 .zip 后缀");
                    } else {
                        pathRows("保存到", input);
                    }
                } else {
                    info("来源  ·  " + sourceName, "目标  ·  " + instance);
                }
                for (MigrationItem item : items) if (item.selected && item.risk() != null) {
                    pathRows("§6已确认风险 · " + name(item), item.risk());
                }
                for (Category cat : ONLINE) {
                    List<MigrationItem> records = records(items, cat);
                    if (records.isEmpty()) continue;
                    int number = count(records);
                    info(cat.tag + "  ·  已选 " + number + "/" + records.size(),
                        number == 0 ? "本次跳过" : onlinePolicy(cat));
                }
                for (MigrationItem item : items) if (item.selected && item.risk() == null && !online(item.category)) {
                    pathRows(name(item), exporting() ? item.detailSummary : policy(item));
                }
                next = exporting() ? "确认导出" : "确认导入";
                break;

            case BACKUPS:
                title = "恢复备份";
                hint = "按时间从新到旧排列；恢复前当前文件也会先另存备份";
                for (Path p : backups) {
                    row(stamp(p), p.getFileName().toString(), () -> { backup = p; go(Page.RESTORE); });
                }
                if (rows.isEmpty()) info("这里还没有备份", "执行导入并改动文件时会自动创建备份");
                button(30, right - 96, footerY, 96, "打开备份文件夹", true);
                break;

            case RESTORE:
                title = "确认恢复备份";
                hint = stamp(backup) + "  ·  " + instance;
                info("还原被替换的文件", "覆盖备份后的改动，并先把当前状态另存为新备份");
                info("撤销新增文件", "仅移除仍与当时导入一致的新增文件，保留后来改过的文件");
                info("恢复后请重启", "建议直接退出并重启游戏，避免旧内存状态回写");
                next = "确认恢复";
                break;

            case DONE:
                title = result;
                hint = exporting() ? "迁移包已保存，可使用「导入迁移包（ZIP）」读取" : "请直接退出并重启游戏，让设置和数据生效";
                for (String note : notes) pathRows("处理结果", note);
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
            button(3, right - nextWidth, footerY, nextWidth, next, page != Page.SELECT || count(items) > 0);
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

    private static String withRecentDate(String summary, long millis) {
        if (millis <= 0L) return summary;
        return summary + " · 最近 " + formatRecentDate(millis);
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
        if (cat == Category.SERVERS_DAT) return exporting() ? "仅打包勾选的服务器地址" : "只添加缺少的地址，不影响地图与矿脉";
        if (cat == Category.JM_MP) return exporting() ? "打包所选地图与路标" : "按原目录补充地图与路标，保留历史目录";
        return exporting() ? "打包所选矿脉与地下流体记录" : "按原玩家和世界编号合并，不更换账号";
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
        if (it.category == Category.NEI_GLOBAL) {
            return it.sourceKey.endsWith("bookmarks.ini") ? "NEI 书签" : "NEI 收藏";
        }
        if (it.category.personal() || it.category.extra()) return it.category.tag;
        String label = it.serverLabel != null ? it.serverLabel : friendly(it.sourceKey);
        return label + " · " + it.category.tag;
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

        groupRow("个人设置与书签", "游戏选项、按键绑定、小地图偏好、模组设置与 NEI 全局书签", personal, false);
        List<String> parts = new ArrayList<>();
        String[] names = {"地址", "地图", "矿脉"};
        for (int i = 0; i < ONLINE.length; i++) {
            List<MigrationItem> matches = records(multiplayer, ONLINE[i]);
            if (!matches.isEmpty()) parts.add(names[i] + " " + count(matches) + "/" + matches.size());
        }
        groupRow("多人联机数据", String.join("  ·  ", parts), multiplayer, false);
        row("单人存档与数据", "暂不支持单人世界及其探索记录", UiChrome.TEXT_MUTED, null, "暂未开放", null);
        groupRow("附加资源文件", "建筑投影/蓝图、截图、资源包与光影（仅补充缺失文件）", extras, false);
        groupRow("需手动确认的项目", "目标已有冲突、账号不同或灵气节点，默认跳过，点此逐项确认", warnings, true);

        if (items.isEmpty()) info("未找到可迁移的数据", "请检查来源路径，或先在旧游戏中保存设置");
    }

    private void groupRow(String label, String desc, List<MigrationItem> list, boolean risky) {
        if (list.isEmpty()) return;
        int n = count(list);
        Runnable open = () -> {
            activeTab = null;
            if (!risky && online(list.get(0).category)) {
                for (Category cat : ONLINE) if (!records(list, cat).isEmpty()) {
                    activeTab = cat;
                    break;
                }
            }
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
        int color = risky ? UiChrome.ACCENT_GOLD : (n > 0 ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY);
        rows.add(new Row((risky ? "" : prefix) + label + "  ·  " + n + "/" + list.size(),
            desc, color, risky ? open : toggle, online(list.get(0).category) && !risky ? "自定义 >" : "明细 >", open));
    }

    private void groupRows(int width) {
        visibleGroup = group;
        if (activeTab == null) {
            for (MigrationItem it : group) itemRow(it);
            return;
        }
        int bw = (width - 8) / 3;
        for (int i = 0; i < ONLINE.length; i++) {
            List<MigrationItem> list = records(group, ONLINE[i]);
            boolean current = activeTab == ONLINE[i];
            String label = TAB_NAMES[i] + " " + count(list) + "/" + list.size();
            button(40 + i, left + i * (bw + 4), listY, bw, current ? "§a" + label : label,
                !current && !list.isEmpty());
            if (current) visibleGroup = list;
        }
        listY += 26;
        if (activeTab != Category.SERVERS_DAT) sortGroup(visibleGroup);
        emitMapRows(visibleGroup);
    }

    private String recordName(MigrationItem item) {
        if (activeTab == null || item.category == Category.SERVERS_DAT) return name(item);
        return item.serverLabel != null ? item.serverLabel : friendly(item.sourceKey);
    }

    private void emitMapRows(List<MigrationItem> list) {
        // Group only maps with the same JourneyMap ID. VP has an independent ID namespace.
        Map<String, List<MigrationItem>> maps = new LinkedHashMap<>();
        for (MigrationItem it : list) {
            if (!experimental && it.category == Category.JM_MP && it.worldId != null) {
                maps.computeIfAbsent(it.worldId, k -> new ArrayList<>()).add(it);
            }
        }
        for (MigrationItem it : list) {
            List<MigrationItem> same = (!experimental && it.category == Category.JM_MP) ? maps.get(it.worldId) : null;
            if (same == null || same.size() == 1) {
                itemRow(it);
                continue;
            }
            if (same.get(0) != it) continue;
            int n = count(same);
            long latest = 0L;
            for (MigrationItem record : same) {
                if (record.lastModified > latest) latest = record.lastModified;
            }
            String prefix = n == 0 ? "[  ] " : n == same.size() ? "[✓] " : "[-] ";
            String desc = withRecentDate("同一世界 · 已选 " + n + "/" + same.size() + " 份历史地图，分别保存", latest);
            rows.add(new Row(prefix + recordName(it), desc, n == 0 ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GREEN,
                () -> {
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
            if (a.lastModified != b.lastModified) return Long.compare(b.lastModified, a.lastModified);
            return friendly(a.sourceKey).compareToIgnoreCase(friendly(b.sourceKey));
        });
    }

    private void itemRow(MigrationItem it) {
        String rowTitle = (it.selected ? "[✓] " : "[  ] ") + recordName(it);
        String desc = it.risk() != null ? it.risk() : !exporting() && it.importSummary != null ? it.importSummary : it.detailSummary;
        if (it.category == Category.JM_MP || it.category == Category.VP_CLIENT || it.category == Category.TC_NODES) {
            desc = withRecentDate(desc, it.lastModified);
        }
        int color = it.selected ? UiChrome.ACCENT_GREEN : (it.risk() == null ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GOLD);
        rows.add(new Row(rowTitle, desc, color,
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
            case DETAIL:
                history = null;
                go(Page.GROUP, groupOffset);
                break;
            case GROUP:
                go(Page.SELECT, savedOffset);
                break;
            case REVIEW:
                if (exporting()) destination = enteredPath();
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
                result = (exporting() ? "导出完成" : !report.warnings.isEmpty() ? "导入结束，请检查提示"
                    : report.filesWritten == 0 ? "没有需要更新的文件" : "导入完成") + "  ·  写入 " + report.filesWritten + " 个文件";
                notes = new ArrayList<>();
                if (exporting()) {
                    resultDir = destination.getParent();
                    notes.add(destination.toString());
                } else {
                    resultDir = report.backupDir;
                    notes.add(report.toSummaryText());
                    notes.addAll(report.warnings);
                    if (resultDir != null) notes.add("备份位置  " + resultDir);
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
                    if (exporting()) {
                        if (destination == null) destination = MigrationEngine.defaultExportPath(gameDir());
                        input = destination.toString();
                    }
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
            case 25: case 26:
                for (MigrationItem it : visibleGroup) it.choose(id == 25);
                refresh();
                break;
            case 40: case 41: case 42:
                activeTab = ONLINE[id - 40];
                go(Page.GROUP);
                break;
            case 31: editPath = !editPath; refresh(); break;
            case 32: field_146297_k.func_71400_g(); break;
            case 33: go(Page.HOME); break;
            case 30:
                Path dir = page == Page.BACKUPS ? gameDir().resolve(MigrationEngine.BACKUPS_DIR_NAME) : resultDir;
                if (!DesktopActions.openDirectory(dir)) error = dir.toString();
                break;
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
        int end = listRight();
        if (button == 0 && x >= left && x < end && y >= listY && y < listY + capacity * rowH) {
            int index = offset + (y - listY) / rowH;
            if (index < rows.size()) {
                Row r = rows.get(index);
                int aw = actionWidth(r);
                if (r.more != null && x >= end - aw) r.more.run();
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
            String note = busy ? progress : error.isEmpty() ? "不含单人存档及单人地图" : error;
            UiChrome.centered(field_146289_q, note, field_146294_l / 2, y + 158, field_146294_l - 12,
                error.isEmpty() ? UiChrome.TEXT_SUB : UiChrome.ACCENT_RED);
            super.func_73863_a(mx, my, dt);
            return;
        }
        UiChrome.drawHeader(field_146289_q, panelLeft, panelTop, panelRight, title, hint);

        int end = listRight();
        for (int i = 0; i < capacity && i + offset < rows.size(); i++) {
            Row row = rows.get(i + offset);
            int y = listY + i * rowH;
            boolean hover = !busy && row.click != null
                && mx >= left && mx < end && my >= y && my < y + rowH - 2;
            boolean disabled = row.click == null && row.more == null && !row.action.isEmpty();
            if (hover) func_73734_a(left, y, end, y + rowH - 2, 0xff808080);
            int inset = hover ? 1 : 0;
            func_73734_a(left + inset, y + inset, end - inset, y + rowH - 2 - inset,
                disabled ? 0x44000000 : hover ? 0xff222222 : UiChrome.CARD_BG);

            int aw = actionWidth(row);
            int tw = end - left - 10 - aw;
            int ty = y + (rowH - 20) / 2;
            UiChrome.drawTrimmed(field_146289_q, row.name, left + 8, ty, tw, row.color);
            UiChrome.drawTrimmed(field_146289_q, row.description, left + 8, ty + 11, tw,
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
            status = page == Page.GROUP ? (activeTab == null ? "本组已选 " : "本类已选 ") + count(visibleGroup) + "/" + visibleGroup.size()
                : "已选 " + count(items) + " 项  ·  源文件约 " + size(bytes);
        }
        if (rows.size() > capacity) status += "    " + (offset + 1) + "-" + (offset + capacity) + " / " + rows.size();
        if (busy) status = progress;
        else if (!error.isEmpty()) status = error;

        UiChrome.drawTrimmed(field_146289_q, status, left, panelBottom - 49, right - left,
            error.isEmpty() ? UiChrome.ACCENT_GOLD : UiChrome.ACCENT_RED);
        super.func_73863_a(mx, my, dt);
    }
}
