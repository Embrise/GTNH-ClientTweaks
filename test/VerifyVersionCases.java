import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.ModVersion;
import gtnhclienttweaks.ui.shared.UiChrome;
import gtnhclienttweaks.update.UpdateApplier;
import gtnhclienttweaks.update.UpdateManifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;
import org.lwjgl.opengl.GL11;

/** The same release semantics and standalone filename grammar in both Java suites. */
public final class VerifyVersionCases {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void run(Path fixture) throws Exception {
        java.lang.reflect.Method names = UpdateApplier.class.getDeclaredMethod("standardNames", Path.class, Path.class);
        names.setAccessible(true);
        String prior = null;
        for (String row : Files.readAllLines(fixture, StandardCharsets.UTF_8)) {
            if (row.isEmpty() || row.startsWith("#")) continue;
            String[] columns = row.split("\\t", -1);
            String kind = columns[0], channel = columns[1], value = columns[2];
            String track = value.split("-", 2)[0];
            Path target = Paths.get("GTNH-ClientTweaks-" + value + ".jar");
            Path sameLine = Paths.get("GTNH-ClientTweaks-" + track + "-0.1.0.jar");
            String manifest = "{\"version\":\"" + value
                + "\",\"downloadUrl\":\"url\",\"fileName\":\"file\",\"sha256\":\"hash\"}";
            boolean invalid = "invalid".equals(kind), dev = "dev".equals(channel);
            check(ModVersion.extractTrack(value).equals(invalid ? "" : track), "Shared track: " + value);
            check(ModVersion.isStable(value) == "stable".equals(channel), "Shared stable: " + value);
            check(ModVersion.isPrerelease(value) == (!invalid && !dev && !"stable".equals(channel)),
                "Shared preview: " + value);
            check(ModVersion.isDevelopment(value) == dev, "Shared internal: " + value);
            if (!invalid) check(ModVersion.displayVersion(value).equals((dev ? track + "-v" : "v") + value.substring(track.length() + 1)),
                "Display track: " + value);
            check((Boolean) names.invoke(null, sameLine, target) == (!invalid && !dev), "Shared standard name: " + value);
            check(!(Boolean) names.invoke(null, Paths.get("custom.jar"), target), "Custom name: " + value);
            check(!(Boolean) names.invoke(null, Paths.get("GTNH-ClientTweaks-2.99-0.1.0.jar"), target),
                "Foreign standard name: " + value);
            try {
                UpdateManifest.parse(manifest);
                check(!invalid && !dev, "Invalid manifest release accepted: " + value);
            } catch (IOException e) {
                check(invalid || dev, "Valid manifest release rejected: " + value);
            }
            if (!invalid)
                check(ModVersion.stageName(value).equals(L10n.tr("gtnhclienttweaks.update.stage." + channel)),
                    "Shared stage: " + value);
            if ("order".equals(kind)) {
                if (prior != null)
                    check(ModVersion.compareVersion(prior, value) < 0 && ModVersion.compareVersion(value, prior) > 0,
                        "Shared ordering: " + prior + " / " + value);
                prior = value;
            }
        }
        check("2.9".equals(ModVersion.extractTrack(" 2.9-0.4.2-preview2 ")), "Legacy trim");
        check(ModVersion.isStable("0.1.0") && ModVersion.extractTrack("0.1.0").isEmpty(), "Legacy unprefixed version");
        check("v0.1.0".equals(ModVersion.displayVersion("0.1.0")) && "unknown".equals(ModVersion.displayVersion("unknown")),
            "Display known historical and unrecognized versions honestly");
        check(ModVersion.compareNumericVersion("1.10", "1.2") > 0, "Dependency comparison independent of release ordering");
        check(ModVersion.sameReleaseBase("2.9-00.04.002-preview1", "2.9-0.4.2-preview2")
            && ModVersion.compareVersion("2.9-00.04.002-preview2", "2.9-0.4.2-preview2") == 0,
            "Legacy leading base digits retain numeric semantics");
        check(ModVersion.compareVersion("2.9-0.4.2-preview10", "2.9-0.4.2-beta1") < 0
            && ModVersion.compareVersion("2.9-0.4.3-preview1", "2.9-0.4.2") > 0,
            "Preview ordering and stage transition");
        FontRenderer font = new FontRenderer();
        String longVersion = "2.9-0.4.1-beta2+stage1+dev.config-editor.123.abcdef0.dirty";
        UiChrome.versionLine(font, ModVersion.displayVersion(longVersion), 160, 39, 308);
        check("2.9-v0.4.1-beta2+stage1+dev.config-editor.123.abcdef0.dirty".equals(font.lines.get(39)) && GL11.depth == 0, "Narrow header preserves the full identity");
        String lang = I18n.getLanguage();
        try {
            I18n.setLanguage("en_US");
            check("Preview".equals(ModVersion.stageName("2.9-0.4.2-preview2")), "English preview label");
            I18n.setLanguage("zh_CN");
            check("预览版".equals(ModVersion.stageName("2.9-0.4.2-preview2")), "Chinese preview label");
        } finally {
            I18n.setLanguage(lang);
        }
        System.out.println("Shared version/filename cases passed");
    }

}
