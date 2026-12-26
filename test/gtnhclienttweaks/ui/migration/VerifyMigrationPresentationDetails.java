package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.ClientTweaksPaths;
import gtnhclienttweaks.migration.discovery.InstanceDiscovery;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.resources.I18n;

public final class VerifyMigrationPresentationDetails {
    private static final String PREFIX = "gtnhclienttweaks.migration.";
    private static void check(boolean yes, String message) {
        if (!yes) throw new AssertionError(message);
    }
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static void put(Path folder, String relative, String value) throws Exception {
        Path target = folder.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.write(target, bytes(value));
    }
    private static String read(Path folder, String relative) throws Exception {
        return new String(Files.readAllBytes(folder.resolve(relative)), StandardCharsets.UTF_8);
    }
    private static String hash(String value) throws Exception {
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes(value)));
    }
    private static String change(String path, String before, String after) throws Exception {
        return "[\"" + path + "\",\"" + (before == null ? "-" : hash(before)) + "\",\""
            + (after == null ? "-" : hash(after)) + "\"]";
    }

    public static void run() throws Exception {
        Path temp = Files.createTempDirectory("ct-presentation");
        String old = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US","zh_CN"}) {
                I18n.setLanguage(lang);
                for (int[] dims : new int[][]{{320,240},{732,386},{1280,720}}) {
                    exportDetails(temp, dims[0]);
                    footer(dims[0], dims[1]);
                }
                scanResult();
                backups(Files.createDirectory(temp.resolve("backups-" + lang)));
            }
        } finally {
            I18n.setLanguage(old);
            try (Stream<Path> paths = Files.walk(temp)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(path);
            }
        }
    }

    private static void backups(Path game) throws Exception {
        Path root = Files.createDirectories(ClientTweaksPaths.backups(game));
        Path selected = Files.createDirectory(root.resolve("20261225-020000-v1"));
        put(selected, "files/options.txt", "old options");
        put(selected, "files/config/lwjgl3ify.cfg", "old config");
        put(selected, "files/servers.dat", "old servers");
        put(game, "options.txt", "applied options");
        put(game, "config/lwjgl3ify.cfg", "later edit");
        put(game, "resourcepacks/example.zip", "later edit");
        String manifest = "{\"formatVersion\":1,\"operation\":\"import\",\"changes\":["
            + change("options.txt", "old options", "applied options") + ","
            + change("config/lwjgl3ify.cfg", "old config", "applied config") + ","
            + change("servers.dat", "old servers", "applied servers") + ","
            + change("resourcepacks/example.zip", null, "added pack") + "]}";
        put(selected, "manifest.json", manifest);
        put(selected, "manifest.sha256", hash(manifest));
        Files.createFile(selected.resolve("complete"));
        BackupTransaction.BackupInfo historical = BackupTransaction.inspect(selected);
        check(historical.readable && historical.overwrittenCount == 3 && historical.addedCount == 1,
            "Backup list reports recorded previous operation, not expected recovery count");
        List<DetailRenderer.DetailCard> notices = new ArrayList<>();
        PageCards.restore(notices, selected, historical);
        check(notices.stream().flatMap(card -> card.entries.stream())
            .anyMatch(e -> L10n.tr(PREFIX + "restore.undoDesc").equals(e.value)), "Before-restore actual transaction protection explained");
        BackupTransaction.RestoreResult result = BackupTransaction.restoreResult(game, selected, null);
        check(result.undoBackup != null && !result.undoBackup.equals(selected)
                && Files.isRegularFile(result.undoBackup.resolve("manifest.json"))
                && Files.isRegularFile(result.undoBackup.resolve("complete")),
            "Restore returns a real distinct completed pre-restore backup");
        check(result.summary.equals(L10n.tr(PREFIX + "backup.restored", 1, 0, 3))
                && read(game, "options.txt").equals("old options")
                && read(game, "config/lwjgl3ify.cfg").equals("later edit")
                && !Files.exists(game.resolve("servers.dat"))
                && read(game, "resourcepacks/example.zip").equals("later edit"),
            "Actual restore counts reflect protected later edits and deletions");
        DetailRenderer.DetailCard done = PageCards.done(false, new ExportForm(), false, Collections.singletonList(result.summary),
            result.undoBackup, selected, result.undoBackup);
        check(done.entries.stream().anyMatch(e -> e.isPath && selected.toString().equals(e.value)
                && e.label.equals(L10n.tr(PREFIX + "done.restoreSourceDir")))
            && done.entries.stream().anyMatch(e -> e.isPath && result.undoBackup.toString().equals(e.value)
                && e.label.equals(L10n.tr(PREFIX + "done.restoreUndoDir"))),
            "Completion distinguishes chosen history from actual new protective backup");
        int before = BackupTransaction.list(game).size();
        BackupTransaction.RestoreResult noop = BackupTransaction.restoreResult(game, selected, null);
        check(noop.undoBackup == null && BackupTransaction.list(game).size() == before,
            "No actual eligible write does not create a new backup");
        done = PageCards.done(false, new ExportForm(), false, Collections.singletonList(noop.summary), selected, selected, null);
        check(done.entries.stream().anyMatch(e -> L10n.tr(PREFIX + "done.restoreNoUndo").equals(e.value))
            && done.entries.stream().noneMatch(e -> e.label.equals(L10n.tr(PREFIX + "done.restoreUndoDir"))),
            "No-op restore does not claim a new backup directory");

        Path legacy = Files.createDirectory(root.resolve("20261225-020001"));
        put(legacy, "options.txt", "legacy options");
        put(legacy, "servers.dat", "legacy servers");
        notices.clear();
        PageCards.restore(notices, legacy, BackupTransaction.inspect(legacy));
        check(notices.stream().flatMap(card -> card.entries.stream())
                .anyMatch(e -> L10n.tr(PREFIX + "restore.legacy").equals(e.value))
            && notices.stream().flatMap(card -> card.entries.stream())
                .anyMatch(e -> L10n.tr(PREFIX + "restore.legacyCleanup").equals(e.value)),
            "Legacy restore states its own weaker historical protection, not modern claims");
        BackupTransaction.RestoreResult legacyResult = BackupTransaction.restoreResult(game, legacy, null);
        check(legacyResult.undoBackup != null && read(game, "options.txt").equals("legacy options")
                && read(game, "servers.dat").equals("legacy servers"),
            "Legacy behavior remains unchanged and returns its actual protective backup");
    }

    private static void scanResult() throws Exception {
        SourceBrowser browser = new SourceBrowser();
        InstanceDiscovery.LiveScan empty = new InstanceDiscovery.LiveScan(Collections.emptyList());
        Method report = SourceBrowser.class.getDeclaredMethod("setDiskReport", InstanceDiscovery.LiveScan.Counts.class, long.class);
        report.setAccessible(true);
        report.invoke(browser, empty.counts(), 25L);
        check(browser.diskSearchNotice.equals(L10n.tr(PREFIX + "source.diskScanEmpty"))
            && browser.wrapDiskNotes(new FontRenderer(), 800).stream().noneMatch(x -> x.equals(L10n.tr(PREFIX + "source.diskScanCached"))),
            "Zero scan without old rows is reported as this scan only");
        DiscoveredSource cached = new DiscoveredSource(Paths.get("fixture-client"), false, "Fixture", "");
        browser.sources.add(cached);
        report.invoke(browser, empty.counts(), 25L);
        check(browser.sources.size() == 1 && browser.diskSearchNotice.equals(L10n.tr(PREFIX + "source.diskScanEmpty"))
            && browser.wrapDiskNotes(new FontRenderer(), 800).stream().anyMatch(x -> x.equals(L10n.tr(PREFIX + "source.diskScanCached"))),
            "Zero confirmed scan does not deny existing cached rows");
        InstanceDiscovery.LiveScan positive = new InstanceDiscovery.LiveScan(Collections.singleton(cached.path));
        positive.record(cached);
        report.invoke(browser, positive.counts(), 30L);
        check(browser.diskSearchNotice.equals(L10n.tr(PREFIX + "source.diskScanSummary", 1, 0)),
            "Scan confirmation/new counts mean actual current observation, not size of cached list");
    }

    private static void exportDetails(Path temp, int width) throws Exception {
        ExportForm form = new ExportForm();
        Path path = temp.resolve("long-export-folder/another-component/actual.zip");
        Files.createDirectories(path.getParent());
        Files.write(path, new byte[]{1,2,3});
        form.applyPicked(path, gtnhclienttweaks.migration.transfer.ExportDestination.approvedReplacement(path, path));
        form.exportNote = "fixture note";
        form.layoutReview(new FontRenderer(), 22, Math.min(width - 22, 742), 52, 165);
        check(form.noteField != null && form.noteField.func_146179_b().equals("fixture note"),
            "Editable form is the authority for the export note");
        DetailRenderer.DetailCard detail = form.destinationDetail();
        check(detail.entries.stream().anyMatch(e -> e.isPath && path.toString().equals(e.value))
                && detail.entries.stream().noneMatch(e -> "fixture note".equals(e.value)),
            "Destination detail shows full actual save location without repeating the form note");
        form.recordDone(path, Files.size(path), "GTNH 2.9.3", "Fixture", "fixture note", Collections.emptyList());
        form.applyPicked(temp.resolve("different.zip"), null);
        DetailRenderer.DetailCard done = new DetailRenderer.DetailCard("", 0);
        form.fillDoneCard(done);
        check(done.entries.stream().anyMatch(e -> e.value.contains("actual.zip"))
                && done.entries.stream().anyMatch(e -> e.isPath && path.getParent().toString().equals(e.value))
                && form.doneBytes == 3 && done.entries.stream().filter(e -> e.value.equals("fixture note")).count() == 1,
            "Success summary uses actual exported name, folder, byte size and saved note");
    }

    private static Field field(String name) throws Exception {
        Field f = MigrationScreen.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    private static MigrationItem setting(Category cat, String path, int n) {
        MigrationItem item = MigrationItem.simple(cat, path, "Fixture");
        item.files.add(path);
        MigrationItem.FilePreview preview = new MigrationItem.FilePreview();
        for (int i = 0; i < n; i++) preview.changes.put("fixture" + i, new MigrationItem.SettingChange("1", "2"));
        item.filePreviews.put(path, preview);
        item.choose(true);
        return item;
    }
    private static void footer(int width, int height) throws Exception {
        MigrationItem game = setting(Category.GAME, "options.txt", 2);
        MigrationItem rules = setting(Category.CUSTOM_CFG, "config/fixture.cfg", 1);
        MigrationItem world = MigrationItem.simple(Category.WORLD, "FixtureWorld", "FixtureWorld");
        MigrationItem extra = MigrationItem.simple(Category.NEI_GLOBAL, "saves/NEI/global/bookmarks.ini", "FixtureBookmark");
        world.choose(true);
        extra.choose(true);
        List<MigrationItem> selected = Arrays.asList(game, rules, world, extra);
        DetailContent.SelectionCounts totals = DetailContent.SelectionCounts.of(selected);
        check(totals.selectedItems == 4 && totals.settings == 2 && totals.rules == 1 && totals.worlds == 1 && totals.dataItems == 1,
            "Footer uses actual distinct business units, no source file-size approximation");
        MigrationScreen screen = new MigrationScreen(null);
        screen.field_146294_l = width;
        screen.field_146295_m = height;
        field("instance").set(screen, "Fixture");
        field("currentPackVersion").set(screen, "GTNH 2.9.3");
        field("task").set(screen, HomePage.Task.INSTANCE);
        Constructor<MigrationPreview> ctor = MigrationPreview.class.getDeclaredConstructor(MigrationPreview.Mode.class,
            Path.class, DiscoveredSource.class, List.class, ModCheck.class, ScanCoverage.class, SettingsSnapshot.class, String.class);
        ctor.setAccessible(true);
        screen.bindPreview(ctor.newInstance(MigrationPreview.Mode.INSTANCE, screen.field_146297_k.field_71412_D.toPath(),
            new DiscoveredSource(Paths.get("fixture"), false, "Fixture", ""), selected, null, new ScanCoverage(),
            new SettingsSnapshot(), ""));
        assertFooter(screen, totals.label(false));
        GuiButton next = screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst().orElseThrow(AssertionError::new);
        screen.clickCenter(next);
        ReviewFooter.Consent consent = screen.frame.reviewFooter.consents.stream().filter(c -> c.source)
            .findFirst().orElseThrow(AssertionError::new);
        screen.func_73864_a(consent.x + 4, consent.y + 4, 0);
        // The import review uses the frozen summary row, not a repeated footer.
        game.choose(false);
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        check(screen.frame.reviewFooter.summaryLines.isEmpty(),
            "Confirmed import does not repeat the frozen counts at the bottom");
        check(screen.list.rows.stream().anyMatch(row -> row.inspectKey.equals("review:summary")
                && totals.label(true).equals(row.description)),
            "Review summary still describes the frozen selection rather than mutable choices");
    }

    private static void assertFooter(MigrationScreen screen, String expected) throws Exception {
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        @SuppressWarnings("unchecked")
        List<String> lines = (List<String>) field("countFooterLines").get(screen);
        Method status = MigrationScreen.class.getDeclaredMethod("statusY");
        status.setAccessible(true);
        int start = (Integer) status.invoke(screen) - (lines.size() - 1) * 10;
        check(!lines.isEmpty() && String.join("", lines).replaceAll("\\s+", "").equals(expected.replaceAll("\\s+", "")),
            "Complete frozen or live unit label is retained without truncation");
        for (int i = 0; i < lines.size(); i++) {
            int y = start + i * 10;
            String line = lines.get(i);
            check(screen.field_146289_q.drawn.contains(line)
                    && screen.field_146289_q.colors.get(line) == UiChrome.TEXT_SUB
                    && y >= screen.frame.listEnd && y + 9 <= screen.frame.footerY,
                "Actually rendered unit summary is neutral, readable and outside list/action hit areas");
        }
    }
}
