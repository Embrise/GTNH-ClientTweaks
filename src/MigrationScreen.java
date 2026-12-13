package gtnhclienttweaks;

import java.awt.Desktop;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;

/**
 * Main-menu GUI for discovering instances/archives, selectively exporting .zip bundles,
 * and losslessly importing/merging VisualProspecting, JourneyMap, TCNodeTracker, NEI, and servers.dat.
 */
public final class MigrationScreen extends GuiScreen {
    private static final int ROW_H = 22;
    private static final Method MOUSE_WHEEL_METHOD = resolveMouseWheelMethod();

    private enum Mode { IMPORT, EXPORT }

    private final GuiScreen parent;
    private Mode mode = Mode.IMPORT;
    private boolean importPickingSource = true;
    private boolean hideEmpty = true;

    private GuiTextField pathField;
    private String lastPathInput = "";

    private final List<MigrationEngine.DiscoveredSource> discovered = new ArrayList<>();
    private final List<MigrationEngine.MigrationItem> items = new ArrayList<>();
    private final List<MigrationEngine.MigrationItem> visibleItems = new ArrayList<>();
    private MigrationEngine.DataSource activeSource;

    private int scrollOffset = 0;
    private volatile boolean busy = false;
    private volatile String statusText = "";
    private volatile int statusColor = 0xbadffc;
    private volatile boolean closed = false;
    private Runnable pendingUiTask;

    private int panelLeft;
    private int panelRight;
    private int panelTop;
    private int panelBottom;
    private int listTop;
    private int listBottom;
    private int visibleRows;

    private GuiButton btnImportTab;
    private GuiButton btnExportTab;
    private GuiButton btnOpenExports;
    private GuiButton btnBack;
    private GuiButton btnLoadPath;
    private GuiButton btnRefresh;
    private GuiButton btnScrollUp;
    private GuiButton btnScrollDown;
    private GuiButton btnChangeSource;
    private GuiButton btnSelectAll;
    private GuiButton btnSelectMaps;
    private GuiButton btnSelectNone;
    private GuiButton btnToggleEmpty;
    private GuiButton btnRunImport;
    private GuiButton btnRunExport;

    public MigrationScreen(GuiScreen parent) {
        this.parent = parent;
    }

    private static Method resolveMouseWheelMethod() {
        try {
            return Class.forName("org.lwjgl.input.Mouse").getMethod("getEventDWheel");
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private GuiButton addBtn(int id, int x, int y, int w, int h, String text) {
        GuiButton b = new GuiButton(id, x, y, w, h, text);
        field_146292_n.add(b);
        return b;
    }

    public void func_73866_w_() {
        field_146292_n.clear();
        if (field_146297_k.field_71441_e != null) {
            addBtn(4, field_146294_l / 2 - 50, field_146295_m / 2 + 16, 100, 20, "返回");
            return;
        }

        int panelW = Math.min(Math.max(336, field_146294_l - 20), 560);
        panelLeft = (field_146294_l - panelW) / 2;
        panelRight = panelLeft + panelW;
        panelTop = 10;
        panelBottom = field_146295_m - 10;

        int bx = panelRight - 48;
        btnBack = addBtn(4, bx, panelTop, 48, 20, "返回");
        bx -= 66;
        btnOpenExports = addBtn(3, bx, panelTop, 62, 20, "导出目录");
        bx -= 60;
        btnExportTab = addBtn(2, bx, panelTop, 56, 20, "导出包");
        bx -= 70;
        btnImportTab = addBtn(1, bx, panelTop, 66, 20, "导入数据");

        int toolY = panelTop + 26;
        btnChangeSource = addBtn(30, panelLeft, toolY, 52, 18, "换来源");
        btnSelectAll = addBtn(31, panelLeft + 55, toolY, 36, 18, "全选");
        btnSelectMaps = addBtn(32, panelLeft + 94, toolY, 48, 18, "仅矿图");
        btnSelectNone = addBtn(33, panelLeft + 145, toolY, 46, 18, "全不选");
        btnToggleEmpty = addBtn(34, panelLeft + 194, toolY, 54, 18, hideEmpty ? "隐空项" : "显空项");

        if (mode == Mode.IMPORT && importPickingSource) {
            listTop = panelTop + 40;
            listBottom = panelBottom - 54;
        } else {
            listTop = panelTop + 48;
            listBottom = panelBottom - 44;
        }
        visibleRows = Math.max(2, (listBottom - listTop) / ROW_H);

        btnScrollUp = addBtn(20, panelRight - 18, listTop, 18, 18, "▲");
        btnScrollDown = addBtn(21, panelRight - 18, Math.max(listTop + 20, listBottom - 18), 18, 18, "▼");

        pathField = new GuiTextField(field_146289_q, panelLeft, panelBottom - 46, Math.max(100, panelW - 114), 18);
        pathField.func_146203_f(512);
        pathField.func_146180_a(lastPathInput);
        btnLoadPath = addBtn(10, panelRight - 110, panelBottom - 47, 62, 20, "加载路径");
        btnRefresh = addBtn(11, panelRight - 44, panelBottom - 47, 44, 20, "刷新");

        btnRunImport = addBtn(40, panelLeft, panelBottom - 39, 78, 20, "开始导入");
        btnRunExport = addBtn(41, panelLeft, panelBottom - 39, 86, 20, "导出 .zip");

        if (discovered.isEmpty() && mode == Mode.IMPORT && importPickingSource && !busy) {
            refreshDiscovered();
        }
        updateControls();
    }

    private void updateControls() {
        if (btnImportTab == null) return;
        btnImportTab.field_146124_l = !busy && mode != Mode.IMPORT;
        btnExportTab.field_146124_l = !busy && mode != Mode.EXPORT;
        btnOpenExports.field_146124_l = true;
        btnBack.field_146124_l = true;

        boolean sourcePick = mode == Mode.IMPORT && importPickingSource;
        boolean itemPick = !sourcePick;

        btnChangeSource.field_146125_m = mode == Mode.IMPORT && !importPickingSource;
        btnChangeSource.field_146124_l = !busy;
        btnSelectAll.field_146125_m = itemPick;
        btnSelectMaps.field_146125_m = itemPick;
        btnSelectNone.field_146125_m = itemPick;
        btnToggleEmpty.field_146125_m = itemPick;

        if (mode == Mode.EXPORT) {
            btnSelectAll.field_146128_h = panelLeft;
            btnSelectMaps.field_146128_h = panelLeft + 39;
            btnSelectNone.field_146128_h = panelLeft + 90;
            btnToggleEmpty.field_146128_h = panelLeft + 139;
        } else {
            btnSelectAll.field_146128_h = panelLeft + 55;
            btnSelectMaps.field_146128_h = panelLeft + 94;
            btnSelectNone.field_146128_h = panelLeft + 145;
            btnToggleEmpty.field_146128_h = panelLeft + 194;
        }

        btnSelectAll.field_146124_l = !busy && !visibleItems.isEmpty();
        btnSelectMaps.field_146124_l = !busy && !visibleItems.isEmpty();
        btnSelectNone.field_146124_l = !busy && !visibleItems.isEmpty();
        btnToggleEmpty.field_146124_l = !busy;
        btnToggleEmpty.field_146126_j = hideEmpty ? "隐空项" : "显空项";

        pathField.func_146184_c(sourcePick && !busy);
        btnLoadPath.field_146125_m = sourcePick;
        btnLoadPath.field_146124_l = !busy;
        btnRefresh.field_146125_m = sourcePick;
        btnRefresh.field_146124_l = !busy;

        int selectedCount = countSelected();
        btnRunImport.field_146125_m = mode == Mode.IMPORT && !importPickingSource;
        btnRunImport.field_146124_l = !busy && selectedCount > 0;
        btnRunExport.field_146125_m = mode == Mode.EXPORT;
        btnRunExport.field_146124_l = !busy && selectedCount > 0;

        int totalRows = sourcePick ? discovered.size() : visibleItems.size();
        int maxScroll = Math.max(0, totalRows - visibleRows);
        if (scrollOffset > maxScroll) scrollOffset = maxScroll;
        if (scrollOffset < 0) scrollOffset = 0;

        btnScrollUp.field_146125_m = totalRows > visibleRows;
        btnScrollDown.field_146125_m = totalRows > visibleRows;
        btnScrollUp.field_146124_l = scrollOffset > 0;
        btnScrollDown.field_146124_l = scrollOffset < maxScroll;
    }

    private int countSelected() {
        int c = 0;
        for (MigrationEngine.MigrationItem item : items) {
            if (item.selected) c++;
        }
        return c;
    }

    private void rebuildVisibleItems() {
        visibleItems.clear();
        for (MigrationEngine.MigrationItem item : items) {
            if (!hideEmpty || !item.empty) {
                visibleItems.add(item);
            }
        }
        scrollOffset = 0;
        updateControls();
    }

    protected void func_146284_a(GuiButton b) {
        if (field_146297_k.field_71441_e != null) {
            if (b.field_146127_k == 4) field_146297_k.func_147108_a(parent);
            return;
        }
        switch (b.field_146127_k) {
            case 1:
                if (busy) return;
                mode = Mode.IMPORT;
                importPickingSource = true;
                closeActiveSource();
                items.clear();
                visibleItems.clear();
                statusText = "";
                func_73866_w_();
                break;
            case 2:
                if (busy) return;
                mode = Mode.EXPORT;
                closeActiveSource();
                scanCurrentInstanceForExport();
                func_73866_w_();
                break;
            case 3:
                openExportsDirectory();
                break;
            case 4:
                closeActiveSource();
                field_146297_k.func_147108_a(parent);
                break;
            case 10:
                loadManualPath();
                break;
            case 11:
                refreshDiscovered();
                break;
            case 20:
                scrollOffset = Math.max(0, scrollOffset - 1);
                updateControls();
                break;
            case 21:
                scrollOffset++;
                updateControls();
                break;
            case 30:
                if (busy) return;
                importPickingSource = true;
                closeActiveSource();
                items.clear();
                visibleItems.clear();
                statusText = "";
                func_73866_w_();
                break;
            case 31:
                for (MigrationEngine.MigrationItem it : visibleItems) it.selected = true;
                updateControls();
                break;
            case 32:
                for (MigrationEngine.MigrationItem it : items) {
                    boolean isMap = it.category != MigrationEngine.Category.NEI_GLOBAL
                        && it.category != MigrationEngine.Category.SERVERS_DAT;
                    it.selected = isMap && !it.empty;
                }
                updateControls();
                break;
            case 33:
                for (MigrationEngine.MigrationItem it : items) it.selected = false;
                updateControls();
                break;
            case 34:
                hideEmpty = !hideEmpty;
                rebuildVisibleItems();
                break;
            case 40:
                startImport();
                break;
            case 41:
                startExport();
                break;
        }
    }

    private Path gameDir() {
        return field_146297_k.field_71412_D.toPath().toAbsolutePath().normalize();
    }

    private String playerUuid() {
        try {
            return MigrationEngine.normalizeUuid(field_146297_k.func_110432_I().func_148255_b());
        } catch (RuntimeException e) {
            return "";
        }
    }

    private void refreshDiscovered() {
        final Path gd = gameDir();
        busy = true;
        statusColor = 0xbadffc;
        statusText = "正在扫描同级实例与迁移包...";
        updateControls();
        runWorker(() -> {
            final List<MigrationEngine.DiscoveredSource> found = MigrationEngine.discoverSources(gd);
            postUi(() -> {
                discovered.clear();
                discovered.addAll(found);
                scrollOffset = 0;
                busy = false;
                statusColor = 0xbadffc;
                statusText = found.isEmpty()
                    ? "未自动发现旧实例或迁移包，请在下方粘贴实例/.minecraft/.zip 路径"
                    : "已发现 " + found.size() + " 个可迁移来源";
                updateControls();
            });
        });
    }

    private void loadManualPath() {
        if (busy) return;
        String raw = pathField != null ? pathField.func_146179_b().trim() : "";
        if (raw.length() >= 2 && ((raw.startsWith("\"") && raw.endsWith("\"")) || (raw.startsWith("'") && raw.endsWith("'")))) {
            raw = raw.substring(1, raw.length() - 1).trim();
        }
        if (raw.isEmpty()) {
            statusColor = 0xff7777;
            statusText = "请输入旧实例目录、.minecraft 目录或 .zip 压缩包路径";
            return;
        }
        lastPathInput = raw;
        openAndScanSource(Paths.get(raw));
    }

    private void openAndScanSource(final Path path) {
        if (busy) return;
        final Path gd = gameDir();
        final String uuid = playerUuid();
        busy = true;
        statusColor = 0xbadffc;
        statusText = "正在扫描来源数据...";
        updateControls();

        runWorker(() -> {
            MigrationEngine.DataSource opened = null;
            try {
                opened = MigrationEngine.openSource(path);
                final List<MigrationEngine.MigrationItem> scanned = MigrationEngine.scanSource(opened, gd, uuid);
                final MigrationEngine.DataSource finalSrc = opened;
                opened = null;
                postUi(() -> {
                    if (closed) {
                        closeQuietly(finalSrc);
                        return;
                    }
                    closeActiveSource();
                    activeSource = finalSrc;
                    items.clear();
                    items.addAll(scanned);
                    importPickingSource = false;
                    busy = false;
                    rebuildVisibleItems();
                    func_73866_w_();
                    statusColor = scanned.isEmpty() ? 0xffdb91 : 0xbadffc;
                    statusText = scanned.isEmpty()
                        ? "未在此来源中检测到矿脉、地图、节点或书签数据"
                        : "来源: " + finalSrc.displayName() + " | 请勾选并确认目标映射";
                });
            } catch (Exception e) {
                closeQuietly(opened);
                final String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                postUi(() -> {
                    busy = false;
                    statusColor = 0xff7777;
                    statusText = "加载失败: " + msg;
                    updateControls();
                });
            }
        });
    }

    private void scanCurrentInstanceForExport() {
        final Path gd = gameDir();
        final String uuid = playerUuid();
        busy = true;
        items.clear();
        visibleItems.clear();
        statusColor = 0xbadffc;
        statusText = "正在扫描当前实例的可导出数据...";
        runWorker(() -> {
            String label = MigrationEngine.readInstanceName(gd.getParent(), gd.getFileName().toString());
            try (MigrationEngine.DirDataSource src = new MigrationEngine.DirDataSource(gd, label, gd.toString())) {
                final List<MigrationEngine.MigrationItem> scanned = MigrationEngine.scanSource(src, gd, uuid);
                postUi(() -> {
                    items.clear();
                    items.addAll(scanned);
                    busy = false;
                    rebuildVisibleItems();
                    statusColor = scanned.isEmpty() ? 0xffdb91 : 0xbadffc;
                    statusText = scanned.isEmpty()
                        ? "当前实例暂无可导出数据"
                        : "请自由勾选需要打包导出的条目";
                    updateControls();
                });
            }
        });
    }

    private void startImport() {
        if (busy || activeSource == null || countSelected() == 0) return;
        final MigrationEngine.DataSource src = activeSource;
        final List<MigrationEngine.MigrationItem> snapshot = new ArrayList<>(items);
        final Path gd = gameDir();
        final String uuid = playerUuid();
        busy = true;
        statusColor = 0xffdb91;
        statusText = "准备导入...";
        updateControls();

        runWorker(() -> {
            try {
                final MigrationEngine.MigrationReport report = MigrationEngine.executeImport(
                    src, snapshot, gd, uuid, msg -> statusText = msg
                );
                postUi(() -> {
                    busy = false;
                    statusColor = report.warnings.isEmpty() ? 0x77ff77 : 0xffdb91;
                    statusText = report.toSummaryText();
                    updateControls();
                });
            } catch (Exception e) {
                final String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                postUi(() -> {
                    busy = false;
                    statusColor = 0xff7777;
                    statusText = "导入失败: " + msg;
                    updateControls();
                });
            }
        });
    }

    private void startExport() {
        if (busy || countSelected() == 0) return;
        final List<MigrationEngine.MigrationItem> snapshot = new ArrayList<>(items);
        final Path gd = gameDir();
        final String label = MigrationEngine.readInstanceName(gd.getParent(), gd.getFileName().toString());
        final Path outZip = MigrationEngine.defaultExportPath(gd);
        busy = true;
        statusColor = 0xffdb91;
        statusText = "准备打包导出...";
        updateControls();

        runWorker(() -> {
            try {
                final MigrationEngine.MigrationReport report = MigrationEngine.executeExport(
                    gd, snapshot, outZip, label, msg -> statusText = msg
                );
                postUi(() -> {
                    busy = false;
                    statusColor = 0x77ff77;
                    statusText = report.toSummaryText();
                    updateControls();
                });
            } catch (Exception e) {
                final String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                postUi(() -> {
                    busy = false;
                    statusColor = 0xff7777;
                    statusText = "导出失败: " + msg;
                    updateControls();
                });
            }
        });
    }

    private void openExportsDirectory() {
        Path dir = gameDir().resolve(MigrationEngine.EXPORTS_DIR_NAME);
        try {
            Files.createDirectories(dir);
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(dir.toFile());
                statusColor = 0xbadffc;
                statusText = "已打开导出目录: " + dir;
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String cmd = os.contains("win") ? "explorer.exe" : (os.contains("mac") ? "open" : "xdg-open");
            new ProcessBuilder(cmd, dir.toString()).start();
            statusColor = 0xbadffc;
            statusText = "已打开导出目录: " + dir;
        } catch (IOException e) {
            statusColor = 0xffdb91;
            statusText = "导出目录位置: " + dir;
        }
    }

    public void func_73876_c() {
        Runnable task;
        synchronized (this) {
            task = pendingUiTask;
            pendingUiTask = null;
        }
        if (task != null) task.run();
    }

    public void func_146274_d() {
        super.func_146274_d();
        if (MOUSE_WHEEL_METHOD != null && field_146297_k.field_71441_e == null) {
            try {
                int wheel = ((Integer) MOUSE_WHEEL_METHOD.invoke(null)).intValue();
                if (wheel != 0) {
                    int step = wheel > 0 ? -1 : 1;
                    int total = (mode == Mode.IMPORT && importPickingSource) ? discovered.size() : visibleItems.size();
                    int maxScroll = Math.max(0, total - visibleRows);
                    scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset + step));
                    updateControls();
                }
            } catch (ReflectiveOperationException ignored) {
            }
        }
    }

    protected void func_73864_a(int mx, int my, int button) {
        super.func_73864_a(mx, my, button);
        if (field_146297_k.field_71441_e != null) return;
        if (mode == Mode.IMPORT && importPickingSource && pathField != null) {
            pathField.func_146192_a(mx, my, button);
        }
        if (button != 0 || busy) return;

        int listRight = panelRight - 20;
        if (mx < panelLeft || mx > listRight || my < listTop || my >= listTop + visibleRows * ROW_H) {
            return;
        }
        int rowIdx = scrollOffset + (my - listTop) / ROW_H;
        if (mode == Mode.IMPORT && importPickingSource) {
            if (rowIdx >= 0 && rowIdx < discovered.size()) {
                openAndScanSource(discovered.get(rowIdx).path);
            }
            return;
        }

        if (rowIdx >= 0 && rowIdx < visibleItems.size()) {
            MigrationEngine.MigrationItem item = visibleItems.get(rowIdx);
            if (mode == Mode.IMPORT && item.hasTargetMapping() && mx >= listRight - 140) {
                item.cycleTarget();
            } else {
                item.selected = !item.selected;
            }
            updateControls();
        }
    }

    protected void func_73869_a(char key, int code) {
        if (code == 1) {
            closeActiveSource();
            field_146297_k.func_147108_a(parent);
            return;
        }
        if (mode == Mode.IMPORT && importPickingSource && pathField != null && pathField.func_146206_l()) {
            pathField.func_146201_a(key, code);
            lastPathInput = pathField.func_146179_b();
            if (code == 28 || code == 156) {
                loadManualPath();
            }
        }
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        if (field_146297_k.field_71441_e != null) {
            int cx = field_146294_l / 2;
            int cy = field_146295_m / 2;
            func_73732_a(field_146289_q, "GTNH 数据迁移", cx, cy - 28, 0xffffff);
            func_73732_a(field_146289_q, "当前已进入世界或服务器，请先退回主菜单再执行迁移", cx, cy - 8, 0xffdb91);
            super.func_73863_a(mx, my, dt);
            return;
        }

        func_73731_b(field_146289_q, "GTNH 数据迁移", panelLeft, panelTop + 6, 0xffffff);
        if (mode == Mode.IMPORT && importPickingSource) {
            func_73731_b(field_146289_q, "选择旧实例或迁移压缩包 (点击直接扫描):", panelLeft, panelTop + 28, 0xbadffc);
        }

        int listRight = panelRight - 20;
        func_73734_a(panelLeft, listTop - 1, listRight, listTop + visibleRows * ROW_H + 1, 0x80000000);

        if (mode == Mode.IMPORT && importPickingSource) {
            drawDiscoveredList(mx, my, listRight);
            if (pathField != null) pathField.func_146194_f();
        } else {
            drawItemList(mx, my, listRight);
        }

        int statusX = (mode == Mode.IMPORT && importPickingSource) ? panelLeft : panelLeft + 92;
        int statusY = (mode == Mode.IMPORT && importPickingSource) ? panelBottom - 16 : panelBottom - 33;
        int statusMaxW = Math.max(80, panelRight - statusX);
        String trimmedStatus = field_146289_q.func_78269_a(statusText, statusMaxW);
        func_73731_b(field_146289_q, trimmedStatus, statusX, statusY, statusColor);

        if (!(mode == Mode.IMPORT && importPickingSource)) {
            String tip = "生成产物均为模组原生文件，迁移后卸载本模组也可正常使用";
            func_73731_b(field_146289_q, field_146289_q.func_78269_a(tip, panelRight - panelLeft), panelLeft, panelBottom - 12, 0x88aacc);
        }

        super.func_73863_a(mx, my, dt);
    }

    private void drawDiscoveredList(int mx, int my, int listRight) {
        if (discovered.isEmpty()) {
            func_73732_a(field_146289_q, busy ? "正在扫描..." : "未发现同级实例或迁移包", (panelLeft + listRight) / 2, listTop + 16, 0xaaaaaa);
            return;
        }
        for (int r = 0; r < visibleRows; r++) {
            int idx = scrollOffset + r;
            if (idx >= discovered.size()) break;
            MigrationEngine.DiscoveredSource src = discovered.get(idx);
            int y0 = listTop + r * ROW_H;
            boolean hover = mx >= panelLeft && mx < listRight && my >= y0 && my < y0 + ROW_H;
            func_73734_a(panelLeft + 1, y0 + 1, listRight - 1, y0 + ROW_H - 1, hover ? 0x60446688 : 0x40182028);

            String tag = src.isZip ? "[压缩包]" : "[实例]";
            int tagColor = src.isZip ? 0xffcc55 : 0x55ffff;
            func_73731_b(field_146289_q, tag, panelLeft + 4, y0 + 2, tagColor);
            int tagW = field_146289_q.func_78256_a(tag) + 8;
            String title = field_146289_q.func_78269_a(src.displayName, Math.max(40, listRight - panelLeft - tagW - 6));
            func_73731_b(field_146289_q, title, panelLeft + 4 + tagW, y0 + 2, 0xffffff);
            String sub = field_146289_q.func_78269_a(src.subtitle, Math.max(40, listRight - panelLeft - 10));
            func_73731_b(field_146289_q, sub, panelLeft + 6, y0 + 12, 0x99aabb);
        }
    }

    private void drawItemList(int mx, int my, int listRight) {
        if (visibleItems.isEmpty()) {
            func_73732_a(field_146289_q, busy ? "正在扫描..." : "没有可显示的数据条目", (panelLeft + listRight) / 2, listTop + 16, 0xaaaaaa);
            return;
        }
        for (int r = 0; r < visibleRows; r++) {
            int idx = scrollOffset + r;
            if (idx >= visibleItems.size()) break;
            MigrationEngine.MigrationItem item = visibleItems.get(idx);
            int y0 = listTop + r * ROW_H;
            boolean hover = mx >= panelLeft && mx < listRight && my >= y0 && my < y0 + ROW_H;
            int bg = hover ? 0x60385068 : (item.selected ? 0x501e3342 : 0x38151a20);
            func_73734_a(panelLeft + 1, y0 + 1, listRight - 1, y0 + ROW_H - 1, bg);

            String check = item.selected ? "§a[✓]" : "§7[ ]";
            func_73731_b(field_146289_q, check, panelLeft + 4, y0 + 2, 0xffffff);
            String cat = "[" + item.category.tag + "]";
            func_73731_b(field_146289_q, cat, panelLeft + 24, y0 + 2, item.category.color);
            int catEnd = panelLeft + 26 + field_146289_q.func_78256_a(cat) + 4;

            boolean showTarget = mode == Mode.IMPORT && item.hasTargetMapping();
            int targetZoneW = showTarget ? 136 : 0;
            int nameMaxW = Math.max(40, listRight - catEnd - targetZoneW - 6);
            String nameStr = field_146289_q.func_78269_a(item.displayName, nameMaxW);
            func_73731_b(field_146289_q, nameStr, catEnd, y0 + 2, item.empty ? 0x888888 : 0xffffff);

            String detail = field_146289_q.func_78269_a(item.detailSummary, Math.max(40, listRight - panelLeft - targetZoneW - 28));
            func_73731_b(field_146289_q, detail, panelLeft + 24, y0 + 12, item.empty ? 0x777777 : 0xbadffc);

            if (showTarget) {
                int tx = listRight - targetZoneW;
                boolean hoverTarget = hover && mx >= tx;
                func_73734_a(tx, y0 + 2, listRight - 3, y0 + ROW_H - 2, hoverTarget ? 0x80447799 : 0x60223344);
                String tLabel = "→ " + item.selectedTargetLabel();
                String trimmedTarget = field_146289_q.func_78269_a(tLabel, targetZoneW - 8);
                int tColor = item.autoMatched ? 0x77ff99 : 0xffdb91;
                func_73731_b(field_146289_q, trimmedTarget, tx + 4, y0 + 7, tColor);
            }
        }
    }

    public void func_146281_b() {
        closed = true;
        if (!busy) {
            closeActiveSource();
        }
        super.func_146281_b();
    }

    private void closeActiveSource() {
        closeQuietly(activeSource);
        activeSource = null;
    }

    private static void closeQuietly(MigrationEngine.DataSource src) {
        if (src != null) {
            try {
                src.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void runWorker(Runnable job) {
        Thread t = new Thread(job, "GTNH-Migration-Worker");
        t.setDaemon(true);
        t.start();
    }

    private synchronized void postUi(Runnable task) {
        pendingUiTask = task;
    }
}
