package gtnhclienttweaks.migration;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.migration.MigrationItem.Category;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/** Only native fields shared by the two clients. No renderer, printer or compatibility flags. */
final class ModPreferences {
    private static final String LWJGL = "config/lwjgl3ify.cfg";
    private static final String GT = "config/GregTech/Client.cfg";
    private static final String NUMBERS = "config/gtnhlib-number-formatting.cfg";
    private static final String WAILA = "config/Waila.cfg";
    private static final String SCHEMATICA = "config/Schematica.cfg";
    private static final String ANGELICA = "config/angelica-options.json";
    private static final String BOGO = "config/bogosorter/keybinds.json";
    static final List<String> GAME = Arrays.asList(PersonalSettings.OPTIONS, LWJGL, GT, NUMBERS, WAILA, SCHEMATICA, ANGELICA);
    static final List<String> KEYS = Arrays.asList(PersonalSettings.OPTIONS, BOGO);
    private static final Properties DEFAULTS = new Properties();

    static {
        try (InputStream in = ModPreferences.class.getResourceAsStream("/assets/gtnhclienttweaks/migration-defaults.properties")) {
            if (in != null) DEFAULTS.load(in);
        } catch (IOException | IllegalArgumentException e) {
            DEFAULTS.clear();
        }
    }

    static boolean supports(String path) {
        return !PersonalSettings.OPTIONS.equals(path) && (GAME.contains(path) || BOGO.equals(path));
    }

    static boolean json(String path) {
        return ANGELICA.equals(path) || BOGO.equals(path);
    }

    static void removeDefaults(String path, String version, Map<String,String> values) {
        if (!ANGELICA.equals(path) && !LWJGL.equals(path)) return;
        String prefix = version == null ? "" : version.trim().replaceFirst("^GTNH\\s+", "");
        values.entrySet().removeIf(entry -> {
            String key = entry.getKey();
            if (!ANGELICA.equals(path) && !key.equals("openalcontext.B:enableHRTF")) return false;
            String baseline = DEFAULTS.getProperty(prefix + "." + key);
            return baseline == null || baseline.equals(entry.getValue());
        });
    }

    private static boolean decimal(String value, double min, double max) {
        if (!value.matches("[0-9]{1,2}(\\.[0-9]{1,12})?")) return false;
        double n = Double.parseDouble(value);
        return min <= n && n <= max;
    }

    static boolean allowed(String path, String key, String v) {
        boolean bool = v.equals("true") || v.equals("false");
        switch (path) {
            case LWJGL:
                if (key.equals("input.S:scrollSpeedMultiplier")) return decimal(v, 0.05, 20);
                return bool && (key.equals("window.B:borderless") || key.equals("window.B:maximized")
                    || key.equals("openalcontext.B:enableHRTF")
                    || key.matches("input\\.B:(rawMouseInput|invertHorizontalScroll|invertScrollWheel|forceDiscreteScrolling)"));
            case GT:
                return bool && key.matches("client\\.(iface\\.B:coverTabs(Visible|Flipped)|preference\\.B:invertCircuitScrollDirection"
                    + "|render\\.B:render(ItemChargeBar|ItemDurabilityBar|IndicatorsOnHatch)|waila\\.B:waila(AverageNS|TransformerVoltageTier))")
                    || key.matches("client\\.iface\\.I:tooltip(Shift)?Verbosity") && v.matches("[0-3]");
            case NUMBERS:
                return bool && key.matches("number_formatting\\.B:(disableFormattedNotation|globalDisableExponentialNotation|useForgeFluidMillibuckets|showFluidUnitInSlots)")
                    || key.equals("number_formatting.S:formatPattern") && v.matches("SCIENTIFIC|ENGINEERING|POWER_OF_TEN")
                    || key.equals("number_formatting.S:numberFormatLocale") && v.matches("SYSTEM_DEFAULT|ENGLISH_US|RUSSIAN|GERMAN|FRENCH|SPANISH|ITALIAN|JAPANESE|CHINESE|POLISH|PORTUGUESE_BR|DUTCH|SWEDISH|NORWEGIAN|FINNISH|CZECH|HUNGARIAN");
            case WAILA:
                if (key.matches("general\\.B:waila\\.cfg\\.(show|showicon|showmode|shiftblock|shiftents|liquid|metadata)")) return bool;
                if (!v.matches("[0-9]{1,5}")) return false;
                int n = Integer.parseInt(v);
                if (key.matches("general\\.I:waila\\.cfg\\.pos[xy]")) return n <= 10000;
                if (key.equals("general.I:waila.cfg.alpha")) return n <= 100;
                return key.equals("general.I:waila.cfg.scale") && n >= 10 && n <= 500;
            case SCHEMATICA:
                return bool && key.matches("render\\.B:(alphaEnabled|drawLines|drawQuads|highlight|highlightAir)")
                    || key.equals("render.D:alpha") && decimal(v, 0, 1);
            default: return false;
        }
    }

    private static String jsonValue(String path, String key, Object value) {
        if (ANGELICA.equals(path)) {
            if (key.equals("grass_quality") && value instanceof String && value.toString().matches("DEFAULT|FAST|FANCY"))
                return value.toString();
            if (key.equals("biome_blend_radius") && value instanceof Number && value.toString().matches("[0-7]"))
                return value.toString();
        } else if (key.matches("move_single|move_all|move_all_same|throw_all_same|move_single_empty|throw_all|pin_slot")) {
            List<Object> keys = MiniJson.asArray(value);
            if (keys == null || keys.size() > 8) return null;
            for (Object code : keys) {
                if (!(code instanceof Number) || !code.toString().matches("-?\\d{1,3}")
                        || ((Number) code).intValue() < -100 || ((Number) code).intValue() > 255) return null;
            }
            return MiniJson.toJson(keys, false);
        }
        return null;
    }

    private static Object decode(String key, String value) {
        return key.equals("grass_quality") ? value : MiniJson.parseMetadata(value);
    }

    static String processJson(String path, String text, Set<Category> chosen,
                              Map<String,String> found, Map<String,String> replacements) {
        if (!chosen.contains(BOGO.equals(path) ? Category.KEYS : Category.GAME)) return text;
        Map<String,Object> root;
        try {
            root = MiniJson.asObject(MiniJson.parseMetadata(text));
        } catch (IllegalArgumentException invalid) {
            return text;
        }
        if (root == null) return text;
        Map<String,Object> fields = ANGELICA.equals(path) ? MiniJson.asObject(root.get("quality")) : root;
        if (fields == null) return text;
        boolean changed = false;
        for (Map.Entry<String,Object> entry : fields.entrySet()) {
            String key = entry.getKey(), value = jsonValue(path, key, entry.getValue());
            if (value == null) continue;
            found.put(key, value);
            String next = replacements == null ? null : replacements.get(key);
            if (next != null && !next.equals(value)) {
                entry.setValue(decode(key, next));
                changed = true;
            }
        }
        return changed ? MiniJson.toJson(root, true) + "\n" : text;
    }

    static String exportFile(String path, Map<String,String> values) {
        if (json(path)) {
            Map<String,Object> fields = new LinkedHashMap<>();
            values.forEach((k, v) -> fields.put(k, decode(k, v)));
            return MiniJson.toJson(ANGELICA.equals(path) ? Collections.singletonMap("quality", fields) : fields, true) + "\n";
        }
        // Rebuild only allowlisted Forge categories, without source comments or unrelated settings.
        Map<String,List<String>> sections = new LinkedHashMap<>();
        values.forEach((k, v) -> {
            int split = k.lastIndexOf('.', k.indexOf(':'));
            sections.computeIfAbsent(k.substring(0, split), ignored -> new ArrayList<>())
                .add(k.substring(split + 1) + "=" + v);
        });
        StringBuilder out = new StringBuilder();
        sections.forEach((section, lines) -> {
            String[] parts = section.split("\\.");
            for (String part : parts) out.append(part).append(" {\n");
            for (String line : lines) out.append(line).append('\n');
            for (String ignored : parts) out.append("}\n");
        });
        return out.toString();
    }
}
