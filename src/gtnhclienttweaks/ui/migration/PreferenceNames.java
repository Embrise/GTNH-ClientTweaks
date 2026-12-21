package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;

/** Resolve labels at preview time so resource packs can override the mod's own wording. */
final class PreferenceNames {
    private PreferenceNames() {}

    static String resolve(String key) {
        switch (key) {
            case "window.B:borderless": return L10n.tr("gtnhclienttweaks.migration.diff.borderless");
            case "pollution.B:\"Activate Pollution\"": return L10n.tr("gtnhclienttweaks.migration.pref.activatePollution");
            case "fractionalGuiScale": return L10n.tr("gtnhclienttweaks.settings.scalePatch");
            case "storageLayoutEnabled": return L10n.tr("gtnhclienttweaks.settings.stationPatch");
            case "checkUpdates": return L10n.tr("gtnhclienttweaks.settings.autoCheck");
            case "storageLayout": return L10n.tr("gtnhclienttweaks.settings.section.layout");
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
