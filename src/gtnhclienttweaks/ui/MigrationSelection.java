package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.*;
import gtnhclienttweaks.migration.MigrationItem.Category;
import gtnhclienttweaks.ui.MigrationList.Row;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import static gtnhclienttweaks.ui.MigrationDetails.*;

/** Selection tree and its interactions. Navigation and worker lifetime belong to the screen. */
final class MigrationSelection {
    private final Set<String> expanded = new HashSet<>();
    boolean packOrderManualOff;
    Runnable worldsOnly;

    void coverage(ScanCoverage coverage) {
        int index = rows.size();
        String key = "scope";
        boolean open = expanded.contains(key);
        Runnable toggle = () -> {
            if (!expanded.remove(key)) {
                expanded.add(key);
                reveal.accept(index);
            }
            refresh.run();
        };
        int issues = coverage.problems().size();
        for (Category cat : Category.values()) {
            ScanCoverage.Status state = coverage.status(cat);
            if (state == ScanCoverage.Status.BASELINE
                    || (state == ScanCoverage.Status.SKIPPED && cat != Category.CUSTOM_CFG)) issues++;
        }
        String prefix = "gtnhclienttweaks.migration.scope.";
        String title = L10n.tr(prefix + "title");
        String summary = L10n.tr(prefix + "summary", Category.values().length, issues);
        Row header = new Row(title, issues > 0 ? L10n.tr(prefix + "issue") : summary,
            issues > 0 ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY, toggle, open ? "▼" : "◀", toggle);
        header.inspectKey = key;
        header.detailCard = new UiChrome.DetailCard(title, header.color).addText(summary, UiChrome.TEXT_SUB);
        rows.add(header);
        if (!open) return;
        coverage.problems().forEach((path, state) -> scopeRow(path, state, true));
        coverage.matching().forEach((path, state) -> scopeRow(path, state, false));
        for (Category cat : Category.values()) {
            ScanCoverage.Status state = coverage.status(cat);
            scopeRow(cat.tag(), state, state == ScanCoverage.Status.BASELINE || state == ScanCoverage.Status.SKIPPED);
        }
    }

    private void scopeRow(String title, ScanCoverage.Status state, boolean warning) {
        String text = L10n.tr("gtnhclienttweaks.migration.scope." + state.name());
        Row row = new Row(title, text, warning ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY, null, "", null);
        row.depth = 1;
        row.inspectKey = "scope:" + title;
        row.detailCard = new UiChrome.DetailCard(title, row.color).addText(text, UiChrome.TEXT_SUB);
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

    void render(List<MigrationItem> items, List<Row> rows, boolean exporting,
                Runnable refresh, IntConsumer reveal, Consumer<MigrationItem> warn) {
        this.items = items;
        this.rows = rows;
        this.exporting = exporting;
        this.refresh = refresh;
        this.reveal = reveal;
        this.warn = warn;
        selectionRows();
    }

    private void info(String title, String description) {
        rows.add(new Row(title, description, UiChrome.TEXT_PRIMARY, null, "", null));
    }

    private MigrationItem packOrderItem() {
        for (MigrationItem it : items) if (it.category == Category.PACK_ORDER) return it;
        return null;
    }

    private void worlds() {
        List<MigrationItem> worlds = records(items, Category.WORLD);
        if (worlds.isEmpty()) return;
        String title = L10n.tr("gtnhclienttweaks.migration.group.singleplayer");
        if (!branch("worlds", title, L10n.tr("gtnhclienttweaks.migration.group.singleplayerDesc"),
                worlds, 0, false)) return;
        if (worldsOnly != null) {
            Row only = new Row(L10n.tr("gtnhclienttweaks.migration.scope.worldOnly"),
                L10n.tr("gtnhclienttweaks.migration.scope.worldHint"), UiChrome.TEXT_PRIMARY, worldsOnly, "", null);
            only.depth = 1;
            rows.add(only);
        }
        for (MigrationItem it : worlds) {
            String desc = size(it.bytes);
            if (it.lastModified > 0) desc += " | " + formatFullDate(it.lastModified);
            String label = (it.selected ? "[✓] " : "[  ] ") + worldName(it);
            Row row = new Row(label, desc, it.selected ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                () -> { it.choose(!it.selected); refresh.run(); }, "", null);
            row.depth = 1;
            row.inspectKey = "world:" + it.sourceKey;
            UiChrome.DetailCard worldCard = new UiChrome.DetailCard(worldName(it),
                it.selected ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY)
                .add(L10n.tr("gtnhclienttweaks.migration.detail.label.status"),
                    L10n.tr(it.selected ? "gtnhclienttweaks.migration.detail.selected"
                        : "gtnhclienttweaks.migration.detail.unselected"),
                    it.selected ? UiChrome.ACCENT_GREEN : 0x999999);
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
            if (!it.selected) continue;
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
                child.detailCard = new UiChrome.DetailCard(companionName(part),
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

    private void selectionRows() {
        List<MigrationItem> personal = new ArrayList<>(), multiplayer = new ArrayList<>();
        List<MigrationItem> extras = new ArrayList<>(), customCfgs = new ArrayList<>(), warnings = new ArrayList<>();
        for (MigrationItem it : items) {
            if (it.category == Category.WORLD) continue;
            if (it.risk() != null) {
                warnings.add(it);
            } else if (it.category.personal() || it.category == Category.NEI_GLOBAL) {
                personal.add(it);
            } else if (online(it.category)) {
                multiplayer.add(it);
            } else if (it.category == Category.CUSTOM_CFG) {
                customCfgs.add(it);
            } else {
                extras.add(it);
            }
        }

        if (branch("personal", L10n.tr("gtnhclienttweaks.migration.group.personal"),
                L10n.tr("gtnhclienttweaks.migration.group.personalDesc"), personal, 0, false)) leaves(personal, 1);
        if (branch("multiplayer", L10n.tr("gtnhclienttweaks.migration.group.multiplayer"),
                L10n.tr("gtnhclienttweaks.migration.group.multiplayerDesc"), multiplayer, 0, false)) {
            for (Category cat : ONLINE) {
                List<MigrationItem> list = records(multiplayer, cat);
                if (branch("online:" + cat.name(), cat.tag(), onlinePolicy(cat, exporting), list, 1, false)) leaves(list, 2);
            }
        }
        worlds();
        if (branch("customCfg", L10n.tr("gtnhclienttweaks.migration.group.customCfg"),
                L10n.tr("gtnhclienttweaks.migration.group.customCfgDesc"), customCfgs, 0, false)) leaves(customCfgs, 1);
        if (branch("extras", L10n.tr("gtnhclienttweaks.migration.group.extras"),
                L10n.tr("gtnhclienttweaks.migration.group.extrasDesc"), extras, 0, false)) {
            for (Category cat : Category.values()) if (cat.extra()) {
                List<MigrationItem> list = new ArrayList<>();
                if (cat == Category.PACKS) list.addAll(records(extras, Category.PACK_ORDER));
                list.addAll(records(extras, cat));
                MigrationItem order = cat == Category.PACKS ? packOrderItem() : null;
                String folderDesc = order != null
                    ? L10n.tr("gtnhclienttweaks.migration.group.packsDesc", order.activePacks.size())
                    : L10n.tr("gtnhclienttweaks.migration.group.extrasFolder");
                if (branch("extra:" + cat.name(), cat.tag(), folderDesc, list, 1, false)) leaves(list, 2);
            }
        }
        if (branch("warnings", L10n.tr("gtnhclienttweaks.migration.group.warnings"),
                L10n.tr("gtnhclienttweaks.migration.group.warningsDesc"), warnings, 0, true)) leaves(warnings, 1);
        if (items.isEmpty()) info(L10n.tr("gtnhclienttweaks.migration.emptyList"),
            L10n.tr("gtnhclienttweaks.migration.emptyListDesc"));
    }

    private boolean branch(String key, String label, String desc, List<MigrationItem> list, int depth, boolean risky) {
        if (list.isEmpty()) return false;
        int n = count(list);
        boolean open = expanded.contains(key);
        boolean partial = list.stream().anyMatch(it -> it.selected && it.category == Category.CUSTOM_CFG
            && it.selectedRuleCount() < it.ruleChanges().size());
        int index = rows.size();
        Runnable expand = () -> {
            if (open) expanded.remove(key);
            else {
                expanded.add(key);
                // Reveal the first child even when expanding the last visible row.
                reveal.accept(index);
            }
            refresh.run();
        };
        Runnable toggle = () -> {
            if ("extras".equals(key) || "extra:PACKS".equals(key)) packOrderManualOff = false;
            for (MigrationItem it : list) it.choose(partial || n < list.size());
            refresh.run();
        };
        String prefix = n == 0 ? "[  ] " : n == list.size() && !partial ? "[✓] " : "[-] ";
        int color = risky ? UiChrome.ACCENT_GOLD : n > 0 ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY;
        Row row = new Row((risky ? "" : prefix) + label + " (" + n + "/" + list.size() + ")",
            desc, color, risky ? expand : toggle,
            open ? "\u25bc" : "\u25c0", expand);
        row.depth = depth;
        row.inspectKey = "branch:" + key;
        UiChrome.DetailCard branchCard = new UiChrome.DetailCard(label,
            risky ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY);
        if (risky) branchCard.accentBorder = 0xffb8862b;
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
            risky ? UiChrome.ACCENT_GOLD : n > 0 ? UiChrome.ACCENT_GREEN : 0x999999);
        Map<Category, int[]> catCounts = new LinkedHashMap<>();
        for (MigrationItem it : list) {
            int[] pair = catCounts.computeIfAbsent(it.category, c -> new int[2]);
            pair[1]++;
            if (it.selected) pair[0]++;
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
        branchCard.addText(L10n.tr(risky
            ? "gtnhclienttweaks.migration.detail.riskBranchHint"
            : "gtnhclienttweaks.migration.detail.branchHint"), 0x999999);
        row.detailCard = branchCard;
        row.sideOnlyDetail = true;
        rows.add(row);
        return open;
    }

    private void leaves(List<MigrationItem> list, int depth) {
        for (MigrationItem it : list) {
            boolean risk = it.risk() != null;
            String label = name(it);
            if (risk && !it.category.personal() && it.category != Category.NEI_GLOBAL)
                label = it.category.tag() + " | " + label;
            String desc = risk ? it.risk() : !exporting && it.importSummary != null ? it.importSummary : it.detailSummary;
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
            int color = it.selected ? UiChrome.ACCENT_GREEN : risk ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
            boolean rules = it.category == Category.CUSTOM_CFG && !risk && !it.ruleChanges().isEmpty();
            String branch = "rules:" + it.sourceRelDir;
            boolean open = rules && expanded.contains(branch);
            int index = rows.size();
            Runnable expandRules = () -> {
                if (!expanded.remove(branch)) {
                    expanded.add(branch);
                    reveal.accept(index);
                }
                refresh.run();
            };
            if (rules) desc = ruleSummary(it);
            String prefix = !it.selected ? "[  ] " : rules && it.selectedRuleCount() < it.ruleChanges().size()
                ? "[-] " : "[✓] ";
            Row row = new Row(prefix + label, desc, color, () -> {
                if (!it.selected && risk) {
                    warn.accept(it);
                } else {
                    it.choose(!it.selected || (rules && it.selectedRuleCount() < it.ruleChanges().size()));
                    if (it.category == Category.PACK_ORDER) {
                        packOrderManualOff = !it.selected;
                    } else if (it.category == Category.PACKS && it.selected && it.packOrder > 0 && !packOrderManualOff) {
                        MigrationItem order = packOrderItem();
                        if (order != null) order.choose(true);
                    }
                    refresh.run();
                }
            }, rules ? (open ? "\u25bc" : "\u25c0") : "", rules ? expandRules : null);
            row.depth = depth;
            row.inspectKey = "leaf:" + it.category.name() + ":" + it.sourceKey + ":" + it.sourceRelDir;
            UiChrome.DetailCard card = new UiChrome.DetailCard(label, color);
            if (risk) {
                card.accentBorder = 0xffb8862b;
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.risk"), it.risk(), UiChrome.ACCENT_GOLD);
            }
            String selection = L10n.tr(it.selected ? "gtnhclienttweaks.migration.detail.selected"
                : "gtnhclienttweaks.migration.detail.unselected");
            if (it.category.personal() || it.category == Category.CUSTOM_CFG) card.selection = selection;
            else card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.status"), selection,
                it.selected ? UiChrome.ACCENT_GREEN : 0x999999);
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
            } else if (it.category.personal()) {
                if (!exporting && it.importSummary != null && !it.importSummary.isEmpty()) {
                    card.addText(it.importSummary, UiChrome.TEXT_PRIMARY);
                } else {
                    String exportAct = (it.category == Category.GAME || it.category == Category.KEYS)
                        ? "gtnhclienttweaks.migration.detail.exportFilterAction"
                        : "gtnhclienttweaks.migration.detail.exportAction";
                    card.addText(L10n.tr(exportAct), UiChrome.TEXT_SUB);
                }
                addPreferenceFiles(card, it, exporting);
                if (it.detailSummary != null && !it.detailSummary.isEmpty())
                    card.divide().addText(it.detailSummary, UiChrome.TEXT_SUB);
                if (it.bytes > 0 || it.lastModified > 0)
                    card.addText(size(it.bytes) + (it.lastModified > 0 ? "  |  " + formatFullDate(it.lastModified) : ""), 0x98a6af);
            } else if (it.category == Category.CUSTOM_CFG) {
                if (!exporting && it.importSummary != null && !it.importSummary.isEmpty()) {
                    card.addText(it.importSummary, UiChrome.TEXT_PRIMARY);
                } else {
                    card.addText(L10n.tr("gtnhclienttweaks.migration.customCfg.exportAction"), UiChrome.TEXT_SUB);
                }
                card.addText(L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"), 0xe6c87a);
                addCustomConfigChanges(card, it, exporting);
                if (it.bytes > 0 || it.lastModified > 0)
                    card.addText(size(it.bytes) + (it.lastModified > 0 ? "  |  " + formatFullDate(it.lastModified) : ""), 0x98a6af);
            } else if (it.category == Category.JM_MP || it.category == Category.VP_CLIENT || it.category == Category.TC_NODES) {
                if (it.detailSummary != null && !it.detailSummary.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                if (it.category == Category.VP_CLIENT && it.playerUuid != null && !it.playerUuid.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.playerUuid"), it.playerUuid, 0xa8a8a8);
                }
                String act = it.category == Category.TC_NODES
                    ? L10n.tr(exporting ? "gtnhclienttweaks.migration.detail.exportAction"
                        : "gtnhclienttweaks.migration.policy.default")
                    : onlinePolicy(it.category, exporting);
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"), act, UiChrome.TEXT_SUB);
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
            rows.add(row);
            if (open) it.ruleChanges().forEach((key, value) -> {
                String title = PreferenceNames.resolve(key);
                boolean checked = it.includesRule(key);
                Row child = new Row((checked ? "[✓] " : "[  ] ") + title, value,
                    checked ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                    () -> { it.toggleRule(key); refresh.run(); }, "", null);
                child.depth = depth + 1;
                child.inspectKey = branch + ":" + key;
                child.detailCard = new UiChrome.DetailCard(title, child.color);
                child.detailCard.addText(value, UiChrome.TEXT_PRIMARY);
                child.detailCard.addText(key, UiChrome.TEXT_SUB);
                String note = it.filePreviews.get(it.sourceRelDir).notes.get(key);
                if (note != null) child.detailCard.addText(note, UiChrome.ACCENT_GOLD);
                rows.add(child);
            });
        }
    }

    static String ruleSummary(MigrationItem it) {
        return L10n.tr("gtnhclienttweaks.migration.rules.chosen", it.selectedRuleCount(), it.ruleChanges().size());
    }
}
