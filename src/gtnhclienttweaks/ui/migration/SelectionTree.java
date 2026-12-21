package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import gtnhclienttweaks.ui.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import java.util.*;
import java.util.function.Consumer;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Builds one level at a time. Child factories always read the live selection. */
final class SelectionTree {
    boolean packOrderManualOff;
    private ScanCoverage coverage;
    private List<MigrationItem> items;
    private final Map<Category, List<MigrationItem>> byCategory = new EnumMap<>(Category.class);
    private MigrationItem packOrder;
    private boolean exporting;
    private Runnable refresh;
    private Consumer<MigrationItem> warn;

    private static String reason(ScanCoverage.Status state) {
        return L10n.tr("gtnhclienttweaks.migration.scope." + state.name());
    }

    private void inactive(List<Row> rows, String label, ScanCoverage.Status state) {
        boolean warning = state == ScanCoverage.Status.BASELINE || state == ScanCoverage.Status.READ
            || state == ScanCoverage.Status.PARSE || state == ScanCoverage.Status.SKIPPED
            || state == ScanCoverage.Status.INVALID || state == ScanCoverage.Status.WORLD_READ;
        Row row = new Row(label, reason(state), UiChrome.TEXT_MUTED, null, "", null);
        row.compact = !warning;
        row.descColor = warning ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_MUTED;
        row.inspectKey = "inactive:" + label;
        row.detailCard = new DetailRenderer.DetailCard(label, row.color).addText(row.description, row.descColor);
        rows.add(row);
    }

    void reset() {
        packOrderManualOff = false;
    }

    void render(List<MigrationItem> items, List<Row> rows, boolean exporting, ScanCoverage coverage,
                Runnable refresh, Consumer<MigrationItem> warn) {
        this.coverage = coverage;
        this.items = items;
        this.exporting = exporting;
        this.refresh = refresh;
        this.warn = warn;
        byCategory.clear();
        packOrder = null;
        for (MigrationItem item : items) {
            if (item.category == Category.PACK_ORDER) packOrder = item;
            else byCategory.computeIfAbsent(item.category, c -> new ArrayList<>()).add(item);
        }
        if (packOrder != null) byCategory.computeIfAbsent(Category.PACKS, c -> new ArrayList<>()).add(0, packOrder);
        selectionRows(rows);
    }

    private List<MigrationItem> category(Category cat) {
        return byCategory.getOrDefault(cat, Collections.emptyList());
    }

    private void worlds(List<Row> rows) {
        List<MigrationItem> worlds = category(Category.WORLD);
        String title = L10n.tr("gtnhclienttweaks.migration.group.singleplayer");
        branch(rows, "worlds", title, L10n.tr("gtnhclienttweaks.migration.group.singleplayerDesc"),
            worlds, children -> worldRows(children, worlds), Category.WORLD);
    }

    private void worldRows(List<Row> rows, List<MigrationItem> worlds) {
        for (MigrationItem it : worlds) {
            String desc = size(it.bytes);
            if (it.lastModified > 0) desc += " | " + formatFullDate(it.lastModified);
            String label = worldName(it);
            Row row = new Row(label, desc, it.selected() ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                () -> { it.choose(!it.selected()); refresh.run(); }, "", null);
            row.mark(it.selected(), false);
            row.inspectKey = "world:" + it.sourceKey;
            DetailRenderer.DetailCard worldCard = new DetailRenderer.DetailCard(worldName(it),
                it.selected() ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY)
                .add(L10n.tr("gtnhclienttweaks.migration.detail.label.status"),
                    L10n.tr(it.selected() ? "gtnhclienttweaks.migration.detail.selected"
                        : "gtnhclienttweaks.migration.detail.unselected"),
                    it.selected() ? UiChrome.ACCENT_GREEN : 0x999999);
            String worldFileInfo = size(it.bytes);
            if (it.files.size() > 1) {
                worldFileInfo += " | " + L10n.tr("gtnhclienttweaks.migration.detail.fileCount", it.files.size());
            }
            if (it.lastModified > 0) {
                worldFileInfo += " | " + formatFullDate(it.lastModified);
            }
            worldCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.fileInfo"), worldFileInfo, UiChrome.TEXT_SUB);
            List<String> compLines = new ArrayList<>();
            for (MigrationItem.Companion part : MigrationItem.Companion.values()) {
                if (!it.available(part)) continue;
                compLines.add((it.includes(part) ? "[✓] " : "[  ] ") + companionName(part));
            }
            if (!compLines.isEmpty()) {
                worldCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.companions"),
                    String.join("\n", compLines), UiChrome.TEXT_SUB);
            }
            worldCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                L10n.tr(exporting ? "gtnhclienttweaks.migration.detail.worldExportAction"
                    : "gtnhclienttweaks.migration.world.copyHint"), UiChrome.TEXT_SUB);
            worldCard.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"), it.sourceRelDir, 0x8c8c8c);
            row.detailCard = worldCard;
            rows.add(row);
            if (!compLines.isEmpty()) row.children = children -> companions(children, it);
        }
    }

    private void companions(List<Row> rows, MigrationItem it) {
        for (MigrationItem.Companion part : MigrationItem.Companion.values()) {
            if (!it.available(part)) continue;
            if (!it.selected()) {
                Row disabled = new Row(companionName(part), L10n.tr("gtnhclienttweaks.migration.select.worldFirst"),
                    UiChrome.TEXT_MUTED, null, "", null);
                disabled.inspectKey = "comp:" + it.sourceKey + ":" + part.name();
                disabled.detailCard = new DetailRenderer.DetailCard(worldName(it), UiChrome.TEXT_PRIMARY)
                    .addText(disabled.description, UiChrome.TEXT_SUB);
                rows.add(disabled);
                continue;
            }
            boolean on = it.includes(part);
            String partDesc = L10n.tr(part == MigrationItem.Companion.NODES ? "gtnhclienttweaks.migration.world.checkNodes"
                : part == MigrationItem.Companion.PROSPECTING ? "gtnhclienttweaks.migration.world.accounts"
                : "gtnhclienttweaks.migration.world.linked");
            Row child = new Row(companionName(part),
                partDesc,
                on ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                () -> { it.include(part, !on); refresh.run(); }, "", null);
            child.mark(on, false);
            child.inspectKey = "comp:" + it.sourceKey + ":" + part.name();
            child.detailCard = new DetailRenderer.DetailCard(companionName(part),
                on ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY)
                .add(L10n.tr("gtnhclienttweaks.migration.detail.label.status"),
                    L10n.tr(on ? "gtnhclienttweaks.migration.detail.selected"
                        : "gtnhclienttweaks.migration.detail.unselected"),
                    on ? UiChrome.ACCENT_GREEN : 0x999999)
                .add(L10n.tr("gtnhclienttweaks.migration.detail.label.parentWorld"), worldName(it), UiChrome.TEXT_SUB)
                .add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), partDesc, UiChrome.TEXT_SUB);
            rows.add(child);
        }
    }

    private void preferences(List<Row> rows, String key, Category... categories) {
        List<MigrationItem> group = new ArrayList<>();
        for (Category cat : categories) group.addAll(category(cat));
        String prefix = "gtnhclienttweaks.migration.group." + key;
        if (group.isEmpty()) {
            ScanCoverage.Status state = ScanCoverage.Status.NONE;
            for (Category cat : categories) {
                ScanCoverage.Status value = coverage.status(cat);
                if (value == ScanCoverage.Status.AVAILABLE) continue;
                if (value != ScanCoverage.Status.NONE) state = value;
                if (value == ScanCoverage.Status.READ || value == ScanCoverage.Status.PARSE
                        || value == ScanCoverage.Status.SKIPPED) break;
            }
            inactive(rows, L10n.tr(prefix), state);
        } else {
            branch(rows, key, L10n.tr(prefix), L10n.tr(prefix + "Desc"), group, children -> {
                for (Category cat : categories) {
                    List<MigrationItem> data = category(cat);
                    if (data.isEmpty()) inactive(children, cat.tag(), coverage.status(cat));
                    else leaves(children, data);
                    coverage.fileErrors(cat).forEach((path, status) -> inactive(children, path, status));
                }
            });
        }
        Row parent = rows.get(rows.size() - 1);
        for (Category cat : categories) {
            coverage.fileErrors(cat).forEach((path, status) ->
                parent.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
            if (group.isEmpty()) parent.detailCard.add(cat.tag(), reason(coverage.status(cat)), UiChrome.TEXT_SUB);
        }
    }

    private void selectionRows(List<Row> rows) {
        List<MigrationItem> multiplayer = new ArrayList<>(), extras = new ArrayList<>();
        // The detail summary and the expanded rows follow the same category order.
        for (Category cat : Category.ONLINE) multiplayer.addAll(category(cat));
        for (Category cat : Category.values()) if (cat.extra()) extras.addAll(category(cat));
        List<MigrationItem> customCfgs = category(Category.CUSTOM_CFG);

        preferences(rows, "personal", Category.GAME, Category.KEYS);
        preferences(rows, "modPrefs", Category.TWEAKS, Category.NEI_PREFS, Category.MAP_PREFS, Category.NEI_GLOBAL);
        branch(rows, "multiplayer", L10n.tr("gtnhclienttweaks.migration.group.multiplayer"),
            L10n.tr("gtnhclienttweaks.migration.group.multiplayerDesc"), multiplayer, children -> {
                for (Category cat : Category.ONLINE) {
                    List<MigrationItem> list = category(cat);
                    branch(children, "online:" + cat.name(), cat.tag(), onlinePolicy(cat, exporting),
                        list, entries -> leaves(entries, list), cat);
                }
            }, Category.ONLINE.toArray(new Category[0]));
        worlds(rows);
        branch(rows, "customCfg", L10n.tr("gtnhclienttweaks.migration.group.customCfg"),
            L10n.tr("gtnhclienttweaks.migration.group.customCfgDesc"), customCfgs, children -> {
                leaves(children, customCfgs);
                coverage.problems().forEach((path, state) -> inactive(children, path, state));
                coverage.matching().forEach((path, state) -> inactive(children, path, state));
            });
        branch(rows, "extras", L10n.tr("gtnhclienttweaks.migration.group.extras"),
            L10n.tr("gtnhclienttweaks.migration.group.extrasDesc"), extras, children -> {
                for (Category cat : Category.values()) if (cat.extra()) {
                    List<MigrationItem> list = category(cat);
                    MigrationItem order = cat == Category.PACKS ? packOrder : null;
                    String folderDesc = order != null
                        ? L10n.tr("gtnhclienttweaks.migration.group.packsDesc", order.activePacks.size())
                        : L10n.tr("gtnhclienttweaks.migration.group.extrasFolder");
                    branch(children, "extra:" + cat.name(), cat.tag(), folderDesc, list, entries -> leaves(entries, list));
                }
            });
    }

    private void branch(List<Row> rows, String key, String label, String desc, List<MigrationItem> list,
                        Consumer<List<Row>> children, Category... observed) {
        Map<String, ScanCoverage.Status> errors = new LinkedHashMap<>();
        for (Category cat : observed) errors.putAll(coverage.fileErrors(cat));
        if (list.isEmpty()) {
            ScanCoverage.Status state = ScanCoverage.Status.NONE;
            if ("customCfg".equals(key)) {
                state = coverage.problems().isEmpty() ? coverage.status(Category.CUSTOM_CFG)
                    : coverage.problems().values().iterator().next();
            }
            if (!errors.isEmpty()) state = errors.values().iterator().next();
            inactive(rows, label, state);
            Row row = rows.get(rows.size() - 1);
            errors.forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
            if ("customCfg".equals(key)) {
                coverage.problems().forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
                coverage.matching().forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.TEXT_SUB));
            }
            return;
        }
        SelectionGroup group = new SelectionGroup(list);
        Runnable toggle = () -> {
            if ("extras".equals(key) || "extra:PACKS".equals(key)) packOrderManualOff = false;
            group.toggle();
            refresh.run();
        };
        Row row = group.row(label, desc, toggle, errors.size());
        row.inspectKey = "branch:" + key;
        row.children = entries -> {
            // Multiplayer lists its failed paths in the corresponding subcategory.
            if (observed.length == 1) errors.forEach((path, failure) -> inactive(entries, path, failure));
            children.accept(entries);
        };
        errors.forEach((path, failure) -> row.detailCard.addPath(reason(failure), path, UiChrome.ACCENT_GOLD));
        rows.add(row);
    }

    private void preferenceFiles(List<Row> rows, MigrationItem item, String title, int color, Runnable choose) {
        if (item.filePreviews.size() == 1) {
            String path = item.filePreviews.keySet().iterator().next();
            preferenceFile(rows, item, path, title);
            return;
        }
        Row parent = new Row(title, L10n.tr("gtnhclienttweaks.migration.detail.fileCount", item.filePreviews.size()), color, choose, "", null);
        parent.mark(item.selected(), item.partial());
        parent.rightMeta = item.selectedSettingCount() + "/" + item.settingCount();
        parent.inspectKey = "files:" + item.category.name();
        parent.children = children -> {
            List<String> paths = new ArrayList<>(item.filePreviews.keySet());
            paths.sort(Comparator.comparing(path -> item.filePreviews.get(path).changes.isEmpty()));
            for (String path : paths) preferenceFile(children, item, path, null);
        };
        parent.detailCard = new DetailRenderer.DetailCard(name(item), color)
            .addText(SettingRows.summary(item), UiChrome.TEXT_PRIMARY)
            .addText(L10n.tr("gtnhclienttweaks.migration.detail.fileCount", item.files.size()), UiChrome.TEXT_SUB)
            .addText(L10n.tr("gtnhclienttweaks.migration.select.filesHint"), UiChrome.TEXT_SUB);
        if (item.bytes > 0) parent.detailCard.divide().addText(size(item.bytes), UiChrome.TEXT_MUTED);
        rows.add(parent);
    }

    private void preferenceFile(List<Row> rows, MigrationItem item, String path, String title) {
        MigrationItem.FilePreview preview = item.filePreviews.get(path);
        int total = preview.changes.size(), selected = item.selectedCount(path);
        String filename = path.substring(path.lastIndexOf('/') + 1);
        List<String> counts = new ArrayList<>();
        if (title != null) counts.add(filename);
        if (preview.same > 0) counts.add(L10n.tr("gtnhclienttweaks.migration.diff.same", preview.same));
        if (preview.skipped > 0) counts.add(L10n.tr("gtnhclienttweaks.migration.diff.skipped", preview.skipped));
        int fileColor = total == 0 ? UiChrome.TEXT_MUTED : selected > 0 ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY;
        Row file = new Row(title != null ? title : filename, String.join(" | ", counts), fileColor,
            total == 0 ? null : () -> { item.toggleFile(path); refresh.run(); }, "", null);
        if (total > 0) {
            file.mark(selected > 0, selected > 0 && selected < total);
            file.rightMeta = selected + "/" + total;
        }
        file.inspectKey = "file:" + item.category.name() + ":" + path;
        file.editSettings = total > 0;
        file.compact = total == 0 && preview.skipped == 0;
        if (preview.skipped > 0) file.descColor = UiChrome.ACCENT_GOLD;
        file.detailCard = new DetailRenderer.DetailCard(path, fileColor);
        if (file.editSettings) addSettings(file.detailCard, item, path, exporting, refresh);
        else file.detailCard.addText(file.description, file.descColor);
        rows.add(file);
    }

    private void leaves(List<Row> rows, List<MigrationItem> list) {
        for (MigrationItem it : list) {
            boolean risk = it.risk() != null;
            String label = name(it);
            String desc = !exporting && it.importSummary != null ? it.importSummary : it.detailSummary;
            if (it.category == Category.PACK_ORDER && !risk) {
                desc = exporting ? it.detailSummary : MigrationEngine.previewPackOrder(it, items);
            }
            boolean file = it.category.extra() || it.category == Category.JM_MP
                || it.category == Category.VP_CLIENT || it.category == Category.TC_NODES;
            if (it.category == Category.SERVERS_DAT) desc = it.sourceKey;
            if (file && !risk) {
                desc = size(it.bytes) + (it.lastModified > 0 ? " | " + formatRecentDate(it.lastModified) : "");
                if (!it.category.extra()) desc += " | " + it.detailSummary;
                if (it.category == Category.PACKS && it.packOrder > 0) {
                    desc = L10n.tr("gtnhclienttweaks.migration.pack.active", it.packOrder) + " | " + desc;
                }
            }
            int color = it.selected() ? UiChrome.ACCENT_GREEN : risk ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
            boolean editable = SettingRows.available(it);
            boolean partial = it.partial();
            if (editable) desc = SettingRows.summary(it);
            if (risk) desc = L10n.tr(it.selected() ? "gtnhclienttweaks.migration.detail.confirmed"
                : "gtnhclienttweaks.migration.detail.pending") + " | " + it.risk();
            Runnable choose = () -> {
                if (!it.selected() && risk) {
                    warn.accept(it);
                } else {
                    it.choose(!it.selected() || partial);
                    if (it.category == Category.PACK_ORDER) {
                        packOrderManualOff = !it.selected();
                    } else if (it.category == Category.PACKS && it.selected() && it.packOrder > 0 && !packOrderManualOff) {
                        if (packOrder != null) packOrder.choose(true);
                    }
                    refresh.run();
                }
            };
            if (editable && it.category.personal()) {
                preferenceFiles(rows, it, label, color, choose);
                continue;
            }
            Row row = new Row(label, desc, color, choose, "", null);
            row.mark(it.selected(), partial);
            row.editSettings = editable;
            rows.add(row);
            row.inspectKey = "leaf:" + it.category.name() + ":" + it.sourceKey + ":" + it.sourceRelDir;
            DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(label, color);
            if (risk) {
                row.descColor = it.selected() ? UiChrome.TEXT_SUB : UiChrome.ACCENT_GOLD;
                card.accentBorder = 0xffb8862b;
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.risk"), it.risk(), UiChrome.ACCENT_GOLD);
            }
            String selection = L10n.tr(partial ? "gtnhclienttweaks.migration.detail.partial"
                : it.selected() ? "gtnhclienttweaks.migration.detail.selected"
                : "gtnhclienttweaks.migration.detail.unselected");
            if (it.category.personal() || it.category == Category.CUSTOM_CFG) card.selection = selection;
            else card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.status"), selection,
                it.selected() ? UiChrome.ACCENT_GREEN : 0x999999);
            if (it.category == Category.SERVERS_DAT) {
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.serverAddr"), it.sourceKey, UiChrome.TEXT_SUB);
                if (it.detailSummary != null && !it.detailSummary.isEmpty() && !it.detailSummary.equals(it.sourceKey)) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                    onlinePolicy(Category.SERVERS_DAT, exporting), UiChrome.TEXT_SUB);
            } else if (it.category == Category.PACK_ORDER) {
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"), desc, UiChrome.TEXT_SUB);
                if (!it.activePacks.isEmpty()) {
                    StringBuilder orderList = new StringBuilder();
                    int shown = 0;
                    for (int i = it.activePacks.size() - 1; i >= 0; i--) {
                        if (shown == 10) {
                            orderList.append("\n...");
                            break;
                        }
                        if (orderList.length() > 0) orderList.append('\n');
                        orderList.append('#').append(it.activePacks.size() - i).append(' ').append(it.activePacks.get(i));
                        shown++;
                    }
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.packOrder"), orderList.toString(), 0xd0d0d0);
                }
            } else if (it.category.personal() || it.category == Category.CUSTOM_CFG) {
                if (it.category == Category.CUSTOM_CFG)
                    card.addText(L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"), 0xe6c87a);
                if (editable) addSettings(card, it, it.sourceRelDir, exporting, refresh);
                if (it.bytes > 0 || it.lastModified > 0)
                    card.divide().addText(size(it.bytes) + (it.lastModified > 0 ? "  |  " + formatFullDate(it.lastModified) : ""), 0x98a6af);
            } else if (it.category == Category.JM_MP || it.category == Category.VP_CLIENT || it.category == Category.TC_NODES) {
                if (it.detailSummary != null && !it.detailSummary.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                if (it.category == Category.VP_CLIENT && it.playerUuid != null && !it.playerUuid.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.playerUuid"), it.playerUuid, 0xa8a8a8);
                }
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                    onlinePolicy(it.category, exporting), UiChrome.TEXT_SUB);
            } else if (it.category == Category.NEI_GLOBAL) {
                if (it.detailSummary != null && !it.detailSummary.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.sourceEntries"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                    L10n.tr(exporting ? "gtnhclienttweaks.migration.detail.exportAction"
                        : "gtnhclienttweaks.migration.policy.neiGlobal"), UiChrome.TEXT_SUB);
            } else {
                if (it.category == Category.PACKS && it.packOrder > 0) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.packOrder"),
                        L10n.tr("gtnhclienttweaks.migration.detail.packActiveOrder", it.packOrder), UiChrome.TEXT_SUB);
                }
                if (it.detailSummary != null && !it.detailSummary.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                    L10n.tr(exporting ? "gtnhclienttweaks.migration.review.extraExport"
                        : "gtnhclienttweaks.migration.review.extraImport"), UiChrome.TEXT_SUB);
            }
            if (!it.category.personal() && it.category != Category.CUSTOM_CFG && it.category != Category.PACK_ORDER && (it.lastModified > 0 || it.bytes > 0 || it.files.size() > 1)) {
                List<String> infoParts = new ArrayList<>();
                if (it.bytes > 0 || it.lastModified > 0) infoParts.add(size(it.bytes));
                if (it.files.size() > 1) {
                    infoParts.add(L10n.tr("gtnhclienttweaks.migration.detail.fileCount", it.files.size()));
                }
                if (it.lastModified > 0) infoParts.add(formatFullDate(it.lastModified));
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.fileInfo"),
                    String.join(" | ", infoParts), UiChrome.TEXT_SUB);
            }
            if (!it.category.personal() && it.category != Category.CUSTOM_CFG) {
                card.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"), it.sourceRelDir, 0x8c8c8c);
                if (it.files.size() > 1 && it.files.size() <= 4) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.files"),
                        String.join("\n", it.files), 0x8c8c8c);
                }
            }
            row.detailCard = card;
        }
    }
}
