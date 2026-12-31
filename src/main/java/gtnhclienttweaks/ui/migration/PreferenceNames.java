package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.config.StorageLayout;
import gtnhclienttweaks.migration.model.MigrationItem.Category;
import gtnhclienttweaks.migration.model.SettingsReview.SettingChange;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.input.Keyboard;

/** Resolve labels at preview time so resource packs can override the mod's own wording. */
final class PreferenceNames {
    private PreferenceNames() {}

    static String resolve(String key) {
        switch (key) {
            case "window.B:borderless": return L10n.tr("gtnhclienttweaks.migration.diff.borderless");
            case "pollution.B:\"Activate Pollution\"": return L10n.tr("gtnhclienttweaks.migration.pref.activatePollution");
            case "scale.enabled": return L10n.tr("gtnhclienttweaks.settings.scalePatch");
            case "station.enabled": return L10n.tr("gtnhclienttweaks.settings.stationPatch");
            case "updates.check": return L10n.tr("gtnhclienttweaks.settings.autoCheck");
            case "station.verticalButtons": return L10n.tr("gtnhclienttweaks.migration.pref.verticalStorageButtons");
            case "scale.half": return L10n.tr("gtnhclienttweaks.migration.pref.scale");
            case "station.layout": return L10n.tr("gtnhclienttweaks.migration.pref.storageLayout");
        }
        String id = key.substring(key.indexOf(':') + 1);
        String lookup = "gtnhclienttweaks.migration.pref." + id;
        String fallback = L10n.tr(lookup);
        if (fallback.equals(lookup)) fallback = "";
        String nativeKey = languageKey(key, id);
        String label = L10n.tr(nativeKey).trim();
        // Minecraft merges en_US into the active language even when a mod lacks a translation.
        if (label.isEmpty() || label.equals(nativeKey) || label.equals(key) || label.contains("%")
                || (hasHan(fallback) && !hasHan(label))) return fallback;
        return label;
    }

    /** A category's purpose stays stable as its individual settings are selected or cleared. */
    static String categoryPurpose(Category category) {
        String key;
        switch (category) {
            case GAME: key = "game"; break;
            case KEYS: key = "keys"; break;
            case MAP_PREFS: key = "map"; break;
            case TWEAKS: return L10n.tr("gtnhclienttweaks.migration.filePurpose.clientTweaks");
            case NEI_PREFS: return L10n.tr("gtnhclienttweaks.migration.filePurpose.nei");
            case CUSTOM_CFG: return L10n.tr("gtnhclienttweaks.migration.filePurpose.rules");
            default: return L10n.tr("gtnhclienttweaks.migration.filePurpose.settings");
        }
        return L10n.tr("gtnhclienttweaks.migration.categoryPurpose." + key);
    }

    /** Short descriptions of the actual supported settings, not guessed translations of filenames. */
    static String filePurpose(String path, Category category) {
        String purpose;
        switch (path) {
            case "options.txt": purpose = category == Category.KEYS ? "vanillaKeys" : "vanillaOptions"; break;
            case "config/lwjgl3ify.cfg": purpose = "lwjgl"; break;
            case "config/GregTech/Client.cfg": purpose = "gtClient"; break;
            case "config/gtnhlib-number-formatting.cfg": purpose = "numberFormatting"; break;
            case "config/Waila.cfg": purpose = "waila"; break;
            case "config/Schematica.cfg": purpose = "schematica"; break;
            case "config/angelica-options.json": purpose = "angelica"; break;
            case "config/bogosorter/keybinds.json": purpose = "bogoKeys"; break;
            case ConfigStore.FILE: purpose = "clientTweaks"; break;
            case "config/NEI/client.cfg": purpose = "nei"; break;
            case "journeymap/config/5.2/journeymap.minimap.config": purpose = "minimap"; break;
            case "journeymap/config/5.2/journeymap.minimap2.config": purpose = "minimap2"; break;
            case "journeymap/config/5.2/journeymap.fullmap.config": purpose = "fullmap"; break;
            case "journeymap/config/5.2/journeymap.waypoint.config": purpose = "waypoint"; break;
            case "config/GregTech/Pollution.cfg": purpose = "pollution"; break;
            case "config/GregTech/GregTech.cfg": purpose = "gtRules"; break;
            case "config/AppliedEnergistics2/AppliedEnergistics2.cfg": purpose = "aeChannels"; break;
            case "config/Thaumcraft.cfg": purpose = "thaumcraft"; break;
            case "config/WarpTheory.cfg": purpose = "warp"; break;
            case "config/SpiceOfLife.cfg": purpose = "food"; break;
            case "config/RandomThings.cfg": purpose = "bloodMoon"; break;
            case "config/InfernalMobs.cfg": purpose = "infernal"; break;
            default: purpose = category == Category.CUSTOM_CFG ? "rules" : "settings";
        }
        return L10n.tr("gtnhclienttweaks.migration.filePurpose." + purpose);
    }

    /** Use native-value semantics for known settings; writes still use the original SettingChange. */
    static SettingChange displayChange(String path, String key, SettingChange change) {
        if (ConfigStore.FILE.equals(path)) return new SettingChange(
            preferenceValue(key, change.before), preferenceValue(key, change.value));
        if ("config/bogosorter/keybinds.json".equals(path))
            return new SettingChange(combo(change.before), combo(change.value));
        if ("options.txt".equals(path)) {
            if (key.startsWith("key_")) return new SettingChange(binding(change.before), binding(change.value));
            boolean volume = key.startsWith("soundCategory_");
            if (volume || "fov".equals(key)) {
                // Sound is a 0..1 fraction; native FOV is (degrees - 70) / 40.
                String before = sliderValue(change.before, volume);
                String after = sliderValue(change.value, volume);
                // Do not round two distinct settings to the same apparent value.
                if (before != null && before.equals(after) && !change.before.equals(change.value)) return change;
                return new SettingChange(before, after);
            }
        }
        String before = displayRaw(change.before), value = displayRaw(change.value);
        return java.util.Objects.equals(before, change.before) && java.util.Objects.equals(value, change.value)
            ? change : new SettingChange(before, value);
    }

    private static String preferenceValue(String key, String value) {
        if (value == null) return null;
        return switch (key) {
            case "station.layout" -> StorageLayout.valueOf(value).title();
            case "scale.half" -> "off".equals(value) ? displayRaw("false") : value + "×";
            default -> displayRaw(value);
        };
    }

    private static String displayRaw(String raw) {
        if ("true".equals(raw)) return L10n.tr("gtnhclienttweaks.migration.diff.on");
        if ("false".equals(raw)) return L10n.tr("gtnhclienttweaks.migration.diff.off");
        return raw;
    }

    private static String sliderValue(String value, boolean volume) {
        if (value == null) return null;
        try {
            double fraction = Double.parseDouble(value);
            if (!Double.isFinite(fraction) || fraction < (volume ? 0 : -1) || fraction > 1) return value;
            return volume ? Math.round(fraction * 100) + "%" : Math.round(70 + fraction * 40) + "°";
        } catch (NumberFormatException invalid) {
            return value;
        }
    }

    private static String combo(String value) {
        if (value == null) return null;
        try {
            List<Object> codes = MiniJson.asArray(MiniJson.parseMetadata(value));
            if (codes == null || codes.size() > 8) return value;
            if (codes.isEmpty()) return keyText("none");
            List<String> names = new ArrayList<>();
            for (Object code : codes) {
                if (!(code instanceof Number) || !code.toString().matches("-?\\d{1,3}")) return value;
                names.add(keyName(((Number) code).intValue()));
            }
            return String.join(" + ", names);
        } catch (IllegalArgumentException invalid) {
            return value;
        }
    }

    private static String binding(String value) {
        if (value == null) return null;
        String[] parts = value.split(":", -1);
        try {
            int code = Integer.parseInt(parts[0]);
            if (code == 0) return keyText("none");
            List<String> names = new ArrayList<>();
            for (int i = 1; i < parts.length; i++) {
                switch (parts[i]) {
                    case "NONE": break;
                    case "CONTROL": names.add("Ctrl"); break;
                    case "ALT": names.add("Alt"); break;
                    case "SHIFT": names.add("Shift"); break;
                    default: names.add(parts[i]); break;
                }
            }
            // Vanilla options also support character events stored as character + 256.
            int character = code - 256;
            names.add(code >= 256 && character <= Character.MAX_VALUE
                && !Character.isISOControl(character) && !Character.isSurrogate((char) character)
                ? String.valueOf((char) character) : keyName(code));
            return String.join(" + ", names);
        } catch (NumberFormatException invalid) {
            return value;
        }
    }

    private static String keyText(String key, Object... args) {
        return L10n.tr("gtnhclienttweaks.migration.key." + key, args);
    }

    private static String keyName(int code) {
        // Minecraft 1.7.10 and BogoSorter share LWJGL's codes, including mouse button -100 + index.
        switch (code) {
            case -100: return keyText("leftMouse");
            case -99: return keyText("rightMouse");
            case -98: return keyText("middleMouse");
            case 29: return keyText("leftCtrl");
            case 157: return keyText("rightCtrl");
            case 56: return keyText("leftAlt");
            case 184: return keyText("rightAlt");
            case 42: return keyText("leftShift");
            case 54: return keyText("rightShift");
            case 57: return keyText("space");
            default:
                if (code >= -97 && code < 0) return keyText("mouseButton", code + 101);
                if (code > 0 && code < 256) {
                    try {
                        String name = Keyboard.getKeyName(code);
                        if (name != null && !name.trim().isEmpty() && !"NONE".equalsIgnoreCase(name)
                            && !"UNKNOWN".equalsIgnoreCase(name) && !name.matches("(?i)Key \\d+"))
                            return name;
                    } catch (RuntimeException ignored) {
                        // Some keyboard layouts cannot name an unrecognized code.
                    }
                }
                return keyText("unknown", code);
        }
    }

    private static boolean hasHan(String text) {
        return text.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
    }

    private static String languageKey(String key, String id) {
        if (key.startsWith("key_")) return key.substring(4);
        if (key.startsWith("soundCategory_")) return "soundCategory." + key.substring(14);
        if (key.startsWith("inventory.") || key.startsWith("world.panels.")) return "nei.options." + key;
        if (key.startsWith("render.")) return "schematica.config." + id;
        switch (id) {
            case "grass_quality": return "sodium.options.grass_quality.name";
            case "biome_blend_radius": return "options.biomeBlendRadius";
            case "waila.cfg.show": return "choice.showhidewaila";
            case "waila.cfg.metadata": return "choice.showhideidmeta";
            case "waila.cfg.shiftblock": return "choice.shifttoggledblock";
            case "waila.cfg.shiftents": return "choice.shifttoggledents";
            case "waila.cfg.showmode": return "choice.toggledmaintained";
            case "enableVsync": return "options.vsync";
            case "lang": return "options.language";
            case "mouseSensitivity": return "options.sensitivity";
            case "invertYMouse": return "options.invertMouse";
            case "maxFps": return "options.framerateLimit";
            case "fancyGraphics": return "options.graphics";
            case "anaglyph3d": return "options.anaglyph";
            case "bobView": return "options.viewBobbing";
            case "clouds": return "options.renderClouds";
            case "chatVisibility": return "options.chat.visibility";
            case "chatColors": return "options.chat.color";
            case "chatLinks": return "options.chat.links";
            case "chatLinksPrompt": return "options.chat.links.prompt";
            case "chatOpacity": return "options.chat.opacity";
            case "chatHeightFocused": return "options.chat.height.focused";
            case "chatHeightUnfocused": return "options.chat.height.unfocused";
            case "chatScale": return "options.chat.scale";
            case "chatWidth": return "options.chat.width";
            case "showGrid": return "jm.common.show_grid";
            case "showAnimals": return "jm.common.show_animals";
            case "showMobs": return "jm.common.show_mobs";
            case "showPets": return "jm.common.show_pets";
            case "showPlayers": return "jm.common.show_players";
            case "showSelf": return "jm.common.show_self";
            case "showVillagers": return "jm.common.show_villagers";
            case "showWaypoints": return "jm.common.show_waypoints";
            case "showCaves": return "jm.common.show_caves";
            case "entityIconSetName": return "jm.common.mob_icon_set";
            case "entityScale": return "jm.common.entity_scale";
            case "entityBlur": return "jm.common.entity_blur";
            case "locationFormat": return "jm.common.location_format";
            case "locationFormatVerbose": return "jm.common.location_format_verbose";
            case "timeFormat": return "jm.common.time_format";
            case "showTime": return "jm.minimap.show_time";
            case "showBiome": return "jm.minimap.show_biome";
            case "showCompass": return "jm.minimap.show_compass";
            case "showFps": return "jm.minimap.show_fps";
            case "showLocation": return "jm.minimap.show_location";
            case "showReticle": return "jm.minimap.show_reticle";
            case "showWaypointLabels": return "jm.minimap.show_waypointlabels";
            case "showMobHeading": return "jm.minimap.mob_heading";
            case "showPlayerHeading": return "jm.minimap.player_heading";
            case "position": return "jm.minimap.position";
            case "shape": return "jm.minimap.shape";
            case "sizePercent": return "jm.minimap.size";
            case "frameAlpha": return "jm.minimap.frame_alpha";
            case "terrainAlpha": return "jm.minimap.terrain_alpha";
            case "orientation": return "jm.minimap.orientation.button";
            case "reticleOrientation": return "jm.minimap.reticle_orientation";
            case "compassFontScale": return "jm.minimap.compass_font_scale";
            case "rotationSmoothing": return "jm.minimap.rotation_smoothing";
            case "showDistance": return "jm.waypoint.show_distance";
            case "showName": return "jm.waypoint.show_name";
            case "showRotatingBeam": return "jm.waypoint.show_rotating_beam";
            case "showStaticBeam": return "jm.waypoint.show_static_beam";
            case "showTexture": return "jm.waypoint.show_texture";
            case "fontScale": return "jm.waypoint.font_scale";
            case "managerEnabled": return "jm.waypoint.enable_manager";
            case "beaconEnabled": return "jm.waypoint.enable_beacons";
            case "autoHideLabel": return "jm.waypoint.auto_hide_label";
            case "boldLabel": return "jm.waypoint.bold_label";
            case "maxDistance": return "jm.waypoint.max_distance";
            case "createDeathpoints": return "jm.waypoint.create_deathpoints";
            case "deleteDeathpointOnArrival": return "jm.waypoint.delete_deathpoint_on_arrival";
            default: return "options." + id;
        }
    }
}
