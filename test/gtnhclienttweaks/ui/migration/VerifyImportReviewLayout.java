package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.migration.model.DiscoveredSource;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.MigrationPlan;
import gtnhclienttweaks.migration.model.ScanCoverage;
import gtnhclienttweaks.migration.pack.ModCheck;
import gtnhclienttweaks.migration.settings.SettingsSnapshot;
import gtnhclienttweaks.migration.transfer.MigrationPreview;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Mouse;

/** Actual Step 3 layout and independent, explicit frozen-plan permissions. */
public final class VerifyImportReviewLayout {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static Field field(String name) throws Exception {
        Field field = MigrationScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static MigrationPlan plan(MigrationScreen screen) throws Exception {
        return (MigrationPlan) field("plan").get(screen);
    }

    private static GuiButton confirm(MigrationScreen screen) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == 3).findFirst()
            .orElseThrow(() -> new AssertionError("Review must have confirm control"));
    }

    private static ModCheck unavailableMods() throws Exception {
        Class<?> inventory = Class.forName("gtnhclienttweaks.migration.pack.Inventory");
        Constructor<ModCheck> ctor = ModCheck.class.getDeclaredConstructor(inventory, inventory, boolean.class);
        ctor.setAccessible(true);
        ModCheck mods = ctor.newInstance(null, null, false);
        check(mods.requiresWorldConfirmation(), "Fixture supplies an actual unavailable inventory risk");
        return mods;
    }

    private static MigrationScreen fixture(int width, boolean archive, boolean worlds, boolean risky,
            long[] time) throws Exception {
        MigrationScreen screen = new MigrationScreen(null, () -> time[0]);
        screen.field_146294_l = width;
        screen.field_146295_m = width <= 320 ? 240 : width <= 500 ? 320 : width == 732 ? 386 : 720;
        screen.field_146289_q = new VerifyExplicitReading.ProportionalFont();
        HomePage.Task task = archive ? HomePage.Task.ZIP : HomePage.Task.INSTANCE;
        Path source = Paths.get("/opt/fixture/very-long-source-location/another-long-path-segment/previous-client/"
            + (archive ? "fixture-package.zip" : ".minecraft"));
        DiscoveredSource origin = new DiscoveredSource(source, archive, "Previous Client", "",
            "Previous Client", "GTNH 2.9.1", "", archive ? "Fixture archive note" : "", "",
            2048L, 0L);
        MigrationItem item = MigrationItem.simple(worlds ? Category.WORLD : Category.SHOTS,
            worlds ? "saves/FixtureWorld" : "screenshots/fixture.png", "Fixture");
        item.choose(true);
        List<MigrationItem> items = Collections.singletonList(item);
        Constructor<MigrationPreview> ctor = MigrationPreview.class.getDeclaredConstructor(MigrationPreview.Mode.class,
            Path.class, DiscoveredSource.class, List.class, ModCheck.class, ScanCoverage.class, SettingsSnapshot.class,
            String.class);
        ctor.setAccessible(true);
        MigrationPreview preview = ctor.newInstance(task.mode(), screen.field_146297_k.field_71412_D.toPath(),
            origin, items, risky ? unavailableMods() : null, new ScanCoverage(), new SettingsSnapshot(), "");
        field("task").set(screen, task);
        field("instance").set(screen, "Current Client");
        screen.bindPreview(preview);
        screen.clickCenter(confirm(screen));
        check(field("page").get(screen) == MigrationScreen.Page.REVIEW, "Actual next button must enter review");
        return screen;
    }

    private static void wheel(MigrationScreen screen, int x, int y, int delta) {
        Mouse.eventX = Mouse.x = (x * screen.field_146297_k.field_71443_c + screen.field_146294_l - 1)
            / screen.field_146294_l;
        Mouse.eventY = Mouse.y = ((screen.field_146295_m - y - 1) * screen.field_146297_k.field_71440_d
            + screen.field_146295_m - 1) / screen.field_146295_m;
        Mouse.event = Mouse.accumulated = delta;
        try { screen.func_146269_k(); }
        finally { Mouse.event = Mouse.accumulated = 0; }
    }

    private static void geometry(MigrationScreen screen, boolean archive, int expected) throws Exception {
        PageLayout frame = screen.frame;
        check(screen.frame.reviewFooter.consents.size() == expected, "Only needed permissions use fixed controls");
        check(frame.importReviewCard != null && frame.importCardHeight >= 24,
            "Complete top paths retain a real readable viewport at every size");
        check(frame.importPathTop == frame.cardTop && frame.importPathTop + frame.importCardHeight < frame.listY,
            "Path card does not overlap the review tree");
        check(screen.list.capacity >= 1 && frame.listY + frame.rowH <= frame.listEnd,
            "At least one review row remains visible");
        ReviewFooter footer = frame.reviewFooter;
        check(footer.rangeRight == screen.list.right && footer.listEnd == frame.listEnd,
            "Footer range and tree use one actual viewport geometry");
        check(footer.headingLines.isEmpty() == (expected == 0) && footer.summaryLines.isEmpty(),
            "Only required permits have a heading; review never duplicates counts");
        for (ReviewFooter.Consent c : footer.consents) {
            check(c.x >= frame.left && c.x + c.width <= frame.actionRight
                && c.y >= frame.listEnd && c.y + c.height <= screen.field_146295_m,
                "Complete consent block stays outside the tree and within the screen");
            for (GuiButton button : screen.field_146292_n) {
                if (button.field_146127_k != 0 && button.field_146127_k != 3) continue;
                check(c.x + c.width <= button.field_146128_h || c.x >= button.field_146128_h + button.field_146120_f
                    || c.y + c.height <= button.field_146129_i || c.y >= button.field_146129_i + button.field_146121_g,
                    "Consent block and navigation never overlap");
            }
        }
        check(footer.statusRight == (frame.useSidePanel ? screen.list.right : frame.actionRight),
            "Idle warning/action lane follows the left tree only in wide review");
        if (frame.useSidePanel && expected > 0) {
            GuiButton next = confirm(screen);
            int naturalWidth = screen.field_146289_q.func_78256_a(L10n.tr("gtnhclienttweaks.migration.review.confirmations"));
            for (ReviewFooter.Consent c : footer.consents) {
                String label = L10n.tr(c.source ? "gtnhclienttweaks.migration.world.closed" : "gtnhclienttweaks.mods.confirmRisk");
                naturalWidth = Math.max(naturalWidth, 16 + screen.field_146289_q.func_78256_a(label));
                check(c.x == footer.headingX && c.x >= footer.statusRight + 6,
                    "Wide permission blocks align with their common heading, outside the left lane");
            }
            check(footer.headingX + footer.headingWidth == next.field_146128_h + next.field_146120_f
                    && footer.headingX + footer.headingWidth == frame.actionRight
                    && footer.headingWidth == Math.min(naturalWidth, frame.actionRight - footer.statusRight - 6),
                "Wide confirmation group uses natural measured width constrained by its lane, right-aligned with Import");
            ReviewFooter.Consent last = footer.consents.get(footer.consents.size() - 1);
            check(next.field_146129_i - (last.y + last.height) == 6,
                "Last measured confirmation block leaves a compact gap above Import");
        }
        if (expected == 2) {
            ReviewFooter.Consent a = screen.frame.reviewFooter.consents.get(0), b = screen.frame.reviewFooter.consents.get(1);
            check(a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height <= b.y || b.y + b.height <= a.y,
                "Independent permissions do not overlap");
        }
        check(screen.list.rows.stream().noneMatch(r -> "review:identity".equals(r.inspectKey)
                || "review:sourceClosed".equals(r.inspectKey) || r.mark != null),
            "Review tree does not duplicate identity or editable permission rows");
        DetailRenderer.DetailCard paths = frame.importReviewCard;
        check(paths.entries.stream().filter(e -> e.isPath).count() == 2
            && paths.entries.stream().anyMatch(e -> e.value.replace('\\', '/').contains("very-long-source-location"))
            && paths.entries.stream().anyMatch(e -> e.value.equals(screen.field_146297_k.field_71412_D.toPath()
                .toAbsolutePath().normalize().toString())),
            "Both actual complete paths are kept in the same top card");
        List<DetailRenderer.DetailEntry> groups = paths.entries.stream().filter(e -> e.isPath)
            .collect(java.util.stream.Collectors.toList());
        int from = paths.entries.indexOf(groups.get(0)), to = paths.entries.indexOf(groups.get(1));
        check(from > 0 && to == from + 2
                && paths.entries.get(from - 1).value.contains("Previous Client")
                && paths.entries.get(to - 1).value.contains("Current Client")
                && groups.get(0).label.isEmpty() && groups.get(1).label.isEmpty()
                && groups.get(0).gapBefore == groups.get(1).gapBefore,
            "Source and target names are immediately followed by their own path, never duplicate path labels");
        check(paths.entries.stream().anyMatch(e -> e.value.contains("Fixture archive note")) == archive,
            "Archive note is present only for the archive which actually supplied it");
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
        check(screen.field_146289_q.positions.values().stream().anyMatch(pos -> pos[0] >= frame.left
            && pos[0] < frame.actionRight && pos[1] >= frame.importPathTop + 8
            && pos[1] + 9 <= frame.importPathTop + frame.importCardHeight - 6), "At least one actual path line is painted");
        String range = screen.list.rangeText();
        if (!range.isEmpty()) {
            int[] pos = screen.field_146289_q.positions.get(range);
            check(pos != null && pos[0] + screen.field_146289_q.func_78256_a(range) == screen.list.right
                && pos[1] == footer.rangeY, "Actual range paint ends at tree right edge");
        }
        if (expected != 0) check(drawnHeading(screen), "All confirmation heading lines are drawn");
        MigrationPlan original = plan(screen);
        if (paths.maxScroll > 0) {
            int x = frame.actionRight - 15, y = frame.importPathTop + 9;
            wheel(screen, x, y, -120);
            check(paths.scrollY > 0 && plan(screen) == original, "Pointer over the fixed path card scrolls only that card");
            while (paths.scrollY < paths.maxScroll) {
                int old = paths.scrollY;
                wheel(screen, x, y, -120);
                check(paths.scrollY > old, "Complete path card must scroll to its actual end");
            }
        }
        if (frame.useSidePanel) verifyWideError(screen, expected);
    }

    private static void verifyWideError(MigrationScreen screen, int expected) throws Exception {
        ReviewFooter footer = screen.frame.reviewFooter;
        MigrationPlan frozen = plan(screen);
        String stamp = geometryStamp(screen);
        field("error").set(screen, "A long fixture warning kept in the left review lane");
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(-1, -1, 0);
        String details = L10n.tr("gtnhclienttweaks.migration.err.details");
        int[] pos = screen.field_146289_q.positions.get(details);
        check(pos != null && pos[0] + screen.field_146289_q.func_78256_a(details) == footer.statusRight
                && pos[1] == footer.feedbackY && footer.errorHit(pos[0], pos[1])
                && !footer.errorHit(footer.statusRight, pos[1]),
            "Actual error link ends in the left lane; right lane is outside its hit region");
        check(expected == 0 || drawnHeading(screen), "Error does not hide the visible confirmation group");
        screen.func_73864_a(pos[0] + 1, pos[1] + 1, 1);
        check(!Boolean.TRUE.equals(field("readingError").get(screen)), "Right-click never opens error details");
        screen.func_73864_a(pos[0] + 1, pos[1] + 1, 0);
        check(Boolean.TRUE.equals(field("readingError").get(screen)), "Actual left-lane error action opens details");
        screen.clickCenter(screen.field_146292_n.stream().filter(b -> b.field_146127_k == 0).findFirst().get());
        check(plan(screen) == frozen && geometryStamp(screen).equals(stamp),
            "Returning from error preserves the exact plan and idle geometry");
        field("error").set(screen, "");
    }

    /** Proportional-font draw capture proves the one actual frame contains all four lines. */
    private static void framedPaths(int width) {
        int height = width <= 320 ? 240 : width <= 500 ? 320 : width == 732 ? 386 : 720;
        PageLayout frame = new PageLayout(MigrationScreen.Page.REVIEW, width, height, false, false);
        // Reserve a narrow-window footer comparable to two fixed permission marks.
        frame.listEnd -= 28;
        FontRenderer font = new VerifyExplicitReading.ProportionalFont();
        Path from = Paths.get("/opt/source/fixture-source-directory/another-segment/third-segment/fixture-package.zip");
        Path to = Paths.get("/opt/target/fixture-target-directory/another-folder/final-folder/.minecraft");
        DiscoveredSource source = new DiscoveredSource(from, true, "Fixture", "", "Fixture", "GTNH 2.9.1",
            "2026-01-02 03:04:05", "Actual fixture note", "2.9-9.9.9", 2048L, 0L);
        DetailRenderer.DetailCard paths = DetailContent.importPaths(source, to, "Fixture Source", "Fixture Target");
        frame.layoutImportPaths(font, paths);
        int cardBottom = frame.importPathTop + frame.importCardHeight;
        check(frame.importPathTop == frame.cardTop && frame.importCardHeight >= 24
                && cardBottom < frame.listY && frame.listY + frame.rowH <= frame.listEnd,
            "One full-width card with readable body and reserved review row");
        String fromLabel = L10n.tr("gtnhclienttweaks.migration.review.fromToTitle", "Fixture Source");
        String toLabel = L10n.tr("gtnhclienttweaks.migration.review.fromToDesc", "Fixture Target");
        String warning = L10n.tr("gtnhclienttweaks.migration.review.newerModTitle");
        check(paths.entries.get(0).value.equals(warning), "Only a genuine newer version gets a first-line warning");
        GuiScreen.rectangles = new java.util.ArrayList<>();
        try {
            java.util.LinkedHashSet<String> rendered = new java.util.LinkedHashSet<>();
            for (int attempt = 0; attempt < 1000; attempt++) {
                font.lines.clear();
                GuiScreen.rectangles.clear();
                frame.drawCards(font, -1, -1);
                check(GuiScreen.rectangles.stream().anyMatch(r -> r[0] == frame.left && r[1] == frame.importPathTop
                    && r[2] == frame.actionRight && r[3] == frame.importPathTop + 1),
                    "A single full-width frame is actually painted around all identity content");
                for (java.util.Map.Entry<String, int[]> entry : font.positions.entrySet()) {
                    int[] pos = entry.getValue();
                    check(pos[0] >= frame.left + 8 && pos[0] + font.func_78256_a(entry.getKey()) <= frame.actionRight - 12
                        && pos[1] >= frame.importPathTop + 8 && pos[1] + 9 <= cardBottom - 6,
                        "No names or path labels leak outside their framed viewport: " + entry.getKey());
                }
                rendered.addAll(font.drawn);
                if (attempt == 0) {
                    List<String> warningParts = UiChrome.wrapText(font, warning, frame.actionRight - frame.left - 20);
                    check(!warningParts.isEmpty() && rendered.contains(warningParts.get(0)),
                        "Newer version warning is visible at the start of the card");
                }
                if (paths.scrollY >= paths.maxScroll) break;
                int before = paths.scrollY;
                check(frame.wheel(-1, frame.left + 12, frame.importPathTop + 9) && paths.scrollY > before,
                    "Scroll reads through the actual card, not a hover overlay");
            }
            int space = frame.actionRight - frame.left - 20;
            List<String> all = new java.util.ArrayList<>(rendered);
            List<String> fromParts = UiChrome.wrapPath(font, from.toString(), space);
            List<String> toParts = UiChrome.wrapPath(font, to.toString(), space);
            check(rendered.contains(fromLabel) && rendered.contains(toLabel)
                && rendered.containsAll(fromParts) && rendered.containsAll(toParts),
                "Names and all path segments are actually accessible by scrolling");
            check(all.indexOf(fromLabel) < all.indexOf(fromParts.get(0))
                && all.indexOf(fromParts.get(fromParts.size() - 1)) < all.indexOf(toLabel)
                && all.indexOf(toLabel) < all.indexOf(toParts.get(0)),
                "Actual paint order keeps each name adjacent to its corresponding path");
            String allText = String.join(" ", all);
            check(allText.contains("Actual fixture note") && allText.contains("2026-01-02 03:04")
                && allText.contains(DetailContent.size(source.fileSize)),
                "Actual archive note, date and size remain readable");
            check(paths.entries.stream().filter(e -> e.isPath).allMatch(e -> e.label.isEmpty())
                && !rendered.contains("Source path") && !rendered.contains("Target path")
                && !rendered.contains("来源路径") && !rendered.contains("目标路径"),
                "No redundant source-path or target-path headings are drawn");

            // A short ordinary card fits without scrolling: check actual glyph margins, not just box geometry.
            PageLayout simple = new PageLayout(MigrationScreen.Page.REVIEW, width, height, false, false);
            Path shortFrom = Paths.get("/opt/old"), shortTo = Paths.get("/opt/new");
            DiscoveredSource ordinary = new DiscoveredSource(shortFrom, false, "Old", "", "Old",
                "GTNH 2.9.1", "", "", "", 0L, 0L);
            DetailRenderer.DetailCard small = DetailContent.importPaths(ordinary, shortTo, "Old", "New");
            simple.layoutImportPaths(font, small);
            font.lines.clear();
            GuiScreen.rectangles.clear();
            simple.drawCards(font, -1, -1);
            check(small.maxScroll == 0 && font.positions.size() == 4,
                "Ordinary complete card paints both names and both paths without clipping");
            int firstY = font.positions.values().stream().mapToInt(pos -> pos[1]).min().getAsInt();
            int lastY = font.positions.values().stream().mapToInt(pos -> pos[1] + 9).max().getAsInt();
            check(firstY - simple.importPathTop == 8
                && simple.importPathTop + simple.importCardHeight - lastY == 8
                && font.positions.values().stream().allMatch(pos -> pos[0] == simple.left + 8),
                "Actual first and last glyphs have balanced 8px margins and all four lines share a left inset");
        } finally {
            GuiScreen.rectangles = null;
        }
    }

    private static ReviewFooter.Consent consent(MigrationScreen screen, boolean source) {
        return screen.frame.reviewFooter.consents.stream().filter(c -> c.source == source).findFirst().get();
    }

    private static void permissions(MigrationScreen screen) throws Exception {
        MigrationPlan initial = plan(screen);
        String before = geometryStamp(screen);
        ReviewFooter footer = screen.frame.reviewFooter;
        screen.func_73864_a(footer.headingX + 2, footer.headingY + 3, 0);
        check(!initial.sourceClosed && !initial.modRiskAccepted && !confirm(screen).field_146124_l,
            "Neither permission is implicitly granted");
        for (ReviewFooter.Consent c : screen.frame.reviewFooter.consents) {
            check(c.hit(c.x, c.y) && c.hit(c.x + c.width - 1, c.y + c.height - 1)
                && !c.hit(c.x - 1, c.y) && !c.hit(c.x + c.width, c.y)
                && !c.hit(c.x, c.y - 1) && !c.hit(c.x, c.y + c.height),
                "Each measured consent row owns exactly its rectangle, excluding neighboring rows and gaps");
            screen.func_73864_a(c.x + 18, c.y + 3, 1);
            screen.func_73864_a(c.x + 3, c.y + 3, 1);
            wheel(screen, c.x + 18, c.y + 3, -120);
        }
        check(plan(screen) == initial && !confirm(screen).field_146124_l,
            "Consent heading, right-click and wheel never grant permission");
        ReviewFooter.Consent source = consent(screen, true);
        screen.func_73864_a(source.x + 18, source.y + source.height - 3, 0);
        check(before.equals(geometryStamp(screen)), "Geometry is fixed after source toggle");
        MigrationPlan one = plan(screen);
        check(one.sourceClosed && !one.modRiskAccepted && !confirm(screen).field_146124_l,
            "Source label row alone grants only source permission");
        ReviewFooter.Consent mods = consent(screen, false);
        screen.func_73864_a(mods.x + 3, mods.y + 3, 0);
        check(before.equals(geometryStamp(screen)), "Geometry is fixed after risk toggle");
        MigrationPlan both = plan(screen);
        check(both.sourceClosed && both.modRiskAccepted && confirm(screen).field_146124_l,
            "Only both explicit marks unlock the final import button");
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(-1, -1, 0);
        check(screen.frame.reviewFooter.summaryLines.isEmpty() && drawnHeading(screen)
                && !drawnStatus(screen, "closeSource") && !drawnStatus(screen, "modRisk"),
            "Confirmed import has no duplicate totals or stale permission hint");
        // Drive only a synthetic worker: the real permission plan remains frozen and
        // no real target is read or written. Both marks must disappear through rollback.
        List<int[]> oldRects = GuiScreen.rectangles;
        BackgroundJob job = new BackgroundJob("Preparing", listener -> () -> {}, failure -> {});
        try {
            GuiScreen.rectangles = new java.util.ArrayList<>();
            screen.activity.attach(job, "Import", false, true);
            screen.func_73866_w_();
            check(before.equals(geometryStamp(screen)) && plan(screen) == both,
                "Busy layout retains the same frozen permissions and geometry");
            for (boolean rollingBack : new boolean[]{false, true}) {
                if (rollingBack) job.onCommitProgress(L10n.tr("gtnhclienttweaks.migration.worker.rollingBack"), -1, 0);
                screen.field_146289_q.lines.clear();
                GuiScreen.rectangles.clear();
                screen.func_73863_a(-1, -1, 0);
                check(!drawnHeading(screen), "While working or rolling back the consent heading is hidden");
                for (ReviewFooter.Consent c : screen.frame.reviewFooter.consents) {
                    check(GuiScreen.rectangles.stream().noneMatch(r -> r[0] == c.x && r[1] == c.y - 1
                        && r[2] == c.x + 11 && r[3] == c.y),
                        "Busy presentation does not draw either checkbox frame");
                    check(c.lines.stream().noneMatch(line -> {
                        int[] pos = screen.field_146289_q.positions.get(line);
                        return pos != null && pos[0] == c.x + 16 && pos[1] >= c.y && pos[1] < c.y + c.height;
                    }), "Busy presentation does not draw checkbox labels");
                    screen.func_73864_a(c.x + 3, c.y + 3, 0);
                    screen.func_73864_a(c.x + 18, c.y + c.height - 3, 0);
                }
                check(plan(screen) == both && !confirm(screen).field_146124_l,
                    "Busy hidden marks cannot mutate the plan or restart import");
                ReviewFooter active = screen.frame.reviewFooter;
                check(GuiScreen.rectangles.stream().filter(r -> r[0] == active.left && r[1] == active.barY
                    && r[2] == active.right && r[3] == active.barY + 1).count() == 1,
                    "The actual progress bar replaces confirmation content");
            }
        } finally {
            screen.activity.detach();
            GuiScreen.rectangles = oldRects;
        }
        field("error").set(screen, "Fixture rollback failure");
        screen.func_73866_w_();
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(-1, -1, 0);
        check(before.equals(geometryStamp(screen)) && plan(screen) == both && drawnHeading(screen)
            && screen.field_146289_q.drawn.contains(L10n.tr("gtnhclienttweaks.migration.err.details")),
            "On failure the same two permissions return with independent error feedback");
        field("error").set(screen, "");
        // Do not press the final import button. Revocation must work before any actual write.
        source = consent(screen, true);
        screen.func_73864_a(source.x + 3, source.y + 3, 0);
        check(before.equals(geometryStamp(screen)), "Geometry is fixed after revocation");
        check(!plan(screen).sourceClosed && plan(screen).modRiskAccepted && !confirm(screen).field_146124_l,
            "Explicit revocation affects only the matching permission");
    }

    private static String geometryStamp(MigrationScreen screen) {
        PageLayout f = screen.frame;
        ReviewFooter r = f.reviewFooter;
        StringBuilder stamp = new StringBuilder().append(f.listY).append(':').append(f.listEnd)
            .append(':').append(f.importPathTop).append(':').append(f.importCardHeight)
            .append(':').append(r.rangeRight).append(':').append(r.rangeY).append(':').append(r.feedbackY)
            .append(':').append(r.barY).append(':').append(r.headingX).append(':').append(r.headingY);
        for (ReviewFooter.Consent c : r.consents)
            stamp.append(':').append(c.x).append(':').append(c.y).append(':').append(c.width).append(':').append(c.height);
        for (GuiButton b : screen.field_146292_n)
            stamp.append(':').append(b.field_146128_h).append(':').append(b.field_146129_i)
                .append(':').append(b.field_146120_f).append(':').append(b.field_146121_g);
        return stamp.toString();
    }

    private static boolean drawnHeading(MigrationScreen screen) {
        List<String> heading = screen.frame.reviewFooter.headingLines;
        return !heading.isEmpty() && screen.field_146289_q.drawn.containsAll(heading);
    }

    private static boolean drawnStatus(MigrationScreen screen, String key) {
        String status = L10n.tr("gtnhclienttweaks.migration.status." + key);
        // A proportional layout may trim a long status; a distinctive visible prefix suffices.
        String prefix = status.substring(0, Math.min(12, status.length()));
        return screen.field_146289_q.drawn.stream().anyMatch(text -> text.startsWith(prefix));
    }

    private static void permissionReading(MigrationScreen screen, long[] time, String pendingKey) throws Exception {
        MigrationPlan frozen = plan(screen);
        int consentCount = screen.frame.reviewFooter.consents.size();
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(-1, -1, 0);
        check(drawnHeading(screen) && !confirm(screen).field_146124_l,
            "Visible confirmation controls have their actual pending status");
        ItemList.Row group = screen.list.rows.stream().filter(r -> r.inspectKey.equals("review:group:singleplayer"))
            .findFirst().orElseThrow(() -> new AssertionError("World group for reading"));
        screen.list.scroll(screen.list.rows.indexOf(group));
        int x = screen.list.rowLeft(group) + SelectionView.TITLE_INSET + 2;
        int y = screen.list.rowY(screen.list.rows.indexOf(group)) + 5;
        screen.func_73864_a(x, y, 0);
        time[0] += SelectionView.DOUBLE_CLICK_NANOS;
        screen.func_73876_c();
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(-1, -1, 0);
        if (!screen.list.useSidePanel) {
            check(screen.list.fullDetail && screen.frame.reviewFooter.consents.isEmpty()
                && screen.field_146292_n.stream().noneMatch(b -> b.field_146127_k == 3),
                "Full-page reading hides actual permission controls and confirm button");
            check(!drawnStatus(screen, "closeSource") && !drawnStatus(screen, "modRisk"),
                "Reading must never point to hidden permission controls");
            List<String> totals = screen.frame.reviewFooter.summaryLines;
            check(!totals.isEmpty() && screen.field_146289_q.drawn.contains(totals.get(0)),
                "Reading draws the ordinary frozen totals instead");
            screen.clickCenter(screen.field_146292_n.stream().filter(b -> b.field_146127_k == 0).findFirst().get());
            screen.field_146289_q.lines.clear();
            screen.func_73863_a(-1, -1, 0);
            check(!screen.list.fullDetail && screen.frame.reviewFooter.consents.size() == consentCount && drawnHeading(screen),
                "Returning restores actual consent controls and pending status");
        } else {
            check(!screen.list.fullDetail && screen.frame.reviewFooter.consents.size() == consentCount && drawnHeading(screen),
                "Wide review keeps the real controls and pending status visible while inspecting");
        }
        check(plan(screen) == frozen && !confirm(screen).field_146124_l,
            "Reading, returning or waiting cannot change the required frozen permissions");
        screen.clickCenter(confirm(screen));
        check(plan(screen) == frozen && field("page").get(screen) == MigrationScreen.Page.REVIEW && !screen.activity.busy(),
            "Clicking the unpermitted import action cannot begin any write");
    }

    private static void disclosure(MigrationScreen screen, long[] time) throws Exception {
        MigrationPlan frozen = plan(screen);
        ItemList.Row group = screen.list.rows.stream().filter(r -> r.inspectKey.equals("review:group:singleplayer"))
            .findFirst().orElseThrow(() -> new AssertionError("World group in actual review"));
        screen.list.scroll(screen.list.rows.indexOf(group));
        int index = screen.list.rows.indexOf(group);
        check(index >= screen.list.offset && index < screen.list.offset + screen.list.capacity,
            "World group must be accessible");
        int x = screen.list.rowLeft(group) + SelectionView.TITLE_INSET + 2;
        int y = screen.list.rowY(index) + 5;
        screen.func_73864_a(x, y, 0);
        time[0] += 100_000_000L;
        screen.func_73864_a(x, y, 0);
        check(plan(screen) == frozen && screen.list.rows.stream().anyMatch(r -> r.depth > 0),
            "Double-click discloses read-only group without changing frozen plan");
        group = screen.list.rows.stream().filter(r -> r.inspectKey.equals("review:group:singleplayer")).findFirst().get();
        screen.list.scroll(screen.list.rows.indexOf(group));
        screen.func_73864_a(screen.list.right - 10, screen.list.rowY(screen.list.rows.indexOf(group)) + 5, 0);
        check(plan(screen) == frozen && screen.list.rows.stream().noneMatch(r -> r.depth > 0),
            "Explicit disclosure close keeps the same frozen plan");
    }

    public static void run() throws Exception {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                String close = L10n.tr("gtnhclienttweaks.migration.status.closeSource");
                String risk = L10n.tr("gtnhclienttweaks.migration.status.modRisk");
                check(close.contains(L10n.tr("gtnhclienttweaks.migration.world.closed"))
                        && risk.contains(L10n.tr("gtnhclienttweaks.mods.confirmRisk"))
                        && !close.contains("上方") && !risk.contains("上方")
                        && !close.contains("above") && !risk.contains("above"),
                    "Both pending instructions name the actual controls without a directional assumption");
                for (int width : new int[]{230, 320, 500, 732, 1280}) {
                    if (width == 320 || width == 732 || width == 1280) framedPaths(width);
                    long[] time = {1_000_000_000L};
                    MigrationScreen none = fixture(width, false, false, true, time);
                    geometry(none, false, 0);
                    check(confirm(none).field_146124_l, "No worlds means no world permission gate");
                    MigrationScreen sourceOnly = fixture(width, false, true, false, time);
                    geometry(sourceOnly, false, 1);
                    check(consent(sourceOnly, true).source && !confirm(sourceOnly).field_146124_l,
                        "Instance world requires only closure when no mod risk exists");
                    MigrationScreen zip = fixture(width, true, true, true, time);
                    geometry(zip, true, 1);
                    check(!consent(zip, false).source && !confirm(zip).field_146124_l,
                        "Archive has no open-client gate, but its mod risk remains explicit");
                    permissionReading(zip, time, "modRisk");
                    MigrationScreen both = fixture(width, false, true, true, time);
                    geometry(both, false, 2);
                    permissionReading(both, time, "closeSource");
                    disclosure(both, time);
                    permissions(both);
                }
            }
        } finally {
            Mouse.event = Mouse.accumulated = 0;
            I18n.setLanguage(previous);
        }
    }
}
