package net.minecraft.client.resources;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class I18n {
    private static String language = "en_US";
    private static final Map<String, Map<String, String>> CACHE = new HashMap<>();

    public static void setLanguage(String lang) {
        language = (lang == null || lang.isEmpty()) ? "en_US" : lang;
    }

    public static void override(String key, String value) {
        if (value == null) messages(language).remove(key);
        else messages(language).put(key, value);
    }

    public static String getLanguage() {
        return language;
    }

    public static volatile java.util.function.Consumer<String> beforeFormat;

    public static String func_135052_a(String key, Object... args) {
        java.util.function.Consumer<String> observer = beforeFormat;
        if (observer != null) observer.accept(key);
        Map<String, String> merged = messages(language);
        String pattern = merged.get(key);
        if (pattern == null) return key;
        if (args == null || args.length == 0) return pattern;
        try {
            return String.format(Locale.ROOT, pattern, args);
        } catch (RuntimeException e) {
            return "Format error: " + pattern;
        }
    }

    private static synchronized Map<String, String> messages(String lang) {
        Map<String, String> existing = CACHE.get(lang);
        if (existing != null) return existing;
        Map<String, String> map = new HashMap<>();
        loadInto("en_US", map);
        if (!"en_US".equals(lang)) loadInto(lang, map);
        CACHE.put(lang, map);
        return map;
    }

    private static void loadInto(String lang, Map<String, String> out) {
        String path = "/assets/gtnhclienttweaks/lang/" + lang + ".lang";
        try (InputStream in = I18n.class.getResourceAsStream(path)) {
            if (in == null) return;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty() || line.charAt(0) == '#') continue;
                    int eq = line.indexOf('=');
                    if (eq > 0) out.put(line.substring(0, eq), line.substring(eq + 1));
                }
            }
        } catch (IOException ignored) {
        }
    }
}
