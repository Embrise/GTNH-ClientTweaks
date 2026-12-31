package gtnhclienttweaks.migration.transfer;

import gtnhclienttweaks.codec.BoundedInput;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.migration.settings.CustomConfigs;
import gtnhclienttweaks.migration.settings.PersonalSettings;
import gtnhclienttweaks.migration.source.DataSource;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** One schema for import, recovery and undo. Every addition requires its own hard-link anchor. */
final class BackupManifest {
    static final String MANIFEST = "manifest.json";
    static final String CHECKSUM = "manifest.sha256";
    static final String ABSENT = "-";
    private static final int FORMAT = 3;
    private static final Pattern STATE = Pattern.compile("-|[0-9a-f]{64}");

    static class Change {
        final Path rel;
        final String before, after;

        Change(Path rel, String before, String after) {
            this.rel = rel;
            this.before = before;
            this.after = after;
        }

        final boolean added() { return ABSENT.equals(before); }
    }

    final String operation, modVersion, source;
    final List<Change> changes;
    final List<String> worldTrees;

    private BackupManifest(String operation, String modVersion, String source, List<Change> changes, List<String> trees) {
        this.operation = operation;
        this.modVersion = modVersion;
        this.source = source;
        this.changes = changes;
        this.worldTrees = trees;
    }

    static IOException invalid() {
        return new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalid"));
    }

    // Managed backups remain on the native instance filesystem, not a portable ZIP.
    // The manifest uses canonical slash-separated relative paths on every platform.
    static boolean validNativeName(String name, boolean windows) {
        if (name == null || name.isEmpty()) return false;
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)
                    || part.indexOf('\\') >= 0 || part.indexOf(':') >= 0
                    || part.chars().anyMatch(c -> c < 32)) return false;
            if (windows && !DataSource.portablePathSegment(part)) return false;
        }
        return name.equals("servers.dat") || PersonalSettings.supports(name) || CustomConfigs.supports(name)
            || name.matches("(visualprospecting|journeymap/data|TCNodeTracker|saves|screenshots|resourcepacks|shaderpacks|blueprints|schematics)/.+");
    }

    private static Path manifestPath(String name) throws IOException {
        if (!validNativeName(name, File.separatorChar == '\\')) throw invalid();
        try {
            Path rel = Paths.get(name);
            if (rel.isAbsolute() || rel.getRoot() != null || !rel.equals(rel.normalize())) throw invalid();
            return rel;
        } catch (InvalidPathException badPath) { throw invalid(); }
    }

    private static boolean validOperation(String operation) {
        return "import".equals(operation) || "restore".equals(operation);
    }

    static byte[] encode(String operation, String source, Collection<? extends Change> changes,
                         List<String> trees) throws IOException {
        if (!validOperation(operation) || (changes.isEmpty() && trees.isEmpty())) throw invalid();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("formatVersion", FORMAT);
        meta.put("modVersion", BuildVersion.VALUE);
        meta.put("operation", operation);
        meta.put("source", source);
        List<Object> rows = new ArrayList<>();
        meta.put("changes", rows);
        meta.put("worldTrees", trees);
        // Root, top-level values, three strings plus the array per row, and one string per tree.
        if (1L + meta.size() + changes.size() * 4L + trees.size() > MiniJson.MAX_VALUES) throw invalid();
        for (Change change : changes)
            rows.add(Arrays.asList(change.rel.toString().replace(File.separatorChar, '/'), change.before, change.after));
        String json = MiniJson.toJson(meta, false);
        if (json.length() > MiniJson.MAX_CHARS) throw invalid();
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > BoundedInput.MAX_BYTES) throw invalid();
        return bytes;
    }

    static BackupManifest decode(byte[] bytes) throws IOException {
        Map<String, Object> meta;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            meta = MiniJson.asObject(MiniJson.parseMetadata(text));
        } catch (IllegalArgumentException malformed) { throw invalid(); }
        if (meta == null || meta.size() != 6 || !(meta.get("formatVersion") instanceof Number format)
                || !Integer.toString(FORMAT).equals(format.toString())) throw invalid();
        String operation = MiniJson.asString(meta.get("operation"), "");
        String modVersion = MiniJson.asString(meta.get("modVersion"), "");
        String source = MiniJson.asString(meta.get("source"), null);
        List<Object> rows = MiniJson.asArray(meta.get("changes"));
        List<Object> trees = MiniJson.asArray(meta.get("worldTrees"));
        if (!validOperation(operation) || !VersionRules.sameTrack(VersionRules.parse(BuildVersion.VALUE),
                VersionRules.parse(modVersion)) || source == null
                || rows == null || trees == null || (rows.isEmpty() && trees.isEmpty())) throw invalid();

        Set<Path> seen = new HashSet<>();
        List<Change> changes = new ArrayList<>(rows.size());
        for (Object row : rows) {
            List<Object> fields = MiniJson.asArray(row);
            if (fields == null || fields.size() != 3) throw invalid();
            Path rel = manifestPath(MiniJson.asString(fields.get(0), ""));
            String before = MiniJson.asString(fields.get(1), "");
            String after = MiniJson.asString(fields.get(2), "");
            if (!seen.add(rel) || !STATE.matcher(before).matches() || !STATE.matcher(after).matches()
                    || (ABSENT.equals(before) && ABSENT.equals(after))) throw invalid();
            changes.add(new Change(rel, before, after));
        }
        List<String> planned = new ArrayList<>(trees.size());
        for (Object tree : trees) {
            if (!(tree instanceof String name) || !seen.add(manifestPath(name))) throw invalid();
            planned.add(name);
        }
        return new BackupManifest(operation, modVersion, source, changes, planned);
    }
}
