package gtnhclienttweaks.ui;

import gtnhclienttweaks.BuildVersion;
import gtnhclienttweaks.L10n;
import net.minecraft.client.gui.FontRenderer;

final class UiChrome {
    static final int CARD_BG = 0x70000000;
    static final int CARD_HOVER = 0x99555555;
    static final int TEXT_PRIMARY = 0xffffff;
    static final int TEXT_SUB = 0xcccccc;
    static final int TEXT_MUTED = 0x999999;
    static final int ACCENT_GREEN = 0x55ff55;
    static final int ACCENT_GOLD = 0xffff55;
    static final int ACCENT_RED = 0xff5555;

    private UiChrome() {}

    static String settingsTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.settings");
    }

    static String migrationTitle() {
        return L10n.tr("gtnhclienttweaks.chrome.migration");
    }

    static int firstRow(int height) {
        return Math.max(68, height / 6 + 32);
    }

    static void entryTitle(FontRenderer fr, int width, String title) {
        centered(fr, title, width / 2, 15, width - 12, TEXT_PRIMARY);
        String credit = L10n.tr("gtnhclienttweaks.chrome.credit", BuildVersion.VALUE);
        if (fr.func_78256_a(credit) <= width - 12) {
            centered(fr, credit, width / 2, 30, width - 12, TEXT_SUB);
        } else {
            centered(fr, L10n.tr("gtnhclienttweaks.chrome.creditShort"), width / 2, 28, width - 12, TEXT_SUB);
            centered(fr, "v" + BuildVersion.VALUE, width / 2, 39, width - 12, TEXT_SUB);
        }
    }

    static void drawHeader(FontRenderer fr, int left, int top, int right, String title, String subtitle) {
        centered(fr, title, (left + right) / 2, top + 6, right - left - 16, TEXT_PRIMARY);
        centered(fr, subtitle, (left + right) / 2, top + 23, right - left - 16, TEXT_SUB);
    }

    static void centered(FontRenderer fr, String text, int center, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        String line = fr.func_78269_a(text, Math.max(1, maxWidth));
        fr.func_78261_a(line, center - fr.func_78256_a(line) / 2, y, color);
    }

    static void drawTrimmed(FontRenderer fr, String text, int x, int y, int maxWidth, int color) {
        if (text == null || text.isEmpty()) return;
        fr.func_78261_a(fr.func_78269_a(text, Math.max(1, maxWidth)), x, y, color);
    }

    static String ellipsis(FontRenderer fr, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(text) <= limit) return text;
        int dotsW = fr.func_78256_a("...");
        if (limit <= dotsW) return fr.func_78269_a("...", limit);
        String prefix = fr.func_78269_a(text, limit - dotsW);
        return prefix + "...";
    }

    static String shortenFileName(FontRenderer fr, String name, int maxWidth) {
        if (name == null || name.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(name) <= limit) return name;
        int dot = name.lastIndexOf('.');
        String ext = (dot > 0 && name.length() - dot <= 8) ? name.substring(dot) : "";
        String stem = ext.isEmpty() ? name : name.substring(0, dot);
        if (!ext.isEmpty()) {
            if (stem.length() > 10) {
                String tail = "..." + stem.substring(stem.length() - 6) + ext;
                int tailW = fr.func_78256_a(tail);
                if (tailW + 24 <= limit) {
                    return fr.func_78269_a(stem, limit - tailW) + tail;
                }
            }
            String tail = "..." + ext;
            int tailW = fr.func_78256_a(tail);
            if (tailW + 12 <= limit) {
                return fr.func_78269_a(stem, limit - tailW) + tail;
            }
        }
        return ellipsis(fr, name, limit);
    }

    static String shortenPath(FontRenderer fr, String path, int maxWidth) {
        if (path == null || path.isEmpty()) return "";
        int limit = Math.max(1, maxWidth);
        if (fr.func_78256_a(path) <= limit) return path;

        String sep = path.indexOf('\\') >= 0 ? "\\" : "/";
        String prefix = "";
        String body = path;
        if (path.length() >= 3 && path.charAt(1) == ':' && (path.charAt(2) == '\\' || path.charAt(2) == '/')) {
            prefix = path.substring(0, 3);
            body = path.substring(3);
        } else if (path.startsWith("\\\\")) {
            int next = path.indexOf('\\', 2);
            int share = next > 0 ? path.indexOf('\\', next + 1) : -1;
            if (share > 0) {
                prefix = path.substring(0, share + 1);
                body = path.substring(share + 1);
            }
        } else if (path.startsWith("/")) {
            prefix = "/";
            body = path.substring(1);
        }

        String[] rawParts = body.split("[\\\\/]+");
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String p : rawParts) {
            if (!p.isEmpty()) parts.add(p);
        }
        if (parts.isEmpty()) {
            return tailEllipsis(fr, path, limit);
        }

        String ellipsis = prefix + "...";
        String tail = parts.get(parts.size() - 1);
        for (int i = parts.size() - 2; i >= 0; i--) {
            String candidateTail = parts.get(i) + sep + tail;
            if (fr.func_78256_a(ellipsis + sep + candidateTail) <= limit) {
                tail = candidateTail;
            } else {
                break;
            }
        }
        String joined = ellipsis + sep + tail;
        if (fr.func_78256_a(joined) <= limit) return joined;

        String noPrefix = "..." + sep + parts.get(parts.size() - 1);
        if (fr.func_78256_a(noPrefix) <= limit) return noPrefix;
        return tailEllipsis(fr, path, limit);
    }

    private static String tailEllipsis(FontRenderer fr, String text, int limit) {
        if (fr.func_78256_a(text) <= limit) return text;
        for (int i = 1; i < text.length(); i++) {
            String candidate = "..." + text.substring(i);
            if (fr.func_78256_a(candidate) <= limit) return candidate;
        }
        return fr.func_78269_a("...", limit);
    }
}
