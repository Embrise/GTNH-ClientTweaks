package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import net.minecraft.client.gui.FontRenderer;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Source page state. Only the UI thread changes the list and its report. */
final class SourceBrowser {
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

        InstanceDiscovery.Result run(Path game, List<Path> selected, MigrationItem.ProgressListener listener) {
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
            for (String line : UiChrome.wrapText(font, note, width)) {
                // Some resource fonts cannot find a word boundary in a long localized label.
                if (font.getStringWidth(line) > width) lines.addAll(UiChrome.wrapPath(font, line, width));
                else lines.add(line);
            }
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
