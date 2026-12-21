package gtnhclienttweaks.ui;

import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import static gtnhclienttweaks.ui.MigrationDetails.*;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.*;
import gtnhclienttweaks.migration.MigrationItem.Category;
import gtnhclienttweaks.ui.MigrationHome.Task;
import gtnhclienttweaks.ui.MigrationList.Row;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.input.Mouse;

/**
 * Unified migration and backup flow built on UiChrome. Only final confirmation writes files.
 */
public final class MigrationScreen extends SingleClickScreen {
    private enum Page { HOME, SOURCE, DISKS, SELECT, WARNING, REVIEW, BACKUPS, RESTORE, DONE }

    private boolean wheelHandled, mouseReady;

    private final GuiScreen parent;
    private Page page = Page.HOME;
    private Task task;
    private MigrationHome home;
    private MigrationPreview reviewed;
    private MigrationPlan plan;
    private List<MigrationItem> items = Collections.emptyList();
    final MigrationList list = new MigrationList();
    final ExportForm exportForm = new ExportForm();
    private final MigrationSources browser = new MigrationSources();
    private boolean screenClosed;
    private List<String> diskFooterLines = Collections.emptyList();
    private int sourceOffset, backupOffset;
    private List<Path> diskOptions = Collections.emptyList();
    private final Set<Path> selectedDisks = new LinkedHashSet<>();
    private int diskSourceOffset;
    private List<Path> backups = Collections.emptyList();
    private Map<Path, MigrationBackup.BackupInfo> backupInfos = Collections.emptyMap();
    private final MigrationSelection selectionTree = new MigrationSelection();

    private MigrationItem detail;
    private final List<UiChrome.DetailCard> pageCards = new ArrayList<>();
    private int[] pageCardHeights = new int[0];
    private UiChrome.DetailCard importReviewCard;
    private boolean sourceClosed, compactLayout, importHadWarnings;
    private GuiButton confirmBtn, loadBtn;
    private DiscoveredSource source;
    private Path backup, resultDir;
    private String instance, currentPackVersion, title, hint, input = "", result;
    private List<String> notes;
    private int panelLeft, panelTop, panelRight, panelBottom, cardTop, compactTop, importCardHeight;
    private int left, right, savedOffset;
    private GuiTextField field;
    private boolean busy;
    private int fieldX, fieldY, fieldW;
    private String error = "";
    private String busyTitle = "";
    private boolean busyCancellable, busyImmediate;
    private long busySinceMs;
    private MigrationJob activeJob;
    private GuiButton cancelBusyBtn;
    private static final long BUSY_STATUS_DELAY_MS = 120L;

    private final ModCheckRows modRows = new ModCheckRows();

    public MigrationScreen(GuiScreen parent) { this.parent = parent; }

    private Path gameDir() { return field_146297_k.field_71412_D.toPath().toAbsolutePath().normalize(); }

    private String playerUuid() {
        try { return SourceInfo.normalizeUuid(field_146297_k.func_110432_I().func_148255_b()); }
        catch (RuntimeException e) { return ""; }
    }

    private boolean exporting() { return task == Task.EXPORT; }

    private boolean hasWorld() { return count(records(items, Category.WORLD)) > 0; }

    private void go(Page next) { go(next, 0); }

    private void go(Page next, int scroll) {
        if (next != page) list.clearInspected();
        page = next;
        list.offset = scroll;
        error = "";
        func_73866_w_();
    }

    @SuppressWarnings("unchecked")
    private GuiButton button(int id, int x, int y, int width, String text, boolean enabled) {
        GuiButton b = new GuiButton(id, x, y, width, 20, text);
        b.field_146124_l = enabled;
        if (id == 0 && busyCancellable) cancelBusyBtn = b;
        field_146292_n.add(b);
        return b;
    }

    private void row(String name, String desc, int color, Runnable click, String action, Runnable more) {
        list.rows.add(new Row(name, desc, color, click, action, more));
    }

    private void info(String name, String desc) {
        list.rows.add(new Row(name, desc, UiChrome.TEXT_PRIMARY, null, "", null));
    }

    private void pathRows(String name, String text) {
        pathRows(name, text, UiChrome.TEXT_PRIMARY);
    }

    @SuppressWarnings("unchecked")
    private void pathRows(String name, String text, int color) {
        int wrapW = Math.max(100, (right - left) - 36);
        List<String> lines = new ArrayList<>();
        for (Object line : field_146289_q.func_78271_c(text, wrapW)) {
            lines.add(String.valueOf(line));
        }
        if (lines.isEmpty()) return;
        list.rows.add(new Row(name, lines.get(0), color, null, "", null));
        for (int i = 1; i < lines.size(); i += 2) {
            String first = lines.get(i);
            String second = (i + 1 < lines.size()) ? lines.get(i + 1) : "";
            list.rows.add(new Row(first, second, UiChrome.TEXT_SUB, null, "", null));
        }
    }

    private void textField(int boxX, int boxY, int boxW) {
        fieldX = boxX + 2;
        fieldY = boxY + 2;
        fieldW = Math.max(16, boxW - 4);
        field = new GuiTextField(field_146289_q, fieldX, fieldY, fieldW, 16);
        field.func_146203_f(1024);
        field.func_146180_a(input);
    }

    private String currentClientLabel() {
        String label = SourceInfo.formatPackOrigin(currentPackVersion, instance);
        return !label.isEmpty() ? label : (instance == null ? "" : instance);
    }

    private String selectSourceLabel() {
        String label = SourceInfo.formatPackOrigin(source.modpackVersion, source.sourceInstance);
        return label.isEmpty() ? source.displayName : label;
    }

    @SuppressWarnings("unchecked")
    public void func_73866_w_() {
        screenClosed = false;
        if (!mouseReady) {
            Mouse.getDWheel();
            mouseReady = true;
        }
        list.clearForInit();
        compactLayout = false;
        importReviewCard = null;
        importCardHeight = 0;
        exportForm.clearWidgets();
        pageCards.clear();
        pageCardHeights = new int[0];
        field_146292_n.clear();
        field = null;
        confirmBtn = null;
        loadBtn = null;
        cancelBusyBtn = null;
        home = null;

        // Keep the frame and navigation fixed across all three import steps.
        boolean importReview = page == Page.REVIEW && !exporting();
        boolean widePanel = field_146294_l >= 640
            && (page == Page.SOURCE || page == Page.SELECT || page == Page.BACKUPS || importReview)
            && field_146297_k.field_71441_e == null;
        boolean useSidePanel = widePanel && !importReview;
        int maxW = widePanel ? 720 : (page == Page.DISKS ? 360 : page == Page.REVIEW && exporting() ? 640 : 500);
        int panelW = Math.min(maxW, field_146294_l - (widePanel ? 24 : 20));
        int panelH = Math.min(360, field_146295_m - 20);
        panelLeft = (field_146294_l - panelW) / 2;
        panelTop = (field_146295_m - panelH) / 2;
        panelRight = panelLeft + panelW;
        panelBottom = panelTop + panelH;
        left = panelLeft + 12;
        int detailLeft = 0, detailRight = 0;
        if (useSidePanel) {
            int listInnerW = page == Page.SELECT ? (panelW - 42) * 59 / 100
                : Math.min(440, panelW - 24 - 18 - 210);
            right = left + listInnerW;
            detailLeft = right + 18;
            detailRight = panelRight - 12;
        } else {
            right = panelRight - 12;
        }
        int actionRight = useSidePanel ? detailRight : right;
        int listY = panelTop + 46;
        cardTop = importReview ? listY : panelTop + 42;
        int rowH = 28;
        int innerW = right - left;
        int footerY = panelBottom - 29;
        int listEnd = panelBottom - 53;

        if (instance == null) {
            instance = SourceInfo.readGameInstanceName(gameDir());
            currentPackVersion = SourceInfo.detectModpackVersion(gameDir(), currentWindowTitle());
        } else if (currentPackVersion == null && field_146297_k != null && field_146297_k.field_71412_D != null) {
            currentPackVersion = SourceInfo.detectModpackVersion(gameDir(), currentWindowTitle());
        }
        int compactW = Math.min(560, field_146294_l - 24);
        if (field_146297_k.field_71441_e != null) {
            title = L10n.tr("gtnhclienttweaks.migration.inWorld.title");
            hint = L10n.tr("gtnhclienttweaks.migration.inWorld.hint");
            UiChrome.DetailCard card = new UiChrome.DetailCard(
                L10n.tr("gtnhclienttweaks.migration.inWorld.infoTitle"), UiChrome.ACCENT_GOLD);
            card.accentBorder = 0xffb8862b;
            card.addText(L10n.tr("gtnhclienttweaks.migration.inWorld.infoDesc"), UiChrome.TEXT_SUB);
            pageCards.add(card);
            int compactFooterY = applyCompactCards(compactW);
            button(0, left, compactFooterY, 76, L10n.tr("gtnhclienttweaks.migration.btn.back"), true);
            return;
        }

        String next = "";
        int nextWidth = 84;
        int backWidth = 76;
        String backLabel = L10n.tr("gtnhclienttweaks.migration.btn.back");

        switch (page) {
            case HOME:
                home = new MigrationHome(field_146294_l, field_146295_m);
                home.addActions(field_146292_n, busy);
                button(0, home.left, home.footerY, UiChrome.ENTRY_WIDTH,
                    L10n.tr("gtnhclienttweaks.migration.home.done"), !busy);
                list.capacity = 1;
                list.offset = 0;
                return;

            case SOURCE:
                title = L10n.tr(task == Task.ZIP
                    ? "gtnhclienttweaks.migration.source.zipTitle"
                    : "gtnhclienttweaks.migration.source.dirTitle");
                hint = browser.hint(task == Task.ZIP);
                if (!browser.sources.isEmpty()) {
                    rowH = task == Task.ZIP ? browser.zipRows(list.rows, useSidePanel, this::scan)
                        : browser.instanceRows(list.rows, field_146289_q, innerW, this::scan);
                }
                if (list.rows.isEmpty()) info(L10n.tr("gtnhclienttweaks.migration.source.noneTitle"),
                    L10n.tr(task == Task.ZIP
                        ? "gtnhclienttweaks.migration.source.noneZipDesc"
                        : "gtnhclienttweaks.migration.source.noneDirDesc"));
                // Keep paths on their own row on the client page, including at 320 px.
                boolean oldClient = task == Task.INSTANCE;
                int pathY = oldClient ? footerY - 24 : footerY;
                int srcFieldX = oldClient ? left : left + 82;
                int srcBrowseX = actionRight - (oldClient ? 110 : 158);
                textField(srcFieldX, pathY, srcBrowseX - 6 - srcFieldX);
                button(12, srcBrowseX, pathY, 56, L10n.tr("gtnhclienttweaks.migration.btn.browse"), !busy);
                loadBtn = button(10, actionRight - (oldClient ? 48 : 99), pathY, 48,
                    L10n.tr("gtnhclienttweaks.migration.btn.load"), !busy && !input.trim().isEmpty());
                int refreshX = actionRight - 48;
                button(11, refreshX, footerY, 48, L10n.tr("gtnhclienttweaks.migration.btn.refresh"), !busy);
                if (oldClient) {
                    button(13, refreshX - 102, footerY, 96,
                        L10n.tr("gtnhclienttweaks.migration.btn.scanDisks"), !busy);
                    diskFooterLines = browser.wrapDiskNotes(field_146289_q, actionRight - left);
                    listEnd -= 24 + 10 * (browser.scanning() ? 1 : diskFooterLines.size());
                }
                break;

            case DISKS:
                title = L10n.tr("gtnhclienttweaks.migration.disks.title");
                hint = L10n.tr("gtnhclienttweaks.migration.disks.hint", selectedDisks.size(), diskOptions.size());
                rowH = 24;
                for (Path root : diskOptions) {
                    boolean selected = selectedDisks.contains(root);
                    row((selected ? "[✓] " : "[ ] ") + root, "",
                        selected ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY, () -> {
                            if (!selectedDisks.remove(root)) selectedDisks.add(root);
                            refresh();
                        }, "", null);
                }
                backWidth = nextWidth = Math.min(94, (innerW - 12) / 3);
                button(14, left + (innerW - backWidth) / 2, footerY, backWidth,
                    L10n.tr(selectedDisks.size() == diskOptions.size()
                        ? "gtnhclienttweaks.migration.preset.clear" : "gtnhclienttweaks.migration.preset.selectAll"), !busy);
                backLabel = L10n.tr("gtnhclienttweaks.migration.btn.cancel");
                next = L10n.tr("gtnhclienttweaks.migration.btn.startDiskScan");
                break;

            case SELECT:
                title = L10n.tr(exporting()
                    ? "gtnhclienttweaks.migration.select.exportTitle"
                    : "gtnhclienttweaks.migration.select.importTitle");
                hint = exporting()
                    ? L10n.tr("gtnhclienttweaks.migration.select.exportHint", currentClientLabel())
                    : L10n.tr("gtnhclienttweaks.migration.select.importHint", selectSourceLabel(), currentClientLabel());
                int[] presetIds = {20, 21, 23, 22};
                String[] labels = {
                    L10n.tr("gtnhclienttweaks.migration.preset.recommended"),
                    L10n.tr("gtnhclienttweaks.migration.preset.settingsOnly"),
                    L10n.tr("gtnhclienttweaks.migration.preset.selectAll"),
                    L10n.tr("gtnhclienttweaks.migration.preset.clear")
                };
                int gap = 4;
                int bw = (innerW - gap * (labels.length - 1)) / labels.length;
                for (int i = 0; i < labels.length; i++) {
                    int bx = left + i * (bw + gap);
                    int wBtn = (i == labels.length - 1) ? (right - bx) : bw;
                    button(presetIds[i], bx, listY, wBtn, labels[i], !busy);
                }
                listY += 24;
                selectionTree.worldsOnly = () -> preset(MigrationPlan.Preset.WORLDS);
                selectionTree.render(items, list.rows, exporting(), this::refresh,
                    list::reveal,
                    it -> { detail = it; savedOffset = list.offset; go(Page.WARNING); });
                int modStart = list.rows.size();
                modRows.select(list.rows, exporting(), () -> {
                    list.reveal(modStart);
                    refresh();
                });
                if (!exporting() && reviewed != null) {
                    modRows.actions(list.rows, task == Task.INSTANCE ? () -> openMods(reviewed.source.path) : null,
                        () -> openMods(gameDir()), this::recheckMods, this::refresh);
                }
                if (reviewed != null) selectionTree.coverage(reviewed.coverage);
                next = L10n.tr("gtnhclienttweaks.migration.btn.next");
                break;

            case WARNING:
                title = L10n.tr("gtnhclienttweaks.migration.warning.title");
                hint = name(detail);
                UiChrome.DetailCard warnCard = new UiChrome.DetailCard(name(detail), UiChrome.ACCENT_GOLD);
                warnCard.accentBorder = 0xffb8862b;
                warnCard.addPath(L10n.tr("gtnhclienttweaks.migration.warning.locLabel"),
                    detail.sourceRelDir, 0xa8a8a8);
                warnCard.add(L10n.tr("gtnhclienttweaks.migration.warning.riskLabel"),
                    detail.risk(), UiChrome.TEXT_PRIMARY);
                warnCard.add(L10n.tr("gtnhclienttweaks.migration.warning.tipTitle"),
                    L10n.tr("gtnhclienttweaks.migration.warning.tipDesc"), 0x999999);
                pageCards.add(warnCard);
                int warnFooterY = applyCompactCards(compactW);
                button(0, left, warnFooterY, 76, L10n.tr("gtnhclienttweaks.migration.btn.cancel"), !busy);
                confirmBtn = button(3, right - nextWidth, warnFooterY, nextWidth,
                    L10n.tr("gtnhclienttweaks.migration.btn.confirmPick"), !busy);
                return;

            case REVIEW:
                title = L10n.tr(exporting()
                    ? "gtnhclienttweaks.migration.review.exportTitle"
                    : "gtnhclienttweaks.migration.review.importTitle");
                hint = L10n.tr(exporting()
                    ? "gtnhclienttweaks.migration.review.exportHint"
                    : "gtnhclienttweaks.migration.review.importHint");
                if (exporting()) {
                    button(31, right - 8 - ExportForm.PICK_WIDTH, cardTop + 7, ExportForm.PICK_WIDTH,
                        L10n.tr(exportForm.destination == null ? "gtnhclienttweaks.migration.btn.chooseLoc"
                            : "gtnhclienttweaks.migration.btn.changeLoc"), !busy);
                    listY = exportForm.layoutReview(field_146289_q, left, right, cardTop);
                    if (exportForm.editPath) {
                        textField(left, panelBottom - 73, innerW);
                        listEnd = panelBottom - 76;
                    }
                } else {
                    importReviewCard = importReview(source, selectSourceLabel(), currentClientLabel(),
                        field_146297_k != null && field_146297_k.field_71412_D != null ? gameDir() : null);
                    int minListSpace = (listEnd - cardTop >= 150) ? 62 : 34;
                    int maxReviewCardH = Math.max(56, listEnd - cardTop - minListSpace);
                    importCardHeight = Math.min(maxReviewCardH,
                        UiChrome.measureDetailCard(field_146289_q, importReviewCard, innerW));
                    listY = cardTop + importCardHeight + 6;
                }
                plan = new MigrationPlan(items, exporting() && modRows.include);
                boolean worldSelected = plan.worlds > 0;
                modRows.review(list.rows, exporting(), worldSelected, this::refresh);
                if (needsClosedSource()) {
                    row((sourceClosed ? "[✓] " : "[  ] ") + L10n.tr("gtnhclienttweaks.migration.world.closed"),
                        L10n.tr("gtnhclienttweaks.migration.world.closeHint"),
                        sourceClosed ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_GOLD,
                        () -> { sourceClosed = !sourceClosed; refresh(); }, "", null);
                }
                if (!exporting() && worldSelected) {
                    List<String> pending = modRows.checklist();
                    if (!pending.isEmpty()) {
                        row(L10n.tr("gtnhclienttweaks.mods.pending"), L10n.tr("gtnhclienttweaks.mods.view"),
                            UiChrome.ACCENT_GOLD, () -> {
                                modRows.showDetails();
                                go(Page.SELECT, savedOffset);
                                focusMods();
                            }, "", null);
                        for (String entry : pending) pathRows("", entry, UiChrome.ACCENT_GOLD);
                    }
                }
                if (!exporting() && (plan.changes > 0 || plan.skipped > 0)) {
                    info(L10n.tr("gtnhclienttweaks.migration.plan.title"),
                        L10n.tr("gtnhclienttweaks.migration.plan.summary", plan.changes, plan.skipped, plan.worlds));
                }
                for (MigrationItem item : plan.selected) if (item.risk() == null
                        && (item.category.personal() || item.category == Category.NEI_GLOBAL)) {
                    pathRows(name(item), exporting() ? item.detailSummary : policy(item));
                }
                for (Category cat : ONLINE) {
                    List<MigrationItem> records = records(items, cat);
                    if (records.isEmpty()) continue;
                    int number = count(records);
                    info(L10n.tr("gtnhclienttweaks.migration.review.groupCount", cat.tag(), number, records.size()),
                        number == 0 ? L10n.tr("gtnhclienttweaks.migration.review.skipped") : onlinePolicy(cat, exporting()));
                }
                for (MigrationItem item : items) if (item.selected && item.risk() == null
                        && item.category == Category.TC_NODES) {
                    pathRows(name(item), exporting() ? item.detailSummary : policy(item));
                }
                for (MigrationItem it : records(items, Category.WORLD)) if (it.selected) {
                    String summary = size(it.bytes);
                    List<String> comps = new ArrayList<>();
                    for (MigrationItem.Companion part : MigrationItem.Companion.values()) {
                        if (it.includes(part)) comps.add(companionName(part));
                    }
                    if (!comps.isEmpty()) summary += " | " + String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), comps);
                    pathRows(worldName(it), summary);
                }
                if (!exporting() && worldSelected)
                    pathRows(L10n.tr("gtnhclienttweaks.migration.world.copyTitle"),
                        L10n.tr("gtnhclienttweaks.migration.world.copyHint"));
                List<MigrationItem> selectedCustomCfg = new ArrayList<>();
                for (MigrationItem item : items) if (item.selected && item.risk() == null
                        && item.category == Category.CUSTOM_CFG) {
                    selectedCustomCfg.add(item);
                }
                if (!exporting() && !selectedCustomCfg.isEmpty()) {
                    info(L10n.tr("gtnhclienttweaks.migration.customCfg.reviewTitle"),
                        L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"));
                }
                for (MigrationItem item : selectedCustomCfg) {
                    pathRows(name(item), MigrationSelection.ruleSummary(item));
                    item.ruleChanges().forEach((key, values) -> {
                        if (item.includesRule(key)) pathRows(PreferenceNames.resolve(key), values);
                    });
                }
                for (MigrationItem item : items) if (item.selected && item.risk() == null
                        && item.category == Category.PACK_ORDER) {
                    pathRows(name(item), exporting() ? item.detailSummary : policy(item));
                }
                for (Category cat : Category.values()) if (cat.extra()) {
                    List<MigrationItem> group = records(items, cat);
                    int selected = count(group);
                    if (selected > 0) info(
                        L10n.tr("gtnhclienttweaks.migration.review.groupCount", cat.tag(), selected, group.size()),
                        L10n.tr(exporting()
                            ? "gtnhclienttweaks.migration.review.extraExport"
                            : "gtnhclienttweaks.migration.review.extraImport"));
                }
                for (MigrationItem item : items) if (item.selected && item.risk() != null) {
                    pathRows(L10n.tr("gtnhclienttweaks.migration.review.riskItem", name(item)), item.risk());
                }
                next = L10n.tr(exporting()
                    ? "gtnhclienttweaks.migration.btn.confirmExport"
                    : "gtnhclienttweaks.migration.btn.confirmImport");
                break;

            case BACKUPS:
                title = L10n.tr("gtnhclienttweaks.migration.backups.title");
                hint = L10n.tr("gtnhclienttweaks.migration.backups.hint");
                if (!backups.isEmpty()) rowH = 42;
                for (Path p : backups) {
                    MigrationBackup.BackupInfo info = backupInfo(p);
                    String cardTitle = info.interrupted
                        ? L10n.tr("gtnhclienttweaks.migration.backup.pending", stamp(p)) : stamp(p);
                    String opLabel = backupOpLabel(info);
                    Row r = new Row(cardTitle, backupCardDesc(info),
                        info.interrupted ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY,
                        () -> { backupOffset = list.offset; backup = p; go(Page.RESTORE); }, "", null);
                    r.inspectKey = p.toString();
                    r.framed = true;
                    r.frameBorder = info.interrupted ? 0xffb8862b : 0xff3e3e3e;
                    r.rightMeta = info.backupBytes > 0L ? opLabel + " | " + size(info.backupBytes) : opLabel;
                    r.rightMetaColor = info.interrupted ? 0xffd060 : 0x7ec8e3;
                    r.descColor = 0xb8b8b8;
                    r.detailCard = backupDetail(p, info);
                    list.rows.add(r);
                }
                if (list.rows.isEmpty()) info(L10n.tr("gtnhclienttweaks.migration.backups.emptyTitle"),
                    L10n.tr("gtnhclienttweaks.migration.backups.emptyDesc"));
                button(30, actionRight - 96, footerY, 96, L10n.tr("gtnhclienttweaks.migration.btn.openBackups"), !busy);
                break;

            case RESTORE:
                title = L10n.tr("gtnhclienttweaks.migration.restore.title");
                hint = L10n.tr("gtnhclienttweaks.migration.restore.hint", stamp(backup), currentClientLabel());
                MigrationBackup.BackupInfo restoreInfo = backupInfo(backup);
                UiChrome.DetailCard restoreDetailCard = backupDetail(backup, restoreInfo);
                if (!restoreInfo.readable && restoreInfo.totalFiles() == 0) {
                    restoreDetailCard.add(L10n.tr("gtnhclienttweaks.migration.restore.summaryTitle"),
                        backupCardDesc(restoreInfo), UiChrome.TEXT_SUB);
                }
                UiChrome.DetailCard noticeCard = new UiChrome.DetailCard(
                    L10n.tr("gtnhclienttweaks.migration.restore.noticeTitle"), 0xd8d8d8);
                noticeCard.accentBorder = 0xff3e3e3e;
                noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.overwriteTitle"),
                    L10n.tr(MigrationBackup.isLegacy(backup)
                        ? "gtnhclienttweaks.migration.restore.legacy"
                        : "gtnhclienttweaks.migration.restore.overwriteDesc"), UiChrome.TEXT_SUB);
                noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.cleanupTitle"),
                    L10n.tr("gtnhclienttweaks.migration.restore.cleanupDesc"), UiChrome.TEXT_SUB);
                noticeCard.add(L10n.tr("gtnhclienttweaks.migration.restore.restartTitle"),
                    L10n.tr("gtnhclienttweaks.migration.restore.restartDesc"), 0xe6c87a);
                pageCards.add(restoreDetailCard);
                pageCards.add(noticeCard);
                int restoreFooterY = applyCompactCards(compactW);
                button(0, left, restoreFooterY, 76, backLabel, !busy);
                confirmBtn = button(3, right - nextWidth, restoreFooterY, nextWidth,
                    L10n.tr("gtnhclienttweaks.migration.btn.confirmRestore"), !busy);
                return;

            case DONE:
                title = result;
                hint = L10n.tr(exporting()
                    ? "gtnhclienttweaks.migration.done.exportHint"
                    : "gtnhclienttweaks.migration.done.importHint");
                UiChrome.DetailCard doneCard = new UiChrome.DetailCard("", UiChrome.TEXT_PRIMARY);
                doneCard.accentBorder = (!exporting() && importHadWarnings) ? 0xffb8862b : 0xff4f9a4f;
                if (exporting() && exportForm.destination != null) {
                    exportForm.fillDoneCard(doneCard);
                } else {
                    if (notes != null && !notes.isEmpty()) {
                        doneCard.add(L10n.tr("gtnhclienttweaks.migration.done.result"), notes.get(0), UiChrome.TEXT_PRIMARY);
                        String dirStr = resultDir != null ? resultDir.toString() : "";
                        for (int i = 1; i < notes.size(); i++) {
                            String noteLine = notes.get(i);
                            if (noteLine == null || noteLine.isEmpty() || noteLine.equals(dirStr)) continue;
                            doneCard.addSpaced("", noteLine, importHadWarnings ? 0xe6c87a : UiChrome.TEXT_SUB, false, 3);
                        }
                    }
                    if (resultDir != null) {
                        doneCard.addPath(L10n.tr("gtnhclienttweaks.migration.done.backupDir"),
                            resultDir.toString(), 0xa8a8a8);
                    }
                }
                pageCards.add(doneCard);
                int doneFooterY = applyCompactCards(compactW);
                button(0, left, doneFooterY, 76, L10n.tr("gtnhclienttweaks.migration.btn.backToOptions"), true);
                if (resultDir != null) {
                    button(30, right - 84 - 6 - 96, doneFooterY, 96,
                        L10n.tr("gtnhclienttweaks.migration.btn.openResultDir"), true);
                }
                if (exporting()) {
                    button(33, right - 84, doneFooterY, 84, L10n.tr("gtnhclienttweaks.migration.btn.home"), true);
                } else {
                    button(32, right - 84, doneFooterY, 84, L10n.tr("gtnhclienttweaks.migration.btn.quitGame"), true);
                }
                return;
        }

        int detailTop = (page == Page.SELECT) ? panelTop + 46 : listY;
        list.setBounds(left, right, listY, rowH, useSidePanel, detailLeft, detailRight, detailTop, listEnd);
        list.finishInit(listEnd);
        button(0, left, footerY, backWidth, backLabel, !busy);
        if (!next.isEmpty()) {
            boolean nextEnabled = !busy && (page != Page.SELECT || count(items) > 0)
                && (page != Page.DISKS || !selectedDisks.isEmpty());
            if (page == Page.REVIEW && exporting()) {
                nextEnabled = exportForm.canConfirm(busy, input);
            }
            if (page == Page.REVIEW && blocked()) nextEnabled = false;
            confirmBtn = button(3, actionRight - nextWidth, footerY, nextWidth, next, nextEnabled);
        }
    }

    private MigrationBackup.BackupInfo backupInfo(Path p) {
        MigrationBackup.BackupInfo cached = backupInfos.get(p);
        return cached != null ? cached : MigrationBackup.inspect(p);
    }

    private String policy(MigrationItem it) {
        if (it.category == Category.PACK_ORDER) return MigrationEngine.previewPackOrder(it, items);
        if (it.importSummary != null) return it.importSummary;
        if (it.risk() != null) return it.risk();
        if (it.category == Category.NEI_GLOBAL) return L10n.tr("gtnhclienttweaks.migration.policy.neiGlobal");
        return L10n.tr("gtnhclienttweaks.migration.policy.default");
    }

    private boolean blocked() {
        return needsClosedSource() && !sourceClosed ||
            !exporting() && modRows.needsConfirmation(hasWorld());
    }

    private boolean needsClosedSource() {
        return task == Task.INSTANCE && hasWorld();
    }

    private void preset(MigrationPlan.Preset preset) {
        selectionTree.packOrderManualOff = false;
        if (preset != MigrationPlan.Preset.ALL) modRows.include = false;
        MigrationPlan.apply(items, preset);
        refresh();
    }

    private void refresh() { go(page, list.offset); }

    private void back() {
        if (busy) return;
        switch (page) {
            case HOME:
            case DONE:
                field_146297_k.func_147108_a(parent);
                break;
            case SELECT:
                if (exporting()) go(Page.HOME);
                else go(Page.SOURCE, sourceOffset);
                break;
            case DISKS:
                returnToSources();
                break;
            case WARNING:
                go(Page.SELECT, savedOffset);
                break;
            case REVIEW:
                go(Page.SELECT, savedOffset);
                break;
            case RESTORE:
                go(Page.BACKUPS, backupOffset);
                break;
            default:
                go(Page.HOME);
        }
    }

    private void worker(String label, MigrationJob.Work work) {
        worker(label, label, false, true, work);
    }

    private void worker(String taskTitle, String initialProgress, boolean cancellable, boolean immediate, MigrationJob.Work work) {
        activeJob = new MigrationJob(initialProgress, work, message -> {
            if (browser.scanning()) browser.failed();
            refresh();
            error = L10n.tr(page == Page.REVIEW && !exporting() || page == Page.RESTORE
                ? "gtnhclienttweaks.migration.worker.interrupted"
                : "gtnhclienttweaks.migration.worker.failed", message);
        });
        busy = true;
        busyTitle = taskTitle;
        busyCancellable = cancellable;
        busyImmediate = immediate;
        busySinceMs = System.currentTimeMillis();
        refresh();
        activeJob.start();
    }

    private void clearBusyState() {
        activeJob = null;
        busy = false;
        busyTitle = "";
        busyCancellable = false;
        busyImmediate = false;
    }

    private void cancelBusy() {
        stopBusy(false);
    }

    @Override
    public void func_146281_b() {
        screenClosed = true;
        if (busyCancellable) {
            stopBusy(true);
        } else {
            // A committed import/export must finish; its completion must not touch a closed screen.
            clearBusyState();
        }
        super.func_146281_b();
    }

    private void stopBusy(boolean closing) {
        if (!busy || !busyCancellable) return;
        if (browser.scanning()) browser.stop(gameDir(), closing);
        activeJob.cancel();
        clearBusyState();
        if (!closing) refresh();
    }

    private void drawBusyStatus(int x, int y, int width) {
        long now = System.currentTimeMillis();
        if (!busy || (!busyImmediate && now - busySinceMs < BUSY_STATUS_DELAY_MS)) return;
        // Reuse Back (Done on the home page) so the footer never shifts during a scan.
        if (cancelBusyBtn != null && !cancelBusyBtn.field_146124_l) {
            cancelBusyBtn.field_146126_j = L10n.tr(browser.scanning()
                ? "gtnhclienttweaks.migration.btn.stopDiskScan" : "gtnhclienttweaks.migration.btn.cancel");
            cancelBusyBtn.field_146124_l = true;
        }
        MigrationJob.Progress status = activeJob.progress();
        if (browser.scanning()) {
            int barWidth = status.total > 0 ? Math.min(48, width / 5) : 0;
            if (barWidth > 0) {
                int gaugeY = y - 10;
                UiChrome.drawProgressBar(x, gaugeY + 2, x + barWidth, gaugeY + 7, status.current, status.total);
                int remainingStart = x + 1 + (int) ((long) (barWidth - 2) * status.current / status.total);
                int remaining = x + barWidth - 1 - remainingStart;
                if (remaining > 0) {
                    int marker = Math.min(5, remaining);
                    int markerOffset = (int) ((now / 60L) % (remaining - marker + 1));
                    func_73734_a(remainingStart + markerOffset, gaugeY + 4,
                        remainingStart + markerOffset + marker, gaugeY + 5, 0xffa6c86a);
                }
                UiChrome.drawTrimmed(field_146289_q,
                    L10n.tr("gtnhclienttweaks.migration.worker.diskStage", status.current, status.total),
                    x + barWidth + 5, gaugeY, width - barWidth - 5, UiChrome.TEXT_PRIMARY);
            }
            // Give the real directory and match counts the full width even in a narrow GUI.
            UiChrome.drawTrimmed(field_146289_q, status.message, x, y, width, UiChrome.TEXT_PRIMARY);
        } else {
            UiChrome.drawBusyStatus(field_146289_q, x, y, width, busyTitle, status.message,
                status.current, status.total, home != null);
        }
    }

    @Override
    public void func_73876_c() {
        if (screenClosed) return;
        if (browser.tick() && page == Page.SOURCE) refresh();
        Runnable done = activeJob == null ? null : activeJob.completion();
        if (done != null) {
            clearBusyState();
            done.run();
        }
    }

    private void start(Task action) {
        task = action;
        if (page != Page.SOURCE) input = "";
        Path game = gameDir();
        if (exporting()) { scan(game); return; }
        if (task == Task.RESTORE) {
            String findingBackups = L10n.tr("gtnhclienttweaks.migration.worker.findingBackups");
            worker(findingBackups, findingBackups, true, false, listener -> {
                List<Path> found = MigrationBackup.list(game);
                Map<Path, MigrationBackup.BackupInfo> infoMap = new LinkedHashMap<>();
                int idx = 0;
                for (Path p : found) {
                    MigrationProgress.checkCancelled();
                    idx++;
                    listener.onProgress(findingBackups, idx, found.size());
                    infoMap.put(p, MigrationBackup.inspect(p));
                }
                return () -> { backups = found; backupInfos = infoMap; go(Page.BACKUPS); };
            });
            return;
        }
        final boolean wantZips = task == Task.ZIP;
        String findTitle = L10n.tr(wantZips
            ? "gtnhclienttweaks.migration.worker.findingZips"
            : "gtnhclienttweaks.migration.worker.recheckingClients");
        worker(findTitle, findTitle, true, false, listener -> {
            InstanceDiscovery.Result instances = wantZips ? null : InstanceDiscovery.quick(game);
            List<DiscoveredSource> found = wantZips
                ? MigrationEngine.discoverSources(game, false, true, listener) : instances.sources;
            return () -> {
                browser.replace(found, instances);
                go(Page.SOURCE, page == Page.SOURCE ? list.offset : 0);
            };
        });
    }

    private void openMods(Path game) {
        Path mods = game.resolve("mods");
        if (!Files.isDirectory(mods) || !DesktopActions.openDirectory(mods)) error = L10n.tr("gtnhclienttweaks.mods.noFolder");
    }

    private void recheckMods() {
        if (busy || reviewed == null) return;
        Path path = reviewed.source.path;
        Path game = gameDir();
        String version = currentPackVersion;
        String title = L10n.tr("gtnhclienttweaks.mods.scanning");
        worker(title, title, true, false, listener -> {
            try (DataSource src = DataSource.openResolved(path)) {
                ModCheck result = ModCheck.compare(src, path, game, version, listener);
                return () -> {
                    reviewed.mods = result;
                    modRows.rechecked(result);
                    refresh();
                    focusMods();
                };
            }
        });
    }

    private void focusMods() {
        for (int i = 0; i < list.rows.size(); i++) {
            if (list.rows.get(i).inspectKey.startsWith("mods:")) {
                list.scroll(i);
                return;
            }
        }
    }

    private void scan(Path path) {
        scan(path, "");
    }

    private void scan(Path path, String targetLabel) {
        // Previewing a row while the live disk search runs must never replace its job.
        if (busy || screenClosed) return;
        Path game = gameDir();
        String uuid = playerUuid();
        final String targetVersion = currentPackVersion;
        final Task scanTask = task;
        String scanTitle;
        if (exporting()) {
            scanTitle = L10n.tr("gtnhclienttweaks.migration.worker.scanningCurrent");
        } else {
            String label = targetLabel == null || targetLabel.isEmpty()
                ? (path.getFileName() != null ? path.getFileName().toString() : path.toString())
                : targetLabel;
            scanTitle = L10n.tr("gtnhclienttweaks.migration.worker.scanningTarget", label);
        }
        worker(scanTitle, L10n.tr("gtnhclienttweaks.migration.worker.scanning"), true, false, listener -> {
            MigrationPreview preview = MigrationPreview.read(scanTask, path, game, uuid, targetVersion, listener);
            return () -> {
                selectionTree.reset();
                modRows.reset(preview.mods);
                reviewed = preview;
                items = preview.items;
                source = preview.source;
                sourceOffset = list.offset;
                if (scanTask == Task.EXPORT) {
                    input = "";
                    exportForm.reset();
                }
                go(Page.SELECT);
            };
        });
    }

    private Path enteredPath() {
        String text = input.trim().replaceAll("^\"|\"$", "");
        if (text.isEmpty()) { error = L10n.tr("gtnhclienttweaks.migration.err.emptyPath"); return null; }
        try { return Paths.get(text).toAbsolutePath().normalize(); }
        catch (InvalidPathException e) { error = L10n.tr("gtnhclienttweaks.migration.err.invalidPath"); return null; }
    }

    private void confirm() {
        if (page == Page.REVIEW && blocked()) return;
        final MigrationPlan execution = plan;
        Path game = gameDir();
        String uuid = playerUuid();
        if (page == Page.RESTORE) {
            String restoring = L10n.tr("gtnhclienttweaks.migration.worker.restoring");
            worker(restoring, restoring, false, true, listener -> {
                String summary = MigrationBackup.restore(game, backup, listener);
                return () -> {
                    result = L10n.tr("gtnhclienttweaks.migration.done.restoredTitle");
                    resultDir = backup;
                    importHadWarnings = false;
                    notes = Arrays.asList(summary, backup.toString());
                    go(Page.DONE);
                };
            });
            return;
        }
        final Path targetZip = exporting()
            ? exportForm.resolveDestination(this::enteredPath, msg -> error = msg) : null;
        if (exporting() && targetZip == null) return;
        final boolean overwrite = exporting() && targetZip.equals(exportForm.approvedOverwrite);
        final String packVer = exporting() ? SourceInfo.detectModpackVersion(game, currentWindowTitle()) : "";
        final String noteText = exporting() ? SourceInfo.normalizeNote(exportForm.exportNote) : "";
        String runTitle = L10n.tr(exporting()
            ? "gtnhclienttweaks.migration.worker.exporting"
            : "gtnhclienttweaks.migration.worker.importing");
        worker(runTitle, runTitle, false, true, listener -> {
            MigrationReport report;
            if (targetZip != null) {
                try (DataSource src = DataSource.openResolved(game)) {
                    reviewed.verify(src, game, packVer, listener);
                }
                report = MigrationEngine.executeExport(game, execution.selected, targetZip, instance, packVer, noteText,
                    overwrite, listener, execution.shareMods);
            } else {
                try (DataSource src = DataSource.openResolved(reviewed.source.path)) {
                    reviewed.verify(src, game, currentPackVersion, listener);
                    report = MigrationEngine.executeImport(src, execution.selected, game, uuid, listener);
                }
            }
            return () -> {
                List<String> pending = !exporting() && execution.worlds > 0
                    ? modRows.checklist() : Collections.emptyList();
                String titleKey = exporting() ? "gtnhclienttweaks.migration.done.exportTitle"
                    : !report.warnings.isEmpty() || !pending.isEmpty() ? "gtnhclienttweaks.migration.done.importWarnTitle"
                    : report.filesWritten == 0 ? "gtnhclienttweaks.migration.done.noChangeTitle"
                    : "gtnhclienttweaks.migration.done.importTitle";
                result = L10n.tr(titleKey, report.filesWritten);
                notes = new ArrayList<>();
                if (exporting()) {
                    resultDir = targetZip.getParent();
                    exportForm.recordDone(targetZip, packVer, instance, noteText, items);
                    importHadWarnings = false;
                } else {
                    resultDir = report.backupDir;
                    importHadWarnings = !report.warnings.isEmpty() || !pending.isEmpty();
                    notes.add(report.toSummaryText());
                    if (!pending.isEmpty()) {
                        notes.add(L10n.tr("gtnhclienttweaks.mods.pending"));
                        notes.add(L10n.tr("gtnhclienttweaks.mods.next"));
                        notes.addAll(pending);
                    }
                    for (MigrationItem it : items) if (it.selected && it.importedWorld != null) notes.add(it.importedWorld);
                    notes.addAll(report.warnings);
                }
                go(Page.DONE);
            };
        });
    }

    @Override
    protected void onButton(GuiButton b) {
        if (busy) {
            if (b == cancelBusyBtn && b.field_146124_l) cancelBusy();
            return;
        }
        if (field_146297_k.field_71441_e != null) { field_146297_k.func_147108_a(parent); return; }
        if (b instanceof MigrationHome.Action) {
            start(((MigrationHome.Action) b).task);
            return;
        }
        int id = b.field_146127_k;
        switch (id) {
            case 0: back(); break;
            case 3:
                if (page == Page.DISKS) {
                    startSelectedDisks();
                } else if (page == Page.SELECT) {
                    savedOffset = list.offset;
                    sourceClosed = false;
                    modRows.accepted = false;
                    if (exporting()) exportForm.ensureDefault(gameDir());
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
            case 12:
                if (task == Task.ZIP) pickImportZip();
                else pickOldClientDir();
                break;
            case 13:
                if (page == Page.SOURCE && task == Task.INSTANCE) openDiskPicker();
                break;
            case 14:
                if (page == Page.DISKS) {
                    if (selectedDisks.size() == diskOptions.size()) selectedDisks.clear();
                    else selectedDisks.addAll(diskOptions);
                    refresh();
                }
                break;
            case 20: preset(MigrationPlan.Preset.RECOMMENDED); break;
            case 21: preset(MigrationPlan.Preset.SETTINGS); break;
            case 22: preset(MigrationPlan.Preset.CLEAR); break;
            case 23: preset(MigrationPlan.Preset.ALL); break;
            case 31: pickExportDestination(); break;
            case 32: field_146297_k.func_71400_g(); break;
            case 33: go(Page.HOME); break;
            case 30:
                Path dir = page == Page.BACKUPS ? ClientTweaksPaths.backups(gameDir()) : resultDir;
                if (!DesktopActions.openDirectory(dir)) error = dir.toString();
                break;
        }
    }

    // Some input hooks consume individual events. Use the accumulated delta only
    // when no wheel event was delivered during this input pass.
    @Override
    public void func_146269_k() {
        int accumulated = Mouse.getDWheel();
        wheelHandled = false;
        super.func_146269_k();
        if (!wheelHandled) list.wheel(accumulated, canBrowseRows());
    }

    @Override
    public void func_146274_d() {
        int delta = Mouse.getEventDWheel();
        super.func_146274_d();
        if (delta != 0) {
            wheelHandled = true;
            list.wheel(delta, canBrowseRows());
        }
    }

    private boolean canBrowseRows() { return !busy || browser.scanning(); }

    protected void func_146273_a(int x, int y, int button, long held) {
        if (!list.mouseDrag(y, button)) super.func_146273_a(x, y, button, held);
    }

    protected void func_146286_b(int x, int y, int button) {
        list.mouseReleased();
        super.func_146286_b(x, y, button);
    }

    protected void func_73864_a(int x, int y, int button) {
        if (list.handleScrollbarClick(x, y, button, canBrowseRows())) return;
        if (busy) {
            if (busyCancellable) super.func_73864_a(x, y, button); // onButton allows only the existing Stop/Cancel control.
            return;
        }
        if (field != null) field.func_146192_a(x, y, button);
        if (page == Page.REVIEW && exporting()
                && exportForm.mouseClicked(x, y, button, left, right, cardTop, this::pickExportDestination)) {
            return;
        }
        if (list.handleRowClick(field_146289_q, x, y, button)) return;
        super.func_73864_a(x, y, button);
    }

    protected void func_73869_a(char key, int code) {
        if (busy) {
            if (code == 1 && busyCancellable) cancelBusy(); // Existing keyboard equivalent of Stop.
            else if (browser.scanning()) list.scrollKey(code);
            return;
        }
        if (code == 1) { back(); return; }
        if (exportForm.keyTyped(key, code, busy, confirmBtn, () -> error = "")) return;
        if (field != null && field.func_146206_l()) {
            field.func_146201_a(key, code);
            input = field.func_146179_b();
            if (loadBtn != null) loadBtn.field_146124_l = !busy && !input.trim().isEmpty();
            if (page == Page.REVIEW && exporting() && exportForm.editPath && confirmBtn != null) {
                confirmBtn.field_146124_l = !busy && !input.trim().isEmpty();
            }
            if (page == Page.SOURCE && (code == 28 || code == 156)) {
                Path path = enteredPath();
                if (path != null) scan(path);
            }
            return;
        }
        list.scrollKey(code);
    }

    private static String currentWindowTitle() {
        try {
            Class<?> display = Class.forName("org.lwjgl.opengl.Display");
            Object winTitle = display.getMethod("getTitle").invoke(null);
            return winTitle != null ? winTitle.toString() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private int applyCompactCards(int cardW) {
        int cardGap = 8;
        int headerH = 42;
        int footerH = 32;
        int count = pageCards.size();
        int[] heights = new int[count];
        int rawSum = 0;
        for (int i = 0; i < count; i++) {
            heights[i] = UiChrome.measureDetailCard(field_146289_q, pageCards.get(i), cardW);
            rawSum += heights[i];
        }
        int gaps = Math.max(0, (count - 1) * cardGap);
        int maxCardsH = Math.max(48, field_146295_m - 20 - headerH - footerH - gaps);
        int fittedSum = rawSum;
        if (rawSum > maxCardsH && count > 0) {
            fittedSum = 0;
            for (int i = 0; i < count; i++) {
                heights[i] = Math.max(28, heights[i] * maxCardsH / rawSum);
                fittedSum += heights[i];
            }
        }
        pageCardHeights = heights;
        int cardsBlockH = fittedSum + gaps;
        compactLayout = true;
        int blockH = headerH + cardsBlockH + footerH;
        panelTop = Math.max(10, (field_146295_m - blockH) / 2);
        panelBottom = panelTop + blockH;
        panelLeft = (field_146294_l - cardW) / 2;
        panelRight = panelLeft + cardW;
        left = panelLeft;
        right = panelRight;
        compactTop = panelTop + headerH;
        list.capacity = 1;
        list.offset = 0;
        return compactTop + cardsBlockH + 12;
    }

    public void func_73863_a(int mx, int my, float dt) {
        func_146276_q_();
        if (home != null) {
            home.draw(field_146289_q, currentClientLabel(), busy ? "" : error);
            if (busy) drawBusyStatus(home.left, home.statusY, UiChrome.ENTRY_WIDTH);
            super.func_73863_a(mx, my, dt);
            return;
        }
        UiChrome.drawHeader(field_146289_q, panelLeft, panelTop, panelRight, title, hint);
        if (compactLayout) {
            int cy = compactTop;
            for (int i = 0; i < pageCards.size() && i < pageCardHeights.length; i++) {
                UiChrome.drawStaticDetailCard(field_146289_q, pageCards.get(i),
                    left, cy, right, cy + pageCardHeights[i]);
                cy += pageCardHeights[i] + 8;
            }
            int statusY = Math.min(field_146295_m - 10, panelBottom + 4);
            if (busy) {
                drawBusyStatus(left, statusY, right - left);
            } else if (!error.isEmpty()) {
                UiChrome.centered(field_146289_q, error, field_146294_l / 2, statusY,
                    Math.max(120, right - left), UiChrome.ACCENT_RED);
            }
            super.func_73863_a(mx, my, dt);
            return;
        }

        if (page == Page.REVIEW && !exporting() && importReviewCard != null) {
            UiChrome.drawStaticDetailCard(field_146289_q, importReviewCard,
                left, cardTop, right, cardTop + importCardHeight);
        } else if (page == Page.REVIEW && exporting()) {
            exportForm.drawReview(field_146289_q, left, right, cardTop);
        }

        Row hoveredRow = list.draw(field_146289_q, mx, my, canBrowseRows(),
            page == Page.REVIEW, browser.scanning());

        if (field != null) {
            field.func_146194_f();
            if (input.isEmpty() && !field.func_146206_l()) {
                String ph = "";
                if (page == Page.SOURCE) {
                    ph = L10n.tr(task == Task.ZIP
                        ? "gtnhclienttweaks.migration.source.zipPlaceholder"
                        : "gtnhclienttweaks.migration.source.dirPlaceholder");
                } else if (page == Page.REVIEW && exporting() && exportForm.editPath) {
                    ph = L10n.tr("gtnhclienttweaks.migration.review.pathPlaceholder");
                }
                if (!ph.isEmpty()) {
                    int phW = Math.max(12, fieldW - 8);
                    UiChrome.drawTrimmed(field_146289_q, UiChrome.ellipsis(field_146289_q, ph, phW),
                        fieldX + 4, fieldY + 4, phW, 0x6e6e6e);
                }
            }
        }

        int statusRight = list.useSidePanel ? list.detailRight : right;
        boolean oldClientSources = page == Page.SOURCE && task == Task.INSTANCE;
        int statusY = panelBottom - (oldClientSources ? 73 : 49);
        if (busy) {
            drawBusyStatus(left, statusY, right - left);
        } else {
            String status = oldClientSources ? browser.diskSearchNotice : "";
            if (page == Page.SELECT || page == Page.REVIEW) {
                long bytes = selectedBytes(items, true);
                status = L10n.tr("gtnhclienttweaks.migration.status.selected", count(items), size(bytes));
            }
            String range = list.rangeText();
            if (!range.isEmpty() && (!oldClientSources || status.isEmpty())) {
                status = status.isEmpty() ? range : status + "    " + range;
            }
            boolean showNameErr = error.isEmpty() && page == Page.REVIEW && exporting() && !exportForm.editPath
                && exportForm.destination != null && !exportForm.exportNameError.isEmpty();
            boolean onlyRange = error.isEmpty() && !showNameErr && !range.isEmpty() && status.equals(range);
            if (!error.isEmpty()) status = error;
            else if (showNameErr) status = exportForm.exportNameError;

            int statusColor = (!error.isEmpty() || showNameErr) ? UiChrome.ACCENT_RED
                : onlyRange ? UiChrome.TEXT_MUTED : oldClientSources && browser.diskSearchHasResults
                ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GOLD;
            List<String> footerNotes = oldClientSources && error.isEmpty() ? diskFooterLines : Collections.emptyList();
            int primaryY = statusY - footerNotes.size() * 10;
            UiChrome.drawTrimmed(field_146289_q, status, left, primaryY, statusRight - left, statusColor);
            for (int i = 0; i < footerNotes.size(); i++) {
                UiChrome.drawTrimmed(field_146289_q, footerNotes.get(i), left, primaryY + (i + 1) * 10,
                    statusRight - left, UiChrome.TEXT_MUTED);
            }
        }
        super.func_73863_a(mx, my, dt);
        if (!list.useSidePanel && canBrowseRows()) {
            list.drawNarrowTooltip(field_146289_q, hoveredRow, mx, my, field_146294_l, field_146295_m);
        }
    }

    private void pickExportDestination() {
        String suggested = exportForm.suggestedFileName(gameDir());
        Path initialDir = exportForm.destination != null ? exportForm.destination.getParent() : null;
        worker(L10n.tr("gtnhclienttweaks.migration.worker.pickingSave"), listener -> {
            try {
                Path chosen = DesktopActions.chooseSaveZip(suggested, initialDir);
                return () -> {
                    if (chosen != null) {
                        exportForm.applyPicked(chosen);
                        input = chosen.toString();
                        error = "";
                    }
                    refresh();
                };
            } catch (UnsupportedOperationException ex) {
                return () -> {
                    input = exportForm.destination == null ? "" : exportForm.destination.toString();
                    exportForm.enterManualFallback();
                    refresh();
                    error = L10n.tr("gtnhclienttweaks.migration.err.saveDialogUnavailable");
                };
            }
        });
    }

    private void pickImportZip() {
        worker(L10n.tr("gtnhclienttweaks.migration.worker.pickingOpen"), listener -> {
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
                    error = L10n.tr("gtnhclienttweaks.migration.err.openDialogUnavailable");
                };
            }
        });
    }

    private void openDiskPicker() {
        String progress = L10n.tr("gtnhclienttweaks.migration.worker.listingDrives");
        worker(progress, progress, true, false, listener -> {
            List<Path> drives = InstanceDiscovery.fixedDisks();
            return () -> showDiskPicker(drives);
        });
    }

    private void showDiskPicker(List<Path> drives) {
        if (drives.isEmpty()) {
            refresh();
            error = L10n.tr("gtnhclienttweaks.migration.source.scanNoDisks");
            return;
        }
        diskSourceOffset = list.offset;
        diskOptions = new ArrayList<>(drives);
        selectedDisks.clear();
        go(Page.DISKS);
    }

    private void returnToSources() {
        diskOptions = Collections.emptyList();
        selectedDisks.clear();
        go(Page.SOURCE, diskSourceOffset);
    }

    private List<Path> selectedDriveRoots() {
        List<Path> roots = new ArrayList<>();
        for (Path disk : diskOptions) if (selectedDisks.contains(disk)) roots.add(disk);
        return roots;
    }

    private void startSelectedDisks() {
        List<Path> selected = selectedDriveRoots();
        if (selected.isEmpty()) return;
        returnToSources();
        scanFixedDisks(selected);
    }

    private void scanFixedDisks(List<Path> selected) {
        Path game = gameDir();
        String status = L10n.tr("gtnhclienttweaks.migration.worker.diskScan");
        MigrationSources.DiskScan scan = browser.begin();
        worker(status, status, true, false, listener -> {
            InstanceDiscovery.Result result = scan.run(game, selected, listener);
            return () -> {
                browser.finish(result);
                refresh();
            };
        });
    }

    private void pickOldClientDir() {
        worker(L10n.tr("gtnhclienttweaks.migration.worker.pickingDir"), listener -> {
            try {
                Path chosen = DesktopActions.chooseDirectory(null);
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
                    error = L10n.tr("gtnhclienttweaks.migration.err.dirDialogUnavailable");
                };
            }
        });
    }
}
