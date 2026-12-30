package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.model.MigrationData;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.settings.ResourcePackOrder;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.ui.migration.ItemList.Row;
import gtnhclienttweaks.ui.migration.PreferenceRows.Observations;
import java.util.*;
import java.util.function.Consumer;
import static gtnhclienttweaks.ui.migration.DetailContent.*;

/** Builds one level at a time. Child factories always read the live selection. */
final class SelectionTree {
    private static final List<Category> EXTRA_ORDER = Arrays.asList(Category.PACKS, Category.SHADERS, Category.SHOTS, Category.PLANS);
    private final MigrationSelection choices;
    private final ScanCoverage coverage;
    private final List<MigrationItem> items;
    private final Map<Category, List<MigrationItem>> byCategory = new EnumMap<>(Category.class);
    private final MigrationItem packOrder;
    private final boolean exporting;
    private final Runnable refresh;
    private final PreferenceRows settingsRows;
    private final Consumer<MigrationItem> warn;

    private static String reason(ScanCoverage.Status state) {
        return L10n.tr("gtnhclienttweaks.migration.scope." + state.name());
    }

    private void inactive(List<Row> rows, String label, ScanCoverage.Status state) {
        boolean warning = state == ScanCoverage.Status.BASELINE || state == ScanCoverage.Status.READ
            || state == ScanCoverage.Status.PARSE || state == ScanCoverage.Status.SKIPPED_FIELDS || state == ScanCoverage.Status.SKIPPED
            || state == ScanCoverage.Status.INVALID || state == ScanCoverage.Status.WORLD_READ;
        Row row = new Row(label, reason(state), UiChrome.TEXT_MUTED, null);
        row.inactive = !warning;
        row.descColor = warning ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_MUTED;
        row.inspectKey = "inactive:" + label;
        row.detailCard = new DetailRenderer.DetailCard(label, row.color).addText(row.description, row.descColor);
        rows.add(row);
    }

    private Map<Category, Observations> retainedObservations(Category... categories) {
        Map<Category, Observations> result = new EnumMap<>(Category.class);
        for (Category cat : categories) {
            Observations stats = new Observations();
            coverage.readOnlySettings(cat).values().forEach(stats::add);
            result.put(cat, stats);
        }
        return result;
    }

    private void readOnlyFiles(List<Row> rows, Category... categories) {
        for (Category cat : categories)
            coverage.readOnlySettings(cat).forEach((path, preview) -> {
                if (preview.skipped() > 0) rows.add(PreferenceRows.readOnlyFile(cat, path, preview));
            });
    }

    private void skippedSummaries(DetailRenderer.DetailCard card, Category... categories) {
        for (Category cat : categories) coverage.readOnlySettings(cat).forEach((path, preview) -> {
            if (preview.skipped() > 0) card.addFile(path, new Observations(preview).shortAttention(),
                UiChrome.TEXT_MUTED, UiChrome.ACCENT_GOLD);
        });
    }

    private void skippedChildren(Row row, Category... categories) {
        Observations stats = new Observations();
        retainedObservations(categories).values().forEach(stats::add);
        stats.mark(row);
        stats.addTo(row.detailCard);
        if (stats.skipped > 0) {
            row.inactive = false;
            row.children = entries -> readOnlyFiles(entries, categories);
            skippedSummaries(row.detailCard, categories);
        }
    }

    static void render(MigrationSelection choices, List<Row> rows, boolean exporting, ScanCoverage coverage,
                       Runnable refresh, Consumer<MigrationItem> warn) {
        // Each row factory and callback belongs to this render's fixed scan/session context.
        new SelectionTree(choices, exporting, coverage, refresh, warn).selectionRows(rows);
    }

    private SelectionTree(MigrationSelection choices, boolean exporting, ScanCoverage coverage,
                          Runnable refresh, Consumer<MigrationItem> warn) {
        this.coverage = coverage;
        this.choices = choices;
        this.items = choices.items();
        this.exporting = exporting;
        this.refresh = refresh;
        this.warn = warn;
        settingsRows = new PreferenceRows(choices, exporting, refresh);
        MigrationItem order = null;
        for (MigrationItem item : items) {
            if (item.category == Category.PACK_ORDER) order = item;
            else byCategory.computeIfAbsent(item.category, c -> new ArrayList<>()).add(item);
        }
        packOrder = order;
        if (packOrder != null) byCategory.computeIfAbsent(Category.PACKS, c -> new ArrayList<>()).add(0, packOrder);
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
            String desc = size(it.bytes());
            if (it.lastModified() > 0) desc += " | " + formatFullDate(it.lastModified());
            String label = worldName(it);
            Row row = new Row(label, desc, it.selected() ? UiChrome.ACCENT_GREEN : UiChrome.TEXT_PRIMARY,
                () -> toggle(it));
            row.mark(it.selected(), false);
            row.inspectKey = "world:" + it.sourceKey;
            DetailRenderer.DetailCard worldCard = new DetailRenderer.DetailCard(worldName(it), selectionColor(it.selected(), false));
            worldCard.selection = selectionLabel(it.selected(), false);
            String worldFileInfo = size(it.bytes());
            if (it.files().size() > 1) {
                worldFileInfo += " | " + L10n.tr("gtnhclienttweaks.migration.detail.fileCount", it.files().size());
            }
            if (it.lastModified() > 0) {
                worldFileInfo += " | " + formatFullDate(it.lastModified());
            }
            worldCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.fileInfo"), worldFileInfo, UiChrome.TEXT_SUB);
            boolean hasCompanions = false;
            for (MigrationItem.Companion part : MigrationItem.Companion.values()) {
                if (!it.available(part)) continue;
                if (!hasCompanions)
                    worldCard.addText(L10n.tr("gtnhclienttweaks.migration.detail.label.companions"), UiChrome.TEXT_PRIMARY);
                hasCompanions = true;
                // An unselected world cannot migrate its companions. Keep their remembered preferences.
                boolean on = it.selected() && it.includes(part);
                worldCard.addSelection(companionName(part), selectionLabel(on, false),
                    it.selected() ? UiChrome.TEXT_PRIMARY : UiChrome.TEXT_MUTED, selectionColor(on, false), false);
            }
            worldCard.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                L10n.tr(exporting ? "gtnhclienttweaks.migration.detail.worldExportAction"
                    : "gtnhclienttweaks.migration.world.copyHint"), UiChrome.TEXT_SUB);
            worldCard.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"), it.sourceRelDir, 0x8c8c8c);
            row.detailCard = worldCard;
            rows.add(row);
            if (hasCompanions) row.children = children -> companions(children, it);
        }
    }

    private void companions(List<Row> rows, MigrationItem it) {
        for (MigrationItem.Companion part : MigrationItem.Companion.values()) {
            if (!it.available(part)) continue;
            if (!it.selected()) {
                Row disabled = new Row(companionName(part), L10n.tr("gtnhclienttweaks.migration.select.worldFirst"),
                    UiChrome.TEXT_MUTED, null);
                disabled.inspectKey = "comp:" + it.sourceKey + ":" + part.name();
                disabled.detailCard = new DetailRenderer.DetailCard(companionName(part), UiChrome.TEXT_MUTED)
                    .add(L10n.tr("gtnhclienttweaks.migration.detail.label.parentWorld"), worldName(it), UiChrome.TEXT_SUB)
                    .addText(disabled.description, UiChrome.TEXT_SUB);
                disabled.detailCard.selection = selectionLabel(false, false);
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
                () -> { if (choices.toggleCompanion(it, part)) refresh.run(); });
            child.mark(on, false);
            child.inspectKey = "comp:" + it.sourceKey + ":" + part.name();
            child.detailCard = new DetailRenderer.DetailCard(companionName(part), selectionColor(on, false))
                .add(L10n.tr("gtnhclienttweaks.migration.detail.label.parentWorld"), worldName(it), UiChrome.TEXT_SUB)
                .add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), partDesc, UiChrome.TEXT_SUB);
            child.detailCard.selection = selectionLabel(on, false);
            rows.add(child);
        }
    }

    private void preferences(List<Row> rows, String key, Category... categories) {
        List<MigrationItem> group = new ArrayList<>();
        for (Category cat : categories) group.addAll(category(cat));
        String prefix = "gtnhclienttweaks.migration.group." + key;
        if (group.isEmpty()) {
            ScanCoverage.Status state = coverage.status(categories);
            inactive(rows, L10n.tr(prefix), state);
            skippedChildren(rows.get(rows.size() - 1), categories);
        } else {
            branch(rows, key, L10n.tr(prefix), L10n.tr(prefix + "Desc"), group, children -> {
                Map<String, ScanCoverage.Status> errors = new LinkedHashMap<>();
                for (Category cat : categories) {
                    List<MigrationItem> data = category(cat);
                    if (data.isEmpty()) {
                        inactive(children, cat.tag(), coverage.status(cat));
                        skippedChildren(children.get(children.size() - 1), cat);
                    } else leaves(children, data);
                    errors.putAll(coverage.fileErrors(cat));
                }
                // GAME and KEYS share options.txt; a failed file is one notice, not two competing identities.
                errors.forEach((path, status) -> inactive(children, path, status));
            }, categories);
        }
        if (group.isEmpty()) {
            Row parent = rows.get(rows.size() - 1);
            Map<String, ScanCoverage.Status> errors = new LinkedHashMap<>();
            for (Category cat : categories) {
                errors.putAll(coverage.fileErrors(cat));
                parent.detailCard.addSelection(cat.tag(), reason(coverage.status(cat)), UiChrome.TEXT_MUTED,
                    UiChrome.TEXT_MUTED, false);
            }
            errors.forEach((path, status) -> parent.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
        }
    }

    private void selectionRows(List<Row> rows) {
        List<MigrationItem> multiplayer = new ArrayList<>(), extras = new ArrayList<>();
        // The detail summary and the expanded rows follow the same category order.
        for (Category cat : Category.ONLINE) multiplayer.addAll(category(cat));
        for (Category cat : EXTRA_ORDER) extras.addAll(category(cat));
        List<MigrationItem> customCfgs = category(Category.CUSTOM_CFG);

        preferences(rows, "personal", Category.GAME, Category.KEYS);
        preferences(rows, "modPrefs", Category.TWEAKS, Category.MAP_PREFS, Category.NEI_PREFS, Category.NEI_GLOBAL);
        branch(rows, "customCfg", L10n.tr("gtnhclienttweaks.migration.group.customCfg"),
            L10n.tr("gtnhclienttweaks.migration.group.customCfgDesc"), customCfgs,
            children -> leaves(children, customCfgs), Category.CUSTOM_CFG);
        worlds(rows);
        branch(rows, "multiplayer", L10n.tr("gtnhclienttweaks.migration.group.multiplayer"),
            L10n.tr("gtnhclienttweaks.migration.group.multiplayerDesc"), multiplayer, children -> {
                for (Category cat : Category.ONLINE) {
                    List<MigrationItem> list = category(cat);
                    branch(children, "online:" + cat.name(), cat.tag(), onlinePolicy(cat, exporting),
                        list, entries -> leaves(entries, list), cat);
                }
            }, Category.ONLINE.toArray(new Category[0]));
        branch(rows, "extras", L10n.tr("gtnhclienttweaks.migration.group.extras"),
            L10n.tr("gtnhclienttweaks.migration.group.extrasDesc"), extras, children -> {
                for (Category cat : EXTRA_ORDER) {
                    List<MigrationItem> list = category(cat);
                    MigrationItem order = cat == Category.PACKS ? packOrder : null;
                    String folderDesc = order != null
                        ? L10n.tr("gtnhclienttweaks.migration.group.packsDesc", order.packSequence().active().size())
                        : L10n.tr("gtnhclienttweaks.migration.group.extrasFolder");
                    branch(children, "extra:" + cat.name(), cat.tag(), folderDesc, list, entries -> leaves(entries, list), cat);
                }
            }, EXTRA_ORDER.toArray(new Category[0]));
    }

    private void branch(List<Row> rows, String key, String label, String desc, List<MigrationItem> list,
                        Consumer<List<Row>> children, Category... observed) {
        Map<String, ScanCoverage.Status> errors = new LinkedHashMap<>();
        for (Category cat : observed) errors.putAll(coverage.fileErrors(cat));
        if (list.isEmpty()) {
            ScanCoverage.Status state = observed.length == 1 ? coverage.status(observed[0]) : ScanCoverage.Status.NONE;
            if (!errors.isEmpty()) state = errors.values().iterator().next();
            inactive(rows, label, state);
            Row row = rows.get(rows.size() - 1);
            skippedChildren(row, observed);
            errors.forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.ACCENT_GOLD));
            for (Category cat : observed)
                coverage.matching(cat).forEach((path, status) -> row.detailCard.addPath(reason(status), path, UiChrome.TEXT_SUB));
            return;
        }
        SelectionGroup group = new SelectionGroup(list, retainedObservations(observed));
        Runnable toggle = () -> { if (choices.toggleGroup(list)) refresh.run(); };
        boolean categorySummary = "multiplayer".equals(key) || "extras".equals(key);
        Map<Category, String> unavailable = new LinkedHashMap<>();
        for (Category cat : observed)
            if (category(cat).isEmpty()) unavailable.put(cat, reason(coverage.status(cat)));
        Row row = group.row(label, desc, toggle, errors.size(), categorySummary, unavailable,
            "customCfg".equals(key) ? card -> settingsRows.appendFiles(card, list) : null);
        row.inspectKey = "branch:" + key;
        row.children = entries -> {
            // Each individual category displays its own observations; parent summaries do not repeat child rows.
            if (observed.length == 1) {
                errors.forEach((path, failure) -> inactive(entries, path, failure));
                coverage.matching(observed[0]).forEach((path, state) -> inactive(entries, path, state));
            }
            children.accept(entries);
            if (observed.length == 1) readOnlyFiles(entries, observed);
        };
        errors.forEach((path, failure) -> row.detailCard.addPath(reason(failure), path, UiChrome.ACCENT_GOLD));
        if (observed.length == 1) skippedSummaries(row.detailCard, observed);
        rows.add(row);
    }

    private void toggle(MigrationItem item) {
        MigrationSelection.ToggleResult result = choices.toggle(item);
        if (result == MigrationSelection.ToggleResult.NEEDS_CONFIRMATION) warn.accept(item);
        else if (result == MigrationSelection.ToggleResult.CHANGED) refresh.run();
    }

    private void leaves(List<Row> rows, List<MigrationItem> list) {
        for (MigrationItem it : list) {
            boolean risk = it.risk() != null;
            String label = name(it);
            boolean editable = hasSettingChanges(it);
            Runnable choose = () -> toggle(it);
            if (editable) {
                rows.add(settingsRows.root(it, label, choose));
                continue;
            }
            String desc = !exporting && it.importSummary() != null ? it.importSummary() : it.detailSummary;
            if (it.category == Category.PACK_ORDER && !risk) {
                desc = exporting ? it.detailSummary : ResourcePackOrder.previewPackOrder(it, items);
            }
            boolean file = it.category.extra() || it.category == Category.JM_MP
                || it.category == Category.VP_CLIENT || it.category == Category.TC_NODES;
            if (it.category == Category.SERVERS_DAT) desc = it.sourceKey;
            if (file && !risk) {
                desc = size(it.bytes()) + (it.lastModified() > 0 ? " | " + formatRecentDate(it.lastModified()) : "");
                if (!it.category.extra()) desc += " | " + it.detailSummary;
                if (it.category == Category.PACKS && it.resourcePack().rank() > 0) {
                    desc = L10n.tr("gtnhclienttweaks.migration.pack.active", it.resourcePack().rank()) + " | " + desc;
                }
            }
            int color = it.selected() ? UiChrome.ACCENT_GREEN : risk ? UiChrome.ACCENT_GOLD : UiChrome.TEXT_PRIMARY;
            boolean partial = it.partial();
            if (risk) desc = L10n.tr(it.selected() ? "gtnhclienttweaks.migration.detail.confirmed"
                : "gtnhclienttweaks.migration.detail.pending") + " | " + it.risk();
            Row row = new Row(label, desc, color, choose);
            row.mark(it.selected(), partial);
            rows.add(row);
            row.inspectKey = "leaf:" + it.category.name() + ":" + it.sourceKey + ":" + it.sourceRelDir;
            // The server list may contain two labels at exactly the same address.
            if (it.category == Category.SERVERS_DAT) row.inspectKey += ":" + it.server().index();
            DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(label, selectionColor(it.selected(), partial));
            card.selection = selectionLabel(it.selected(), partial);
            if (risk) {
                row.descColor = it.selected() ? UiChrome.TEXT_SUB : UiChrome.ACCENT_GOLD;
                card.accentBorder = UiChrome.WARNING_EDGE;
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.risk"), it.risk(), UiChrome.ACCENT_GOLD);
            }
            if (it.category == Category.SERVERS_DAT) {
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.serverAddr"), it.sourceKey, UiChrome.TEXT_SUB);
                if (it.detailSummary != null && !it.detailSummary.isEmpty() && !it.detailSummary.equals(it.sourceKey)) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                    onlinePolicy(Category.SERVERS_DAT, exporting), UiChrome.TEXT_SUB);
            } else if (it.category == Category.PACK_ORDER) {
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"), desc, UiChrome.TEXT_SUB);
                if (!it.packSequence().active().isEmpty()) {
                    StringBuilder orderList = new StringBuilder();
                    int shown = 0;
                    for (int i = it.packSequence().active().size() - 1; i >= 0; i--) {
                        if (shown == 10) {
                            orderList.append("\n...");
                            break;
                        }
                        if (orderList.length() > 0) orderList.append('\n');
                        orderList.append('#').append(it.packSequence().active().size() - i).append(' ').append(it.packSequence().active().get(i));
                        shown++;
                    }
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.packOrder"), orderList.toString(), 0xd0d0d0);
                }
                if (!exporting && !risk) {
                    List<String> missing = ResourcePackOrder.packOrderResult(it, items).missingNames;
                    if (!missing.isEmpty()) card.divide().add(
                        L10n.tr("gtnhclienttweaks.migration.packOrder.missingNames", missing.size()),
                        String.join("\n", missing), UiChrome.ACCENT_GOLD);
                }
            } else if (it.data() instanceof MigrationData.Settings) {
                if (it.category == Category.CUSTOM_CFG)
                    card.addText(L10n.tr("gtnhclienttweaks.migration.customCfg.spNotice"), 0xe6c87a);
                if (it.bytes() > 0 || it.lastModified() > 0)
                    card.divide().addText(size(it.bytes()) + (it.lastModified() > 0 ? "  |  " + formatFullDate(it.lastModified()) : ""), 0x98a6af);
            } else if (it.category == Category.JM_MP || it.category == Category.VP_CLIENT || it.category == Category.TC_NODES) {
                if (it.detailSummary != null && !it.detailSummary.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                if (it.category == Category.VP_CLIENT && it.prospecting().playerUuid() != null && !it.prospecting().playerUuid().isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.playerUuid"), it.prospecting().playerUuid(), 0xa8a8a8);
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
                if (it.category == Category.PACKS && it.resourcePack().rank() > 0) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.packOrder"),
                        L10n.tr("gtnhclienttweaks.migration.detail.packActiveOrder", it.resourcePack().rank()), UiChrome.TEXT_SUB);
                }
                if (it.detailSummary != null && !it.detailSummary.isEmpty()) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.summary"), it.detailSummary, UiChrome.TEXT_SUB);
                }
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.action"),
                    L10n.tr(exporting ? "gtnhclienttweaks.migration.review.extraExport"
                        : "gtnhclienttweaks.migration.review.extraImport"), UiChrome.TEXT_SUB);
            }
            if (!it.category.personal() && it.category != Category.CUSTOM_CFG && it.category != Category.PACK_ORDER && (it.lastModified() > 0 || it.bytes() > 0 || it.files().size() > 1)) {
                List<String> infoParts = new ArrayList<>();
                if (it.bytes() > 0 || it.lastModified() > 0) infoParts.add(size(it.bytes()));
                if (it.files().size() > 1) {
                    infoParts.add(L10n.tr("gtnhclienttweaks.migration.detail.fileCount", it.files().size()));
                }
                if (it.lastModified() > 0) infoParts.add(formatFullDate(it.lastModified()));
                card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.fileInfo"),
                    String.join(" | ", infoParts), UiChrome.TEXT_SUB);
            }
            if (!it.category.personal() && it.category != Category.CUSTOM_CFG) {
                card.addPath(L10n.tr("gtnhclienttweaks.migration.detail.label.relPath"), it.sourceRelDir, 0x8c8c8c);
                if (it.files().size() > 1 && it.files().size() <= 4) {
                    card.add(L10n.tr("gtnhclienttweaks.migration.detail.label.files"),
                        String.join("\n", it.files()), 0x8c8c8c);
                }
            }
            row.detailCard = card;
        }
    }
}
