import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.settings.PersonalSettings.PackOrderResult;
import gtnhclienttweaks.migration.transfer.MigrationEngine;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pure order calculation, real native merge/filter and shared-file scope. */
public final class VerifyPackOrderCalculation {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static String text(byte[] value) { return new String(value, StandardCharsets.UTF_8); }
    private static MigrationItem selected(Category category, String path) {
        MigrationItem item = MigrationItem.simple(category, path, "Example");
        item.files.add(path);
        item.choose(true);
        return item;
    }

    public static void run() {
        orderCalculation();
        sharedOptionsScope();
    }

    private static void orderCalculation() {
        List<String> sourceOrder = new ArrayList<>(Arrays.asList("existing.zip", "selected.zip", "unselected.zip", "missing.zip"));
        List<String> kept = Arrays.asList("existing.zip", "selected.zip");
        Set<String> available = new HashSet<>(Arrays.asList("selected.zip", "existing.zip", "old.zip"));
        PackOrderResult result = PersonalSettings.resolvePackOrder(sourceOrder, available);
        check(result.canApply() && result.kept.equals(kept) && result.missing == 2 && result.missingNames.equals(Arrays.asList("unselected.zip", "missing.zip")) && result.requested() == 4
            && result.matchesTarget(kept) && !result.matchesTarget(Arrays.asList("selected.zip", "existing.zip")),
            "Keep source order, not set order, and count unavailable packs");
        try {
            result.kept.clear();
            throw new AssertionError("Order result is mutable");
        } catch (UnsupportedOperationException expected) { }
        List<String> original = new ArrayList<>(sourceOrder);
        sourceOrder.clear();
        check(result.kept.equals(kept) && result.requested() == 4, "Calculation does not retain mutable input order");
        PackOrderResult empty = PersonalSettings.resolvePackOrder(Collections.emptyList(), available);
        PackOrderResult missing = PersonalSettings.resolvePackOrder(original, null);
        check(!empty.canApply() && empty.requested() == 0 && missing.missing == 4 && !missing.canApply(),
            "No request differs from an unavailable request");

        MigrationItem order = selected(Category.PACK_ORDER, "options.txt");
        order.activePacks.addAll(original);
        order.targetExistingPacks.add("existing.zip");
        order.targetActivePacks.add("old.zip");
        MigrationItem chosenPack = selected(Category.PACKS, "resourcepacks/selected.zip");
        MigrationItem excludedPack = selected(Category.PACKS, "resourcepacks/unselected.zip");
        excludedPack.choose(false);
        List<MigrationItem> items = Arrays.asList(order, chosenPack, excludedPack);
        String prefix = "gtnhclienttweaks.migration.packOrder.";
        check(MigrationEngine.previewPackOrder(order, items).equals(L10n.tr(prefix + "previewPartial", 2, 4, 2))
            && MigrationEngine.packOrderResult(order, items).missingNames.equals(result.missingNames),
            "Preview accounts for existing and selected resources only");
        // Native parsing removes duplicate/unsafe names before applying the shared calculation.
        byte[] src = bytes("resourcePacks:[\"existing.zip\",\"selected.zip\",\"unselected.zip\",\"missing.zip\",\"selected.zip\",\"../bad.zip\"]\n");
        byte[] target = bytes("resourcePacks:[\"old.zip\"]\nmouseSensitivity:0.1\n");
        List<String> warnings = new ArrayList<>();
        byte[] merged = PersonalSettings.merge("options.txt", src, target, EnumSet.of(Category.PACK_ORDER),
            available, warnings, "", items);
        check(text(merged).equals("resourcePacks:[\"existing.zip\",\"selected.zip\"]\nmouseSensitivity:0.1\n")
            && warnings.equals(Collections.singletonList(L10n.tr(prefix + "warnPartial", 2, 2))),
            "Actual native merge produces the preview's order and reports the same missing count");
        byte[] matching = bytes("resourcePacks:[ \"existing.zip\" , \"selected.zip\" ]\n");
        warnings.clear();
        check(Arrays.equals(matching, PersonalSettings.merge("options.txt", src, matching,
                EnumSet.of(Category.PACK_ORDER), available, warnings, "", items))
            && warnings.equals(Collections.singletonList(L10n.tr(prefix + "warnPartial", 2, 2))),
            "Already matching partial order preserves original formatting and the missing-pack warning");

        order.targetExistingPacks.addAll(Arrays.asList("unselected.zip", "missing.zip"));
        check(MigrationEngine.previewPackOrder(order, items).equals(L10n.tr(prefix + "previewAll", 4)),
            "Available target packs do not have to be selected for copy");
        order.targetActivePacks.clear();
        order.targetActivePacks.addAll(original);
        check(MigrationEngine.previewPackOrder(order, items).equals(L10n.tr(prefix + "previewSame", 4)),
            "Completely matching order reports unchanged");
        order.targetExistingPacks.clear();
        chosenPack.choose(false);
        check(MigrationEngine.previewPackOrder(order, items).equals(L10n.tr(prefix + "previewNone", 4)),
            "No available source packs cannot clear the target order");
        warnings.clear();
        check(Arrays.equals(target, PersonalSettings.merge("options.txt", src, target, EnumSet.of(Category.PACK_ORDER),
                null, warnings, "", items))
            && warnings.equals(Collections.singletonList(L10n.tr(prefix + "warnNone", 4))),
            "No available source packs preserve the old configuration and warn once");
        warnings.clear();
        check(Arrays.equals(target, PersonalSettings.merge("options.txt", bytes("resourcePacks:[]\n"), target,
                EnumSet.of(Category.PACK_ORDER), available, warnings, "", items)) && warnings.isEmpty(),
            "Empty source order silently leaves the target alone");
    }

    private static void sharedOptionsScope() {
        byte[] source = bytes("mouseSensitivity:0.9\nkey_key.jump:5\n");
        byte[] target = bytes("mouseSensitivity:0.1\nkey_key.jump:1\n");
        Set<Category> chosen = EnumSet.of(Category.GAME, Category.KEYS);
        List<String> warnings = new ArrayList<>();

        List<MigrationItem> keysOnly = Arrays.asList(selected(Category.GAME, "config/lwjgl3ify.cfg"),
            selected(Category.KEYS, "options.txt"));
        check(text(PersonalSettings.merge("options.txt", source, target, chosen, null, warnings, "", keysOnly))
                .equals("mouseSensitivity:0.1\nkey_key.jump:5\n")
            && text(PersonalSettings.filter("options.txt", source, chosen, "", keysOnly)).equals("key_key.jump:5\n"),
            "Selected GAME with no options.txt scope must neither change nor export game fields in the shared file");

        List<MigrationItem> gameOnly = Arrays.asList(selected(Category.GAME, "options.txt"),
            selected(Category.KEYS, "config/bogosorter/keybinds.json"));
        warnings.clear();
        check(text(PersonalSettings.merge("options.txt", source, target, chosen, null, warnings, "", gameOnly))
                .equals("mouseSensitivity:0.9\nkey_key.jump:1\n")
            && text(PersonalSettings.filter("options.txt", source, chosen, "", gameOnly)).equals("mouseSensitivity:0.9\n"),
            "Selected KEYS with no options.txt scope must neither change nor export key fields in the shared file");
    }
}
