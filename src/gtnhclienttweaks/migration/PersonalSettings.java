package gtnhclienttweaks.migration;

import gtnhclienttweaks.migration.MigrationItem.Category;
import gtnhclienttweaks.config.ConfigStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Native files, filtered on both sides. Never install an entire foreign config directory. */
final class PersonalSettings {
    static final String OPTIONS = "options.txt";
    static final String TWEAKS = "config/GTNH-ClientTweaks.properties";
    static final String NEI = "config/NEI/client.cfg";
    static final String MAP = "journeymap/config/5.2/journeymap.";
    static final List<String> MAP_FILES = Arrays.asList(MAP+"minimap.config", MAP+"minimap2.config",
        MAP+"fullmap.config", MAP+"waypoint.config");
    private static final Set<String> GAME_KEYS = new HashSet<>(Arrays.asList((
        "invertYMouse mouseSensitivity fov gamma saturation renderDistance guiScale particles bobView " +
        "anaglyph3d advancedOpengl maxFps fboEnable fancyGraphics ao clouds lang chatVisibility chatColors " +
        "chatLinks chatLinksPrompt chatOpacity fullscreen enableVsync hideServerAddress advancedItemTooltips " +
        "pauseOnLostFocus showCape touchscreen heldItemTooltips chatHeightFocused chatHeightUnfocused " +
        "chatScale chatWidth mipmapLevels anisotropicFiltering forceUnicodeFont").split(" ")));
    private static final Pattern JSON_LINE = Pattern.compile(
        "^(\\s*\"(\\w+)\"\\s*:\\s*)(true|false|-?\\d+(?:\\.\\d+)?|\"[\\w .,:;/()+-]+\")\\s*,?\\s*$");
    private static final Pattern DISPLAY = Pattern.compile(
        "show[A-Z]\\w*|enabled|shape|position|timeFormat|sizePercent|frameAlpha|terrainAlpha|orientation|" +
        "rotationSmoothing|compassFontScale|reticleOrientation|preferredMapType|fontScale|textureSmall|" +
        "locationFormatVerbose|locationFormat|entityIconSetName|entityScale|entityBlur|zoomLevel|" +
        "managerEnabled|beaconEnabled|autoHideLabel|boldLabel|maxDistance|createDeathpoints|deleteDeathpointOnArrival");

    static void scan(DataSource src, List<MigrationItem> items) {
        add(src, items, Category.GAME, "视频、音量、语言、鼠标和聊天", Collections.singletonList(OPTIONS));
        add(src, items, Category.KEYS, "游戏和模组的快捷键", Collections.singletonList(OPTIONS));
        add(src, items, Category.TWEAKS, "本模组的缩放、布局与更新设置", Collections.singletonList(TWEAKS));
        add(src, items, Category.NEI_PREFS, "物品面板、书签显示、搜索和提示", Collections.singletonList(NEI));
        add(src, items, Category.MAP_PREFS, "JourneyMap 小地图、大地图和路标外观", MAP_FILES);
    }

    private static void add(DataSource src, List<MigrationItem> items, Category cat, String label, List<String> paths) {
        List<String> files = new ArrayList<>();
        int count = 0;
        for (String path : paths) {
            if (!src.exists(path)) continue;
            try {
                int n = read(path, src.readFile(path), EnumSet.of(cat)).size();
                if (n > 0) {
                    files.add(path);
                    count += n;
                }
            } catch (IOException ignored) { }
        }
        if (count == 0) return;
        MigrationItem item = MigrationItem.simple(cat, files.get(0), count + " 项 · " + label);
        item.files.addAll(files);
        items.add(item);
    }

    static String preview(DataSource src, MigrationItem item, Path game) {
        int changed = 0, same = 0, skipped = 0;
        Set<Category> chosen = EnumSet.of(item.category);
        for (String path : item.files) {
            try {
                Map<String,String> from = read(path, src.readFile(path), chosen);
                Path file = game.resolve(path);
                boolean absent = !Files.exists(file) || Files.size(file) == 0;
                byte[] target = absent ? null : Files.readAllBytes(file);
                if (protectedConfig(path, target)) return "本机配置版本较新或无法读取，将跳过";
                Map<String,String> current = absent ? Collections.emptyMap() : read(path, target, chosen);
                for (Map.Entry<String,String> e : from.entrySet()) {
                    if (e.getValue().equals(current.get(e.getKey()))) same++;
                    else if (current.containsKey(e.getKey()) || TWEAKS.equals(path) || absent && OPTIONS.equals(path)) changed++;
                    else skipped++;
                }
            } catch (IOException e) {
                return "无法预览 " + path + "，请检查文件";
            }
        }
        return "预计更新 " + changed + " 项，保持相同 " + same + " 项"
            + (skipped == 0 ? "" : "，本机缺少 " + skipped + " 项将跳过");
    }

    private static boolean allowed(String path, String key, String value, Set<Category> chosen) {
        if (OPTIONS.equals(path)) {
            if (key.startsWith("key_")) {
                return chosen.contains(Category.KEYS) && value.matches("-?\\d{1,5}(:[A-Z_]+)*");
            }
            return chosen.contains(Category.GAME) && (GAME_KEYS.contains(key) || key.matches("soundCategory_\\w+"))
                && value.matches("true|false|-?\\d+(\\.\\d+)?([Ee][+-]?\\d+)?|[a-zA-Z]{2,3}_[a-zA-Z]{2,4}");
        }
        if (TWEAKS.equals(path)) {
            return chosen.contains(Category.TWEAKS) && ConfigStore.isPreference(key);
        }
        if (NEI.equals(path)) {
            return chosen.contains(Category.NEI_PREFS) && value.matches("true|false|-?\\d+|0x[0-9a-fA-F]+")
                && key.matches("inventory\\.(hidden|itemIDs|itempanelScale|showHotkeys|showItemQuantityWidget|" +
                    "(bookmarks|favorites|itemzoom|search|tooltip|history|guirecipe)\\.\\w+)|world\\.panels\\.(items|bookmarks)\\.\\w+")
                && !key.endsWith(".worldSpecific");
        }
        return chosen.contains(Category.MAP_PREFS) && MAP_FILES.contains(path) && DISPLAY.matcher(key).matches();
    }

    private static Map<String,String> read(String path, byte[] data, Set<Category> chosen) {
        if (TWEAKS.equals(path) && chosen.contains(Category.TWEAKS)) {
            Properties p = new Properties();
            try {
                p.load(new java.io.StringReader(new String(data, StandardCharsets.UTF_8)));
                return ConfigStore.preferences(p);
            } catch (IOException | IllegalArgumentException e) {
                return Collections.emptyMap();
            }
        }
        Map<String,String> values = new LinkedHashMap<>();
        process(path, data, chosen, values, null);
        return values;
    }

    /** Preserve destination comments, order, unsupported options and nested NEI sections. */
    private static String process(String path, byte[] data, Set<Category> chosen,
                                  Map<String,String> found, Map<String,String> replacements) {
        String text = new String(data, StandardCharsets.UTF_8);
        // JourneyMap writes CRLF in its header and LF in the JSON body.
        String[] lines = text.split("\n", -1);
        Deque<String> sections = new ArrayDeque<>();
        String header = "";
        boolean json = MAP_FILES.contains(path);
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String end = raw.endsWith("\r") ? "\r" : "";
            String line = raw.substring(0, raw.length()-end.length());
            String trimmed = line.trim(), key, value;
            int from, to;
            if (json) {
                Matcher match = JSON_LINE.matcher(line);
                if (!match.matches()) continue;
                key = match.group(2);
                value = match.group(3);
                from = match.start(3);
                to = match.end(3);
            } else {
                if (NEI.equals(path)) {
                    if (trimmed.equals("{")) sections.addLast(header);
                    else if (trimmed.equals("}") && !sections.isEmpty()) sections.removeLast();
                    else if (trimmed.matches("[\\w.]+")) header = trimmed;
                }
                int sep = line.indexOf(OPTIONS.equals(path) ? ':' : '=');
                if (sep < 1 || trimmed.startsWith("#")) continue;
                key = line.substring(0, sep).trim();
                if (!sections.isEmpty()) key = String.join(".", sections) + "." + key;
                value = line.substring(sep+1).trim();
                from = sep+1;
                to = line.length();
            }
            if (!allowed(path, key, value, chosen)) continue;
            if (found != null) found.put(key, value);
            if (replacements != null && replacements.containsKey(key)) {
                String next = replacements.get(key);
                if (json && (next.startsWith("\"") != value.startsWith("\"")
                    || next.matches("true|false") != value.matches("true|false"))) continue;
                if (!next.equals(value)) lines[i] = line.substring(0, from) + next + line.substring(to) + end;
            }
        }
        return String.join("\n", lines);
    }

    static byte[] filter(String path, byte[] source, Set<Category> chosen) {
        Map<String,String> values = read(path, source, chosen);
        List<String> out = new ArrayList<>();
        boolean json = MAP_FILES.contains(path);
        for (Map.Entry<String,String> entry : values.entrySet()) {
            String key = entry.getKey(), value = entry.getValue();
            if (json) out.add("  \"" + key + "\": " + value);
            else out.add(key + (OPTIONS.equals(path) ? ":" : "=") + value);
        }
        String text = json ? "{\n" + String.join(",\n", out) + "\n}\n" : String.join("\n", out) + "\n";
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String label(String path) {
        if (path.equals(OPTIONS)) return "游戏设置与按键";
        if (path.equals(NEI)) return "NEI 界面";
        if (path.endsWith(".minimap2.config")) return "第二套小地图";
        if (path.endsWith(".minimap.config")) return "小地图";
        if (path.endsWith(".waypoint.config")) return "路标显示";
        if (path.endsWith(".fullmap.config")) return "大地图";
        return "客户端设置";
    }

    private static boolean protectedConfig(String path, byte[] target) {
        if (!TWEAKS.equals(path) || target == null) return false;
        Properties p = new Properties();
        try {
            p.load(new java.io.StringReader(new String(target, StandardCharsets.UTF_8)));
            return ConfigStore.newer(p);
        } catch (IOException | IllegalArgumentException e) {
            return true;
        }
    }

    static byte[] merge(String path, byte[] source, byte[] target, Set<Category> chosen, List<String> warnings) {
        Map<String,String> values = read(path, source, chosen);
        if (protectedConfig(path, target)) {
            warnings.add("本机客户端增强配置版本较新或无法读取，已跳过");
            return target;
        }
        if (values.isEmpty()) return target;
        if (target == null || target.length == 0) {
            if (NEI.equals(path) || MAP_FILES.contains(path)) {
                warnings.add(label(path) + "尚未生成配置文件，已跳过 " + values.size()
                    + " 项（进入游戏生成后再导入即可）");
                return target;
            }
            return filter(path, source, chosen);
        }
        Map<String,String> existing = new LinkedHashMap<>();
        String result = process(path, target, chosen, existing, values);
        values.keySet().removeAll(existing.keySet());
        if (TWEAKS.equals(path)) {
            if (!values.isEmpty() && !result.endsWith("\n")) result += "\n";
            for (Map.Entry<String,String> e : values.entrySet()) result += e.getKey()+"="+e.getValue()+"\n";
        } else if (!values.isEmpty()) {
            warnings.add(label(path) + "已跳过 " + values.size() + " 个新版中不存在的选项");
        }
        return result.getBytes(StandardCharsets.UTF_8);
    }
}
