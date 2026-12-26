import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationItem.Companion;
import gtnhclienttweaks.migration.model.MigrationItem.Risk;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.MigrationPlan.PendingConfirmation;
import gtnhclienttweaks.migration.model.MigrationPlan.Preset;
import gtnhclienttweaks.migration.model.MigrationSelection;
import gtnhclienttweaks.migration.model.MigrationSelection.GroupChoice;
import gtnhclienttweaks.migration.model.MigrationSelection.ToggleResult;
import gtnhclienttweaks.migration.model.WorldSnapshot;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.minecraft.client.resources.I18n;

/** Model contracts and the actual preview/execution permit boundary; temporary synthetic data only. */
public final class VerifyMigrationSelection {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void run() throws Exception {
        commands();
        worldIndex();
        executionPermissions();
    }

    private static void worldIndex() {
        Map<String,List<Long>> stamps = new LinkedHashMap<>();
        Map<String,Companion> parts = new LinkedHashMap<>();
        List<String> expected = new ArrayList<>();
        long total = 0;
        String map = "journeymap/data/sp/Indexed";
        parts.put(map, Companion.MAP);
        stamps.put(map + "/day/0.png", Arrays.asList(10L, 1L));
        expected.add(map + "/day/0.png"); total += 10;
        for (int player = 0; player < 500; player++) {
            String root = "visualprospecting/client/player" + player + "/id";
            parts.put(root, Companion.PROSPECTING);
            for (int file = 0; file < 40; file++) {
                String path = root + "/DIM0/" + file;
                stamps.put(path, Arrays.asList(2L, 1L)); expected.add(path); total += 2;
            }
        }
        stamps.put("saves/Indexed/session.lock", Arrays.asList(8L, 1L));
        stamps.put("saves/Indexed/level.dat", Arrays.asList(15L, 1L));
        expected.add("saves/Indexed/level.dat"); total += 15;
        byte[] session = new byte[8];
        WorldSnapshot index = new WorldSnapshot("Indexed", "Fixture", "id", 1L, session, stamps, parts);
        stamps.get("saves/Indexed/level.dat").set(0, 33L); parts.clear(); session[0] = 4;
        check(index.payload().equals(expected) && index.payloadBytes() == total && index.payloadSize() == expected.size(),
            "20k companion files preserve exact payload, original root order, bytes and exclude session.lock");
        MigrationItem item = MigrationItem.world(index);
        item.choose(true);
        MigrationPlan frozen = new MigrationPlan(Collections.singletonList(item), false);
        // Per-root immutable lists are shared when plan selection creates snapshots.
        check(index.files(map) == frozen.selection().get(0).world().files(map),
            "Frozen selection must share the already-built native-root index");
        item.include(Companion.PROSPECTING, false);
        check(item.files.equals(Arrays.asList(map + "/day/0.png", "saves/Indexed/level.dat")) && item.bytes == 25,
            "Disabling many VP companions quickly retains only the intended map/world bytes");
        check(frozen.selection().get(0).files.equals(expected)
                && frozen.selection().get(0).world().payloadBytes() == total,
            "The approved frozen payload and index do not change with live choices");
        item.include(Companion.PROSPECTING, true);
        check(item.files.equals(expected) && item.bytes == total, "Re-enabling restores the same ordered payload");
    }

    private static MigrationItem world() {
        Map<String,List<Long>> stamps = new LinkedHashMap<>();
        stamps.put("saves/Test/level.dat", Arrays.asList(8L, 1L));
        stamps.put("journeymap/data/sp/Test/waypoints/example.json", Arrays.asList(4L, 1L));
        Map<String,Companion> companions = new LinkedHashMap<>();
        companions.put("journeymap/data/sp/Test", Companion.MAP);
        return MigrationItem.world(new WorldSnapshot("Test", "Example", "", 1L, new byte[0], stamps, companions));
    }

    private static void commands() {
        MigrationItem game = MigrationItem.simple(Category.GAME, "options.txt", "Example");
        MigrationItem.FilePreview file = new MigrationItem.FilePreview();
        file.changes.put("mouseSensitivity", new MigrationItem.SettingChange("0.1", "0.9"));
        file.changes.put("clouds", new MigrationItem.SettingChange("false", "true"));
        game.filePreviews.put("options.txt", file);
        MigrationItem order = MigrationItem.simple(Category.PACK_ORDER, "options.txt", "Example");
        MigrationItem pack = MigrationItem.simple(Category.PACKS, "resourcepacks/Active.zip", "Example");
        MigrationItem inactivePack = MigrationItem.simple(Category.PACKS, "resourcepacks/Inactive.zip", "Example");
        pack.packOrder = 1;
        MigrationItem risky = MigrationItem.simple(Category.NEI_GLOBAL, "saves/NEI/global/favorites.ini", "Example");
        risky.assessRisk(Risk.NEI_CONFLICT);
        MigrationItem world = world();
        List<MigrationItem> items = new ArrayList<>(Arrays.asList(game, order, pack, inactivePack, risky, world));
        MigrationSelection selection = new MigrationSelection(items);
        check(selection.owns(items) && !selection.owns(new ArrayList<>(items)), "Source identity is not list contents");
        try {
            selection.items().clear();
            throw new AssertionError("The session is not a mutable source list");
        } catch (UnsupportedOperationException expected) { }
        MigrationItem stale = MigrationItem.simple(Category.GAME, "options.txt", "Different source");
        check(selection.toggle(stale) == ToggleResult.UNCHANGED
            && !selection.toggleGroup(Arrays.asList(game, stale)) && !game.selected(), "Stale rows must not change any choice");

        check(selection.toggleSetting(game, "options.txt", "clouds") && game.partial()
            && MigrationSelection.groupChoice(Collections.singletonList(game)) == GroupChoice.SOME,
            "A partial setting category is not fully selected");
        check(selection.toggleGroup(Collections.singletonList(game)) && game.selected() && !game.partial(),
            "Group toggle fills a partial category");
        check(selection.toggleFile(game, "options.txt") && !game.selected()
            && !selection.toggleSetting(game, "other.txt", "clouds"), "File and key commands share selection semantics");
        check(!selection.toggleFile(risky, risky.sourceRelDir)
            && MigrationSelection.groupChoice(Collections.singletonList(risky)) == GroupChoice.UNAVAILABLE,
            "Risk-only groups cannot grant consent");

        check(selection.toggle(risky) == ToggleResult.NEEDS_CONFIRMATION && selection.pendingRisk() == risky
            && !risky.selected(), "Selecting a risk asks for confirmation first");
        selection.cancelPendingRisk();
        check(!selection.acceptPendingRisk() && !risky.selected(), "Cancellation grants no consent");
        selection.toggle(risky);
        risky.assessRisk(Risk.VP_CONFLICT);
        check(!selection.acceptPendingRisk() && !risky.selected(), "An old dialog cannot accept a changed risk kind");
        risky.assessRisk(Risk.NEI_CONFLICT);
        String previous = I18n.getLanguage();
        try {
            I18n.setLanguage("zh_CN");
            selection.toggle(risky);
            String chinese = risky.risk();
            I18n.setLanguage("en_US");
            check(!chinese.equals(risky.risk()) && selection.acceptPendingRisk()
                && risky.selected() && risky.approvedRisk(Risk.NEI_CONFLICT)
                && !risky.approvedRisk(Risk.VP_CONFLICT) && !selection.acceptPendingRisk(),
                "Risk identity survives a language change; one confirmation cannot approve another reason");
        } finally { I18n.setLanguage(previous); }
        check(selection.toggleGroup(Arrays.asList(game, risky)) && game.selected()
            && risky.approvedRisk(Risk.NEI_CONFLICT) && risky.selected(), "A group preserves explicit risk decisions");
        selection.apply(Preset.ALL);
        check(!risky.selected() && !risky.approvedRisk(Risk.NEI_CONFLICT) && selection.pendingRisk() == null,
            "A preset is not an approval and clears prior manual risk selection");
        selection.toggle(risky);
        selection.apply(Preset.RECOMMENDED);
        check(!selection.acceptPendingRisk() && !risky.selected(), "A preset also cancels pending consent");

        selection.apply(Preset.CLEAR);
        check(selection.toggle(pack) == ToggleResult.CHANGED && pack.selected() && order.selected(),
            "Selecting an active pack selects its load order");
        selection.toggle(order);
        selection.toggle(pack);
        selection.toggle(pack);
        check(pack.selected() && !order.selected(), "Explicitly disabling pack order suppresses automatic relinking");
        selection.toggle(inactivePack);
        check(!order.selected(), "An inactive pack cannot enable the order");
        check(selection.toggleGroup(Arrays.asList(pack, inactivePack, order)) && order.selected(),
            "Selecting the resource bundle clears the manual opt-out");
        selection.toggleGroup(Arrays.asList(pack, inactivePack, order));
        selection.toggle(pack);
        check(order.selected(), "Group deselection restores automatic order choice for a later active pack");
        selection.toggle(order);
        selection.apply(Preset.CLEAR);
        selection.toggle(pack);
        check(order.selected(), "A preset clears manual pack-order suppression");

        check(!world.selected() && world.includes(Companion.MAP)
            && !selection.toggleCompanion(world, Companion.MAP), "A disabled world cannot edit its companions");
        selection.toggle(world);
        check(selection.toggleCompanion(world, Companion.MAP) && !world.includes(Companion.MAP),
            "A selected world can edit its own companion");
        selection.toggle(world);
        selection.toggle(world);
        check(!world.includes(Companion.MAP), "World deselection preserves remembered companion choice");
        selection.apply(Preset.WORLDS);
        check(world.selected() && !game.selected() && !pack.selected(), "World-only preset keeps chosen worlds only");
        MigrationPlan plan = new MigrationPlan(items, false);
        MigrationPlan confirmed = plan.withConfirmations(true, true);
        check(plan.belongsTo(items) && !plan.belongsTo(new ArrayList<>(items))
            && plan.pendingConfirmation(true, true) == PendingConfirmation.SOURCE_CLOSED
            && plan.withConfirmations(false, true).pendingConfirmation(true, true) == PendingConfirmation.SOURCE_CLOSED
            && plan.withConfirmations(true, false).pendingConfirmation(true, true) == PendingConfirmation.MOD_RISK
            && confirmed.pendingConfirmation(true, true) == null
            && confirmed.withConfirmations(true, true) == confirmed,
            "Independent permissions in one immutable selection snapshot");
        selection.apply(Preset.CLEAR);
        check(plan.selection().size() == 1 && plan.worlds == 1 && confirmed.selection().get(0).category == Category.WORLD,
            "Changing selection and confirmations never changes the frozen records");
    }

    private static void put(Path root, String relative, String text) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void blocked(MigrationPreview preview, Path target, MigrationPlan plan, String expected) throws IOException {
        try {
            preview.importInto(target, "", "", plan, m -> {});
            throw new AssertionError("Unauthorized preview execution");
        } catch (IOException denied) {
            check(expected.equals(denied.getMessage()), "Expected permit rejection: " + denied);
        }
        check(!Files.exists(target.resolve("saves/Test")) && BackupTransaction.list(target).isEmpty(),
            "Permit rejection precedes any migration write or backup");
    }

    private static void executionPermissions() throws Exception {
        Path root = Files.createTempDirectory("migration-permissions");
        String previous = I18n.getLanguage();
        try {
            Path source = Files.createDirectory(root.resolve("source"));
            Path target = Files.createDirectory(root.resolve("target"));
            Path save = Files.createDirectories(source.resolve("saves/Test"));
            NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
            data.putString("LevelName", "Example");
            data.putLong("LastPlayed", 12345L);
            level.put("Data", data);
            Files.write(save.resolve("level.dat"), NbtIo.writeCompressed(level));
            put(save, "session.lock", "old lock");
            put(save, "DIM1/region/example.mca", "synthetic chunk");
            Path jar = source.resolve("mods/examplemod.jar");
            Files.createDirectories(jar.getParent());
            Files.createDirectories(target.resolve("mods"));
            try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
                out.putNextEntry(new ZipEntry("mcmod.info"));
                out.write("[{\"modid\":\"examplemod\",\"name\":\"Example mod\",\"version\":\"1.0\"}]".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
            String favorites = "saves/NEI/global/favorites.ini";
            String oldValue = "{\"item\":{\"strId\":\"minecraft:diamond\"}}\n";
            String targetValue = "{\"item\":{\"strId\":\"minecraft:iron_ingot\"}}\n";
            put(source, favorites, oldValue);
            put(target, favorites, targetValue);
            I18n.setLanguage("zh_CN");
            MigrationPreview preview = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
            check(preview.mods.requiresWorldConfirmation(), "Synthetic missing source mod requires explicit confirmation");
            MigrationSelection selection = new MigrationSelection(preview.items);
            MigrationItem world = preview.items.stream().filter(i -> i.category == Category.WORLD).findFirst().get();
            MigrationItem nei = preview.items.stream().filter(i -> i.category == Category.NEI_GLOBAL).findFirst().get();
            check(selection.toggle(world) == ToggleResult.CHANGED && nei.riskKind() == Risk.NEI_CONFLICT
                && selection.toggle(nei) == ToggleResult.NEEDS_CONFIRMATION, "Actual conflict is a stable reason");
            I18n.setLanguage("en_US");
            check(selection.acceptPendingRisk() && nei.approvedRisk(Risk.NEI_CONFLICT), "Accept actual reason after locale change");
            MigrationPlan plan = new MigrationPlan(preview.items, false);
            String close = L10n.tr("gtnhclienttweaks.migration.status.closeSource");
            String modRisk = L10n.tr("gtnhclienttweaks.migration.status.modRisk");
            blocked(preview, target, plan, close);
            blocked(preview, target, plan.withConfirmations(false, true), close);
            blocked(preview, target, plan.withConfirmations(true, false), modRisk);
            MigrationPlan allowed = plan.withConfirmations(true, true);
            MigrationPreview different = MigrationPreview.read(MigrationPreview.Mode.INSTANCE, source, target, "", "", m -> {});
            blocked(different, target, allowed, L10n.tr("gtnhclienttweaks.migration.err.stale"));
            check(new String(Files.readAllBytes(target.resolve(favorites)), StandardCharsets.UTF_8).equals(targetValue),
                "Permit failure leaves even ordinary file changes untouched");
            preview.importInto(target, "", "", allowed, m -> {});
            check(Files.isRegularFile(target.resolve("saves/Test/level.dat"))
                && new String(Files.readAllBytes(target.resolve(favorites)), StandardCharsets.UTF_8).contains("minecraft:diamond"),
                "Both permissions and stable actual-risk approval permit the reviewed import");
        } finally {
            I18n.setLanguage(previous);
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                java.util.Iterator<Path> it = paths.sorted(java.util.Comparator.reverseOrder()).iterator();
                while (it.hasNext()) Files.deleteIfExists(it.next());
            }
        }
    }
}
