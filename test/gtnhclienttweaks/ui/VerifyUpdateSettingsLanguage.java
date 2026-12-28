package gtnhclienttweaks.ui;

import gtnhclienttweaks.ClientSettings;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.Plugin;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.update.UpdateManager;
import gtnhclienttweaks.update.UpdateManifest;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

/** Read-only in-memory state fixtures; no actual update request, config write, game or reset. */
public final class VerifyUpdateSettingsLanguage {
    private static final String U = "gtnhclienttweaks.update.", S = "gtnhclienttweaks.settings.";

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static GuiButton button(GuiScreen screen, int id) {
        return screen.field_146292_n.stream().filter(b -> b.field_146127_k == id).findFirst()
            .orElseThrow(() -> new AssertionError("Missing visible button " + id));
    }

    private static void draw(GuiScreen screen) {
        screen.field_146289_q.lines.clear();
        screen.func_73863_a(0, 0, 0);
    }

    private static void bounds(GuiScreen screen) {
        for (GuiButton b : screen.field_146292_n) {
            check(b.field_146128_h >= 0 && b.field_146128_h + b.field_146120_f <= screen.field_146294_l
                && b.field_146129_i >= 0 && b.field_146129_i + b.field_146121_g <= screen.field_146295_m,
                "Every actual action remains within the viewport");
        }
    }

    private static UpdateManifest manifest(String version, String text) {
        return new UpdateManifest(version, "", "", "", "", 0L, "", text, Collections.emptyMap());
    }

    private static int noteField(UpdateScreen screen, String name) throws Exception {
        return field(UpdateScreen.class, name).getInt(screen);
    }

    private static boolean shows(UpdateScreen screen, String text) {
        return screen.field_146289_q.drawn.stream().anyMatch(line -> line.contains(text));
    }

    private static void centeredPage(UpdateScreen screen) throws Exception {
        bounds(screen);
        int top = noteField(screen, "top");
        int bottom = screen.field_146292_n.stream().mapToInt(b -> b.field_146129_i + b.field_146121_g).max().getAsInt();
        check(Math.abs(top - (screen.field_146295_m - bottom)) <= 1, "The entire content and controls are vertically centered");
        if (noteField(screen, "capacity") > 0) {
            int firstAction = screen.field_146292_n.stream().mapToInt(b -> b.field_146129_i).min().getAsInt();
            check(firstAction - noteField(screen, "notesBottom") == 8,
                "Actions follow the reader without a large empty area or overlap");
        }
    }

    private static int[] visibleThumb(UpdateScreen screen) {
        GuiScreen.rectangles = new java.util.ArrayList<>();
        try {
            draw(screen);
            return GuiScreen.rectangles.stream().filter(r -> r[4] == 0xffbdbdbd && r[2] - r[0] == 4)
                .findFirst().orElseThrow(() -> new AssertionError("Missing visible overflowing notes thumb"));
        } finally {
            GuiScreen.rectangles = null;
        }
    }

    private static void scrollReader(UpdateScreen screen) throws Exception {
        screen.func_73869_a((char) 0, 199);
        int[] thumb = visibleThumb(screen);
        int top = noteField(screen, "notesTop") + 3;
        int capacity = noteField(screen, "capacity");
        int bottom = top + noteField(screen, "notesBottom") - noteField(screen, "notesTop") - 7;
        int max = noteField(screen, "maxOffset");
        check(max > 0 && thumb[1] == top, "Home aligns rendered thumb to track");
        int x = thumb[0] + 1;
        screen.func_73864_a(x, bottom - 1, 1);
        check(noteField(screen, "offset") == 0, "Right click does not scroll");
        screen.func_73864_a(x, bottom - 1, 0);
        check(noteField(screen, "offset") == max, "Track click moves to bottom");
        check(visibleThumb(screen)[3] == bottom, "End aligns rendered thumb to track");
        screen.func_146273_a(x, top - 20, 0, 100);
        check(noteField(screen, "offset") == 0, "Track-click drag to beginning");
        screen.func_146286_b(x, top, 0);
        screen.func_146273_a(x, bottom + 20, 0, 100);
        check(noteField(screen, "offset") == 0, "Release ends drag");
        thumb = visibleThumb(screen);
        screen.func_73864_a(x, thumb[1] + 1, 0);
        screen.func_146273_a(x + 30, bottom + 20, 0, 100);
        check(noteField(screen, "offset") == max, "Thumb drag works outside track");
        screen.func_146286_b(x, bottom, 0);
        screen.func_73869_a((char) 0, 200);
        check(noteField(screen, "offset") == max - 1, "Up scrolls one line");
        screen.func_73869_a((char) 0, 208);
        check(noteField(screen, "offset") == max, "Down scrolls one line");
        screen.func_73869_a((char) 0, 201);
        check(noteField(screen, "offset") == Math.max(0, max - capacity), "PageUp scrolls one viewport");
        screen.func_73869_a((char) 0, 209);
        check(noteField(screen, "offset") == max, "PageDown scrolls one viewport");
        screen.func_73869_a((char) 0, 199);
        check(noteField(screen, "offset") == 0, "Home");
        screen.func_73869_a((char) 0, 207);
        check(noteField(screen, "offset") == max, "End");
        bounds(screen);
    }

    @SuppressWarnings("unchecked")
    private static void structuredNotes(UpdateScreen screen) throws Exception {
        String longTopic = "Long topic " + String.join("", Collections.nCopies(90, "x"));
        String longItem = "Wide body " + String.join("", Collections.nCopies(90, "y"));
        String longLabeled = "Tagged body " + String.join("", Collections.nCopies(90, "z"));
        UpdateManifest rich = manifest("2.9-9.1.0", "Plain paragraph.\r\n\r\nSecond paragraph.\r\n\r\n【界面与合成站】\r\n"
            + "- 【新增】Fresh option\r\n- 【优化】Cleaner layout\r\n- 【修复】Safe backup\r\n"
            + "  - Nested item\r\n1. Numbered step\r\n\r\n【" + longTopic + "】\r\n- " + longItem + "\r\n- 【优化】" + longLabeled);
        ((Map<String, String>) field(UpdateManifest.class, "history").get(rich))
            .put("2.9-9.0.5", "- 【新增】Historical change\n- Old note");
        field(UpdateManager.class, "latestManifest").set(null, rich);
        field(UpdateManager.class, "currentVersion").set(null, "2.9-9.0.0");
        field(UpdateManager.class, "state").set(null, UpdateManager.State.UPDATE_AVAILABLE);
        field(UpdateManager.class, "activeManifest").set(null, null);
        field(UpdateManager.class, "downloadError").set(null, false);
        draw(screen);
        List<UpdateScreen.NoteLine> lines = (List<UpdateScreen.NoteLine>) field(UpdateScreen.class, "notes").get(screen);
        List<String> rows = new java.util.ArrayList<>();
        for (UpdateScreen.NoteLine line : lines) rows.add(line.text);
        Map<String, Integer> groups = (Map<String, Integer>) field(UpdateScreen.class, "overview").get(screen);
        check(noteField(screen, "overviewTotal") == 8
            && groups.get("界面与合成站") == 4 && groups.get(longTopic) == 2
            && groups.get(L10n.tr(U + "otherNotes")) == 2,
            "The overview counts top-level authored entries across release history, not wrapped lines or nested points");
        check(shows(screen, L10n.tr(U + "noteCount", 8))
            && shows(screen, L10n.tr(U + "overview")) && shows(screen, "界面与合成站"),
            "The module summary and total are visible immediately");
        check(noteField(screen, "notesTop") > noteField(screen, "overviewY"),
            "The summary is distinct from the scrollable details");
        int plain = rows.indexOf("Plain paragraph."), topic = rows.indexOf("界面与合成站");
        check(lines.get(plain).indent == 0 && lines.get(plain + 1).height == 5
            && rows.get(plain + 1).isEmpty() && rows.get(topic - 1).isEmpty()
            && lines.get(topic - 1).height == 8 && rows.get(topic - 2).equals("Second paragraph."),
            "Paragraphs and module breaks have distinct spacing");
        int historic = rows.indexOf("Historical change");
        check(lines.get(topic).heading && lines.get(topic).indent == 0
            && "新增".equals(lines.get(historic).label) && !lines.get(historic).heading,
            "Historical classification remains authored text, not a topic");
        check(lines.get(rows.indexOf("Nested item")).indent > lines.get(rows.indexOf("1. Numbered step")).indent
            && lines.get(rows.indexOf("1. Numbered step")).indent > lines.get(plain).indent,
            "Nested and ordered lists retain structure by indentation");
        check(lines.get(rows.indexOf("v9.1.0")).heading && lines.get(rows.indexOf("v9.0.5")).heading,
            "Actual cumulative version headings are retained");
        int heading = 0;
        while (!rows.get(heading).startsWith("Long topic")) heading++;
        int headingEnd = heading;
        while (headingEnd < lines.size() && lines.get(headingEnd).heading) headingEnd++;
        check(headingEnd > heading + 1 && String.join("", rows.subList(heading, headingEnd)).equals(longTopic),
            "Long topic wraps completely without brackets");
        int unlabelled = 0, tagged = 0;
        while (!rows.get(unlabelled).startsWith("Wide body")) unlabelled++;
        while (!rows.get(tagged).startsWith("Tagged body")) tagged++;
        check(lines.get(unlabelled).indent == lines.get(unlabelled + 1).indent
            && lines.get(tagged).indent == lines.get(tagged + 1).indent
            && lines.get(tagged).indent > lines.get(unlabelled).indent
            && "优化".equals(lines.get(tagged).label) && lines.get(tagged + 1).label == null
            && lines.get(rows.indexOf("Old note")).indent == lines.get(unlabelled).indent,
            "Wrapped continuations retain the same body column while the category appears only once");
        check(rows.get(tagged - 1).isEmpty() && lines.get(tagged - 1).height == 3,
            "Separate list items have a smaller gap than paragraphs and topics");
        int max = noteField(screen, "maxOffset");
        Map<String, Integer> colors = new LinkedHashMap<>();
        Map<String, int[]> positions = new LinkedHashMap<>();
        List<int[]> rectangles = new java.util.ArrayList<>();
        screen.func_73869_a((char) 0, 199);
        GuiScreen.rectangles = rectangles;
        try {
            while (true) {
                draw(screen);
                check(shows(screen, L10n.tr(U + "noteCount", 8)),
                    "The total remains visible while browsing older notes");
                check(!screen.field_146289_q.drawn.contains("-"), "No decorative hyphen is drawn for a note item");
                colors.putAll(screen.field_146289_q.colors);
                positions.putAll(screen.field_146289_q.positions);
                if (noteField(screen, "offset") == max) break;
                screen.func_73869_a((char) 0, 209);
            }
        } finally {
            GuiScreen.rectangles = null;
        }
        check(colors.get("§lv9.1.0") == UiChrome.TEXT_PRIMARY && colors.get("§lv9.0.5") == UiChrome.TEXT_PRIMARY
            && colors.get("§l界面与合成站") == 0xdddddd
            && colors.get("§l" + rows.get(heading + 1)) == 0xdddddd,
            "Version and module headings are distinguished without additional accent colours");
        for (String title : new String[]{"§l界面与合成站", "§lv9.1.0", "§l" + rows.get(heading + 1)}) {
            check(positions.get(title)[0] == positions.get("Plain paragraph.")[0],
                "All note headings share the reader's left margin: " + title);
        }
        int[] first = positions.get(rows.get(tagged)), continuation = positions.get(rows.get(tagged + 1));
        check(colors.get("新增") == 0x9bd4aa && colors.get("优化") == 0x8fc5e3
            && colors.get("修复") == 0xe8bf82
            && colors.get("Fresh option") == 0xf7f7f7 && colors.get("Plain paragraph.") == 0xf7f7f7
            && colors.get("Historical change") == 0xf7f7f7 && first[0] == continuation[0]
            && first[0] > positions.get("Old note")[0] && first[0] == positions.get("Fresh option")[0]
            && first[0] == positions.get("Safe backup")[0] && first[0] > positions.get(rows.get(unlabelled))[0]
            && positions.get(rows.get(unlabelled))[0] == positions.get(rows.get(unlabelled + 1))[0]
            && positions.get("新增")[0] == positions.get("优化")[0] && positions.get("优化")[0] == positions.get("修复")[0],
            "Native text labels are coloured in one aligned column; all body continuations stay aligned");
        check(rectangles.stream().noneMatch(r -> r[4] == 0xff287449 || r[4] == 0xff25698d || r[4] == 0xff915d27
                || r[4] == 0xff9bd4aa || r[4] == 0xff8fc5e3 || r[4] == 0xffe8bf82),
            "No filled classification badges are drawn");
        centeredPage(screen);
    }

    private static void updates(int width, int height) throws Exception {
        Map<Field, Object> original = new LinkedHashMap<>();
        String[] fields = {"state", "latestManifest", "preview", "activeManifest", "activeRunningJar", "activeModsDir", "runningSha",
            "currentVersion", "previewConflict", "downloadError", "statusDetail", "pendingVersion"};
        for (String name : fields) {
            Field f = field(UpdateManager.class, name);
            original.put(f, f.get(null));
        }
        int[] checks = {0};
        try {
            UpdateManifest stable = manifest("2.9-9.1.0", "- stable note");
            UpdateManifest preview = manifest("2.9-9.2.0-beta2", "- preview note");
            field(UpdateManager.class, "latestManifest").set(null, stable);
            field(UpdateManager.class, "preview").set(null, preview);
            field(UpdateManager.class, "activeManifest").set(null, null);
            field(UpdateManager.class, "activeRunningJar").set(null, Paths.get("fixture", "fixture-running.jar").toAbsolutePath());
            field(UpdateManager.class, "activeModsDir").set(null, Paths.get("fixture").toAbsolutePath());
            field(UpdateManager.class, "runningSha").set(null, "verified-fixture");
            field(UpdateManager.class, "previewConflict").set(null, null);
            field(UpdateManager.class, "downloadError").set(null, false);
            field(UpdateManager.class, "statusDetail").set(null, "");
            field(UpdateManager.class, "currentVersion").set(null, "2.9-9.0.0");
            field(UpdateManager.class, "state").set(null, UpdateManager.State.UPDATE_AVAILABLE);
            UpdateScreen screen = new UpdateScreen(null, false, () -> checks[0]++);
            screen.field_146294_l = width;
            screen.field_146295_m = height;
            screen.func_73866_w_();
            draw(screen);
            check(button(screen, 1).field_146126_j.equals(L10n.tr(U + "btn.downloadVersion",
                ModVersion.displayVersion(stable.version))) && button(screen, 1).lastDrawnLabel.equals(button(screen, 1).field_146126_j),
                "Stable download uses its native control and full action row");
            check(button(screen, 5).lastDrawnLabel.equals(button(screen, 5).field_146126_j)
                && button(screen, 2).lastDrawnLabel.equals(button(screen, 2).field_146126_j)
                && button(screen, 3).lastDrawnLabel.equals(button(screen, 3).field_146126_j),
                "Secondary and auxiliary controls keep their native foreground");
            check(screen.field_146289_q.colors.get(L10n.tr(U + "latest", ModVersion.displayVersion(stable.version))) == UiChrome.TEXT_PRIMARY,
                "Actual target version stands out in the header");
            check(button(screen, 5).field_146126_j.equals(L10n.tr(U + "btn.viewVersion",
                ModVersion.displayVersion(preview.version))), "Preview candidate enters review, not download");
            check(shows(screen, L10n.tr(U + "latest", ModVersion.displayVersion(stable.version)))
                && shows(screen, L10n.tr(U + "current", "v9.0.0"))
                && screen.field_146289_q.drawn.contains("stable note"), "Stable release notes identify the actual shown stable version");
            centeredPage(screen);
            int footerY = button(screen, 2).field_146129_i;
            int panelLeft = noteField(screen, "center") - noteField(screen, "notesWidth") / 2;
            check(Math.abs(button(screen, 3).field_146128_h - panelLeft) <= 1
                    && Math.abs(button(screen, 4).field_146128_h + button(screen, 4).field_146120_f
                        - panelLeft - noteField(screen, "notesWidth")) <= 2,
                "Reader and native footer controls form one visual column");
            check(noteField(screen, "notesBottom") == noteField(screen, "notesTop") + noteField(screen, "capacity") * 12 + 7,
                "A short release does not leave a large empty reading panel");
            // Single-line notes have no actionable track or navigation.
            int shortTrackX = noteField(screen, "center") + noteField(screen, "notesWidth") / 2 - 4;
            int shortTrackY = noteField(screen, "notesTop") + 4;
            screen.func_73864_a(shortTrackX, shortTrackY, 0);
            screen.func_146273_a(shortTrackX, shortTrackY + 100, 0, 100);
            screen.func_146286_b(shortTrackX, shortTrackY, 0);
            screen.func_73869_a((char) 0, 207);
            check(noteField(screen, "offset") == 0 && noteField(screen, "notesDrag") == -1,
                "No overflow means no scrolling or drag capture");

            screen.clickCenter(button(screen, 5));
            draw(screen);
            check(UpdateManager.view().state == UpdateManager.State.UPDATE_AVAILABLE
                && !button(screen, 1).field_146124_l && button(screen, 1).lastDrawnLabel.equals(button(screen, 1).field_146126_j)
                && button(screen, 1).field_146126_j.equals(L10n.tr(U + "btn.confirmPreview")),
                "Opening a preview does not download; only guarded confirmation says confirm download");
            check(shows(screen, L10n.tr(U + "previewTarget", ModVersion.stageName(preview.version), ModVersion.displayVersion(preview.version)))
                && screen.field_146289_q.drawn.contains("preview note"), "Preview review identifies its true notes and target");
            centeredPage(screen);
            for (int i = 0; i < 12; i++) screen.func_73876_c();
            draw(screen);
            check(button(screen, 1).field_146124_l && button(screen, 1).lastDrawnLabel.equals(button(screen, 1).field_146126_j),
                "Preview confirmation delay still gates the native action");
            // Cancel without pressing confirmation/download.
            screen.func_73869_a((char) 0, 1);
            draw(screen);
            check(UpdateManager.view().state == UpdateManager.State.UPDATE_AVAILABLE && checks[0] == 0
                && button(screen, 2).field_146129_i == footerY,
                "Cancel restores the original layout without checking or downloading");

            field(UpdateManager.class, "currentVersion").set(null, "2.9-9.2.0-beta1");
            field(UpdateManager.class, "state").set(null, UpdateManager.State.UP_TO_DATE);
            draw(screen);
            check(button(screen, 1).field_146126_j.equals(L10n.tr(U + "btn.viewVersion",
                ModVersion.displayVersion(preview.version)))
                && shows(screen, L10n.tr(U + "state.previewAvailable", ModVersion.stageName(preview.version),
                    ModVersion.displayVersion(preview.version))) && screen.field_146289_q.drawn.contains("preview note"),
                "Tracked prerelease primary action is also a version review, with the matching log");
            centeredPage(screen);
            int previewFooter = button(screen, 2).field_146129_i;
            field(UpdateManager.class, "state").set(null, UpdateManager.State.CHECKING);
            field(UpdateManager.class, "latestManifest").set(null, null);
            field(UpdateManager.class, "preview").set(null, null);
            draw(screen);
            check(shows(screen, L10n.tr(U + "state.checkingNotes", ModVersion.displayVersion(preview.version)))
                && shows(screen, L10n.tr(U + "noteCount", 1))
                && screen.field_146289_q.drawn.contains("preview note")
                && button(screen, 2).field_146129_i == previewFooter
                && screen.field_146292_n.stream().noneMatch(b -> b.field_146124_l && b.field_146127_k != 3 && b.field_146127_k != 4),
                "Recheck retains the previously read preview version and disables stale actions");
            field(UpdateManager.class, "latestManifest").set(null, stable);
            field(UpdateManager.class, "preview").set(null, preview);
            field(UpdateManager.class, "state").set(null, UpdateManager.State.UP_TO_DATE);
            draw(screen);
            screen.clickCenter(button(screen, 1));
            check(UpdateManager.view().state == UpdateManager.State.UP_TO_DATE, "Tracked review never starts download");
            screen.func_73869_a((char) 0, 1);
            draw(screen);

            field(UpdateManager.class, "previewConflict").set(null, "Fixture prerequisite");
            draw(screen);
            check(shows(screen, L10n.tr(U + "state.previewIncompatible", ModVersion.stageName(preview.version),
                    ModVersion.displayVersion(preview.version))) && screen.field_146289_q.drawn.contains("preview note"),
                "Incompatible preview notes still explicitly name their version");
            centeredPage(screen);
            field(UpdateManager.class, "previewConflict").set(null, null);
            field(UpdateManager.class, "activeManifest").set(null, preview);
            field(UpdateManager.class, "state").set(null, UpdateManager.State.DOWNLOADING);
            draw(screen);
            String target = L10n.tr(U + "target", ModVersion.stageName(preview.version), ModVersion.displayVersion(preview.version));
            check(shows(screen, target)
                && screen.field_146289_q.drawn.contains(L10n.tr(U + "state.downloading"))
                && screen.field_146289_q.drawn.contains("preview note")
                && screen.field_146292_n.stream().noneMatch(b -> b.field_146127_k == 1 || b.field_146127_k == 5)
                && !button(screen, 2).field_146124_l,
                "Downloading shows the actual target and its notes, but offers no new download");
            centeredPage(screen);
            field(UpdateManager.class, "state").set(null, UpdateManager.State.READY_TO_APPLY);
            field(UpdateManager.class, "pendingVersion").set(null, preview.version);
            draw(screen);
            check(shows(screen, target)
                && screen.field_146289_q.drawn.contains(L10n.tr(U + "state.ready"))
                && screen.field_146289_q.drawn.contains("preview note")
                && !button(screen, 1).field_146124_l && !button(screen, 2).field_146124_l,
                "Ready view keeps its target and notes without skipping confirmation delay");
            for (int i = 0; i < 12; i++) screen.func_73876_c();
            check(button(screen, 1).field_146124_l, "Existing apply confirmation delay still enables the action");
            centeredPage(screen);
            field(UpdateManager.class, "pendingVersion").set(null, "");
            field(UpdateManager.class, "state").set(null, UpdateManager.State.ERROR);
            field(UpdateManager.class, "activeManifest").set(null, preview);
            field(UpdateManager.class, "downloadError").set(null, true);
            field(UpdateManager.class, "statusDetail").set(null, "Fixture download failure");
            draw(screen);
            check(screen.field_146292_n.stream().noneMatch(b -> b.field_146127_k == 1 || b.field_146127_k == 5)
                && button(screen, 2).field_146126_j.equals(L10n.tr(U + "btn.recheck")),
                "Failed target is not a fresh download target; retry remains a recheck");
            centeredPage(screen);
            screen.clickCenter(button(screen, 2));
            check(checks[0] == 1 && UpdateManager.view().state == UpdateManager.State.ERROR,
                "Real retry control uses injected recheck callback only");
            screen.clickCenter(button(screen, 6));
            draw(screen);
            check(screen.field_146289_q.drawn.contains("Fixture download failure"),
                "Explicit failure detail remains readable");
            centeredPage(screen);
            screen.clickCenter(button(screen, 4));
            draw(screen);
            bounds(screen);

            structuredNotes(screen);

            // Use precisely the real width: the period follows a full Chinese line.
            int chars = (noteField(screen, "notesWidth") - 28) / screen.field_146289_q.func_78256_a("甲");
            String paragraph = String.join("", Collections.nCopies(chars, "甲")) + "。";
            field(UpdateManager.class, "latestManifest").set(null, manifest("2.9-9.1.1", paragraph + "\n\nSecond"));
            draw(screen);
            check(noteField(screen, "overviewTotal") == 0,
                "Unstructured prose does not invent a number of updates");
            List<?> punctuation = (List<?>) field(UpdateScreen.class, "notes").get(screen);
            List<String> wrapped = new java.util.ArrayList<>();
            for (Object row : punctuation) wrapped.add(((UpdateScreen.NoteLine) row).text);
            check(!wrapped.get(1).startsWith("。") && wrapped.get(1).length() > 3
                    && String.join("", wrapped).equals(paragraph + "Second"),
                "CJK punctuation and the short trailing fragment stay with enough preceding text");
            String prior = wrapped.get(wrapped.size() - 3);
            check(screen.field_146289_q.positions.get("Second")[1] - screen.field_146289_q.positions.get(prior)[1] == 17,
                "Paragraph spacing is five pixels rather than an entire additional line");
            centeredPage(screen);
            StringBuilder lots = new StringBuilder();
            for (int n = 0; n < 80; n++) lots.append("- Long note number ").append(n).append("\n");
            field(UpdateManager.class, "latestManifest").set(null, manifest("2.9-9.1.0", lots.toString()));
            field(UpdateManager.class, "preview").set(null, manifest("2.9-9.2.0-beta2", lots.toString()));
            field(UpdateManager.class, "currentVersion").set(null, "2.9-9.0.0");
            field(UpdateManager.class, "state").set(null, UpdateManager.State.UPDATE_AVAILABLE);
            field(UpdateManager.class, "activeManifest").set(null, null);
            field(UpdateManager.class, "downloadError").set(null, false);
            draw(screen);
            int noteWidth = noteField(screen, "notesWidth");
            int capacity = noteField(screen, "capacity");
            check(noteWidth <= width - 20 && noteWidth == Math.min(380, width - 20),
                "Centered readable column is capped on wide viewports and keeps margins on small ones");
            check(height <= 300 || capacity > 12, "Tall viewports are not limited to twelve note rows");
            List<?> longRows = (List<?>) field(UpdateScreen.class, "notes").get(screen);
            int used = noteField(screen, "notesBottom") - noteField(screen, "notesTop") - 7;
            int start = noteField(screen, "offset");
            for (int i = start; i < start + capacity; i++) used -= ((UpdateScreen.NoteLine) longRows.get(i)).height;
            check(used >= 0 && used < ((UpdateScreen.NoteLine) longRows.get(start + capacity)).height,
                "Viewport displays all complete lines and gaps without clipping");
            centeredPage(screen);
            if (width > 380) {
                screen.func_73869_a((char) 0, 207);
                screen.field_146294_l = 320;
                screen.field_146295_m = 240;
                draw(screen);
                check(noteField(screen, "notesWidth") == 300 && noteField(screen, "capacity") < capacity,
                    "Resizing to a small viewport reduces the read area");
                bounds(screen);
                screen.field_146294_l = width;
                screen.field_146295_m = height;
                draw(screen);
                check(noteField(screen, "notesWidth") == noteWidth && noteField(screen, "capacity") == capacity,
                    "Restoring viewport restores the read area");
            }
            scrollReader(screen);
            int[] thumb = visibleThumb(screen);
            screen.func_73864_a(thumb[0] + 1, thumb[1], 0);
            // A real content rebuild clears capture; a stale drag cannot move the new reader.
            field(UpdateManager.class, "latestManifest").set(null, manifest("2.9-9.1.1", lots.toString()));
            draw(screen);
            screen.func_146273_a(thumb[0], thumb[3] + 100, 0, 100);
            check(noteField(screen, "offset") == 0, "Content rebuild ends drag");
            screen.func_146286_b(thumb[0], thumb[3], 0);

            screen.clickCenter(button(screen, 5));
            draw(screen);
            scrollReader(screen);
            check(!button(screen, 1).field_146124_l, "Reading does not bypass preview confirmation delay");
            screen.func_73869_a((char) 0, 1);
            draw(screen);
            field(UpdateManager.class, "state").set(null, UpdateManager.State.ERROR);
            String longFailure = lots.toString().replace('\n', ' ');
            field(UpdateManager.class, "statusDetail").set(null, longFailure + " " + longFailure);
            draw(screen);
            screen.clickCenter(button(screen, 6));
            scrollReader(screen);
            screen.clickCenter(button(screen, 4));
            draw(screen);
            check(button(screen, 6).field_146124_l && checks[0] == 1, "Reading and leaving never triggers update actions");
        } finally {
            for (Map.Entry<Field, Object> entry : original.entrySet()) entry.getKey().set(null, entry.getValue());
        }
    }

    private static void rebuild(SettingsScreen screen, boolean scaleDesired, boolean stationDesired,
                                boolean readOnly) throws Exception {
        Properties values = ConfigStore.defaults();
        values.setProperty(ConfigStore.SCALE_PATCH, Boolean.toString(scaleDesired));
        values.setProperty(ConfigStore.STATION_PATCH, Boolean.toString(stationDesired));
        if (readOnly) values.setProperty("configVersion", Integer.toString(ConfigStore.CURRENT_VERSION + 1));
        Constructor<ClientSettings> ctor = ClientSettings.class.getDeclaredConstructor(Properties.class);
        ctor.setAccessible(true);
        ClientSettings settings = ctor.newInstance(values);
        field(SettingsScreen.class, "settings").set(screen, settings);
        field(SettingsScreen.class, "editable").set(screen, settings.editable());
        Method rebuild = SettingsScreen.class.getDeclaredMethod("rebuild");
        rebuild.setAccessible(true);
        rebuild.invoke(screen);
        draw(screen);
    }

    private static void settings(int width, int height) throws Exception {
        boolean oldScale = Plugin.scaleLoaded, oldStation = Plugin.stationLoaded;
        try {
            SettingsScreen screen = new SettingsScreen(null);
            screen.field_146294_l = width;
            screen.field_146295_m = height;
            String pending = L10n.tr(S + "pendingRestart");
            for (boolean loaded : new boolean[]{false, true}) {
                for (boolean desired : new boolean[]{false, true}) {
                    Plugin.stationLoaded = loaded;
                    Plugin.scaleLoaded = false;
                    rebuild(screen, true, desired, false);
                    check(button(screen, 1).field_146126_j.contains(pending), "Actual pending scale switch identifies the restart");
                    check(button(screen, 2).field_146126_j.contains(pending) == (loaded != desired),
                        "Station switch marks only its actual loaded-state mismatch");
                    check(!button(screen, 3).field_146126_j.contains(pending), "Startup check never requires restart");
                    String header = loaded ? desired ? "layout" : "layoutStopping"
                        : desired ? "layoutStarting" : "layoutOff";
                    check(screen.field_146289_q.drawn.contains(L10n.tr(S + "section." + header)),
                        "Each real station layout state remains distinct");
                    check(screen.field_146289_q.drawn.contains(L10n.tr(S + "section.patches")),
                        "Patch section has plain heading without repeated generic restart message");
                    for (int id = 10; id < 14; id++)
                        check(button(screen, id).field_146124_l == (loaded || desired), "Layout state remains editable only as before");
                    int x = button(screen, 2).field_146128_h + 3, y = button(screen, 2).field_146129_i + 3;
                    screen.field_146289_q.lines.clear();
                    screen.func_73863_a(x, y, 0);
                    check(screen.field_146289_q.drawn.stream().noneMatch(text -> text.contains(pending)),
                        "No duplicate pending-state markers in station heading or hover text");
                    bounds(screen);
                }
            }
            Plugin.scaleLoaded = true;
            Plugin.stationLoaded = true;
            rebuild(screen, true, true, false);
            check(!button(screen, 1).field_146126_j.contains(pending) && !button(screen, 2).field_146126_j.contains(pending),
                "No pending marker when both configured and loaded states match");
            // Recovery wording and its confirmation/cancel route remain unchanged; do not execute the write.
            check(button(screen, 4).field_146126_j.equals(L10n.tr(S + "reset")), "Reset label remains exactly the existing wording");
            screen.clickCenter(button(screen, 4));
            check(button(screen, 5).field_146126_j.equals(L10n.tr(S + "resetCancel"))
                && button(screen, 7).field_146126_j.equals(L10n.tr(S + "resetConfirm")), "Reset confirmation labels are untouched");
            screen.clickCenter(button(screen, 5));
            rebuild(screen, false, false, true);
            check(!button(screen, 1).field_146124_l && !button(screen, 2).field_146124_l
                && !button(screen, 3).field_146124_l && !button(screen, 4).field_146124_l,
                "Read-only settings and reset continue to be disabled");
        } finally {
            Plugin.stationLoaded = oldStation;
            Plugin.scaleLoaded = oldScale;
        }
    }

    public static void run() throws Exception {
        String previous = I18n.getLanguage();
        try {
            for (String lang : new String[]{"en_US", "zh_CN"}) {
                I18n.setLanguage(lang);
                for (int width : new int[]{320, 732, 1280}) {
                    int height = width == 320 ? 240 : width == 732 ? 386 : 720;
                    settings(width, height);
                    updates(width, height);
                }
            }
        } finally {
            I18n.setLanguage(previous);
        }
    }
}
