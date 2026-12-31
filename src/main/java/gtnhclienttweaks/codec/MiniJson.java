package gtnhclienttweaks.codec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure Java 8 dependency-free JSON parser and serializer with lossless number preservation.
 */
public final class MiniJson {
    public static final int MAX_CHARS = 32 * 1024 * 1024;
    public static final int MAX_VALUES = 1_000_000;

    private MiniJson() {}

    public static final class JsonNumber extends Number {
        public final String raw;

        public JsonNumber(String raw) {
            this.raw = raw;
        }

        public int intValue() {
            return (int) longValue();
        }

        public long longValue() {
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException e) {
                return (long) Double.parseDouble(raw);
            }
        }

        public float floatValue() {
            return Float.parseFloat(raw);
        }

        public double doubleValue() {
            return Double.parseDouble(raw);
        }

        public String toString() {
            return raw;
        }

        public boolean equals(Object o) {
            return o instanceof JsonNumber && ((JsonNumber) o).raw.equals(raw);
        }

        public int hashCode() {
            return raw.hashCode();
        }
    }

    public static Object parse(String text) {
        if (text == null) throw new IllegalArgumentException("JSON text is null");
        return parse(text, false, false);
    }

    /** Reject ambiguous keys and excessive nesting for migration control files. */
    public static Object parseMetadata(String text) {
        return parse(text, true, false);
    }

    /** Parse Forge mcmod.info while preserving duplicate-key, nesting and control-char checks. */
    public static Object parseForgeMetadata(String text) {
        return parse(text, true, true);
    }

    private static Object parse(String text, boolean strict, boolean allowMultilineStrings) {
        if (text == null || text.length() > MAX_CHARS)
            throw new IllegalArgumentException("JSON text exceeds the in-memory limit");
        Parser p = new Parser(text, strict, allowMultilineStrings);
        p.skipWhitespace();
        Object value = p.readValue();
        p.skipWhitespace();
        if (!p.eof()) {
            throw new IllegalArgumentException("Unexpected trailing JSON content at index " + p.pos);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asArray(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    public static String asString(Object o, String fallback) {
        return o instanceof String ? (String) o : fallback;
    }

    public static int asInt(Object o, int fallback) {
        return o instanceof Number ? ((Number) o).intValue() : fallback;
    }

    public static String toJson(Object value, boolean pretty) {
        StringBuilder sb = new StringBuilder();
        writeValue(value, sb, pretty, 0);
        return sb.toString();
    }

    private static void writeValue(Object v, StringBuilder sb, boolean pretty, int indent) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof Boolean) {
            sb.append(((Boolean) v).booleanValue() ? "true" : "false");
        } else if (v instanceof JsonNumber) {
            sb.append(((JsonNumber) v).raw);
        } else if (v instanceof Number) {
            sb.append(v.toString());
        } else if (v instanceof String) {
            writeString((String) v, sb);
        } else if (v instanceof Map<?, ?>) {
            Map<?, ?> map = (Map<?, ?>) v;
            if (map.isEmpty()) {
                sb.append("{}");
                return;
            }
            sb.append('{');
            int i = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (i++ > 0) sb.append(',');
                if (pretty) appendIndent(sb, indent + 1);
                writeString(String.valueOf(e.getKey()), sb);
                sb.append(pretty ? ": " : ":");
                writeValue(e.getValue(), sb, pretty, indent + 1);
            }
            if (pretty) appendIndent(sb, indent);
            sb.append('}');
        } else if (v instanceof List<?>) {
            List<?> list = (List<?>) v;
            if (list.isEmpty()) {
                sb.append("[]");
                return;
            }
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                if (pretty) appendIndent(sb, indent + 1);
                writeValue(list.get(i), sb, pretty, indent + 1);
            }
            if (pretty) appendIndent(sb, indent);
            sb.append(']');
        } else {
            writeString(String.valueOf(v), sb);
        }
    }

    private static void appendIndent(StringBuilder sb, int level) {
        sb.append('\n');
        for (int i = 0; i < level; i++) sb.append("  ");
    }

    private static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        final String s;
        int pos;

        final boolean strict;
        final boolean allowMultilineStrings;
        int depth, values;

        Parser(String s, boolean strict, boolean allowMultilineStrings) {
            this.strict = strict;
            this.allowMultilineStrings = allowMultilineStrings;
            this.s = s;
            if (!s.isEmpty() && s.charAt(0) == '\uFEFF') {
                this.pos = 1;
            }
        }

        boolean eof() { return pos >= s.length(); }

        void skipWhitespace() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        char peek() {
            if (eof()) throw new IllegalArgumentException("Unexpected end of JSON");
            return s.charAt(pos);
        }

        char next() {
            char c = peek();
            pos++;
            return c;
        }

        Object readValue() {
            if (++values > MAX_VALUES) throw new IllegalArgumentException("JSON value limit");
            if (++depth > (strict ? 32 : 128)) throw new IllegalArgumentException("JSON nesting limit");
            try { return value(); } finally { depth--; }
        }

        Object value() {
            skipWhitespace();
            char c = peek();
            switch (c) {
                case '{': return readObject();
                case '[': return readArray();
                case '"': return readString();
                case 't': expectLiteral("true"); return Boolean.TRUE;
                case 'f': expectLiteral("false"); return Boolean.FALSE;
                case 'n': expectLiteral("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
                    throw new IllegalArgumentException("Unexpected char '" + c + "' at index " + pos);
            }
        }

        Map<String, Object> readObject() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (peek() != '"') throw new IllegalArgumentException("Expected string key at index " + pos);
                String key = readString();
                skipWhitespace();
                expect(':');
                Object val = readValue();
                if (strict && map.containsKey(key)) throw new IllegalArgumentException("Duplicate metadata key");
                map.put(key, val);
                skipWhitespace();
                char c = next();
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or '}' at index " + (pos - 1));
            }
        }

        List<Object> readArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(readValue());
                skipWhitespace();
                char c = next();
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("Expected ',' or ']' at index " + (pos - 1));
            }
        }

        String readString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char esc = next();
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > s.length()) throw new IllegalArgumentException("Incomplete unicode escape");
                            String hex = s.substring(pos, pos + 4);
                            pos += 4;
                            sb.append((char) Integer.parseInt(hex, 16));
                            break;
                        default:
                            throw new IllegalArgumentException("Invalid escape '\\" + esc + "' at index " + (pos - 1));
                    }
                } else {
                    if (strict && c < 32 && !(allowMultilineStrings && (c == '\n' || c == '\r' || c == '\t')))
                        throw new IllegalArgumentException("Invalid string");
                    sb.append(c);
                }
            }
        }

        JsonNumber readNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            consumeDigits();
            if (pos < s.length() && s.charAt(pos) == '.') {
                pos++;
                consumeDigits();
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                consumeDigits();
            }
            return new JsonNumber(s.substring(start, pos));
        }

        void consumeDigits() {
            int start = pos;
            while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            if (pos == start) throw new IllegalArgumentException("Expected digit at index " + pos);
        }

        void expect(char expected) {
            char c = next();
            if (c != expected) throw new IllegalArgumentException("Expected '" + expected + "' at index " + (pos - 1));
        }

        void expectLiteral(String lit) {
            if (!s.startsWith(lit, pos)) {
                throw new IllegalArgumentException("Expected '" + lit + "' at index " + pos);
            }
            pos += lit.length();
        }
    }
}
