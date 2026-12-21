package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.ui.UiChrome;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.*;

final class DetailContent {
    private DetailContent() {}

    static DetailRenderer.DetailCard importReview(DiscoveredSource source, String originLabel, String targetLabel, Path game) {
        boolean newerMod = SourceInfo.isNewerModVersion(source.modVersion, BuildVersion.VALUE);
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard("", UiChrome.TEXT_PRIMARY);
        card.accentBorder = newerMod ? 0xffb8862b : 0xff465a6a;
        if (newerMod) {
            card.addSpaced(L10n.tr("gtnhclienttweaks.migration.review.newerModTitle"),
                L10n.tr("gtnhclienttweaks.migration.review.newerModDesc",
                    source.modVersion, BuildVersion.VALUE), UiChrome.ACCENT_GOLD, false, 0);
            card.divide();
        }
        String sourceHeader = L10n.tr("gtnhclienttweaks.migration.review.fromToTitle", originLabel);
        if (source.isZip) {
            StringBuilder sb = new StringBuilder(sourceHeader);
            if (source.fileSize > 0L) sb.append(" | ").append(size(source.fileSize));
            if (!source.exportedAt.isEmpty()) {
                String shortAt = source.exportedAt.length() >= 16
                    ? source.exportedAt.substring(0, 16) : source.exportedAt;
                sb.append(" | ").append(shortAt);
            }
            sourceHeader = sb.toString();
        }
        card.addSpaced("", sourceHeader, UiChrome.TEXT_PRIMARY, false, 0);
        card.addSpaced("", source.path.toString(), 0x9a9a9a, true, 1);
        if (!source.note.isEmpty()) {
            card.addSpaced("",
                L10n.tr("gtnhclienttweaks.migration.source.notePrefix", source.note),
                0xe6c87a, false, 2);
        }
        card.divide();
        card.addSpaced("",
            L10n.tr("gtnhclienttweaks.migration.review.fromToDesc", targetLabel),
            0x7ec8e3, false, 0);
        if (game != null) {
            card.addSpaced("", game.toString(), 0x9a9a9a, true, 1);
        }
        return card;
    }

    static String stamp(Path path) {
        return path.getFileName().toString().replaceFirst(
            "(....)(..)(..)-(..)(..)(..).*", "$1-$2-$3  $4:$5:$6");
    }

    static String formatRecentDate(long millis) {
        if (millis <= 0L) return "";
        Calendar now = Calendar.getInstance();
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(millis);
        String pattern = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) ? "MM-dd" : "yyyy-MM-dd";
        return new SimpleDateFormat(pattern, Locale.ROOT).format(new Date(millis));
    }

    static String formatFullDate(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(millis));
    }

    static String formatSourceTime(DiscoveredSource s) {
        if (s.exportedAt != null && !s.exportedAt.isEmpty()) {
            return s.exportedAt.length() >= 16 ? s.exportedAt.substring(0, 16) : s.exportedAt;
        }
        return s.lastModified > 0L ? formatFullDate(s.lastModified) : "";
    }

    static DetailRenderer.DetailCard sourceDetail(DiscoveredSource s, boolean newerMod,
            String originLabel, String directory) {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(s.displayName, UiChrome.TEXT_PRIMARY);
        if (newerMod) {
            card.accentBorder = 0xffb8862b;
            card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.newerMod"),
                L10n.tr("gtnhclienttweaks.migration.source.newerModWarn", BuildVersion.VALUE),
                UiChrome.ACCENT_GOLD, false, 0);
        }
        card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.origin"),
            originLabel, 0x7ec8e3, false, card.entries.isEmpty() ? 0 : 2);
        String time = formatSourceTime(s);
        if (!time.isEmpty()) {
            card.addSpaced(L10n.tr(s.exportedAt == null || s.exportedAt.isEmpty()
                ? "gtnhclienttweaks.migration.detail.label.packModified"
                : "gtnhclienttweaks.migration.detail.label.packExported"), time, UiChrome.TEXT_SUB, false, 2);
        }
        String contents = formatCategoryCounts(s.personalCount, s.multiplayerCount, s.worldCount, s.extraCount, s.customCfgCount, s.fileCount);
        if (!contents.isEmpty()) {
            card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.contents"),
                contents, UiChrome.TEXT_SUB, false, 2);
        }
        if (!s.worldNames.isEmpty()) {
            String sep = L10n.tr("gtnhclienttweaks.migration.listSep");
            int limit = Math.min(5, s.worldNames.size());
            String worldText = String.join(sep, s.worldNames.subList(0, limit));
            if (s.worldNames.size() > limit) worldText += sep + "...";
            card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.worlds"),
                worldText, UiChrome.TEXT_SUB, false, 2);
        }
        if (!s.note.isEmpty()) {
            card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.note"),
                s.note, 0xe6c87a, false, 2);
        }
        if (!s.modVersion.isEmpty()) {
            card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.modTool"),
                "GTNH-ClientTweaks v" + s.modVersion, UiChrome.TEXT_SUB, false, 2);
        }
        card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.dir"), directory, 0xa8a8a8, true, 2);
        return card;
    }

    static DetailRenderer.DetailCard instanceDetail(DiscoveredSource s) {
        String instLabel = SourceInfo.formatPackOrigin(s.modpackVersion, s.displayName);
        if (instLabel.isEmpty()) instLabel = s.displayName;
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(instLabel, UiChrome.TEXT_PRIMARY);
        card.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.clientDir"), s.path.toString(), 0xa8a8a8);
        if (s.lastModified > 0L) {
            card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.lastModified"),
                formatFullDate(s.lastModified), 0x7ec8e3);
        }
        return card;
    }

    static String backupOpLabel(BackupTransaction.BackupInfo info) {
        if (info.legacy) return L10n.tr("gtnhclienttweaks.migration.backup.opLegacy");
        if ("import".equals(info.operation)) return L10n.tr("gtnhclienttweaks.migration.backup.opImport");
        if ("restore".equals(info.operation)) return L10n.tr("gtnhclienttweaks.migration.backup.opRestore");
        return L10n.tr("gtnhclienttweaks.migration.backup.opAuto");
    }

    static String backupCardDesc(BackupTransaction.BackupInfo info) {
        String scopeStr = String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), info.scopeTags);
        if (!info.sourceLabel.isEmpty() && !scopeStr.isEmpty()) {
            return L10n.tr("gtnhclienttweaks.migration.backup.cardFromScope", info.sourceLabel, scopeStr);
        }
        if (!scopeStr.isEmpty()) {
            return L10n.tr("gtnhclienttweaks.migration.backup.cardScopeFiles", scopeStr, info.totalFiles());
        }
        if (info.totalFiles() > 0) {
            return L10n.tr("gtnhclienttweaks.migration.backup.cardCounts", info.overwrittenCount, info.addedCount);
        }
        return L10n.tr(info.legacy
            ? "gtnhclienttweaks.migration.backup.cardLegacy"
            : "gtnhclienttweaks.migration.backup.cardFallback");
    }

    static DetailRenderer.DetailCard backupDetail(Path p, BackupTransaction.BackupInfo info) {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(stamp(p) + " | " + backupOpLabel(info),
            info.interrupted ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY);
        if (info.interrupted) {
            card.accentBorder = 0xffb8862b;
            card.addText(L10n.tr("gtnhclienttweaks.migration.backup.interruptedDetail"), UiChrome.ACCENT_GOLD);
        }
        if (!info.sourceLabel.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.backupSource"), info.sourceLabel, 0x7ec8e3);
        }
        String scopeStr = String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), info.scopeTags);
        if (!scopeStr.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.backupScope"), scopeStr, UiChrome.TEXT_SUB);
        }
        if (info.totalFiles() > 0) {
            String filesVal = L10n.tr("gtnhclienttweaks.migration.backup.filesDetail",
                info.overwrittenCount, info.addedCount);
            if (info.backupBytes > 0L) filesVal += " (" + size(info.backupBytes) + ")";
            card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.backupFiles"), filesVal, UiChrome.TEXT_SUB);
        }
        if (!info.modVersion.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.backupTool"),
                "GTNH-ClientTweaks v" + info.modVersion, 0xa8a8a8);
        }
        for (String note : info.treeNotes) card.addText(note, UiChrome.TEXT_SUB);
        card.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.dir"), p.toString(), 0x8c8c8c);
        return card;
    }

    static String buildExportSummary(List<MigrationItem> items) {
        int personal = 0, multiplayer = 0, worlds = 0, extras = 0, customCfg = 0;
        for (MigrationItem it : items) {
            if (!it.selected()) continue;
            if (it.category == Category.WORLD) worlds++;
            else if (it.category.preference()) personal++;
            else if (it.category.online()) multiplayer++;
            else if (it.category == Category.CUSTOM_CFG) customCfg++;
            else extras++;
        }
        return formatCategoryCounts(personal, multiplayer, worlds, extras, customCfg, 0);
    }

    static String formatCategoryCounts(int personal, int multiplayer, int worlds, int extras, int customCfg, int fileCount) {
        int total = personal + multiplayer + worlds + extras + customCfg;
        if (total == 0) {
            return fileCount > 0 ? L10n.tr("gtnhclienttweaks.migration.detail.fileCount", fileCount) : "";
        }
        List<String> parts = new ArrayList<>();
        if (personal > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.done.summaryPersonal", personal));
        if (multiplayer > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.done.summaryMp", multiplayer));
        if (worlds > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.done.summaryWorlds", worlds));
        if (extras > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.done.summaryExtras", extras));
        if (customCfg > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.done.summaryCustomCfg", customCfg));
        String joinedParts = String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), parts);
        if (fileCount > 0) {
            return L10n.tr("gtnhclienttweaks.migration.detail.contentsWithFiles", total, fileCount)
                + "\n" + joinedParts;
        }
        return L10n.tr("gtnhclienttweaks.migration.done.summaryItems", total, joinedParts);
    }

    static long selectedBytes(List<MigrationItem> list, boolean onlySelected) {
        long bytes = 0L;
        boolean options = false, servers = false;
        for (MigrationItem it : list) {
            if (onlySelected && !it.selected()) continue;
            if (it.category == Category.GAME || it.category == Category.KEYS || it.category == Category.PACK_ORDER) {
                if (options) bytes -= it.optionsBytes;
                if (it.optionsBytes > 0) options = true;
            }
            if (it.category == Category.SERVERS_DAT) {
                if (servers) continue;
                servers = true;
            }
            bytes += it.bytes;
        }
        return bytes;
    }

    static List<MigrationItem> records(List<MigrationItem> list, Category cat) {
        List<MigrationItem> matches = new ArrayList<>();
        for (MigrationItem it : list) if (it.category == cat) matches.add(it);
        return matches;
    }

    static String name(MigrationItem it) {
        if (it.category == Category.SERVERS_DAT) return it.serverLabel;
        if (it.category == Category.NEI_GLOBAL) {
            return L10n.tr(it.sourceKey.endsWith("bookmarks.ini")
                ? "gtnhclienttweaks.migration.nei.bookmarks"
                : "gtnhclienttweaks.migration.nei.favorites");
        }
        if (it.category.personal() || it.category == Category.PACK_ORDER) return it.category.tag();
        return it.sourceKey;
    }

    static String companionName(MigrationItem.Companion part) {
        switch (part) {
            case MAP: return L10n.tr("gtnhclienttweaks.migration.world.map");
            case NODES: return L10n.tr("gtnhclienttweaks.migration.world.nodes");
            default: return L10n.tr("gtnhclienttweaks.migration.world.vp");
        }
    }

    static String worldName(MigrationItem it) {
        return it.detailSummary.equals(it.sourceKey) ? it.sourceKey : it.detailSummary + " (" + it.sourceKey + ")";
    }

    static int count(List<MigrationItem> list) {
        int n = 0;
        for (MigrationItem it : list) if (it.selected()) n++;
        return n;
    }

    static String size(long bytes) {
        if (bytes >= 1073741824L) return String.format(Locale.ROOT, "%.2f GB", bytes / 1073741824.0);
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1048576) return (bytes + 1023) / 1024 + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    static void addPreferenceFiles(DetailRenderer.DetailCard card, MigrationItem item, boolean exporting) {
        List<String> paths = new ArrayList<>(item.files);
        if (!exporting) paths.sort(java.util.Comparator.comparing(path -> {
            MigrationItem.FilePreview p = item.filePreviews.get(path);
            return p == null || p.changes.isEmpty();
        }));
        card.divide().addText(L10n.tr("gtnhclienttweaks.migration.diff.files", paths.size()), UiChrome.TEXT_PRIMARY);
        String directory = "";
        if (paths.size() > 1) {
            String first = paths.get(0);
            String prefix = first.substring(0, first.lastIndexOf('/') + 1);
            if (!prefix.isEmpty() && paths.stream().allMatch(path -> path.startsWith(prefix))) {
                directory = prefix;
                card.addPath("", directory, 0x9caebc);
            }
        }
        for (String path : paths) {
            MigrationItem.FilePreview p = exporting ? null : item.filePreviews.get(path);
            addPreviewFile(card, path.substring(directory.length()), p, previewCounts(p));
        }
    }

    static void addCustomConfigChanges(DetailRenderer.DetailCard card, MigrationItem item, boolean exporting) {
        if (item.files.isEmpty()) return;
        String path = item.files.get(0);
        MigrationItem.FilePreview p = item.filePreviews.get(path);
        card.exportDefaults = exporting;
        if (item.selected() && p != null && item.selectedRuleCount() < p.changes.size()) {
            String counts = exporting ? L10n.tr("gtnhclienttweaks.migration.customCfg.summary", item.selectedRuleCount())
                : previewCounts(p, item.selectedRuleCount());
            card.divide().addFileRow(path, counts, true, p.skipped > 0);
            p.changes.forEach((key, values) -> {
                if (item.includesRule(key)) addPreviewChange(card, p, key, values);
            });
            return;
        }
        addPreviewFile(card.divide(), path, p, exporting ? item.detailSummary : previewCounts(p));
    }

    static String previewCounts(MigrationItem.FilePreview p) {
        return p == null ? "" : previewCounts(p, p.changes.size());
    }

    private static String previewCounts(MigrationItem.FilePreview p, int changed) {
        String counts = changed == 0 ? L10n.tr("gtnhclienttweaks.migration.diff.same", p.same)
            : L10n.tr("gtnhclienttweaks.migration.diff.changed", changed, p.same);
        if (p.skipped > 0) counts += " | " + L10n.tr("gtnhclienttweaks.migration.diff.skipped", p.skipped);
        return counts;
    }

    static void addPreviewFile(DetailRenderer.DetailCard card, String path, MigrationItem.FilePreview p, String counts) {
        card.addFileRow(path, counts == null ? "" : counts, p != null && !p.changes.isEmpty(), p != null && p.skipped > 0);
        if (p != null) p.changes.forEach((key, values) -> addPreviewChange(card, p, key, values));
    }

    private static void addPreviewChange(DetailRenderer.DetailCard card, MigrationItem.FilePreview p,
                                         String key, String values) {
        String note = p.notes.get(key);
        String sub = (note == null || note.isEmpty()) ? key : key + "\n" + note;
        card.addChange(PreferenceNames.resolve(key), sub, values);
    }

    static String onlinePolicy(Category cat, boolean exporting) {
        if (cat == Category.TC_NODES) return L10n.tr(exporting
            ? "gtnhclienttweaks.migration.detail.exportAction"
            : "gtnhclienttweaks.migration.policy.default");
        if (cat == Category.SERVERS_DAT) return L10n.tr(exporting
            ? "gtnhclienttweaks.migration.policy.serversExport"
            : "gtnhclienttweaks.migration.policy.serversImport");
        if (cat == Category.JM_MP) return L10n.tr(exporting
            ? "gtnhclienttweaks.migration.policy.jmExport"
            : "gtnhclienttweaks.migration.policy.jmImport");
        return L10n.tr(exporting
            ? "gtnhclienttweaks.migration.policy.vpExport"
            : "gtnhclienttweaks.migration.policy.vpImport");
    }
}
