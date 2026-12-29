package gtnhclienttweaks.migration.settings;

import gtnhclienttweaks.migration.pack.PackCatalog;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared Forge .cfg scalar parser, in-place replacer, and minimal exporter. */
final class ForgeConfig {
    private static final Pattern KEY_LINE = Pattern.compile("^([BIDS]:(?:\"[^\"\\r\\n=]+\"|[^\\s=]+))=(.*)$");
    private static final Pattern FULL_KEY = Pattern.compile("^(.+)\\.([BIDS]:(?:\"[^\"\\r\\n=]+\"|[^\\s=]+))$");
    private static final Pattern SIMPLE_SECTION = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final Pattern INT_VALUE = Pattern.compile("^-?\\d+$");

    private ForgeConfig() {}

    static final class Result {
        final String text;
        final boolean changed;

        Result(String text, boolean changed) {
            this.text = text;
            this.changed = changed;
        }
    }

    static boolean isInt(String v) {
        if (!INT_VALUE.matcher(v).matches()) return false;
        try {
            Long.parseLong(v);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static boolean validScalar(char kind, String value) {
        switch (kind) {
            case 'B':
                return "true".equals(value) || "false".equals(value);
            case 'I':
                return isInt(value);
            case 'D':
                try {
                    return Double.isFinite(Double.parseDouble(value));
                } catch (NumberFormatException e) {
                    return false;
                }
            case 'S':
                if (value.length() > 4096) return false;
                for (int i = 0; i < value.length(); i++) {
                    if (value.charAt(i) < 32) return false;
                }
                return true;
            default:
                return false;
        }
    }

    static Result parse(byte[] data, BiPredicate<String, String> accept,
                        Map<String, String> found, Map<String, String> replacements) {
        return parse(data, accept, found, replacements, null);
    }

    static Result parse(byte[] data, BiPredicate<String, String> accept,
                        Map<String, String> found, Map<String, String> replacements, Set<String> observed) {
        if (data == null || data.length == 0) return null;
        Map<String,String> parsed = found == null ? null : new LinkedHashMap<>();
        String rawText;
        try {
            rawText = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException invalid) {
            return null;
        }
        if (rawText.indexOf(0) >= 0) return null;
        boolean bom = rawText.startsWith("\ufeff");
        String body = bom ? rawText.substring(1) : rawText;
        String[] lines = body.split("\n", -1);
        Deque<String> sections = new ArrayDeque<>();
        boolean inList = false;
        boolean changed = false;

        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String end = raw.endsWith("\r") ? "\r" : "";
            String line = raw.substring(0, raw.length() - end.length());
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            if (inList) {
                if (trimmed.equals(">")) inList = false;
                continue;
            }
            if (trimmed.endsWith("<") && trimmed.indexOf('=') < 0) {
                inList = true;
                continue;
            }
            if (trimmed.endsWith("{") && trimmed.indexOf('=') < 0) {
                String sec = trimmed.substring(0, trimmed.length() - 1).trim();
                if (sec.length() >= 2 && sec.charAt(0) == '"' && sec.charAt(sec.length() - 1) == '"') {
                    sec = sec.substring(1, sec.length() - 1);
                }
                if (sec.isEmpty() || sec.indexOf('.') >= 0 || sec.indexOf('"') >= 0) return null;
                sections.addLast(sec);
                continue;
            }
            if (trimmed.equals("}")) {
                if (sections.isEmpty()) return null;
                sections.removeLast();
                continue;
            }
            if (sections.isEmpty()) continue;
            Matcher m = KEY_LINE.matcher(trimmed);
            if (!m.matches()) continue;
            String rawKey = m.group(1);
            String rawVal = m.group(2).trim();
            String fullKey = String.join(".", sections) + "." + rawKey;
            if (observed != null) observed.add(fullKey);
            if (!validScalar(rawKey.charAt(0), rawVal)) continue;
            if (accept != null && !accept.test(fullKey, rawVal)) continue;
            if (parsed != null) parsed.put(fullKey, rawVal);
            if (replacements != null && replacements.containsKey(fullKey)) {
                String next = replacements.get(fullKey);
                if (next != null && validScalar(rawKey.charAt(0), next)
                        && !PackCatalog.sameValue(fullKey, rawVal, next)) {
                    int eq = line.indexOf('=');
                    if (eq >= 0) {
                        int valStart = eq + 1;
                        while (valStart < line.length() && Character.isWhitespace(line.charAt(valStart))) valStart++;
                        int valEnd = line.length();
                        while (valEnd > valStart && Character.isWhitespace(line.charAt(valEnd - 1))) valEnd--;
                        lines[i] = line.substring(0, valStart) + next + line.substring(valEnd) + end;
                        changed = true;
                    }
                }
            }
        }
        if (!sections.isEmpty() || inList) return null;
        if (found != null) found.putAll(parsed);
        if (!changed) return new Result(rawText, false);
        return new Result((bom ? "\ufeff" : "") + String.join("\n", lines), true);
    }

    static String exportEntries(Map<String, String> values) {
        Map<String, List<String>> sections = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            Matcher m = FULL_KEY.matcher(e.getKey());
            if (!m.matches()) continue;
            sections.computeIfAbsent(m.group(1), k -> new ArrayList<String>()).add(m.group(2) + "=" + e.getValue());
        }
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, List<String>> e : sections.entrySet()) {
            String[] parts = e.getKey().split("\\.");
            for (String part : parts) {
                boolean needsQuote = !SIMPLE_SECTION.matcher(part).matches();
                out.append(needsQuote ? "\"" + part + "\"" : part).append(" {\n");
            }
            for (String line : e.getValue()) out.append(line).append('\n');
            for (int i = 0; i < parts.length; i++) out.append("}\n");
        }
        return out.toString();
    }
}
