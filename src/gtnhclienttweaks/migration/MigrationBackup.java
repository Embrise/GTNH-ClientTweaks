package gtnhclienttweaks.migration;

import gtnhclienttweaks.L10n;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Stream;

/** Keep original files plus hashes of additions so undo never removes a subsequently edited file. */
public final class MigrationBackup {
    private static final String JOURNAL = "added.tsv";
    private final Path root;
    private final Set<Path> recorded = new HashSet<>();
    Path dir;

    MigrationBackup(Path root) { this.root = root.toAbsolutePath().normalize(); }

    private Path relative(Path file) throws IOException {
        Path path = file.toAbsolutePath().normalize();
        if (!path.startsWith(root) || path.equals(root)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidTarget"));
        for (Path p = path; !p.equals(root); p = p.getParent()) {
            if (Files.isSymbolicLink(p)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.symlink", p));
        }
        Path rel = root.relativize(path);
        String name = rel.toString().replace('\\','/');
        if (!(name.equals("options.txt") || name.equals("servers.dat") || name.equals(PersonalSettings.TWEAKS)
            || name.equals(PersonalSettings.NEI) || PersonalSettings.MAP_FILES.contains(name)
            || name.matches("(visualprospecting|journeymap/data|TCNodeTracker|saves|screenshots|resourcepacks|shaderpacks|blueprints|schematics)/.+"))
            || name.contains(":") || name.contains("\n") || name.contains("\r") || name.contains("\t")) {
            throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.invalidPath", name));
        }
        return rel;
    }

    private void record(Path file, Path temp) throws IOException {
        Path rel = relative(file);
        if (recorded.contains(rel)) return;
        if (dir == null) {
            Path parent = ClientTweaksPaths.backups(root);
            Files.createDirectories(parent);
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
            dir = Files.createTempDirectory(parent, stamp+"-");
        }
        if (Files.exists(file)) {
            Path out = dir.resolve(rel);
            Files.createDirectories(out.getParent());
            Files.copy(file, out);
        } else {
            String line = digest(temp) + "\t" + rel.toString().replace('\\','/') + "\n";
            Files.write(dir.resolve(JOURNAL), line.getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        recorded.add(rel);
    }

    private static String digest(Path p) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(p)) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) md.update(buffer, 0, n);
            }
            return Base64.getEncoder().encodeToString(md.digest());
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    void write(Path file, byte[] bytes) throws IOException {
        write(file, new ByteArrayInputStream(bytes));
    }

    void write(Path file, InputStream in) throws IOException {
        relative(file);
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), ".gtnh-", ".tmp");
        try {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            record(file, tmp);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public static List<Path> list(Path game) throws IOException {
        List<Path> result = new ArrayList<>();
        for (Path parent : ClientTweaksPaths.backupRoots(game)) {
            if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) continue;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(parent)) {
                for (Path p : ds) if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                    && p.getFileName().toString().matches("\\d{8}-\\d{6}(-\\d+-\\d+)?")) result.add(p);
            }
        }
        result.sort(Comparator.comparing(Path::getFileName).reversed());
        return result;
    }

    public static String restore(Path game, Path backup) throws IOException {
        if (!list(game).contains(backup)) throw new IOException(L10n.tr("gtnhclienttweaks.migration.backup.missing"));
        MigrationBackup undo = new MigrationBackup(game);
        int restored = 0, removed = 0, kept = 0;
        Path journal = backup.resolve(JOURNAL);
        try (Stream<Path> files = Files.walk(backup)) {
            Iterator<Path> it = files.iterator();
            while (it.hasNext()) {
                Path from = it.next();
                if (!Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS) || from.equals(journal)) continue;
                try (InputStream in = Files.newInputStream(from)) {
                    undo.write(game.resolve(backup.relativize(from)), in);
                }
                restored++;
            }
        }
        if (Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) {
            try (BufferedReader reader = Files.newBufferedReader(journal, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int sep = line.indexOf('\t');
                    if (sep < 1) continue;
                    Path path = game.resolve(line.substring(sep+1)).normalize();
                    undo.relative(path);
                    if (!Files.isRegularFile(path)) continue;
                    // A played save can have both changed and unchanged regions. Never split it on undo.
                    Path rel = game.relativize(path);
                    if (rel.startsWith("saves") && !rel.startsWith(Paths.get("saves/NEI/global"))) {
                        kept++;
                        continue;
                    }
                    if (!digest(path).equals(line.substring(0, sep))) { kept++; continue; }
                    undo.record(path, null);
                    Files.delete(path);
                    removed++;
                }
            }
        }
        return L10n.tr("gtnhclienttweaks.migration.backup.restored", restored, removed, kept);
    }
}
