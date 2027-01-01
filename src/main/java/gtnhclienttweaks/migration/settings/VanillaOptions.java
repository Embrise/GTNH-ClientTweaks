package gtnhclienttweaks.migration.settings;

import java.util.regex.Pattern;

/** Native options.txt values, shared by scan, preview, export and import. */
final class VanillaOptions {
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?(?:[Ee][+-]?\\d+)?");
    private static final Pattern LANGUAGE = Pattern.compile("[a-zA-Z]{2,3}_[a-zA-Z]{2,4}");
    private static final Pattern SOUND = Pattern.compile("soundCategory_\\w+");
    private static final Pattern KEY = Pattern.compile("-?\\d{1,5}(:[A-Z_]+)*");

    private VanillaOptions() {}

    static boolean binding(String value) {
        if (!KEY.matcher(value).matches()) return false;
        int colon = value.indexOf(':');
        // Negative codes represent mouse buttons. Non-ASCII key events use character + 256.
        return integer(colon < 0 ? value : value.substring(0, colon), -100, Character.MAX_VALUE + 256);
    }

    static boolean allowed(String key, String value) {
        switch (key) {
            case "invertYMouse": case "bobView": case "anaglyph3d": case "advancedOpengl":
            case "fboEnable": case "fancyGraphics": case "clouds": case "chatColors":
            case "chatLinks": case "chatLinksPrompt": case "fullscreen": case "enableVsync":
            case "hideServerAddress": case "advancedItemTooltips": case "pauseOnLostFocus":
            case "showCape": case "touchscreen": case "heldItemTooltips": case "forceUnicodeFont":
                return "true".equals(value) || "false".equals(value);
            case "mouseSensitivity": case "gamma": case "saturation": case "chatOpacity":
            case "chatHeightFocused": case "chatHeightUnfocused": case "chatScale": case "chatWidth":
                return fraction(value, 0);
            case "fov": return fraction(value, -1); // Stored as (degrees - 70) / 40.
            case "particles": case "ao": case "chatVisibility": return integer(value, 0, 2);
            case "mipmapLevels": return integer(value, 0, 4);
            case "anisotropicFiltering": return value.matches("1|2|4|8|16");
            case "maxFps": return integer(value, 5, 260); // Angelica permits 5 fps.
            case "renderDistance": return integer(value, 2, 32);
            // The GUI scale maximum depends on the display. Zero selects automatic scaling.
            case "guiScale": return integer(value, 0, Integer.MAX_VALUE);
            case "lang": return LANGUAGE.matcher(value).matches();
            default: return SOUND.matcher(key).matches() && fraction(value, 0);
        }
    }

    private static boolean integer(String value, int min, int max) {
        try {
            int n = Integer.parseInt(value);
            return n >= min && n <= max;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static boolean fraction(String value, int min) {
        if (!NUMBER.matcher(value).matches()) return false;
        double n = Double.parseDouble(value);
        return n >= min && n <= 1;
    }
}
