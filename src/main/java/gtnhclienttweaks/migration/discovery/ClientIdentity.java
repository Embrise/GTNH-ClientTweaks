package gtnhclienttweaks.migration.discovery;

import gtnhclienttweaks.config.ConfigStore;
import gtnhclienttweaks.migration.MigrationProgress;
import gtnhclienttweaks.migration.source.LauncherMetadata.MarkerReads;
import static gtnhclienttweaks.migration.source.LauncherMetadata.isWrappedGame;
import static gtnhclienttweaks.migration.source.LauncherMetadata.name;
import gtnhclienttweaks.codec.MiniJson;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/** Recognizes one local client. It never chooses search roots, publishes results or updates the cache. */
final class ClientIdentity {
    private static final Pattern CORE_JAR = Pattern.compile("(?i)(?:gt)?newhorizonscoremod[-_].+\\.jar");
    private static final int MAX_METADATA = 512 * 1024;
    private static final int MAX_INSTANCE_CONFIG = 128 * 1024;
    private static final int NAMED_ARCHIVES = 8;
    private static final int RENAMED_ARCHIVES = 24;
    private static final int RENAMED_ENTRIES = 512;
    private static final Pattern FORGE_1_7_10 = Pattern.compile("10\\.13\\.4\\.[0-9]+");
    private static final Pattern DEDICATED_FORGE = Pattern.compile("(?i)forge-1\\.7\\.10-10\\.13\\.4\\.[0-9]+-1\\.7\\.10-universal\\.jar");

    // Charge each directory entry once. Reopening a shortlisted archive only rechecks time and cancellation.
    private final IntPredicate budget;

    ClientIdentity(IntPredicate budget) { this.budget = budget; }

    enum ClientVerdict { INSUFFICIENT, UNVERIFIED, DEDICATED_SERVER, CONFIRMED_CLIENT }

    static final class ClientProbe {
        final ClientVerdict verdict;
        final boolean restrictGameContents;

        ClientProbe(ClientVerdict verdict, boolean restrictGameContents) {
            this.verdict = verdict;
            this.restrictGameContents = restrictGameContents;
        }
    }

    /** One identity policy for launcher discovery, disk traversal, and cached paths. */
    ClientProbe classify(Path game, boolean current) {
        MarkerReads layout = new MarkerReads();
        Path modsDir = game.resolve("mods");
        boolean mods = layout.directory(modsDir);
        boolean config = layout.directory(game.resolve("config"));
        if (!mods && !config) return new ClientProbe(
            layout.incomplete() ? ClientVerdict.UNVERIFIED : ClientVerdict.INSUFFICIENT, false);

        // Servers ship the very same GTNH core. A positive dedicated role always wins.
        MarkerReads server = new MarkerReads();
        boolean serverProperties = server.regular(game.resolve("server.properties"));
        if (serverProperties && (server.regular(game.resolve("eula.txt"))
                || server.regular(game.resolve("minecraft_server.1.7.10.jar")))) {
            return new ClientProbe(ClientVerdict.DEDICATED_SERVER, true);
        }
        if (serverProperties) {
            GtnhCoreIdentity.State serverArchive = dedicatedArchive(game);
            if (serverArchive == GtnhCoreIdentity.State.MATCH) return new ClientProbe(ClientVerdict.DEDICATED_SERVER, true);
            if (serverArchive == GtnhCoreIdentity.State.UNVERIFIED) server.markIncomplete();
        }

        // Only strong layout evidence, not an identity failure, controls subtree pruning.
        // Flat/unknown folders may be containers for other instances and are traversed normally.
        MarkerReads client = new MarkerReads();
        boolean options = client.regular(game.resolve("options.txt"));
        boolean wrapped = isWrappedGame(game);
        if (current) return new ClientProbe(ClientVerdict.INSUFFICIENT, wrapped && options);
        boolean clientEvidence = options || client.regular(game.resolve("servers.dat"))
            || (config && client.regular(game.resolve(ConfigStore.PATH)))
            || (client.directory(game.resolve("saves")) && client.directory(game.resolve("saves/NEI"))
                && client.directory(game.resolve("saves/NEI/global"))
                && (client.regular(game.resolve("saves/NEI/global/bookmarks.ini"))
                    || client.regular(game.resolve("saves/NEI/global/favorites.ini"))))
            || (wrapped && prismStyleClient(game.getParent(), client));
        boolean restrict = wrapped && clientEvidence;
        if (server.incomplete() || (!clientEvidence && (client.incomplete() || layout.incomplete()))) {
            return new ClientProbe(ClientVerdict.UNVERIFIED, restrict);
        }
        if (!clientEvidence) return new ClientProbe(ClientVerdict.INSUFFICIENT, false);
        if (!mods) return new ClientProbe(layout.incomplete() ? ClientVerdict.UNVERIFIED : ClientVerdict.INSUFFICIENT, restrict);

        GtnhCoreIdentity.State archive = coreIdentity(modsDir);
        ClientVerdict verdict = archive == GtnhCoreIdentity.State.MATCH ? ClientVerdict.CONFIRMED_CLIENT
            : archive == GtnhCoreIdentity.State.UNVERIFIED ? ClientVerdict.UNVERIFIED : ClientVerdict.INSUFFICIENT;
        return new ClientProbe(verdict, restrict);
    }

    private static boolean prismStyleClient(Path owner, MarkerReads reads) {
        if (owner == null) return false;
        String config = reads.text(owner, MAX_INSTANCE_CONFIG, "instance.cfg");
        if (config.isEmpty()) return false;
        String type = null, label = null;
        for (String line : config.split("\\r?\\n")) {
            String raw = line.startsWith("\ufeff") ? line.substring(1) : line;
            int eq = raw.indexOf('=');
            if (eq < 1) continue;
            String key = raw.substring(0, eq).trim();
            if (key.equalsIgnoreCase("InstanceType")) {
                if (type != null) return false;
                type = raw.substring(eq + 1).trim();
            } else if (key.equalsIgnoreCase("name")) {
                if (label != null) return false;
                label = raw.substring(eq + 1).trim();
            }
        }
        if (!"OneSix".equals(type) || label == null || label.isEmpty()) return false;
        String rawPack = reads.text(owner, MAX_METADATA, "mmc-pack.json");
        if (rawPack.isEmpty()) return false;
        try {
            Map<String, Object> pack = MiniJson.asObject(MiniJson.parseMetadata(rawPack));
            List<Object> parts = pack == null ? null : MiniJson.asArray(pack.get("components"));
            if (parts == null) return false;
            boolean minecraft = false, forge = false;
            for (Object part : parts) {
                MigrationProgress.checkCancelled();
                Map<String, Object> item = MiniJson.asObject(part);
                if (item == null) return false;
                Object uid = item.get("uid"), version = item.get("version");
                if ("net.minecraft".equals(uid)) {
                    if (minecraft || !"1.7.10".equals(version)) return false;
                    minecraft = true;
                } else if ("net.minecraftforge".equals(uid)) {
                    if (forge || !(version instanceof String) || !FORGE_1_7_10.matcher((String) version).matches()) {
                        return false;
                    }
                    forge = true;
                }
            }
            return minecraft && forge;
        } catch (IllegalArgumentException e) {
            reads.markIncomplete();
            return false;
        }
    }

    private static final class ArchiveCandidate {
        static final Comparator<ArchiveCandidate> BEST_FIRST =
            Comparator.comparing((ArchiveCandidate file) -> !file.hint)
                .thenComparing(Comparator.comparingLong((ArchiveCandidate file) -> file.size).reversed())
                .thenComparing(file -> file.path.toString(), String.CASE_INSENSITIVE_ORDER);
        final Path path;
        final boolean hint;
        final long size;

        ArchiveCandidate(Path path, String name, long size) {
            this.path = path;
            String lower = name.toLowerCase(Locale.ROOT);
            this.hint = lower.contains("gtnh") || lower.contains("horizon") || lower.contains("dreamcraft");
            this.size = size;
        }
    }

    private GtnhCoreIdentity.State dedicatedArchive(Path dir) {
        MarkerReads reads = new MarkerReads();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path child : files) {
                if (!budget.test(1)) return GtnhCoreIdentity.State.UNVERIFIED;
                if (DEDICATED_FORGE.matcher(name(child)).matches() && reads.regular(child)) {
                    return GtnhCoreIdentity.State.MATCH;
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException cannotRead) {
            reads.markIncomplete();
        }
        return reads.incomplete() ? GtnhCoreIdentity.State.UNVERIFIED : GtnhCoreIdentity.State.NO_MATCH;
    }

    private GtnhCoreIdentity.State coreIdentity(Path mods) {
        List<Path> roots = new ArrayList<>(2);
        roots.add(mods);
        MarkerReads reads = new MarkerReads();
        Path versioned = mods.resolve("1.7.10");
        if (reads.directory(versioned)) roots.add(versioned);
        int opened = 0;
        for (Path root : roots) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(root)) {
                for (Path child : files) {
                    if (!budget.test(1)) return GtnhCoreIdentity.State.UNVERIFIED;
                    if (!CORE_JAR.matcher(name(child)).matches()) continue;
                    BasicFileAttributes attrs = reads.get(child);
                    if (attrs == null || !attrs.isRegularFile()) continue;
                    if (opened >= NAMED_ARCHIVES || attrs.size() > GtnhCoreIdentity.MAX_ARCHIVE_BYTES) {
                        reads.markIncomplete();
                        continue;
                    }
                    opened++;
                    GtnhCoreIdentity.State state = GtnhCoreIdentity.probe(child);
                    if (state == GtnhCoreIdentity.State.MATCH) return state;
                    if (state == GtnhCoreIdentity.State.UNVERIFIED) reads.markIncomplete();
                }
            } catch (IOException | DirectoryIteratorException | SecurityException cannotRead) {
                reads.markIncomplete();
            }
        }
        // This function is reached only for a directory with independent client evidence.
        // Try a small shortlist for renamed cores, rather than opening every mod on the disk.
        return renamedCore(roots, reads);
    }

    private GtnhCoreIdentity.State renamedCore(List<Path> roots, MarkerReads reads) {
        List<ArchiveCandidate> shortlist = new ArrayList<>();
        int remaining = RENAMED_ENTRIES;
        search: for (Path root : roots) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(root)) {
                for (Path child : files) {
                    if (remaining-- == 0) { reads.markIncomplete(); break search; }
                    if (!budget.test(1)) return GtnhCoreIdentity.State.UNVERIFIED;
                    String name = name(child);
                    if (!name.toLowerCase(Locale.ROOT).endsWith(".jar") || CORE_JAR.matcher(name).matches()) continue;
                    BasicFileAttributes attrs = reads.get(child);
                    if (attrs == null || !attrs.isRegularFile()) continue;
                    if (attrs.size() > GtnhCoreIdentity.MAX_ARCHIVE_BYTES) { reads.markIncomplete(); continue; }
                    ArchiveCandidate candidate = new ArchiveCandidate(child, name, attrs.size());
                    int index = Collections.binarySearch(shortlist, candidate, ArchiveCandidate.BEST_FIRST);
                    if (index < 0) index = -index - 1;
                    if (index < RENAMED_ARCHIVES) shortlist.add(index, candidate);
                    else reads.markIncomplete();
                    if (shortlist.size() > RENAMED_ARCHIVES) {
                        shortlist.remove(shortlist.size() - 1);
                        reads.markIncomplete();
                    }
                }
            } catch (IOException | DirectoryIteratorException | SecurityException cannotRead) {
                reads.markIncomplete();
            }
        }
        for (ArchiveCandidate candidate : shortlist) {
            if (!budget.test(0)) return GtnhCoreIdentity.State.UNVERIFIED;
            GtnhCoreIdentity.State state = GtnhCoreIdentity.probe(candidate.path);
            if (state == GtnhCoreIdentity.State.MATCH) return state;
            if (state == GtnhCoreIdentity.State.UNVERIFIED) reads.markIncomplete();
        }
        return reads.incomplete() ? GtnhCoreIdentity.State.UNVERIFIED : GtnhCoreIdentity.State.NO_MATCH;
    }
}
