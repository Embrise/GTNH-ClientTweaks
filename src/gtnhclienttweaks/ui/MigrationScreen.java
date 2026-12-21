package gtnhclienttweaks.ui;

import gtnhclienttweaks.migration.model.MigrationReport;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import static gtnhclienttweaks.ui.MigrationDetails.*;
import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.*;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.MigrationItem.Category;
import gtnhclienttweaks.ui.MigrationHome.Task;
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
public final class MigrationScreen extends SingleClickScreen {
    private enum Page { HOME, SOURCE, DISKS, SELECT, WARNING, REVIEW, BACKUPS, RESTORE, DONE }

    private boolean wheelHandled, mouseReady;

    private final GuiScreen parent;
    private Page page = Page.HOME;
    private Task task;
    private MigrationHome home;
    private List<MigrationItem> items = Collections.emptyList();
    private final List<Row> rows = new ArrayList<>();
    private final List<DiscoveredSource> sources = new ArrayList<>();
    private boolean discoveryLimited, diskSearch;
    private InstanceDiscovery.LiveScan activeDiskScan;
    private boolean screenClosed;
    private java.util.concurrent.atomic.AtomicBoolean stoppedSaveFailed;
    private final Set<Path> confirmedThisRun = new HashSet<>();
    private String diskSearchNotice = "", cacheNotice = "";
    private boolean diskSearchHasResults;
    private final List<String> diskReportNotes = new ArrayList<>();
    private List<String> diskFooterLines = Collections.emptyList();
    private java.util.concurrent.atomic.AtomicLong activeDiskDirectories;
    private List<Path> diskOptions = Collections.emptyList();
    private final Set<Path> selectedDisks = new LinkedHashSet<>();
    private int diskSourceOffset;
    private List<Path> backups = Collections.emptyList();
    private Map<Path, MigrationBackup.BackupInfo> backupInfos = Collections.emptyMap();
    private final MigrationSelection selectionTree = new MigrationSelection();

    private Row hovered, inspectedRow;
    private long hoverStart;
    private MigrationItem detail;
    private final List<UiChrome.DetailCard> pageCards = new ArrayList<>();
    private int[] pageCardHeights = new int[0];
    private UiChrome.DetailCard importReviewCard;
    private boolean overDetail, draggingDetail;
    private boolean dragging, sourceClosed, useSidePanel, compactLayout, importHadWarnings;
    private static final int CARD_HEIGHT = 38;
    private static final int EXPORT_CARD_HEIGHT = 72;
    private static final int PICK_WIDTH = 72;
    private GuiButton confirmBtn, loadBtn;
    private Path source, destination, backup, resultDir;
    private String instance, currentPackVersion, sourceName, sourceOrigin = "", sourceFileName = "", sourceExportedAt = "";
    private String sourceNote = "", sourceModVersion = "", title, hint, input = "", result;
    private String exportName = "", exportNote = "", exportNameError = "";
    private long sourceFileSize, doneExportBytes;
    private String doneExportTime = "", doneExportOrigin = "", doneExportNote = "", doneExportSummary = "";
    private List<String> notes;
    private int panelLeft, panelTop, panelRight, panelBottom, cardTop, compactTop, importCardHeight;
    private int exportCardHeight = EXPORT_CARD_HEIGHT;
    private List<String> exportDirLines = Collections.emptyList();
    private int detailLeft, detailRight, detailTop, detailBottom;
    private int left, right, top, bottom, listY, rowH, capacity, offset, savedOffset;
    private GuiTextField field, nameField, noteField;
    private boolean busy, editPath, destinationFromDialog, exportNameEdited;
    private int fieldX, fieldY, fieldW, nameFieldX, nameFieldW, noteFieldX, noteFieldW;
    private String error = "";
    private String inspectedKey = "";
    private String busyTitle = "";
    private boolean busyCancellable, busyImmediate;
    private long busySinceMs;
    private MigrationJob activeJob;
    private GuiButton cancelBusyBtn;
    private static final long BUSY_STATUS_DELAY_MS = 120L;

    private final ModCheckRows modRows = new ModCheckRows();

    static final class Row {
        final String name, description, action;
        final int color;
        final Runnable click, more;
        int depth;
        int descColor = UiChrome.TEXT_SUB;
        String detail = "";
        int detailColor = UiChrome.TEXT_MUTED;
        String extra = "";
        int extraColor = UiChrome.ACCENT_GOLD;
        String packOrigin = "";
        String rightMeta = "";
        int rightMetaColor = 0xaaaaaa;
        boolean framed;
        int frameBorder = 0xff3e3e3e;
        UiChrome.DetailCard detailCard;
        boolean sideOnlyDetail;
        String inspectKey = "";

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
        try { return SourceInfo.normalizeUuid(field_146297_k.func_110432_I().func_148255_b()); }
        catch (RuntimeException e) { return ""; }
    }

    private boolean exporting() { return task == Task.EXPORT; }

    private void go(Page next) { go(next, 0); }

    private void go(Page next, int scroll) {
        if (next != page) inspectedKey = "";
        page = next;
        offset = scroll;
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
        rows.add(new Row(name, lines.get(0), color, null, "", null));
        for (int i = 1; i < lines.size(); i += 2) {
            String first = lines.get(i);
            String second = (i + 1 < lines.size()) ? lines.get(i + 1) : "";
            rows.add(new Row(first, second, UiChrome.TEXT_SUB, null, "", null));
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
        if (!sourceOrigin.isEmpty()) return sourceOrigin;
        return sourceName == null ? "" : sourceName;
    }

    @SuppressWarnings("unchecked")
    public void func_73866_w_() {
        screenClosed = false;
        if (!mouseReady) {
            Mouse.getDWheel();
            mouseReady = true;
        }
        draggingDetail = false;
        dragging = false;
        hovered = null;
        inspectedRow = null;
        compactLayout = false;
        importReviewCard = null;
        importCardHeight = 0;
        exportCardHeight = EXPORT_CARD_HEIGHT;
        exportDirLines = Collections.emptyList();
        pageCards.clear();
        pageCardHeights = new int[0];
        field_146292_n.clear();
        field = null;
        nameField = null;
        noteField = null;
        confirmBtn = null;
        loadBtn = null;
        cancelBusyBtn = null;
        home = null;
        rows.clear();

        // Keep the frame and navigation fixed across all three import steps.
        boolean importReview = page == Page.REVIEW && !exporting();
        boolean widePanel = field_146294_l >= 640
            && (page == Page.SOURCE || page == Page.SELECT || page == Page.BACKUPS || importReview)
            && field_146297_k.field_71441_e == null;
        useSidePanel = widePanel && !importReview;
        int maxW = widePanel ? 720 : (page == Page.DISKS ? 360 : page == Page.REVIEW && exporting() ? 640 : 500);
        int panelW = Math.min(maxW, field_146294_l - (widePanel ? 24 : 20));
        int panelH = Math.min(360, field_146295_m - 20);
        panelLeft = (field_146294_l - panelW) / 2;
        panelTop = (field_146295_m - panelH) / 2;
        panelRight = panelLeft + panelW;
        panelBottom = panelTop + panelH;
        left = panelLeft + 12;
        if (useSidePanel) {
            int listInnerW = page == Page.SELECT ? (panelW - 42) * 59 / 100
                : Math.min(440, panelW - 24 - 18 - 210);
            right = left + listInnerW;
            detailLeft = right + 18;
            detailRight = panelRight - 12;
        } else {
            right = panelRight - 12;
            detailLeft = 0;
            detailRight = 0;
        }
        int actionRight = useSidePanel ? detailRight : right;
        top = panelTop;
        bottom = panelBottom;
        listY = panelTop + 46;
        cardTop = importReview ? listY : panelTop + 42;
        rowH = 28;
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
                capacity = 1;
                offset = 0;
                return;

            case SOURCE:
                title = L10n.tr(task == Task.ZIP
                    ? "gtnhclienttweaks.migration.source.zipTitle"
                    : "gtnhclienttweaks.migration.source.dirTitle");
                hint = L10n.tr(task == Task.ZIP
                    ? "gtnhclienttweaks.migration.source.zipHint"
                    : discoveryLimited ? "gtnhclienttweaks.migration.source.scanLimited"
                    : "gtnhclienttweaks.migration.source.dirHint");
                if (task == Task.INSTANCE && !cacheNotice.isEmpty()) hint = cacheNotice;
                if (task == Task.ZIP && !sources.isEmpty()) {
                    boolean anyNote = false;
                    if (!useSidePanel) {
                        for (DiscoveredSource s : sources) {
                            if (!s.note.isEmpty()) {
                                anyNote = true;
                                break;
                            }
                        }
                    }
                    rowH = (!useSidePanel && anyNote) ? 46 : 36;
                    for (DiscoveredSource s : sources) {
                        boolean newerMod = SourceInfo.isNewerModVersion(s.modVersion, BuildVersion.VALUE);
                        String sizeText = s.fileSize > 0L ? size(s.fileSize) : "";
                        Path parent = s.path.getParent();
                        String directory = parent == null ? s.path.toString() : parent.toString();
                        Row r = new Row(s.displayName, directory, UiChrome.TEXT_PRIMARY,
                            () -> scan(s.path, s.displayName), "", null);
                        r.inspectKey = s.path.toString();
                        r.framed = true;
                        r.frameBorder = newerMod ? 0xffb8862b : 0xff3e3e3e;
                        if (newerMod) {
                            String tag = L10n.tr("gtnhclienttweaks.migration.source.newerModTag");
                            r.rightMeta = sizeText.isEmpty() ? tag : tag + " | " + sizeText;
                            r.rightMetaColor = 0xffd060;
                        } else {
                            r.rightMeta = sizeText;
                        }
                        r.packOrigin = SourceInfo.formatPackOrigin(s.modpackVersion, s.sourceInstance);
                        if (r.packOrigin.isEmpty()) r.packOrigin = L10n.tr("gtnhclienttweaks.migration.source.unknownPack");
                        r.descColor = 0xa8a8a8;
                        if (!useSidePanel && !s.note.isEmpty()) {
                            r.extra = L10n.tr("gtnhclienttweaks.migration.source.notePrefix", s.note);
                            r.extraColor = 0xe6c87a;
                        }
                        r.detailCard = sourceDetail(s, newerMod, r.packOrigin, directory);
                        rows.add(r);
                    }
                } else {
                    boolean anyTwoLine = false;
                    int pathW = Math.max(80, innerW - 20);
                    for (DiscoveredSource s : sources) {
                        String instLabel = SourceInfo.formatPackOrigin(s.modpackVersion, s.displayName);
                        if (instLabel.isEmpty()) instLabel = s.displayName;
                        List<String> wrapped = UiChrome.wrapPath(field_146289_q, s.subtitle, pathW);
                        String line1 = wrapped.isEmpty() ? s.subtitle : wrapped.get(0);
                        String line2 = "";
                        if (wrapped.size() == 2) {
                            line2 = wrapped.get(1);
                        } else if (wrapped.size() > 2) {
                            StringBuilder rest = new StringBuilder();
                            for (int wi = 1; wi < wrapped.size(); wi++) rest.append(wrapped.get(wi));
                            line2 = UiChrome.ellipsis(field_146289_q, rest.toString(), pathW);
                        }
                        if (!line2.isEmpty()) anyTwoLine = true;
                        final String scanLabel = instLabel;
                        Row r = new Row(instLabel, line1, UiChrome.TEXT_PRIMARY, () -> scan(s.path, scanLabel), "", null);
                        r.inspectKey = s.path.toString();
                        r.framed = true;
                        r.descColor = 0x8c8c8c;
                        r.detail = line2;
                        r.detailColor = 0x8c8c8c;
                        if (task == Task.INSTANCE && confirmedThisRun.contains(s.path.toAbsolutePath().normalize())) {
                            r.rightMeta = L10n.tr("gtnhclienttweaks.migration.source.diskScanHit");
                            r.rightMetaColor = 0x9cc56b;
                        }
                        r.detailCard = instanceDetail(s);
                        rows.add(r);
                    }
                    if (!sources.isEmpty()) rowH = anyTwoLine ? 48 : 36;
                }
                if (rows.isEmpty()) info(L10n.tr("gtnhclienttweaks.migration.source.noneTitle"),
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
                    diskFooterLines = wrapDiskNotes(actionRight - left);
                    listEnd -= 24 + 10 * (diskSearch ? 1 : diskFooterLines.size());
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
                modRows.select(rows, exporting(), this::refresh);
                selectionTree.render(items, rows, exporting(), this::refresh,
                    index -> offset = Math.max(offset, index + 2 - capacity),
                    it -> { detail = it; savedOffset = offset; go(Page.WARNING); });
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
                    int rightPad = right - 8;
                    button(31, rightPad - PICK_WIDTH, cardTop + 7, PICK_WIDTH,
                        L10n.tr(destination == null ? "gtnhclienttweaks.migration.btn.chooseLoc"
                            : "gtnhclienttweaks.migration.btn.changeLoc"), !busy);
                    if (destination != null) {
                        if (!exportNameEdited) {
                            exportName = MigrationEngine.stripZipSuffix(destination.getFileName().toString());
                        }
                        String nameErr = validateExportDestinationName(exportName, destination.getParent(), destinationFromDialog);
                        exportNameError = nameErr == null ? "" : nameErr;
                        String nameLabel = L10n.tr("gtnhclienttweaks.migration.review.nameLabel");
                        String locLabel = L10n.tr("gtnhclienttweaks.migration.review.locLabel");
                        String noteLabel = L10n.tr("gtnhclienttweaks.migration.review.noteLabel");
                        int labelW = Math.max(Math.max(field_146289_q.func_78256_a(nameLabel),
                            field_146289_q.func_78256_a(locLabel)),
                            field_146289_q.func_78256_a(noteLabel)) + 8;
                        int fieldX = left + 10 + labelW;
                        int zipReserved = field_146289_q.func_78256_a(".zip") + 13;
                        nameFieldX = fieldX;
                        nameFieldW = Math.max(40, (rightPad - PICK_WIDTH - zipReserved) - fieldX);
                        nameField = new GuiTextField(field_146289_q, nameFieldX, cardTop + 9, nameFieldW, 16);
                        nameField.func_146203_f(MigrationEngine.MAX_EXPORT_NAME_LENGTH);
                        nameField.func_146180_a(exportName);

                        String dirStr = destination.getParent() != null
                            ? destination.getParent().toString() : destination.toString();
                        int dirW = Math.max(40, rightPad - fieldX);
                        List<String> wrappedDir = UiChrome.wrapPath(field_146289_q, dirStr, dirW);
                        if (wrappedDir.isEmpty()) wrappedDir = Collections.singletonList(dirStr);
                        if (wrappedDir.size() > 3) {
                            List<String> capped = new ArrayList<>(3);
                            capped.add(wrappedDir.get(0));
                            capped.add(wrappedDir.get(1));
                            StringBuilder rest = new StringBuilder();
                            for (int i = 2; i < wrappedDir.size(); i++) rest.append(wrappedDir.get(i));
                            capped.add(UiChrome.ellipsis(field_146289_q, rest.toString(), dirW));
                            wrappedDir = capped;
                        }
                        exportDirLines = wrappedDir;
                        int extraLocH = Math.max(0, exportDirLines.size() - 1) * 11;
                        exportCardHeight = EXPORT_CARD_HEIGHT + extraLocH;
                        listY = cardTop + exportCardHeight + 6;

                        noteFieldX = fieldX;
                        noteFieldW = Math.max(40, rightPad - fieldX);
                        noteField = new GuiTextField(field_146289_q, noteFieldX, cardTop + 47 + extraLocH, noteFieldW, 16);
                        noteField.func_146203_f(SourceInfo.MAX_NOTE_LENGTH);
                        noteField.func_146180_a(exportNote);
                    } else {
                        exportNameError = "";
                        listY = cardTop + CARD_HEIGHT + 6;
                    }
                    if (editPath) {
                        textField(left, panelBottom - 73, innerW);
                        listEnd = panelBottom - 76;
                    }
                } else {
                    boolean newerMod = SourceInfo.isNewerModVersion(sourceModVersion, BuildVersion.VALUE);
                    String originLabel = selectSourceLabel();
                    importReviewCard = new UiChrome.DetailCard("", UiChrome.TEXT_PRIMARY);
                    importReviewCard.accentBorder = newerMod ? 0xffb8862b : 0xff465a6a;
                    if (newerMod) {
                        importReviewCard.addSpaced(L10n.tr("gtnhclienttweaks.migration.review.newerModTitle"),
                            L10n.tr("gtnhclienttweaks.migration.review.newerModDesc",
                                sourceModVersion, BuildVersion.VALUE), UiChrome.ACCENT_GOLD, false, 0);
                        importReviewCard.divide();
                    }
                    String sourceHeader = L10n.tr("gtnhclienttweaks.migration.review.fromToTitle", originLabel);
                    if (task == Task.ZIP) {
                        StringBuilder sb = new StringBuilder(sourceHeader);
                        if (sourceFileSize > 0L) sb.append(" | ").append(size(sourceFileSize));
                        if (!sourceExportedAt.isEmpty()) {
                            String shortAt = sourceExportedAt.length() >= 16
                                ? sourceExportedAt.substring(0, 16) : sourceExportedAt;
                            sb.append(" | ").append(shortAt);
                        }
                        sourceHeader = sb.toString();
                    }
                    importReviewCard.addSpaced("", sourceHeader, UiChrome.TEXT_PRIMARY, false, 0);
                    String sourcePathText = source != null ? source.toString() : sourceFileName;
                    if (!sourcePathText.isEmpty()) {
                        importReviewCard.addSpaced("", sourcePathText, 0x9a9a9a, true, 1);
                    }
                    if (!sourceNote.isEmpty()) {
                        importReviewCard.addSpaced("",
                            L10n.tr("gtnhclienttweaks.migration.source.notePrefix", sourceNote),
                            0xe6c87a, false, 2);
                    }
                    importReviewCard.divide();
                    importReviewCard.addSpaced("",
                        L10n.tr("gtnhclienttweaks.migration.review.fromToDesc", currentClientLabel()),
                        0x7ec8e3, false, 0);
                    if (field_146297_k != null && field_146297_k.field_71412_D != null) {
                        importReviewCard.addSpaced("", gameDir().toString(), 0x9a9a9a, true, 1);
                    }
                    int minListSpace = (listEnd - cardTop >= 150) ? 62 : 34;
                    int maxReviewCardH = Math.max(56, listEnd - cardTop - minListSpace);
                    importCardHeight = Math.min(maxReviewCardH,
                        UiChrome.measureDetailCard(field_146289_q, importReviewCard, innerW));
                    listY = cardTop + importCardHeight + 6;
                }
                modRows.review(rows, exporting(), this::refresh);
                if (needsClosedSource()) {
                    row((sourceClosed ? "[✓] " : "[  ] ") + L10n.tr("gtnhclienttweaks.migration.world.closed"),
                        L10n.tr("gtnhclienttweaks.migration.world.closeHint"),
                        sourceClosed ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_GOLD,
                        () -> { sourceClosed = !sourceClosed; refresh(); }, "", null);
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
                if (!exporting() && count(records(items, Category.WORLD)) > 0)
                    pathRows(L10n.tr("gtnhclienttweaks.migration.world.copyTitle"),
                        L10n.tr("gtnhclienttweaks.migration.world.copyHint"));
                for (MigrationItem item : items) if (item.selected && item.risk() != null) {
                    pathRows(L10n.tr("gtnhclienttweaks.migration.review.riskItem", name(item)), item.risk());
                }
                for (Category cat : ONLINE) {
                    List<MigrationItem> records = records(items, cat);
                    if (records.isEmpty()) continue;
                    int number = count(records);
                    info(L10n.tr("gtnhclienttweaks.migration.review.groupCount", cat.tag(), number, records.size()),
                        number == 0 ? L10n.tr("gtnhclienttweaks.migration.review.skipped") : onlinePolicy(cat, exporting()));
                }
                for (Category cat : Category.values()) if (cat.extra()) {
                    List<MigrationItem> list = records(items, cat);
                    int selected = count(list);
                    if (selected > 0) info(
                        L10n.tr("gtnhclienttweaks.migration.review.groupCount", cat.tag(), selected, list.size()),
                        L10n.tr(exporting()
                            ? "gtnhclienttweaks.migration.review.extraExport"
                            : "gtnhclienttweaks.migration.review.extraImport"));
                }
                for (MigrationItem item : items) if (item.selected && item.risk() == null
                        && item.category != Category.WORLD && !online(item.category) && !item.category.extra()) {
                    pathRows(name(item), exporting() ? item.detailSummary : policy(item));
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
                        () -> { backup = p; go(Page.RESTORE); }, "", null);
                    r.inspectKey = p.toString();
                    r.framed = true;
                    r.frameBorder = info.interrupted ? 0xffb8862b : 0xff3e3e3e;
                    r.rightMeta = info.backupBytes > 0L ? opLabel + " | " + size(info.backupBytes) : opLabel;
                    r.rightMetaColor = info.interrupted ? 0xffd060 : 0x7ec8e3;
                    r.descColor = 0xb8b8b8;
                    r.detailCard = backupDetail(p, info);
                    rows.add(r);
                }
                if (rows.isEmpty()) info(L10n.tr("gtnhclienttweaks.migration.backups.emptyTitle"),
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
                if (exporting() && destination != null) {
                    String fileLine = destination.getFileName().toString()
                        + (doneExportBytes > 0L ? " (" + size(doneExportBytes) + ")" : "");
                    doneCard.add(L10n.tr("gtnhclienttweaks.migration.done.exportFile"), fileLine, UiChrome.TEXT_PRIMARY);
                    if (destination.getParent() != null) {
                        doneCard.addPath(L10n.tr("gtnhclienttweaks.migration.done.saveDir"),
                            destination.getParent().toString(), 0xb8b8b8);
                    }
                    String originTime = "";
                    if (!doneExportTime.isEmpty() && !doneExportOrigin.isEmpty()) {
                        originTime = doneExportTime + " | " + doneExportOrigin;
                    } else if (!doneExportTime.isEmpty()) {
                        originTime = doneExportTime;
                    } else {
                        originTime = doneExportOrigin;
                    }
                    if (!originTime.isEmpty()) {
                        doneCard.add(L10n.tr("gtnhclienttweaks.migration.done.originTime"), originTime, 0x7ec8e3);
                    }
                    if (!doneExportNote.isEmpty()) {
                        doneCard.add(L10n.tr("gtnhclienttweaks.migration.review.noteLabel"), doneExportNote, 0xe6c87a);
                    }
                    if (!doneExportSummary.isEmpty()) {
                        doneCard.add(L10n.tr("gtnhclienttweaks.migration.done.contents"), doneExportSummary, UiChrome.TEXT_SUB);
                    }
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

        detailTop = (page == Page.SELECT) ? panelTop + 46 : listY;
        detailBottom = listEnd;
        if (useSidePanel) {
            if (!inspectedKey.isEmpty()) {
                for (Row r : rows) {
                    if (r.detailCard != null && !r.detailCard.isEmpty() && inspectedKey.equals(r.inspectKey)) {
                        inspectedRow = r;
                        break;
                    }
                }
            }
            if (inspectedRow == null) {
                for (Row r : rows) {
                    if (r.detailCard != null && !r.detailCard.isEmpty()) {
                        inspectedRow = r;
                        inspectedKey = r.inspectKey;
                        break;
                    }
                }
            }
        }
        capacity = Math.max(1, (listEnd - listY) / rowH);
        offset = Math.min(Math.max(0, offset), Math.max(0, rows.size() - capacity));
        button(0, left, footerY, backWidth, backLabel, !busy);
        if (!next.isEmpty()) {
            boolean nextEnabled = !busy && (page != Page.SELECT || count(items) > 0)
                && (page != Page.DISKS || !selectedDisks.isEmpty());
            if (page == Page.REVIEW && exporting()) {
                nextEnabled = !busy && ((destination != null && exportNameError.isEmpty())
                    || (editPath && !input.trim().isEmpty()));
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
            !exporting() && modRows.needsConfirmation() && count(records(items, Category.WORLD)) > 0;
    }

    private boolean needsClosedSource() {
        return task == Task.INSTANCE && count(records(items, Category.WORLD)) > 0;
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
                go(Page.BACKUPS);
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
        diskSearch = false;
        activeDiskScan = null;
        activeDiskDirectories = null;
    }

    private void cancelBusy() {
        stopBusy(false);
    }

    @Override
    public void func_146281_b() {
        screenClosed = true;
        stoppedSaveFailed = null;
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
        InstanceDiscovery.LiveScan live = activeDiskScan;
        List<DiscoveredSource> accepted = live == null ? null : live.sealAndSnapshot();
        long checked = activeDiskDirectories == null ? 0L : activeDiskDirectories.get();
        activeJob.cancel();
        clearBusyState();
        if (live != null && closing) {
            InstanceDiscovery.rememberStopped(gameDir(), accepted, null);
        } else if (live != null) {
            appendDiskSources(accepted);
            InstanceDiscovery.LiveScan.Counts counts = live.counts();
            setDiskReport(counts, checked);
            diskReportNotes.add(0, L10n.tr("gtnhclienttweaks.migration.source.diskScanStopped"));
            java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean();
            stoppedSaveFailed = failed;
            InstanceDiscovery.rememberStopped(gameDir(), accepted, ok -> {
                if (!ok) failed.set(true);
            });
        }
        if (!closing) refresh();
    }

    private void drawBusyStatus(int x, int y, int width) {
        long now = System.currentTimeMillis();
        if (!busy || (!busyImmediate && now - busySinceMs < BUSY_STATUS_DELAY_MS)) return;
        // Reuse Back (Done on the home page) so the footer never shifts during a scan.
        if (cancelBusyBtn != null && !cancelBusyBtn.field_146124_l) {
            cancelBusyBtn.field_146126_j = L10n.tr(diskSearch
                ? "gtnhclienttweaks.migration.btn.stopDiskScan" : "gtnhclienttweaks.migration.btn.cancel");
            cancelBusyBtn.field_146124_l = true;
        }
        MigrationJob.Progress status = activeJob.progress();
        if (diskSearch) {
            int barWidth = status.total > 0 ? Math.min(48, width / 5) : 0;
            if (barWidth > 0) {
                int gaugeY = y - 10;
                UiChrome.drawProgressBar(x, gaugeY + 2, x + barWidth, gaugeY + 7, status.current, status.total);
                int remainingStart = x + 1 + (int) ((long) (barWidth - 2) * status.current / status.total);
                int remaining = x + barWidth - 1 - remainingStart;
                if (remaining > 0) {
                    int marker = Math.min(5, remaining);
                    int offset = (int) ((now / 60L) % (remaining - marker + 1));
                    func_73734_a(remainingStart + offset, gaugeY + 4,
                        remainingStart + offset + marker, gaugeY + 5, 0xffa6c86a);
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
        if (stoppedSaveFailed != null && stoppedSaveFailed.getAndSet(false)) {
            cacheNotice = L10n.tr("gtnhclienttweaks.migration.source.cacheSaveFailed");
            if (page == Page.SOURCE && !busy) refresh();
        }
        if (activeDiskScan != null && appendDiskSources(activeDiskScan.take(16))) refresh();
        Runnable done = activeJob == null ? null : activeJob.completion();
        if (done != null) {
            // An abrupt worker error can still leave confirmed rows waiting for their last UI tick.
            if (activeDiskScan != null) appendDiskSources(activeDiskScan.sealAndSnapshot());
            clearBusyState();
            done.run();
        }
    }

    private void start(Task action) {
        task = action;
        stoppedSaveFailed = null;
        if (action == Task.INSTANCE) confirmedThisRun.clear();
        discoveryLimited = false;
        resetDiskReport();
        cacheNotice = "";
        input = "";
        destination = null;
        destinationFromDialog = false;
        resultDir = null;
        editPath = false;
        exportName = "";
        exportNote = "";
        exportNameError = "";
        exportNameEdited = false;
        sourceNote = "";
        sourceModVersion = "";
        sourceOrigin = "";
        sourceFileName = "";
        sourceExportedAt = "";
        sourceFileSize = 0L;
        doneExportBytes = 0L;
        doneExportTime = "";
        doneExportOrigin = "";
        doneExportNote = "";
        doneExportSummary = "";
        importHadWarnings = false;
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
                sources.clear();
                sources.addAll(found);
                discoveryLimited = instances != null && instances.limited;
                if (instances != null && instances.cacheUnusable) {
                    cacheNotice = L10n.tr("gtnhclienttweaks.migration.source.cacheUnreadable");
                } else if (instances != null && instances.folderUnavailable) {
                    cacheNotice = L10n.tr("gtnhclienttweaks.migration.source.cacheDrivesUnavailable");
                }
                go(Page.SOURCE);
            };
        });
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
        final List<DiscoveredSource> knownSources = new ArrayList<>(sources);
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
            Path actual = DataSource.resolveSourcePath(path);
            if (!Files.exists(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notFound"));
            if (scanTask != Task.EXPORT && Files.isSameFile(game, actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.sameDir"));
            if (scanTask == Task.ZIP && !Files.isRegularFile(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notZip"));
            if (scanTask == Task.INSTANCE && !Files.isDirectory(actual)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.err.notDir"));
            try (DataSource src = DataSource.open(actual)) {
                String label = src.displayName();
                if (scanTask == Task.INSTANCE) {
                    for (DiscoveredSource known : knownSources) {
                        if (known.path.equals(actual)) {
                            label = known.displayName;
                            break;
                        }
                    }
                }
                final String selectedLabel = label;
                String noteText = src.sourceNote();
                String packModVer = src.sourceModVersion();
                String packOrigin = src instanceof DataSource.ZipDataSource
                    ? SourceInfo.formatPackOrigin(src.modpackVersion(), src.sourceInstance())
                    : SourceInfo.formatPackOrigin(SourceInfo.detectModpackVersion(actual, null), label);
                String exportedAtText = src.exportedAt();
                String fileNameText = actual.getFileName() != null ? actual.getFileName().toString() : "";
                long fileBytes = scanTask == Task.ZIP && Files.isRegularFile(actual) ? Files.size(actual) : 0L;
                List<MigrationItem> list = MigrationEngine.scanSource(src, game, uuid, listener);
                list.removeIf(it -> it.empty);
                ModCheck check = null;
                if (scanTask != Task.EXPORT) {
                    listener.onProgress(L10n.tr("gtnhclienttweaks.mods.scanning"));
                    check = ModCheck.compare(src, actual, game, targetVersion);
                }
                final ModCheck resultCheck = check;
                return () -> {
                    selectionTree.reset();
                    modRows.reset(resultCheck);
                    items = list;
                    source = actual;
                    sourceName = selectedLabel;
                    sourceOrigin = packOrigin;
                    sourceFileName = fileNameText;
                    sourceExportedAt = exportedAtText;
                    sourceFileSize = fileBytes;
                    sourceNote = noteText;
                    sourceModVersion = packModVer;
                    input = "";
                    destination = null;
                    destinationFromDialog = false;
                    editPath = false;
                    exportName = "";
                    exportNote = "";
                    exportNameError = "";
                    exportNameEdited = false;
                    doneExportBytes = 0L;
                    doneExportTime = "";
                    doneExportOrigin = "";
                    doneExportNote = "";
                    doneExportSummary = "";
                    importHadWarnings = false;
                    go(Page.SELECT);
                };
            }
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
        final boolean shareMods = modRows.include;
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
        if (exporting()) {
            if (editPath) {
                destination = enteredPath();
                destinationFromDialog = false;
            } else if (destination != null) {
                String nameErr = validateExportDestinationName(exportName, destination.getParent(), destinationFromDialog);
                if (nameErr != null) {
                    exportNameError = nameErr;
                    error = nameErr;
                    return;
                }
                String fileName = MigrationEngine.normalizeExportFileName(exportName);
                Path parentDir = destination.getParent();
                destination = parentDir != null
                    ? parentDir.resolve(fileName)
                    : Paths.get(fileName).toAbsolutePath().normalize();
            }
            if (destination == null) {
                error = L10n.tr("gtnhclienttweaks.migration.err.noDest");
                return;
            }
            if (!destination.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                error = L10n.tr("gtnhclienttweaks.migration.err.needZipExt");
                return;
            }
        }
        final String packVer = exporting() ? SourceInfo.detectModpackVersion(game, currentWindowTitle()) : "";
        final String noteText = exporting() ? SourceInfo.normalizeNote(exportNote) : "";
        String runTitle = L10n.tr(exporting()
            ? "gtnhclienttweaks.migration.worker.exporting"
            : "gtnhclienttweaks.migration.worker.importing");
        worker(runTitle, runTitle, false, true, listener -> {
            MigrationReport report;
            if (exporting()) {
                report = MigrationEngine.executeExport(game, items, destination, instance, packVer, noteText,
                    destinationFromDialog, listener, shareMods);
            } else {
                try (DataSource src = DataSource.open(source)) {
                    report = MigrationEngine.executeImport(src, items, game, uuid, listener);
                }
            }
            return () -> {
                String titleKey = exporting() ? "gtnhclienttweaks.migration.done.exportTitle"
                    : !report.warnings.isEmpty() ? "gtnhclienttweaks.migration.done.importWarnTitle"
                    : report.filesWritten == 0 ? "gtnhclienttweaks.migration.done.noChangeTitle"
                    : "gtnhclienttweaks.migration.done.importTitle";
                result = L10n.tr(titleKey, report.filesWritten);
                notes = new ArrayList<>();
                if (exporting()) {
                    resultDir = destination.getParent();
                    try {
                        doneExportBytes = Files.size(destination);
                    } catch (IOException ignored) {
                        doneExportBytes = 0L;
                    }
                    doneExportTime = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date());
                    doneExportOrigin = SourceInfo.formatPackOrigin(packVer, instance);
                    doneExportNote = noteText;
                    doneExportSummary = buildExportSummary(items);
                    importHadWarnings = false;
                } else {
                    resultDir = report.backupDir;
                    importHadWarnings = !report.warnings.isEmpty();
                    notes.add(report.toSummaryText());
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
                    savedOffset = offset;
                    sourceClosed = false;
                    modRows.world = count(records(items, Category.WORLD)) > 0;
                    modRows.accepted = false;
                    if (exporting() && destination == null && !editPath) {
                        destination = MigrationEngine.defaultExportPath(gameDir());
                        destinationFromDialog = false;
                        exportName = MigrationEngine.stripZipSuffix(destination.getFileName().toString());
                        exportNameError = "";
                        exportNameEdited = false;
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
            case 20:
                selectionTree.packOrderManualOff = false;
                for (MigrationItem it : items) it.choose(it.recommended());
                refresh();
                break;
            case 21:
                selectionTree.packOrderManualOff = false;
                for (MigrationItem it : items) it.choose(it.category.personal() || it.category == Category.NEI_GLOBAL);
                refresh();
                break;
            case 22:
                selectionTree.packOrderManualOff = false;
                for (MigrationItem it : items) it.choose(false);
                refresh();
                break;
            case 23:
                selectionTree.packOrderManualOff = false;
                for (MigrationItem it : items) it.choose(true);
                refresh();
                break;
            case 31: pickExportDestination(); break;
            case 32: field_146297_k.func_71400_g(); break;
            case 33: go(Page.HOME); break;
            case 30:
                Path dir = page == Page.BACKUPS ? ClientTweaksPaths.backups(gameDir()) : resultDir;
                if (!DesktopActions.openDirectory(dir)) error = dir.toString();
                break;
        }
    }

    private int rowLeft(Row row) { return left + 16 * row.depth; }

    private void renderNarrowTooltip(Row row, int mx, int my) {
        Row eligible = (row != null && !row.sideOnlyDetail
            && row.detailCard != null && !row.detailCard.isEmpty()) ? row : null;
        if (eligible != hovered) {
            hovered = eligible;
            if (hovered != null) hovered.detailCard.scrollY = 0;
            hoverStart = System.nanoTime();
        }
        if (hovered == null || System.nanoTime() - hoverStart < 300000000L) return;
        UiChrome.drawDetailTooltip(field_146289_q, hovered.detailCard, mx, my, field_146294_l, field_146295_m);
    }

    private int listRight() { return right; }

    private int actionWidth(Row r) {
        return r.action.isEmpty() ? 10 : Math.max(22, field_146289_q.func_78256_a(r.action) + 14);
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

    private boolean canBrowseRows() { return !busy || diskSearch; }

    private void wheel(int delta) {
        if (!canBrowseRows() || delta == 0) return;
        if (useSidePanel && overDetail) {
            if (inspectedRow != null) inspectedRow.detailCard.scroll(delta);
            return;
        }
        if (!useSidePanel && hovered != null && System.nanoTime() - hoverStart >= 300000000L
                && hovered.detailCard.scroll(delta)) return;
        if (rows.size() > capacity) scroll(offset - Integer.signum(delta));
    }

    private void scroll(int position) {
        offset = Math.max(0, Math.min(rows.size() - capacity, position));
    }

    private int listBottomGap() { return !rows.isEmpty() && rows.get(0).framed ? 5 : 2; }
    private int track() { return capacity * rowH - listBottomGap(); }
    private int thumb() { return Math.max(12, Math.min(track(), track() * capacity / rows.size())); }

    private void drag(int y) {
        int span = Math.max(1, track() - thumb());
        scroll(Math.round((y - listY - thumb() / 2.0f) * (rows.size() - capacity) / span));
    }

    boolean hasMoreAtLevel(int index, int level) {
        for (int j = index + 1; j < rows.size(); j++) {
            int d = rows.get(j).depth;
            if (d <= level) return false;
            if (d == level + 1) return true;
        }
        return false;
    }

    protected void func_146273_a(int x, int y, int button, long held) {
        if (draggingDetail && button == 0 && inspectedRow != null) inspectedRow.detailCard.drag(y);
        else if (dragging && button == 0) drag(y);
        else super.func_146273_a(x, y, button, held);
    }

    protected void func_146286_b(int x, int y, int button) {
        draggingDetail = false;
        dragging = false;
        super.func_146286_b(x, y, button);
    }

    protected void func_73864_a(int x, int y, int button) {
        if (canBrowseRows() && button == 0 && useSidePanel && inspectedRow != null
                && x >= detailRight - 10 && x < detailRight && y >= detailTop + 22 && y < detailBottom
                && inspectedRow.detailCard.maxScroll > 0) {
            draggingDetail = true;
            inspectedRow.detailCard.drag(y);
            return;
        }
        // Scrollbar, wheel and hover are read-only even while the source list is growing.
        if (canBrowseRows() && button == 0 && rows.size() > capacity && track() > 8
                && x >= right + 2 && x <= right + 12
                && y >= listY && y < listY + track()) {
            dragging = true;
            drag(y);
            return;
        }
        if (busy) {
            if (busyCancellable) super.func_73864_a(x, y, button); // onButton allows only the existing Stop/Cancel control.
            return;
        }
        if (field != null) field.func_146192_a(x, y, button);
        if (nameField != null) nameField.func_146192_a(x, y, button);
        if (noteField != null) noteField.func_146192_a(x, y, button);
        if (button == 0 && page == Page.REVIEW && exporting() && destination == null && !editPath
                && x >= left && x < right - 8 - PICK_WIDTH && y >= cardTop && y < cardTop + CARD_HEIGHT) {
            pickExportDestination();
            return;
        }
        int end = listRight();
        if (button == 0 && x >= left && x < end && y >= listY && y < listY + capacity * rowH) {
            int index = offset + (y - listY) / rowH;
            if (index < rows.size()) {
                Row r = rows.get(index);
                if (r.framed && y >= listY + (index - offset) * rowH + rowH - 5) return;
                if (x < rowLeft(r)) return;
                if (r.detailCard != null && !r.detailCard.isEmpty()) {
                    inspectedRow = r;
                    inspectedKey = r.inspectKey;
                }
                if (r.more != null && x >= rowLeft(r) + 12 + field_146289_q.func_78256_a("[✓] ")) r.more.run();
                else if (r.click != null) r.click.run();
                return;
            }
        }
        super.func_73864_a(x, y, button);
    }

    protected void func_73869_a(char key, int code) {
        if (busy) {
            if (code == 1 && busyCancellable) cancelBusy(); // Existing keyboard equivalent of Stop.
            else if (diskSearch) scrollKey(code);
            return;
        }
        if (code == 1) { back(); return; }
        if (code == 15 && nameField != null && noteField != null
                && (nameField.func_146206_l() || noteField.func_146206_l())) {
            boolean toNote = nameField.func_146206_l();
            nameField.func_146195_b(!toNote);
            noteField.func_146195_b(toNote);
            return;
        }
        if (nameField != null && nameField.func_146206_l()) {
            nameField.func_146201_a(key, code);
            onExportNameChanged(nameField.func_146179_b());
            return;
        }
        if (noteField != null && noteField.func_146206_l()) {
            noteField.func_146201_a(key, code);
            exportNote = noteField.func_146179_b();
            return;
        }
        if (field != null && field.func_146206_l()) {
            field.func_146201_a(key, code);
            input = field.func_146179_b();
            if (loadBtn != null) loadBtn.field_146124_l = !busy && !input.trim().isEmpty();
            if (page == Page.REVIEW && exporting() && editPath && confirmBtn != null) {
                confirmBtn.field_146124_l = !busy && !input.trim().isEmpty();
            }
            if (page == Page.SOURCE && (code == 28 || code == 156)) {
                Path path = enteredPath();
                if (path != null) scan(path);
            }
            return;
        }
        scrollKey(code);
    }

    private void scrollKey(int code) {
        if (rows.size() <= capacity) return;
        if (code == 200) scroll(offset - 1);
        else if (code == 208) scroll(offset + 1);
        else if (code == 201) scroll(offset - capacity);
        else if (code == 209) scroll(offset + capacity);
    }

    private String validateExportDestinationName(String rawName, Path parentDir, boolean allowOverwrite) {
        String err = MigrationEngine.exportFileNameError(rawName);
        if (err != null) return err;
        if (!allowOverwrite && parentDir != null) {
            Path candidate = parentDir.resolve(MigrationEngine.normalizeExportFileName(rawName));
            if (Files.exists(candidate)) {
                return L10n.tr("gtnhclienttweaks.migration.exportExists");
            }
        }
        return null;
    }

    private void onExportNameChanged(String value) {
        exportName = value == null ? "" : value;
        exportNameEdited = true;
        destinationFromDialog = false;
        error = "";
        Path parentDir = destination != null ? destination.getParent() : null;
        String err = validateExportDestinationName(exportName, parentDir, false);
        exportNameError = err == null ? "" : err;
        if (err == null && destination != null) {
            String fileName = MigrationEngine.normalizeExportFileName(exportName);
            destination = parentDir != null
                ? parentDir.resolve(fileName)
                : Paths.get(fileName).toAbsolutePath().normalize();
        }
        if (confirmBtn != null && page == Page.REVIEW && exporting() && !editPath) {
            confirmBtn.field_146124_l = !busy && destination != null && exportNameError.isEmpty();
        }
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
        capacity = 1;
        offset = 0;
        return compactTop + cardsBlockH + 12;
    }

    private void drawCardFrame(int x1, int y1, int x2, int y2, int borderColor, int bgColor) {
        UiChrome.drawFrame(x1, y1, x2, y2, borderColor, bgColor);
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
            boolean chosen = destination != null;
            int cardH = chosen ? exportCardHeight : CARD_HEIGHT;
            int borderColor = !chosen ? 0xffaa8833 : exportNameError.isEmpty() ? 0xff4f9a4f : 0xffcc4444;
            drawCardFrame(left, cardTop, right, cardTop + cardH, borderColor, 0x94000000);
            if (chosen) {
                String nameLabel = L10n.tr("gtnhclienttweaks.migration.review.nameLabel");
                String locLabel = L10n.tr("gtnhclienttweaks.migration.review.locLabel");
                String noteLabel = L10n.tr("gtnhclienttweaks.migration.review.noteLabel");
                UiChrome.drawTrimmed(field_146289_q, nameLabel, left + 10, cardTop + 13, nameFieldX - left - 14, UiChrome.TEXT_SUB);
                if (nameField != null) nameField.func_146194_f();
                UiChrome.drawTrimmed(field_146289_q, ".zip", nameFieldX + nameFieldW + 5, cardTop + 13,
                    right - 8 - PICK_WIDTH - (nameFieldX + nameFieldW + 5),
                    exportNameError.isEmpty() ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_RED);

                int dirW = Math.max(40, (right - 8) - nameFieldX);
                UiChrome.drawTrimmed(field_146289_q, locLabel, left + 10, cardTop + 32, nameFieldX - left - 14, UiChrome.TEXT_MUTED);
                for (int i = 0; i < exportDirLines.size(); i++) {
                    UiChrome.drawTrimmed(field_146289_q, exportDirLines.get(i),
                        nameFieldX, cardTop + 32 + i * 11, dirW, UiChrome.TEXT_SUB);
                }

                int noteLabelY = cardTop + 51 + Math.max(0, exportDirLines.size() - 1) * 11;
                UiChrome.drawTrimmed(field_146289_q, noteLabel, left + 10, noteLabelY, noteFieldX - left - 14, UiChrome.TEXT_SUB);
                if (noteField != null) {
                    noteField.func_146194_f();
                    if (exportNote.isEmpty() && !noteField.func_146206_l()) {
                        UiChrome.drawTrimmed(field_146289_q,
                            L10n.tr("gtnhclienttweaks.migration.review.notePlaceholder"),
                            noteFieldX + 4, noteLabelY, noteFieldW - 8, 0x6e6e6e);
                    }
                }
            } else {
                int textX = left + 10;
                int textW = (right - 8 - PICK_WIDTH) - textX - 8;
                UiChrome.drawTrimmed(field_146289_q, L10n.tr("gtnhclienttweaks.migration.review.destEmpty"),
                    textX, cardTop + 7, textW, UiChrome.ACCENT_GOLD);
                UiChrome.drawTrimmed(field_146289_q,
                    L10n.tr(editPath
                        ? "gtnhclienttweaks.migration.review.destEditHint"
                        : "gtnhclienttweaks.migration.review.destPickHint"),
                    textX, cardTop + 21, textW, UiChrome.TEXT_SUB);
            }
        }

        int end = listRight();
        Row hoveredRow = null;
        for (int i = 0; i < capacity && i + offset < rows.size(); i++) {
            Row row = rows.get(i + offset);
            int y = listY + i * rowH;
            int startX = rowLeft(row);
            int cardBottom = row.framed ? y + rowH - 5 : y + rowH - 2;
            if (canBrowseRows() && mx >= startX && mx < end && my >= y && my < cardBottom) {
                hoveredRow = row;
                break;
            }
        }
        overDetail = mx >= detailLeft && mx < detailRight && my >= detailTop && my < detailBottom;
        if (!draggingDetail && hoveredRow != null && hoveredRow.detailCard != null && !hoveredRow.detailCard.isEmpty()) {
            if (inspectedRow != hoveredRow) hoveredRow.detailCard.scrollY = 0;
            inspectedRow = hoveredRow;
            inspectedKey = hoveredRow.inspectKey;
        }
        for (int i = 0; i < capacity && i + offset < rows.size(); i++) {
            int idx = i + offset;
            Row row = rows.get(idx);
            int y = listY + i * rowH;
            int startX = rowLeft(row);
            int cardBottom = row.framed ? y + rowH - 5 : y + rowH - 2;
            if (row.depth > 0) {
                int lineTop = i == 0 ? y : y - 2;
                int midY = y + (cardBottom - y) / 2;
                for (int level = 0; level < row.depth; level++) {
                    int lx = left + level * 16 + 7;
                    boolean more = hasMoreAtLevel(idx, level);
                    if (level < row.depth - 1) {
                        if (more) func_73734_a(lx, lineTop, lx + 1, cardBottom, 0xff808080);
                    } else {
                        int lineBottom = more ? cardBottom : midY + 1;
                        func_73734_a(lx, lineTop, lx + 1, lineBottom, 0xff808080);
                    }
                }
                func_73734_a(startX - 9, midY, startX, midY + 1, 0xff808080);
            }
            boolean overRow = (row == hoveredRow);
            boolean hover = overRow && row.click != null;
            boolean disabled = row.click == null && row.more == null && !row.action.isEmpty();
            boolean isInspected = useSidePanel && row == inspectedRow;
            boolean isActive = useSidePanel ? (isInspected || (hover && row.detailCard == null)) : hover;
            boolean warnFrame = row.framed && row.frameBorder == 0xffb8862b;
            boolean bluePreview = useSidePanel || diskSearch;
            if (row.framed) {
                int borderColor = isActive
                    ? (warnFrame ? 0xffe0a840 : bluePreview ? 0xff6fa8c8 : 0xff909090)
                    : row.frameBorder;
                int fillColor = isActive
                    ? (bluePreview ? 0xcc1a2530 : 0xcc222222)
                    : 0x84000000;
                drawCardFrame(startX, y, end, cardBottom, borderColor, fillColor);
            } else {
                if (isActive) {
                    func_73734_a(startX, y, end, cardBottom, useSidePanel ? 0xff6fa8c8 : 0xff808080);
                }
                int inset = isActive ? 1 : 0;
                int fillColor = disabled ? 0x44000000
                    : isActive ? (useSidePanel ? 0xcc1a2530 : 0xcc222222)
                    : UiChrome.CARD_BG;
                func_73734_a(startX + inset, y + inset, end - inset, cardBottom - inset, fillColor);
            }

            int aw = actionWidth(row);
            int padX = row.framed || page == Page.REVIEW ? 10 : 8;
            int tw = end - startX - (row.framed ? 20 : 10 + aw);
            boolean multiLine = !row.detail.isEmpty() || !row.extra.isEmpty();
            int pitch = row.framed ? 12 : 11;
            int ty;
            if (row.framed) {
                if (multiLine) {
                    ty = (!row.extra.isEmpty() || !row.detail.isEmpty()) ? y + 4
                        : rowH >= 42 ? y + 7 : y + 5;
                } else {
                    ty = rowH >= 42 ? y + 7 : Math.max(y + 4, y + (rowH - 5 - 21) / 2);
                }
            } else {
                ty = multiLine ? y + 4 : y + (rowH - 20) / 2;
            }
            int titleWidth = tw;
            if (!row.rightMeta.isEmpty()) {
                int metaW = field_146289_q.func_78256_a(row.rightMeta);
                if (tw - metaW - 10 >= Math.min(120, field_146289_q.func_78256_a(row.name))) {
                    titleWidth -= metaW + 10;
                    UiChrome.drawTrimmed(field_146289_q, row.rightMeta, end - padX - metaW, ty, metaW, row.rightMetaColor);
                }
            }
            String description = row.description;
            if (!row.packOrigin.isEmpty()) {
                UiChrome.drawPackTitle(field_146289_q, row.name, row.packOrigin, startX + padX, ty, titleWidth);
                description = UiChrome.shortenPath(field_146289_q, description, tw);
            } else {
                String shownName = row.framed ? UiChrome.shortenFileName(field_146289_q, row.name, titleWidth) : row.name;
                UiChrome.drawTrimmed(field_146289_q, shownName, startX + padX, ty, titleWidth, row.color);
            }
            UiChrome.drawTrimmed(field_146289_q, description, startX + padX, ty + pitch, tw,
                disabled ? UiChrome.TEXT_MUTED : row.descColor);
            if (multiLine) {
                int nextY = ty + pitch * 2;
                if (!row.detail.isEmpty()) {
                    UiChrome.drawTrimmed(field_146289_q, row.detail, startX + padX, nextY, tw, row.detailColor);
                    nextY += pitch;
                }
                if (!row.extra.isEmpty()) {
                    String shownExtra = row.framed ? UiChrome.ellipsis(field_146289_q, row.extra, tw) : row.extra;
                    UiChrome.drawTrimmed(field_146289_q, shownExtra, startX + padX, nextY, tw, row.extraColor);
                }
            }

            if (!row.action.isEmpty()) {
                boolean expandHover = row.more != null && hover
                    && mx >= startX + 12 + field_146289_q.func_78256_a("[✓] ");
                int actionColor = disabled ? UiChrome.TEXT_MUTED
                    : "\u25bc".equals(row.action) ? (expandHover ? 0xffffff : UiChrome.ACCENT_GOLD)
                    : (expandHover ? UiChrome.ACCENT_GOLD : 0xb8b8b8);
                int actionW = field_146289_q.func_78256_a(row.action);
                UiChrome.drawTrimmed(field_146289_q, row.action, end - actionW - 9,
                    y + (cardBottom - y - 8) / 2, aw - 6, actionColor);
            }
        }

        if (useSidePanel) {
            UiChrome.drawDetailPanel(field_146289_q,
                inspectedRow != null ? inspectedRow.detailCard : null,
                detailLeft, detailTop, detailRight, detailBottom,
                L10n.tr("gtnhclienttweaks.migration.detail.title"),
                L10n.tr("gtnhclienttweaks.migration.detail.emptyHint"));
        }

        if (rows.size() > capacity && track() > 8) {
            int sx = right + 4;
            int sh = track();
            int th = thumb();
            int tyBar = listY + offset * (sh - th) / (rows.size() - capacity);
            boolean barHover = canBrowseRows() && mx >= right + 2 && mx <= right + 12
                && my >= listY && my < listY + sh;
            func_73734_a(sx, listY, sx + 6, listY + sh, 0x66000000);
            int thumbColor = dragging ? 0xffffffff : barHover ? 0xffd8d8d8 : 0xff9a9a9a;
            func_73734_a(sx + 1, tyBar, sx + 5, tyBar + th, thumbColor);
        }
        if (field != null) {
            field.func_146194_f();
            if (input.isEmpty() && !field.func_146206_l()) {
                String ph = "";
                if (page == Page.SOURCE) {
                    ph = L10n.tr(task == Task.ZIP
                        ? "gtnhclienttweaks.migration.source.zipPlaceholder"
                        : "gtnhclienttweaks.migration.source.dirPlaceholder");
                } else if (page == Page.REVIEW && exporting() && editPath) {
                    ph = L10n.tr("gtnhclienttweaks.migration.review.pathPlaceholder");
                }
                if (!ph.isEmpty()) {
                    int phW = Math.max(12, fieldW - 8);
                    UiChrome.drawTrimmed(field_146289_q, UiChrome.ellipsis(field_146289_q, ph, phW),
                        fieldX + 4, fieldY + 4, phW, 0x6e6e6e);
                }
            }
        }

        int statusRight = useSidePanel ? detailRight : right;
        boolean oldClientSources = page == Page.SOURCE && task == Task.INSTANCE;
        int statusY = panelBottom - (oldClientSources ? 73 : 49);
        if (busy) {
            drawBusyStatus(left, statusY, right - left);
        } else {
            String status = oldClientSources ? diskSearchNotice : "";
            if (page == Page.SELECT || page == Page.REVIEW) {
                long bytes = selectedBytes(items, true);
                status = L10n.tr("gtnhclienttweaks.migration.status.selected", count(items), size(bytes));
            }
            String range = rows.size() > capacity ? (offset + 1) + "-" + (offset + capacity) + " / " + rows.size() : "";
            if (!range.isEmpty() && (!oldClientSources || status.isEmpty())) {
                status = status.isEmpty() ? range : status + "    " + range;
            }
            boolean showNameErr = error.isEmpty() && page == Page.REVIEW && exporting() && !editPath
                && destination != null && !exportNameError.isEmpty();
            boolean onlyRange = error.isEmpty() && !showNameErr && !range.isEmpty() && status.equals(range);
            if (!error.isEmpty()) status = error;
            else if (showNameErr) status = exportNameError;

            int statusColor = (!error.isEmpty() || showNameErr) ? UiChrome.ACCENT_RED
                : onlyRange ? UiChrome.TEXT_MUTED : oldClientSources && diskSearchHasResults
                ? UiChrome.TEXT_PRIMARY : UiChrome.ACCENT_GOLD;
            List<String> notes = oldClientSources && error.isEmpty() ? diskFooterLines : Collections.emptyList();
            int primaryY = statusY - notes.size() * 10;
            UiChrome.drawTrimmed(field_146289_q, status, left, primaryY, statusRight - left, statusColor);
            for (int i = 0; i < notes.size(); i++) {
                UiChrome.drawTrimmed(field_146289_q, notes.get(i), left, primaryY + (i + 1) * 10,
                    statusRight - left, UiChrome.TEXT_MUTED);
            }
        }
        super.func_73863_a(mx, my, dt);
        if (!useSidePanel && canBrowseRows()) {
            renderNarrowTooltip(hoveredRow, mx, my);
        }
    }

    private void pickExportDestination() {
        String suggested = MigrationEngine.exportFileNameError(exportName) == null
            ? MigrationEngine.normalizeExportFileName(exportName)
            : MigrationEngine.defaultExportFileName(gameDir());
        Path initialDir = destination != null ? destination.getParent() : null;
        worker(L10n.tr("gtnhclienttweaks.migration.worker.pickingSave"), listener -> {
            try {
                Path chosen = DesktopActions.chooseSaveZip(suggested, initialDir);
                return () -> {
                    if (chosen != null) {
                        destination = chosen;
                        input = chosen.toString();
                        exportName = MigrationEngine.stripZipSuffix(chosen.getFileName().toString());
                        exportNameError = "";
                        exportNameEdited = false;
                        destinationFromDialog = true;
                        editPath = false;
                        error = "";
                    }
                    refresh();
                };
            } catch (UnsupportedOperationException ex) {
                return () -> {
                    input = destination == null ? "" : destination.toString();
                    destination = null;
                    destinationFromDialog = false;
                    editPath = true;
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
        diskSourceOffset = offset;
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
        confirmedThisRun.clear();
        List<Path> initialPaths = new ArrayList<>();
        for (DiscoveredSource item : sources) initialPaths.add(item.path.toAbsolutePath().normalize());
        InstanceDiscovery.LiveScan live = new InstanceDiscovery.LiveScan(initialPaths);
        stoppedSaveFailed = null;
        activeDiskScan = live;
        diskSearch = true;
        resetDiskReport();
        java.util.concurrent.atomic.AtomicLong lastChecked = new java.util.concurrent.atomic.AtomicLong();
        activeDiskDirectories = lastChecked;
        worker(status, status, true, false, listener -> {
            InstanceDiscovery.Result result = InstanceDiscovery.scanSelectedDisks(game, selected, progress -> {
                lastChecked.set(progress.checkedDirectories);
                String key = "gtnhclienttweaks.migration.worker.";
                String message;
                switch (progress.phase) {
                    case WALK:
                        String label = progress.currentDisk == null ? "" : progress.currentDisk.getRoot().toString();
                        InstanceDiscovery.LiveScan.Counts counts = live.counts();
                        message = L10n.tr(key + "diskScanLive", label, progress.checkedDirectories,
                            counts.confirmed, counts.added);
                        break;
                    case BORROW:
                        message = L10n.tr(key + "diskScanBorrow");
                        break;
                    case SAVE:
                        message = L10n.tr(key + "diskScanSave");
                        break;
                    default:
                        message = L10n.tr(key + "diskScanRecheck");
                }
                if (progress.phase == InstanceDiscovery.ScanPhase.RECHECK) listener.onProgress(message);
                else listener.onProgress(message, progress.completedDisks, progress.totalDisks);
            }, live);
            return () -> {
                appendDiskSources(live.sealAndSnapshot());
                appendDiskSources(result.sources);
                InstanceDiscovery.LiveScan.Counts counts = live.counts();
                discoveryLimited = false;
                String key = "gtnhclienttweaks.migration.source.";
                cacheNotice = result.cacheUnusable ? L10n.tr(key + "cacheUnreadable")
                    : result.saveFailed ? L10n.tr(key + "cacheSaveFailed") : "";
                setDiskReport(counts, result.checkedDirectories);
                if (result.unavailableDisks > 0) diskReportNotes.add(L10n.tr(key + "diskScanMissing", result.unavailableDisks));
                if (result.excluded > 0 || result.links > 0 || result.unreadable > 0) {
                    diskReportNotes.add(L10n.tr(key + "diskScanSkips", result.excluded, result.links, result.unreadable));
                }
                go(Page.SOURCE, offset);
            };
        });
    }

    private void resetDiskReport() {
        diskSearchNotice = "";
        diskSearchHasResults = false;
        diskReportNotes.clear();
        diskFooterLines = Collections.emptyList();
    }

    private void setDiskReport(InstanceDiscovery.LiveScan.Counts counts, long checked) {
        resetDiskReport();
        String key = "gtnhclienttweaks.migration.source.";
        diskSearchHasResults = counts.confirmed > 0;
        diskSearchNotice = diskSearchHasResults
            ? L10n.tr(key + "diskScanSummary", counts.confirmed, counts.added) : L10n.tr(key + "diskScanEmpty");
        String formatted = java.text.NumberFormat.getIntegerInstance(Locale.ROOT).format(checked);
        diskReportNotes.add(L10n.tr(key + "diskScanChecked", formatted));
    }

    private List<String> wrapDiskNotes(int width) {
        List<String> lines = new ArrayList<>();
        for (String note : diskReportNotes) {
            for (String line : UiChrome.wrapText(field_146289_q, note, width)) {
                // Some resource fonts cannot find a word boundary in a long localized label.
                if (field_146289_q.func_78256_a(line) > width) lines.addAll(UiChrome.wrapPath(field_146289_q, line, width));
                else lines.add(line);
            }
        }
        return lines;
    }

    private boolean appendDiskSources(List<DiscoveredSource> accepted) {
        if (accepted.isEmpty()) return false;
        Set<Path> listed = new HashSet<>();
        for (DiscoveredSource source : sources) {
            listed.add(source.path.toAbsolutePath().normalize());
        }
        boolean changed = false;
        for (DiscoveredSource source : accepted) {
            Path path = source.path.toAbsolutePath().normalize();
            if (confirmedThisRun.add(path)) changed = true;
            if (listed.add(path)) {
                sources.add(source);
                changed = true;
            }
        }
        return changed;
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
