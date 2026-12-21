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
import java.util.function.IntConsumer;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Selection tree and its interactions. Navigation and worker lifetime belong to the screen. */
final class SelectionTree {
    private final Set<String> expanded = new HashSet<>();
    boolean packOrderManualOff;
    private ScanCoverage coverage;

    private static String reason(ScanCoverage.Status state) {
        return L10n.tr("gtnhclienttweaks.migration.scope." + state.name());
    }

    private void inactive(String label, ScanCoverage.Status state, int depth) {
        boolean warning = state == ScanCoverage.Status.BASELINE || state == ScanCoverage.Status.READ
            || state == ScanCoverage.Status.PARSE || state == ScanCoverage.Status.SKIPPED
            || state == ScanCoverage.Status.INVALID || state == ScanCoverage.Status.WORLD_READ;
        Row row = new Row(label, reason(state), UiChrome.TEXT_MUTED, null, "", null);
        row.compact = !warning;
        row.descColor = warning ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_MUTED;
        row.depth = depth;
        row.inspectKey = "inactive:" + label;
        row.detailCard = new DetailRenderer.DetailCard(label, row.color).addText(row.description, row.descColor);
        rows.add(row);
    }

    private List<MigrationItem> items;
    private List<Row> rows;
    private boolean exporting;
    private Runnable refresh;
    private IntConsumer reveal;
    private Consumer<MigrationItem> warn;

    void reset() {
        expanded.clear();
        packOrderManualOff = false;
    }

    void render(List<MigrationItem> items, List<Row> rows, boolean exporting, ScanCoverage coverage,
                Runnable refresh, IntConsumer reveal, Consumer<MigrationItem> warn) {
        this.coverage = coverage;
        this.items = items;
        this.rows = rows;
        this.exporting = exporting;
        this.refresh = refresh;
        this.reveal = reveal;
        this.warn = warn;
        selectionRows();
    }

    private MigrationItem packOrderItem() {
        for (MigrationItem it : items) if (it.category == Category.PACK_ORDER) return it;
        return null;
    }

    private void worlds() {
        List<MigrationItem> worlds = records(items, Category.WORLD);
        String title = L10n.tr("gtnhclienttweaks.migration.group.singleplayer");
        if (!branch("worlds", title, L10n.tr("gtnhclienttweaks.migration.group.singleplayerDesc"),
                worlds, 0, Category.WORLD)) return;
        for (MigrationItem it : worlds) {
            String desc = size(it.bytes);
            if (it.lastModified > 0) desc += " | " + formatFullDate(it.lastModified);
            String label = (it.selected() ? "[✓] " : "[  ] ") + worldName(it);
            Row row = new Row(label, desc, it.selected() ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                () -> { it.choose(!it.selected()); refresh.run(); }, "", null);
            row.depth = 1;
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
            worldCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.fileInfo"), worldFileInfo, 0x7ec8e3);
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
            if (!it.selected()) continue;
            for (MigrationItem.Companion part : MigrationItem.Companion.values()) {
                if (!it.available(part)) continue;
                boolean on = it.includes(part);
                String partDesc = L10n.tr(part == MigrationItem.Companion.NODES ? "gtnhclienttweaks.migration.world.checkNodes"
                    : part == MigrationItem.Companion.PROSPECTING ? "gtnhclienttweaks.migration.world.accounts"
                    : "gtnhclienttweaks.migration.world.linked");
                Row child = new Row((on ? "[✓] " : "[  ] ") + companionName(part),
                    partDesc,
                    on ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                    () -> { it.include(part, !on); refresh.run(); }, "", null);
                child.depth = 2;
                child.inspectKey = "comp:" + it.sourceKey + ":" + part.name();
                child.detailCard = new DetailRenderer.DetailCard(companionName(part),
                    on ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY)
                    .add(L10n.tr("gtnhclienttweaks.migration.detail.label.status"),
                        L10n.tr(on ? "gtnhclienttweaks.migration.detail.selected"
                            : "gtnhclienttweaks.migration.detail.unselected"),
                        on ? UiChrome.ACCENT_GREEN : 0x999999)
                    .add(L10n.tr("gtnhclienttweaks.migration.detail.label.parentWorld"), worldName(it), 0x7ec8e3)
                    .add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), partDesc, UiChrome.TEXT_SUB);
                rows.add(child);
            }
        }
    }

    private void preferences(String key, Category... categories) {
        List<MigrationItem> group = new ArrayList<>();
        for (Category cat : categories) group.addAll(records(items, cat));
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
            inactive(L10n.tr(prefix), state, 0);
        }
        boolean open = !group.isEmpty() && branch(key, L10n.tr(prefix), L10n.tr(prefix + "Desc"), group, 0);
        Row parent = rows.get(rows.size() - 1);
        for (Category cat : categories) {
            coverage.fileErrors(cat).forEach((path, status) ->
                parent.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
        }
        if (!open && !group.isEmpty()) return;
        for (Category cat : categories) {
            List<MigrationItem> data = records(group, cat);
            if (!data.isEmpty()) {
                leaves(data, 1);
                coverage.fileErrors(cat).forEach((path, status) -> inactive(path, status, 1));
            } else {
                if (open) inactive(cat.tag(), coverage.status(cat), 1);
                else parent.detailCard.add(cat.tag(), reason(coverage.status(cat)), UiChrome.TEXT_SUB);
            }
        }
    }

    private void selectionRows() {
        List<MigrationItem> multiplayer = new ArrayList<>(), extras = new ArrayList<>();
        List<MigrationItem> customCfgs = new ArrayList<>();
        for (MigrationItem it : items) {
            if (it.category == Category.WORLD) continue;
            if (it.category.online()) multiplayer.add(it);
            else if (it.category == Category.CUSTOM_CFG) customCfgs.add(it);
            else if (!it.category.preference()) extras.add(it);
        }

        preferences("personal", Category.GAME, Category.KEYS);
        preferences("modPrefs", Category.TWEAKS, Category.NEI_PREFS, Category.MAP_PREFS, Category.NEI_GLOBAL);
        if (branch("multiplayer", L10n.tr("gtnhclienttweaks.migration.group.multiplayer"),
                L10n.tr("gtnhclienttweaks.migration.group.multiplayerDesc"), multiplayer, 0,
                Category.ONLINE.toArray(new Category[0]))) {
            for (Category cat : Category.ONLINE) {
                List<MigrationItem> list = records(multiplayer, cat);
                if (branch("online:" + cat.name(), cat.tag(), onlinePolicy(cat, exporting), list, 1, cat)) {
                    leaves(list, 2);
                }
            }
        }
        worlds();
        if (branch("customCfg", L10n.tr("gtnhclienttweaks.migration.group.customCfg"),
                L10n.tr("gtnhclienttweaks.migration.group.customCfgDesc"), customCfgs, 0)) {
            leaves(customCfgs, 1);
            coverage.problems().forEach((path, state) -> inactive(path, state, 1));
            coverage.matching().forEach((path, state) -> inactive(path, state, 1));
        }
        if (branch("extras", L10n.tr("gtnhclienttweaks.migration.group.extras"),
                L10n.tr("gtnhclienttweaks.migration.group.extrasDesc"), extras, 0)) {
            for (Category cat : Category.values()) if (cat.extra()) {
                List<MigrationItem> list = new ArrayList<>();
                if (cat == Category.PACKS) list.addAll(records(extras, Category.PACK_ORDER));
                list.addAll(records(extras, cat));
                MigrationItem order = cat == Category.PACKS ? packOrderItem() : null;
                String folderDesc = order != null
                    ? L10n.tr("gtnhclienttweaks.migration.group.packsDesc", order.activePacks.size())
                    : L10n.tr("gtnhclienttweaks.migration.group.extrasFolder");
                if (branch("extra:" + cat.name(), cat.tag(), folderDesc, list, 1)) leaves(list, 2);
            }
        }
    }

    private Runnable disclosure(String key, boolean open) {
        int index = rows.size();
        return () -> {
            if (open) expanded.remove(key);
            else {
                expanded.add(key);
                reveal.accept(index);
            }
            refresh.run();
        };
    }

    private boolean branch(String key, String label, String desc, List<MigrationItem> list, int depth,
                           Category... observed) {
        Map<String, ScanCoverage.Status> errors = new LinkedHashMap<>();
        for (Category cat : observed) errors.putAll(coverage.fileErrors(cat));
        if (list.isEmpty()) {
            ScanCoverage.Status state = ScanCoverage.Status.NONE;
            if ("customCfg".equals(key)) {
                state = coverage.problems().isEmpty() ? coverage.status(Category.CUSTOM_CFG)
                    : coverage.problems().values().iterator().next();
            }
            if (!errors.isEmpty()) state = errors.values().iterator().next();
            inactive(label, state, depth);
            Row row = rows.get(rows.size() - 1);
            errors.forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
            if ("customCfg".equals(key)) {
                coverage.problems().forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
                coverage.matching().forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.TEXT_SUB));
            }
            return false;
        }
        int n = count(list);
        int manual = 0, pending = 0;
        for (MigrationItem item : list) {
            if (item.risk() == null) continue;
            manual++;
            if (!item.selected()) pending++;
        }
        boolean reviewOnly = manual == list.size();
        boolean hasWarnings = pending > 0 || !errors.isEmpty();
        boolean open = expanded.contains(key);
        boolean partial = list.stream().anyMatch(MigrationItem::partial);
        Runnable expand = disclosure(key, open);
        // The parent checkbox cannot grant or revoke per-item consent.
        int selectedSafe = n - (manual - pending);
        boolean selectSafe = partial || selectedSafe < list.size() - manual;
        Runnable toggle = () -> {
            if ("extras".equals(key) || "extra:PACKS".equals(key)) packOrderManualOff = false;
            for (MigrationItem it : list) if (it.risk() == null) it.choose(selectSafe);
            refresh.run();
        };
        String prefix = n == 0 ? "[  ] " : n == list.size() && !partial ? "[✓] " : "[-] ";
        int color = reviewOnly && pending > 0 ? UiChrome.ACCENT_GOLD
            : n > 0 ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY;
        String status = "";
        if (manual > 0) {
            status = pending > 0 ? L10n.tr("gtnhclienttweaks.migration.group.pending", pending)
                : L10n.tr("gtnhclienttweaks.migration.group.confirmed", manual);
        }
        if (!errors.isEmpty()) {
            if (!status.isEmpty()) status += " | ";
            status += L10n.tr("gtnhclienttweaks.migration.scope.failures", errors.size());
        }
        Row row = new Row((reviewOnly ? "" : prefix) + label + " (" + n + "/" + list.size() + ")",
            status.isEmpty() ? desc : status, color, reviewOnly ? expand : toggle,
            open ? "\u25bc" : "\u25c0", expand);
        if (hasWarnings) row.descColor = UiChrome.ACCENT_GOLD;
        row.depth = depth;
        row.inspectKey = "branch:" + key;
        DetailRenderer.DetailCard branchCard = new DetailRenderer.DetailCard(label,
            hasWarnings ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY);
        if (hasWarnings) branchCard.accentBorder = 0xffb8862b;
        if (!status.isEmpty()) branchCard.addText(status, row.descColor);
        branchCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), desc, UiChrome.TEXT_SUB);
        long selBytes = selectedBytes(list, true);
        long allBytes = selectedBytes(list, false);
        String selText;
        if (selBytes > 0L) {
            selText = L10n.tr("gtnhclienttweaks.migration.detail.selectedWithSize", n, list.size(), size(selBytes));
        } else if (allBytes > 0L) {
            selText = n + "/" + list.size() + " ("
                + L10n.tr("gtnhclienttweaks.migration.detail.groupTotalSize", size(allBytes)) + ")";
        } else {
            selText = n + "/" + list.size();
        }
        branchCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.selection"), selText,
            hasWarnings ? UiChrome.ACCENT_GOLD : n > 0 ? UiChrome.ACCENT_GREEN : 0x999999);
        Map<Category, int[]> catCounts = new LinkedHashMap<>();
        for (MigrationItem it : list) {
            int[] pair = catCounts.computeIfAbsent(it.category, c -> new int[2]);
            pair[1]++;
            if (it.selected()) pair[0]++;
        }
        if (catCounts.size() > 1) {
            List<String> catLines = new ArrayList<>(catCounts.size());
            for (Map.Entry<Category, int[]> entry : catCounts.entrySet()) {
                int[] pair = entry.getValue();
                catLines.add(entry.getKey().tag() + " (" + pair[0] + "/" + pair[1] + ")");
            }
            branchCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.items"),
                String.join("\n", catLines), UiChrome.TEXT_SUB);
        } else if (catCounts.size() == 1 && (catCounts.containsKey(Category.CUSTOM_CFG)
                || catCounts.containsKey(Category.WORLD))) {
            List<String> names = new ArrayList<>();
            int limit = Math.min(8, list.size());
            for (int i = 0; i < limit; i++) {
                MigrationItem it = list.get(i);
                names.add(it.category == Category.WORLD ? worldName(it) : name(it));
            }
            if (list.size() > limit) names.add("...");
            branchCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.items"),
                String.join("\n", names), UiChrome.TEXT_SUB);
        }
        String hint = reviewOnly ? "riskBranchHint" : manual > 0 ? "mixedBranchHint" : "branchHint";
        branchCard.addText(L10n.tr("gtnhclienttweaks.migration.detail." + hint), 0x999999);
        errors.forEach((path, failure) -> branchCard.addPath(reason(failure), path, UiChrome.ACCENT_GOLD));
        row.detailCard = branchCard;
        row.sideOnlyDetail = manual == 0 && errors.isEmpty();
        rows.add(row);
        // Multiplayer has a second level of branches, each responsible for its own failed files.
        if (open && observed.length == 1) errors.forEach((path, failure) -> inactive(path, failure, depth + 1));
        return open;
    }

    private void preferenceFiles(MigrationItem item, int depth, String title, int color, Runnable choose) {
        String id = "files:" + item.category.name();
        boolean open = expanded.contains(id);
        Row parent = new Row(title, SettingRows.summary(item), color, choose,
            open ? "\u25bc" : "\u25c0", disclosure(id, open));
        parent.depth = depth;
        parent.inspectKey = id;
        parent.sideOnlyDetail = true;
        parent.detailCard = new DetailRenderer.DetailCard(name(item), color)
            .addText(parent.description, UiChrome.TEXT_PRIMARY)
            .addText(L10n.tr("gtnhclienttweaks.migration.detail.fileCount", item.files.size()), UiChrome.TEXT_SUB)
            .addText(L10n.tr("gtnhclienttweaks.migration.select.filesHint"), UiChrome.TEXT_SUB);
        if (item.bytes > 0) parent.detailCard.divide().addText(size(item.bytes), UiChrome.TEXT_MUTED);
        rows.add(parent);
        if (!open) return;

        // Partition by availability, never by selection: clearing a file must not move it.
        List<String> paths = new ArrayList<>(item.filePreviews.keySet());
        paths.sort(Comparator.comparing(path -> item.filePreviews.get(path).changes.isEmpty()));
        for (String path : paths) {
            MigrationItem.FilePreview preview = item.filePreviews.get(path);
            int total = preview.changes.size(), selected = item.selectedCount(path);
            String filename = path.substring(path.lastIndexOf('/') + 1);
            List<String> counts = new ArrayList<>();
            if (total > 0) counts.add(selected + "/" + total);
            if (preview.same > 0) counts.add(L10n.tr("gtnhclienttweaks.migration.diff.same", preview.same));
            if (preview.skipped > 0) counts.add(L10n.tr("gtnhclienttweaks.migration.diff.skipped", preview.skipped));
            String prefix = total == 0 ? "" : selected == 0 ? "[  ] " : selected == total ? "[✓] " : "[-] ";
            int fileColor = total == 0 ? UiChrome.TEXT_MUTED : selected > 0 ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY;
            Row file = new Row(prefix + filename, String.join(" | ", counts), fileColor,
                total == 0 ? null : () -> { item.toggleFile(path); refresh.run(); }, "", null);
            file.depth = depth + 1;
            file.inspectKey = id + ":" + path;
            file.editSettings = total > 0;
            file.compact = total == 0 && preview.skipped == 0;
            if (preview.skipped > 0) file.descColor = UiChrome.ACCENT_GOLD;
            file.detailCard = new DetailRenderer.DetailCard(path, fileColor);
            if (file.editSettings) addSettings(file.detailCard, item, path, exporting, refresh);
            else file.detailCard.addText(file.description, file.descColor);
            rows.add(file);
        }
    }

    private void leaves(List<MigrationItem> list, int depth) {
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
            String prefix = !it.selected() ? "[  ] " : partial ? "[-] " : "[✓] ";
            Runnable choose = () -> {
                if (!it.selected() && risk) {
                    warn.accept(it);
                } else {
                    it.choose(!it.selected() || partial);
                    if (it.category == Category.PACK_ORDER) {
                        packOrderManualOff = !it.selected();
                    } else if (it.category == Category.PACKS && it.selected() && it.packOrder > 0 && !packOrderManualOff) {
                        MigrationItem order = packOrderItem();
                        if (order != null) order.choose(true);
                    }
                    refresh.run();
                }
            };
            if (editable && it.category.personal()) {
                preferenceFiles(it, depth, prefix + label, color, choose);
                continue;
            }
            Row row = new Row(prefix + label, desc, color, choose, "", null);
            row.editSettings = editable;
            rows.add(row);
            row.depth = depth;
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
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.serverAddr"), it.sourceKey, 0x7ec8e3);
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
                        L10n.tr("gtnhclienttweaks.migration.detail.packActiveOrder", it.packOrder), 0x7ec8e3);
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
                    String.join(" | ", infoParts), 0x7ec8e3);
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
