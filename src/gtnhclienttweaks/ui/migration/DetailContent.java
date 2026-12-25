package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Category.SummaryGroup;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.ui.UiChrome;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.*;

final class DetailContent {
    private DetailContent() {}

    static DetailRenderer.DetailCard importPaths(DiscoveredSource source, Path game,
                                                String sourceLabel, String targetLabel) {
        boolean newerMod = SourceInfo.isNewerModVersion(source.modVersion, BuildVersion.VALUE);
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard("", UiChrome.TEXT_PRIMARY);
        card.accentBorder = newerMod ? UiChrome.WARNING_EDGE : 0xff465a6a;
        if (newerMod) card.addText(L10n.tr("gtnhclienttweaks.migration.review.newerModTitle"), UiChrome.ACCENT_GOLD);
        // Each label and its actual path are adjacent, inside the same measured/scrollable frame.
        card.addSpaced("", L10n.tr("gtnhclienttweaks.migration.review.fromToTitle", sourceLabel),
            UiChrome.TEXT_PRIMARY, false, newerMod ? 4 : 0);
        card.addSpaced("", source.path.toString(), UiChrome.TEXT_SUB, true, 0);
        card.addSpaced("", L10n.tr("gtnhclienttweaks.migration.review.fromToDesc", targetLabel),
            UiChrome.ACCENT_BLUE, false, 5);
        if (game != null) card.addSpaced("", game.toString(), UiChrome.TEXT_SUB, true, 0);
        if (source.isZip) {
            if (!source.exportedAt.isEmpty() || source.fileSize > 0) {
                String info = source.exportedAt.isEmpty() ? "" :
                    L10n.tr("gtnhclienttweaks.migration.detail.label.packExported") + ": " + formatSourceTime(source);
                if (source.fileSize > 0) info += (info.isEmpty() ? "" : " | ") + size(source.fileSize);
                card.addText(info, UiChrome.TEXT_MUTED);
            }
            if (!source.note.isEmpty()) card.addText(
                L10n.tr("gtnhclienttweaks.migration.source.notePrefix", source.note), 0xe6c87a);
        }
        if (newerMod) card.addText(L10n.tr("gtnhclienttweaks.migration.review.newerModDesc",
            source.modVersion, BuildVersion.VALUE), UiChrome.ACCENT_GOLD);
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
            String originLabel) {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(s.displayName, UiChrome.TEXT_PRIMARY);
        if (newerMod) {
            card.accentBorder = UiChrome.WARNING_EDGE;
            card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.newerMod"),
                L10n.tr("gtnhclienttweaks.migration.source.newerModWarn", BuildVersion.VALUE),
                UiChrome.ACCENT_GOLD, false, 0);
        }
        card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.origin"),
            originLabel, UiChrome.ACCENT_BLUE, false, card.entries.isEmpty() ? 0 : 2);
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
        card.addSpaced(L10n.tr("gtnhclienttweaks.migration.detail.label.dir"), s.path.toString(), 0xa8a8a8, true, 2);
        return card;
    }

    static DetailRenderer.DetailCard instanceDetail(DiscoveredSource s) {
        String instLabel = SourceInfo.formatPackOrigin(s.modpackVersion, s.displayName);
        if (instLabel.isEmpty()) instLabel = s.displayName;
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(instLabel, UiChrome.TEXT_PRIMARY);
        card.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.clientDir"), s.path.toString(), 0xa8a8a8);
        if (s.lastModified > 0L) {
            card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.lastModified"),
                formatFullDate(s.lastModified), UiChrome.ACCENT_BLUE);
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
        if (info.invalid || !info.readable) return L10n.tr(info.invalid
            ? "gtnhclienttweaks.migration.backup.invalidSummary" : "gtnhclienttweaks.migration.backup.summaryUnknown");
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
        if (info.invalid || !info.readable) {
            card.accentBorder = UiChrome.WARNING_EDGE;
            return card.addText(backupCardDesc(info), UiChrome.ACCENT_GOLD)
                .addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.dir"), p.toString(), UiChrome.TEXT_SUB);
        }
        if (info.interrupted) {
            card.accentBorder = UiChrome.WARNING_EDGE;
            card.addText(L10n.tr("gtnhclienttweaks.migration.backup.interruptedDetail"), UiChrome.ACCENT_GOLD);
        }
        if (!info.sourceLabel.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.backupSource"), info.sourceLabel, UiChrome.ACCENT_BLUE);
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
        Map<SummaryGroup, Integer> counts = new EnumMap<>(SummaryGroup.class);
        for (MigrationItem it : items)
            if (it.selected()) counts.merge(it.category.summaryGroup(), 1, Integer::sum);
        return formatCategoryCounts(counts.getOrDefault(SummaryGroup.PERSONAL, 0),
            counts.getOrDefault(SummaryGroup.MULTIPLAYER, 0), counts.getOrDefault(SummaryGroup.WORLD, 0),
            counts.getOrDefault(SummaryGroup.EXTRAS, 0), counts.getOrDefault(SummaryGroup.CUSTOM_CFG, 0), 0);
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

    /** Actual logical selections, not a count of raw files or a byte-copy estimate. */
    static final class SelectionCounts {
        final int selectedItems, settings, rules, worlds, dataItems;

        private SelectionCounts(int selectedItems, int settings, int rules, int worlds, int dataItems) {
            this.selectedItems = selectedItems;
            this.settings = settings;
            this.rules = rules;
            this.worlds = worlds;
            this.dataItems = dataItems;
        }

        static SelectionCounts of(List<MigrationItem> items) {
            int selected = 0, settings = 0, rules = 0, worlds = 0, data = 0;
            for (MigrationItem item : items) {
                if (!item.selected()) continue;
                selected++;
                if (item.category == Category.WORLD) worlds++;
                else if (item.category.personal()) settings += item.selectedSettingCount();
                else if (item.category == Category.CUSTOM_CFG) rules += item.selectedSettingCount();
                else data++;
            }
            return new SelectionCounts(selected, settings, rules, worlds, data);
        }

        String text() {
            List<String> parts = new ArrayList<>(4);
            if (settings > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.plan.countSettings", settings));
            if (rules > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.plan.countRules", rules));
            if (worlds > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.plan.countWorlds", worlds));
            if (dataItems > 0) parts.add(L10n.tr("gtnhclienttweaks.migration.plan.countData", dataItems));
            return String.join(L10n.tr("gtnhclienttweaks.migration.listSep"), parts);
        }

        String label(boolean importingPlan) {
            String counts = text();
            if (counts.isEmpty()) return L10n.tr("gtnhclienttweaks.migration.plan.countNothing");
            return L10n.tr(importingPlan ? "gtnhclienttweaks.migration.plan.willImport" : "gtnhclienttweaks.migration.plan.selected", counts);
        }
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

    static String selectionLabel(boolean selected, boolean partial) {
        return L10n.tr(partial ? "gtnhclienttweaks.migration.detail.partial"
            : selected ? "gtnhclienttweaks.migration.detail.selected"
            : "gtnhclienttweaks.migration.detail.unselected");
    }

    static int selectionColor(boolean selected, boolean partial) {
        return partial ? UiChrome.ACCENT_GOLD : selected ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_MUTED;
    }

    static String itemsSelected(int selected, int total) {
        return L10n.tr("gtnhclienttweaks.migration.detail.itemsSelected", selected, total);
    }

    static boolean hasSettingChanges(MigrationItem item) {
        return !item.hasRisk() && (item.category.personal() || item.category == Category.CUSTOM_CFG)
            && item.settingCount() > 0;
    }

    static String settingSummary(MigrationItem item) {
        int total = item.offeredSettingCount();
        if (total == 0 && item.bothDefaultSettingCount() > 0) return "";
        return settingSummary(item, item.selectedSettingCount(), total);
    }

    static String settingSummary(MigrationItem item, int selected, int total) {
        return L10n.tr(item.category == Category.CUSTOM_CFG ? "gtnhclienttweaks.migration.rules.chosen"
            : "gtnhclienttweaks.migration.diff.chosen", selected, total);
    }

    static String legacyStatus(int selected, int total) {
        return L10n.tr("gtnhclienttweaks.migration.legacy.status", selected, total - selected);
    }

    private static String displayDefault(String path, String key, String value) {
        if ("true".equals(value)) return L10n.tr("gtnhclienttweaks.migration.diff.on");
        if ("false".equals(value)) return L10n.tr("gtnhclienttweaks.migration.diff.off");
        return PreferenceNames.displayChange(path, key, new MigrationItem.SettingChange(null, value)).value;
    }

    static String legacyNote(String path, String key, String source, String target) {
        return L10n.tr("gtnhclienttweaks.migration.legacy.changed",
            displayDefault(path, key, source), displayDefault(path, key, target));
    }

    /** An explicit, read-only list, including both carried and retained values. */
    static DetailRenderer.DetailCard legacyDetails(List<MigrationPlan.DefaultChoice> choices) {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard("", UiChrome.TEXT_PRIMARY);
        int selected = (int) choices.stream().filter(choice -> choice.selected).count();
        card.addText(legacyStatus(selected, choices.size()), UiChrome.TEXT_PRIMARY);
        String lastPath = "";
        for (MigrationPlan.DefaultChoice choice : choices) {
            String identity = choice.category + ":" + choice.path;
            if (!identity.equals(lastPath)) {
                lastPath = identity;
                card.divide().addPath(choice.category.tag(), choice.path, UiChrome.TEXT_SUB);
            }
            String label = PreferenceNames.resolve(choice.key);
            MigrationItem.SettingChange values = PreferenceNames.displayChange(choice.path, choice.key, choice.change);
            String result = choice.selected ? values.value : values.before == null
                ? L10n.tr("gtnhclienttweaks.migration.diff.noCurrentValue") : values.before;
            card.add(label.isEmpty() ? choice.key : label,
                L10n.tr(choice.selected ? "gtnhclienttweaks.migration.legacy.applied"
                    : "gtnhclienttweaks.migration.legacy.retained", result),
                choice.selected ? UiChrome.TEXT_PRIMARY : UiChrome.TEXT_SUB);
            card.addText(legacyNote(choice.path, choice.key, choice.sourceDefault, choice.targetDefault),
                UiChrome.TEXT_SUB);
        }
        return card;
    }

    static String itemSelection(MigrationItem item) {
        return hasSettingChanges(item) ? settingSummary(item) : selectionLabel(item.selected(), item.partial());
    }

    static DetailRenderer.Comparison comparison(MigrationItem item, boolean exporting) {
        if (!exporting) return DetailRenderer.Comparison.IMPORT;
        return item.category == Category.CUSTOM_CFG
            ? DetailRenderer.Comparison.DEFAULTS : DetailRenderer.Comparison.EXPORT;
    }

    /** One interpreted setting per file view; its identity is never replaced by a translated label. */
    static final class SettingPresentation {
        final String key, label, rawKey, note;
        final MigrationItem.SettingChange displayed;
        final boolean bothOfficialDefaults;

        private SettingPresentation(String path, String key, MigrationItem.SettingChange change, String note,
                                    boolean bothOfficialDefaults) {
            this.key = key;
            String name = PreferenceNames.resolve(key);
            label = name.isEmpty() ? key : name;
            rawKey = label.equals(key) ? "" : key;
            displayed = PreferenceNames.displayChange(path, key, change);
            this.note = note;
            this.bothOfficialDefaults = bothOfficialDefaults;
        }

        DetailRenderer.DetailEntry addTo(DetailRenderer.DetailCard card) {
            DetailRenderer.DetailEntry entry = card.addChange(label, rawKey, displayed);
            entry.note = note;
            entry.bothOfficialDefaults = bothOfficialDefaults;
            return entry;
        }
    }

    static List<SettingPresentation> settingPresentations(MigrationItem item, String path, boolean selectedOnly) {
        MigrationItem.FilePreview preview = item.filePreviews.get(path);
        List<SettingPresentation> settings = new ArrayList<>();
        preview.changes.forEach((key, values) -> {
            if (!selectedOnly || item.includesSetting(path, key)) {
                String note = preview.notes.get(key);
                MigrationItem.DefaultChange legacy = preview.legacyDefaults.get(key);
                boolean bothDefaults = legacy != null && legacy.bothOfficialDefaults;
                if (legacy != null && !bothDefaults) {
                    String defaults = L10n.tr("gtnhclienttweaks.migration.legacy.notice");
                    note = note == null || note.isEmpty() ? defaults : note + "\n" + defaults;
                }
                settings.add(new SettingPresentation(path, key, values, note, bothDefaults));
            }
        });
        return Collections.unmodifiableList(settings);
    }

    static void addSettings(DetailRenderer.DetailCard card, MigrationSelection choices,
                            MigrationItem item, String path, boolean exporting, Runnable refresh) {
        addSettings(card, choices, item, path, exporting, refresh, settingPresentations(item, path, false));
    }

    static void addSettings(DetailRenderer.DetailCard card, MigrationSelection choices,
                            MigrationItem item, String path, boolean exporting, Runnable refresh,
                            List<SettingPresentation> settings) {
        int selected = item.selectedCount(path), total = item.offeredCount(path);
        boolean partial = selected > 0 && selected < total;
        card.selection = total == 0 ? null : selectionLabel(selected > 0, partial);
        if (total > 0) card.addText(settingSummary(item, selected, total), selectionColor(selected > 0, partial));

        card.comparison = comparison(item, exporting);
        addSettingChoices(card, choices, item, path, refresh, settings);
    }

    static void addSettingChoices(DetailRenderer.DetailCard card, MigrationSelection choices,
                                  MigrationItem item, String path, Runnable refresh,
                                  List<SettingPresentation> settings) {
        for (SettingPresentation setting : settings) {
            DetailRenderer.DetailEntry entry = setting.addTo(card);
            entry.selectable(item.includesSetting(path, setting.key), () -> {
                if (choices.toggleSetting(item, path, setting.key)) refresh.run();
            });
        }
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
