package gtnhclienttweaks.common;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.resources.I18n;

/**
 * Resolves localized strings via Minecraft's I18n with an embedded en_US.lang fallback
 * for early CoreMod startup or headless test contexts.
 */
public final class L10n {
    private static final String FALLBACK_RESOURCE = "/assets/gtnhclienttweaks/lang/en_US.lang";
    private static volatile Map<String, String> fallback;

    private L10n() {}

    public static String tr(String key, Object... args) {
        try {
            String localized = I18n.format(key, args);
            if (localized != null && !localized.equals(key) && !localized.startsWith("Format error: ")) {
                return localized;
            }
        } catch (RuntimeException | LinkageError ignored) {
        }
        String pattern = fallbackMap().get(key);
        if (pattern == null) return key;
        if (args == null || args.length == 0) return pattern;
        try {
            return String.format(Locale.ROOT, pattern, args);
        } catch (RuntimeException e) {
            return pattern;
        }
    }

    private static Map<String, String> fallbackMap() {
        Map<String, String> cached = fallback;
        if (cached != null) return cached;
        Map<String, String> loaded = new HashMap<>();
        try (InputStream in = L10n.class.getResourceAsStream(FALLBACK_RESOURCE)) {
            if (in != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty() || line.charAt(0) == '#') continue;
                        int eq = line.indexOf('=');
                        if (eq > 0) {
                            loaded.put(line.substring(0, eq), line.substring(eq + 1));
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        }
        cached = Collections.unmodifiableMap(loaded);
        fallback = cached;
        return cached;
    }
}
