import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.codec.NbtIo;
import gtnhclienttweaks.common.Sha256;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.pack.PackCatalog;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Real preview/import gates around synthetic JAR identities and the committed pack catalog. */
public final class VerifyModRiskCoverage {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void jar(Path file, String version, String... ids) throws IOException {
        Files.createDirectories(file.getParent());
        List<Object> metadata = new ArrayList<>();
        for (String id : ids) {
            Map<String,Object> entry = new LinkedHashMap<>();
            entry.put("modid", id);
            entry.put("version", version);
            metadata.add(entry);
        }
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(file))) {
            out.putNextEntry(new ZipEntry("mcmod.info"));
            out.write(MiniJson.toJson(metadata, false).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static MigrationPreview preview(Path source, Path target, boolean zip) throws IOException {
        return MigrationPreview.read(zip ? MigrationPreview.Mode.ZIP : MigrationPreview.Mode.INSTANCE,
            source, target, "", "", message -> {});
    }

    private static void denied(MigrationPreview preview, Path target) throws IOException {
        check(preview.mods.unconfirmed > 0 && preview.mods.requiresWorldConfirmation()
            && preview.mods.differences.stream().anyMatch(d -> d.state == ModCheck.State.UNKNOWN && d.id.contains("sparkNH")),
            "Source official identity affected by an unknown target override must require confirmation");
        for (MigrationItem item : preview.items) item.choose(item.category == MigrationItem.Category.WORLD);
        MigrationPlan plan = new MigrationPlan(preview.items, false).withConfirmations(true, false);
        check(plan.worlds == 1 && preview.pendingConfirmation(plan) == MigrationPlan.PendingConfirmation.MOD_RISK,
            "World confirmation cannot be replaced by source-closed permission");
        try {
            preview.importInto(target, "", "", plan, message -> {});
            throw new AssertionError("Unconfirmed official override imported world");
        } catch (MigrationPreview.PreflightFailure expected) {
            check(L10n.tr("gtnhclienttweaks.migration.status.modRisk").equals(expected.getMessage()),
                "Import must fail for the actual mod-risk permission");
        }
        check(!Files.exists(target.resolve("saves/Test/level.dat")), "Rejected import cannot publish a world");
    }

    private static ModCheck.Difference targetOnly(ModCheck mods, String id) {
        return mods.differences.stream().filter(d -> d.id.equals(id) && d.sourceFile.isEmpty())
            .findFirst().orElseThrow(() -> new AssertionError("Missing target-only fixture row " + id));
    }

    private static void targetOnlyDisabled(Path base, java.util.function.Consumer<ModCheck> verifyRows) throws Exception {
        Path source = Files.createDirectories(base.resolve("source/GTNH_2.9.3"));
        Path target = Files.createDirectories(base.resolve("target/GTNH_2.9.3"));
        Files.write(source.resolve("options.txt"), "gamma:0.5".getBytes(StandardCharsets.UTF_8));
        Path original = source.resolve("mods/shared.jar"), same = target.resolve("mods/shared.jar");
        jar(original, "1", "shared-id");
        Files.createDirectories(same.getParent());
        Files.copy(original, same);
        Path disabled = target.resolve("mods/extra-disabled.jar.disabled");
        jar(disabled, "1", "only-disabled");
        jar(target.resolve("mods/extra-enabled.jar"), "1", "only-enabled");

        ModCheck mods = preview(source, target, false).mods;
        ModCheck.Difference row = targetOnly(mods, "only-disabled");
        check(row.state == ModCheck.State.TARGET_ONLY_DISABLED && !row.needsReview()
                && targetOnly(mods, "only-enabled").state == ModCheck.State.TARGET_ONLY
                && !mods.incomplete && !mods.requiresWorldConfirmation(),
            "Identified target-only disabled mod must be informational, got " + row.state);
        verifyRows.accept(mods);

        Path duplicate = disabled.resolveSibling("duplicate.jar.disabled");
        for (boolean sameHash : new boolean[]{true, false}) {
            if (sameHash) Files.copy(disabled, duplicate);
            else jar(duplicate, "2", "only-disabled");
            mods = preview(source, target, false).mods;
            check(mods.differences.stream().filter(d -> d.id.equals("only-disabled"))
                    .filter(d -> d.state == ModCheck.State.UNKNOWN).count() == 2 && !mods.requiresWorldConfirmation(),
                "Ambiguous duplicate target identities remain diagnostic, not a new world gate");
            Files.delete(duplicate);
        }

        Path broken = target.resolve("mods/broken.jar");
        Files.write(broken, new byte[]{1, 2, 3});
        mods = preview(source, target, false).mods;
        check(mods.incomplete && targetOnly(mods, "only-disabled").state == ModCheck.State.UNKNOWN
                && targetOnly(mods, "only-enabled").state == ModCheck.State.UNKNOWN,
            "Incomplete target inventory cannot establish target-only certainty");
        Files.delete(broken);
        broken = source.resolve("mods/broken.jar");
        Files.write(broken, new byte[]{1, 2, 3});
        mods = preview(source, target, false).mods;
        check(mods.incomplete && targetOnly(mods, "only-disabled").state == ModCheck.State.UNKNOWN,
            "Incomplete source inventory cannot establish target-only certainty");
        Files.delete(broken);

        Path sharedDisabled = same.resolveSibling("shared.jar.disabled");
        Files.move(same, sharedDisabled);
        mods = preview(source, target, false).mods;
        check(mods.differences.stream().anyMatch(d -> d.id.equals("shared-id") && d.state == ModCheck.State.DISABLED)
                && mods.missing > 0 && mods.requiresWorldConfirmation(),
            "A source-enabled mod disabled on target must still affect real import permission");
        Files.move(sharedDisabled, same);

        jar(source.resolve("mods/same-name.jar"), "1", "other-source");
        jar(target.resolve("mods/same-name.jar.disabled"), "1", "other-target");
        mods = preview(source, target, false).mods;
        check(mods.differences.stream().anyMatch(d -> d.id.equals("other-source") && d.state == ModCheck.State.MISSING)
                && targetOnly(mods, "other-target").state == ModCheck.State.TARGET_ONLY_DISABLED,
            "Same filename does not establish a mod identity or disable a different source mod");
    }

    public static void run(java.util.function.Consumer<ModCheck> verifyRows) throws Exception {
        Path root = Files.createTempDirectory("mod-risk-coverage");
        String added = null;
        Field catalogField = PackCatalog.class.getDeclaredField("MODS");
        catalogField.setAccessible(true);
        @SuppressWarnings("unchecked") Map<String,Object> catalog = (Map<String,Object>) catalogField.get(null);
        try {
            targetOnlyDisabled(root.resolve("target-only"), verifyRows);
            Map<String,Object> official = null;
            for (Object raw : catalog.values()) {
                Map<String,Object> entry = MiniJson.asObject(raw);
                if (MiniJson.asArray(entry.get("ids")).equals(Collections.singletonList("sparkNH"))
                        && MiniJson.asArray(entry.get("versions")).contains("2.9.3")) { official = entry; break; }
            }
            check(official != null, "Committed GTNH 2.9.3 sparkNH baseline required");
            Path source = Files.createDirectory(root.resolve("GTNH_2.9.3")), target = Files.createDirectory(root.resolve("GTNH_2.9.0"));
            Path original = source.resolve("mods/spark-original.jar"), custom = target.resolve("mods/spark-custom.jar");
            jar(original, "official-fixture", "sparkNH");
            jar(custom, "custom-fixture", "sparkNH");
            String sha = Sha256.computeSha256(original);
            check(!catalog.containsKey(sha), "Fixture hash must not replace a real catalog record");
            catalog.put(sha, official);
            added = sha;
            Path save = Files.createDirectories(source.resolve("saves/Test"));
            NbtIo.Compound level = new NbtIo.Compound(), data = new NbtIo.Compound();
            data.putString("LevelName", "Test");
            level.put("Data", data);
            Files.write(save.resolve("level.dat"), NbtIo.writeCompressed(level));
            denied(preview(source, target, false), target);
            // An export carries the source baseline, not the original JAR or its filename.
            MigrationPreview exporting = MigrationPreview.read(MigrationPreview.Mode.EXPORT, source, source, "", "", message -> {});
            for (MigrationItem item : exporting.items) item.choose(item.category == MigrationItem.Category.WORLD);
            MigrationPlan giving = new MigrationPlan(exporting.items, true);
            Path zip = root.resolve("world.zip");
            exporting.exportTo(source, zip, false, "Example", "", "", giving, message -> {});
            denied(preview(zip, target, true), target);
            Path unknownTarget = Files.createDirectories(root.resolve("unknown-pack"));
            jar(unknownTarget.resolve("mods/extra.jar.disabled"), "1", "zip-target-only");
            ModCheck limited = preview(zip, unknownTarget, true).mods;
            check(limited.manifestOnly && limited.differences.stream().noneMatch(d -> d.state == ModCheck.State.TARGET_ONLY || d.state == ModCheck.State.TARGET_ONLY_DISABLED),
                "Manifest-only archive cannot establish target-only identity");
            // Even an otherwise recognized single replacement is ambiguous if another target
            // JAR overlaps it. A unique exact replacement retains its existing DIFFERENT meaning.
            Path sameVersion = Files.createDirectory(Files.createDirectory(root.resolve("same")).resolve("GTNH_2.9.3"));
            Path same = sameVersion.resolve("mods/spark.jar");
            Files.createDirectories(same.getParent());
            Files.copy(original, same);
            check(!preview(source, sameVersion, false).mods.requiresWorldConfirmation(), "Pristine matching pack remains normal");
            Files.copy(custom, same, StandardCopyOption.REPLACE_EXISTING);
            ModCheck known = preview(source, sameVersion, false).mods;
            check(!known.requiresWorldConfirmation() && known.differences.stream()
                .anyMatch(d -> d.state == ModCheck.State.DIFFERENT), "Single identified exact replacement retains prior semantics");
            Path duplicate = same.resolveSibling("duplicate.jar");
            Files.copy(custom, duplicate);
            denied(preview(source, sameVersion, false), sameVersion);
            denied(preview(zip, sameVersion, true), sameVersion);
            Files.delete(duplicate);
            jar(same, "partial-fixture", "sparkNH", "other-id");
            denied(preview(source, sameVersion, false), sameVersion);
            denied(preview(zip, sameVersion, true), sameVersion);
            Files.copy(original, same, StandardCopyOption.REPLACE_EXISTING);
            jar(duplicate, "unrelated", "target-extra");
            Files.copy(duplicate, duplicate.resolveSibling("other-extra.jar"));
            check(!preview(source, sameVersion, false).mods.requiresWorldConfirmation(), "Unrelated target-only diagnostics do not expand world permission");
            Files.move(original, original.resolveSibling("spark-original.jar.disabled"));
            check(!preview(source, target, false).mods.requiresWorldConfirmation(), "Explicitly disabled source mod cannot be reported missing");
        } finally {
            if (added != null) catalog.remove(added);
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
            }
        }
    }
}
