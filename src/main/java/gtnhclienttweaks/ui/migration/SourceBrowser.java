package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.MigrationProgress;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.InvalidPathException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Source page state. Only the UI thread changes the list and its report. */
final class SourceBrowser {
    interface Commands {
        void choose(Path path, String label);
        void browse();
        void refreshSources();
        void pickDisks();
        void redraw();
        void error(String message);
    }

    private final Commands commands;
    private String input = "";
    private GuiTextField field;
    private GuiButton loadButton;
    private int fieldX, fieldY, fieldW;
    private List<String> footerLines = Collections.emptyList();
    private int sourceOffset, diskSourceOffset;
    private List<Path> diskOptions = Collections.emptyList();
    private final Set<Path> selectedDisks = new LinkedHashSet<>();

    SourceBrowser(Commands commands) { this.commands = commands; }

    void clearWidgets() {
        field = null;
        loadButton = null;
    }

    void setInput(String value) { input = value; }
    void rememberOffset(int offset) { sourceOffset = offset; }
    int sourceOffset() { return sourceOffset; }
    List<String> footerLines() { return footerLines; }

    void loadEntered() {
        String text = input.trim().replaceAll("^\"|\"$", "");
        if (text.isEmpty()) {
            commands.error(L10n.tr("gtnhclienttweaks.migration.err.emptyPath"));
            return;
        }
        try { commands.choose(Paths.get(text).toAbsolutePath().normalize(), ""); }
        catch (InvalidPathException invalid) { commands.error(L10n.tr("gtnhclienttweaks.migration.err.invalidPath")); }
    }

    boolean keyTyped(char key, int code) {
        if (field == null || !field.isFocused()) return false;
        field.textboxKeyTyped(key, code);
        input = field.getText();
        if (loadButton != null) loadButton.enabled = !input.trim().isEmpty();
        if (code == 28 || code == 156) loadEntered();
        return true;
    }

    void mouseClicked(int x, int y, int button) {
        if (field != null) field.mouseClicked(x, y, button);
    }

    void drawInput(FontRenderer font, boolean archive) {
        if (field == null) return;
        field.drawTextBox();
        if (input.isEmpty() && !field.isFocused()) {
            String placeholder = L10n.tr(archive ? "gtnhclienttweaks.migration.source.zipPlaceholder"
                : "gtnhclienttweaks.migration.source.dirPlaceholder");
            int width = Math.max(12, fieldW - 8);
            UiChrome.drawTrimmed(font, UiChrome.ellipsis(font, placeholder, width),
                fieldX + 4, fieldY + 4, width, 0x6e6e6e);
        }
    }

    void openDisks(List<Path> drives, int offset) {
        diskSourceOffset = offset;
        diskOptions = new ArrayList<>(drives);
        selectedDisks.clear();
    }

    int leaveDisks() {
        diskOptions = Collections.emptyList();
        selectedDisks.clear();
        return diskSourceOffset;
    }

    boolean hasSelectedDisks() { return !selectedDisks.isEmpty(); }

    List<Path> selectedDriveRoots() {
        List<Path> roots = new ArrayList<>();
        for (Path disk : diskOptions) if (selectedDisks.contains(disk)) roots.add(disk);
        return roots;
    }

    void renderSources(PageLayout frame, ItemList list, FontRenderer font, PageControls controls, boolean archive) {
        frame.title = L10n.tr(archive ? "gtnhclienttweaks.migration.source.zipTitle"
            : "gtnhclienttweaks.migration.source.dirTitle");
        frame.hint = hint(archive);
        if (!archive) {
            frame.instanceSourceList();
            list.fullDetail = false;
        }
        list.interaction = !archive && !sources.isEmpty() ? ItemList.Interaction.INSTANCE : ItemList.Interaction.ENTRY;
        if (!sources.isEmpty()) {
            frame.rowH = archive ? zipRows(list.rows, frame.useSidePanel, commands::choose)
                : instanceRows(list.rows, font, frame.innerW, commands::choose);
        }
        if (list.rows.isEmpty()) list.rows.add(new Row(L10n.tr("gtnhclienttweaks.migration.source.noneTitle"),
            L10n.tr(archive ? "gtnhclienttweaks.migration.source.noneZipDesc"
                : "gtnhclienttweaks.migration.source.noneDirDesc"), UiChrome.TEXT_PRIMARY, null));
        if (list.fullDetail && !frame.useSidePanel) {
            if (scanning()) frame.listEnd -= 10;
            return;
        }

        int pathY = frame.footerY - 24;
        int primaryWidth = archive ? 56 : 96, secondaryWidth = 48;
        int refreshX = frame.actionRight - secondaryWidth;
        int browseX = refreshX - 6 - primaryWidth;
        frame.listEnd -= 24;
        fieldX = frame.left + 2;
        fieldY = pathY + 2;
        fieldW = Math.max(16, browseX - 6 - frame.left - 4);
        field = new GuiTextField(font, fieldX, fieldY, fieldW, 16);
        field.setMaxStringLength(1024);
        field.setText(input);
        controls.add(browseX, pathY, primaryWidth, L10n.tr("gtnhclienttweaks.migration.btn.browse"),
            !controls.busy(), commands::browse);
        loadButton = controls.add(refreshX, pathY, secondaryWidth, L10n.tr("gtnhclienttweaks.migration.btn.load"),
            !controls.busy() && !input.trim().isEmpty(), this::loadEntered);
        controls.add(refreshX, frame.footerY, secondaryWidth, L10n.tr("gtnhclienttweaks.migration.btn.refresh"),
            !controls.busy(), commands::refreshSources);
        if (!archive) {
            controls.add(browseX, frame.footerY, primaryWidth, L10n.tr("gtnhclienttweaks.migration.btn.scanDisks"),
                !controls.busy(), commands::pickDisks);
            footerLines = wrapDiskNotes(font, frame.actionRight - frame.left);
            frame.listEnd -= 10 * (scanning() ? 1 : footerLines.size());
        }
    }

    void renderDisks(PageLayout frame, ItemList list, FontRenderer font, PageControls controls) {
        frame.title = L10n.tr("gtnhclienttweaks.migration.disks.title");
        frame.hint = L10n.tr("gtnhclienttweaks.migration.disks.hint", selectedDisks.size(), diskOptions.size());
        frame.rowH = 24;
        frame.listY = frame.layoutListNote(font, L10n.tr("gtnhclienttweaks.migration.disks.readOnly"),
            frame.listY, frame.innerW);
        for (Path root : diskOptions) {
            boolean selected = selectedDisks.contains(root);
            list.rows.add(new Row(root.toString(), "", selected ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY, () -> {
                if (!selectedDisks.remove(root)) selectedDisks.add(root);
                commands.redraw();
            }).mark(selected, false));
        }
        frame.backWidth = frame.nextWidth = Math.min(94, (frame.innerW - 12) / 3);
        controls.add(frame.left + (frame.innerW - frame.backWidth) / 2, frame.footerY, frame.backWidth,
            L10n.tr(selectedDisks.size() == diskOptions.size()
                ? "gtnhclienttweaks.migration.preset.clear" : "gtnhclienttweaks.migration.preset.selectAll"),
            !controls.busy(), () -> {
                if (selectedDisks.size() == diskOptions.size()) selectedDisks.clear();
                else selectedDisks.addAll(diskOptions);
                commands.redraw();
            });
        frame.backLabel = L10n.tr("gtnhclienttweaks.migration.btn.cancel");
        frame.next = L10n.tr("gtnhclienttweaks.migration.btn.startDiskScan");
    }

    final List<DiscoveredSource> sources = new ArrayList<>();
    private final Set<Path> confirmedThisRun = new HashSet<>();
    private final List<String> diskReportNotes = new ArrayList<>();
    private boolean discoveryLimited;
    private String cacheNotice = "";
    String diskSearchNotice = "";
    boolean diskSearchHasResults;
    private AtomicBoolean stoppedSaveFailed;
    private DiskScan active;

    void replace(List<DiscoveredSource> found, InstanceDiscovery.Result instances) {
        sources.clear();
        sources.addAll(found);
        confirmedThisRun.clear();
        stoppedSaveFailed = null;
        resetDiskReport();
        discoveryLimited = instances != null && instances.limited;
        String key = "gtnhclienttweaks.migration.source.";
        cacheNotice = instances == null ? "" : instances.cacheUnusable ? L10n.tr(key + "cacheUnreadable")
            : instances.saveFailed ? L10n.tr(key + "cacheSaveFailed")
            : instances.folderUnavailable ? L10n.tr(key + "cacheDrivesUnavailable") : "";
    }

    String hint(boolean zip) {
        if (!zip && !cacheNotice.isEmpty()) return cacheNotice;
        return L10n.tr("gtnhclienttweaks.migration.source." + (zip ? "zipHint" : discoveryLimited ? "scanLimited" : "dirHint"));
    }

    static final class DiskScan {
        final InstanceDiscovery.LiveScan live;
        private final Map<Path, Integer> positions = new HashMap<>();
        volatile long checked;

        DiskScan(List<DiscoveredSource> existing) {
            for (int i = 0; i < existing.size(); i++) {
                positions.put(existing.get(i).path.toAbsolutePath().normalize(), i);
            }
            live = new InstanceDiscovery.LiveScan(positions.keySet());
        }

        InstanceDiscovery.Result run(Path game, List<Path> selected, MigrationProgress.Listener listener) {
            return InstanceDiscovery.scanSelectedDisks(game, selected, progress -> {
                checked = progress.checkedDirectories;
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
        }
    }

    DiskScan begin() {
        confirmedThisRun.clear();
        stoppedSaveFailed = null;
        resetDiskReport();
        active = new DiskScan(sources);
        return active;
    }

    boolean scanning() { return active != null; }

    boolean tick() {
        if (stoppedSaveFailed != null && stoppedSaveFailed.getAndSet(false)) {
            cacheNotice = L10n.tr("gtnhclienttweaks.migration.source.cacheSaveFailed");
            return true;
        }
        return active != null && merge(active.live.take(16));
    }

    private boolean merge(List<DiscoveredSource> accepted) {
        boolean changed = false;
        for (DiscoveredSource source : accepted) {
            Path path = source.path.toAbsolutePath().normalize();
            if (!confirmedThisRun.add(path)) continue;
            Integer index = active.positions.putIfAbsent(path, sources.size());
            if (index == null) sources.add(source);
            else sources.set(index, source);
            changed = true;
        }
        return changed;
    }

    // Also drain pending rows on a worker failure. Closing must never change the visible list.
    private List<DiscoveredSource> seal(boolean closing) {
        List<DiscoveredSource> accepted = active.live.sealAndSnapshot();
        if (!closing) merge(accepted);
        active = null;
        return accepted;
    }

    void stop(Path game, boolean closing) {
        DiskScan scan = active;
        List<DiscoveredSource> accepted = seal(closing);
        if (closing) {
            InstanceDiscovery.rememberStopped(game, accepted, null);
            return;
        }
        setDiskReport(scan.live.counts(), scan.checked);
        diskReportNotes.add(0, L10n.tr("gtnhclienttweaks.migration.source.diskScanStopped"));
        AtomicBoolean failed = new AtomicBoolean();
        stoppedSaveFailed = failed;
        InstanceDiscovery.rememberStopped(game, accepted, ok -> { if (!ok) failed.set(true); });
    }

    void failed() { seal(false); }

    void finish(InstanceDiscovery.Result result) {
        InstanceDiscovery.LiveScan.Counts counts = active.live.counts();
        seal(false);
        discoveryLimited = false;
        String key = "gtnhclienttweaks.migration.source.";
        cacheNotice = result.cacheUnusable ? L10n.tr(key + "cacheUnreadable")
            : result.saveFailed ? L10n.tr(key + "cacheSaveFailed") : "";
        setDiskReport(counts, result.checkedDirectories);
        if (result.unavailableDisks > 0) diskReportNotes.add(L10n.tr(key + "diskScanMissing", result.unavailableDisks));
        if (result.excluded > 0 || result.links > 0 || result.unreadable > 0) {
            diskReportNotes.add(L10n.tr(key + "diskScanSkips", result.excluded, result.links, result.unreadable));
        }
    }

    private void resetDiskReport() {
        diskSearchNotice = "";
        diskSearchHasResults = false;
        diskReportNotes.clear();
    }

    private void setDiskReport(InstanceDiscovery.LiveScan.Counts counts, long checked) {
        resetDiskReport();
        String key = "gtnhclienttweaks.migration.source.";
        diskSearchHasResults = counts.confirmed > 0;
        diskSearchNotice = diskSearchHasResults
            ? L10n.tr(key + "diskScanSummary", counts.confirmed, counts.added) : L10n.tr(key + "diskScanEmpty");
        String formatted = java.text.NumberFormat.getIntegerInstance(Locale.ROOT).format(checked);
        diskReportNotes.add(L10n.tr(key + "diskScanChecked", formatted));
        // A scan may confirm zero new clients while prior quick/cache results remain visible.
        if (counts.confirmed == 0 && !sources.isEmpty()) diskReportNotes.add(L10n.tr(key + "diskScanCached"));
    }

    List<String> wrapDiskNotes(FontRenderer font, int width) {
        List<String> lines = new ArrayList<>();
        for (String note : diskReportNotes) {
            lines.addAll(UiChrome.wrapTextWithPathFallback(font, note, width));
        }
        return lines;
    }

    int zipRows(List<Row> rows, boolean useSidePanel, BiConsumer<Path, String> scan) {
        boolean notes = !useSidePanel && sources.stream().anyMatch(s -> !s.note.isEmpty());
        for (DiscoveredSource s : sources) {
            boolean newerMod = SourceInfo.isNewerModVersion(s.modVersion, BuildVersion.VALUE);
            String sizeText = s.fileSize > 0L ? size(s.fileSize) : "";
            Path parent = s.path.getParent();
            String directory = parent == null ? s.path.toString() : parent.toString();
            Row r = new Row(s.displayName, directory, UiChrome.TEXT_PRIMARY,
                () -> scan.accept(s.path, s.displayName));
            r.inspectKey = s.path.toString();
            r.framed = true;
            r.frameBorder = newerMod ? UiChrome.WARNING_EDGE : UiChrome.LIST_EDGE;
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
            r.detailCard = sourceDetail(s, newerMod, r.packOrigin);
            rows.add(r);
        }
        return notes ? 46 : 36;
    }

    int instanceRows(List<Row> rows, FontRenderer font, int innerW, BiConsumer<Path, String> scan) {
        int pathW = Math.max(24, innerW - 20);
        for (DiscoveredSource s : sources) {
            String instLabel = SourceInfo.formatPackOrigin(s.modpackVersion, s.displayName);
            if (instLabel.isEmpty()) instLabel = s.displayName;
            final String scanLabel = instLabel;
            String path = s.path.toString();
            Row r = new Row(instLabel, path, UiChrome.TEXT_PRIMARY, () -> scan.accept(s.path, scanLabel));
            r.inspectKey = path;
            r.framed = true;
            r.descColor = 0x8c8c8c;
            r.rightMeta = s.lastModified > 0L ? formatFullDate(s.lastModified) : "";
            // Use the full width; a long title/time wraps rather than hiding either field.
            if (font.getStringWidth(instLabel) + (r.rightMeta.isEmpty() ? 0 : font.getStringWidth(r.rightMeta) + 10) <= pathW) {
                r.instanceLines.add(new ItemList.SourceLine(instLabel, r.color, r.rightMeta, UiChrome.TEXT_SECONDARY));
            } else {
                for (String line : UiChrome.wrapPath(font, instLabel, pathW))
                    r.instanceLines.add(new ItemList.SourceLine(line, r.color, "", 0));
                for (String line : UiChrome.wrapPath(font, r.rightMeta, pathW))
                    r.instanceLines.add(new ItemList.SourceLine("", 0, line, UiChrome.TEXT_SECONDARY));
            }
            for (String line : UiChrome.wrapPath(font, path, pathW))
                r.instanceLines.add(new ItemList.SourceLine(line, r.descColor, "", 0));
            if (confirmedThisRun.contains(s.path.toAbsolutePath().normalize())) {
                for (String line : UiChrome.wrapPath(font, L10n.tr("gtnhclienttweaks.migration.source.diskScanHit"), pathW))
                    r.instanceLines.add(new ItemList.SourceLine(line, 0x9cc56b, "", 0));
            }
            rows.add(r);
        }
        // Variable card heights are derived from the same complete lines used by the renderer.
        return 40;
    }

}
