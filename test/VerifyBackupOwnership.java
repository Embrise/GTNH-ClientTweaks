import gtnhclienttweaks.testing.LinkFixtures;
import gtnhclienttweaks.migration.transfer.BackupTransaction;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.codec.MiniJson;
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.lang.reflect.*;

/** Synthetic backup ownership and publication-boundary regressions. */
public final class VerifyBackupOwnership {
    public static void run() throws Exception {
        Path game = Files.createTempDirectory("backup-ownership");
        try {
            Path parent = Files.createDirectories(game.resolve("clienttweaks/backups"));
            Path screenshots = Files.createDirectory(game.resolve("screenshots"));
            Path foreign = screenshots.resolve("foreign.png"), owned = game.resolve("blueprints/owned.dat");
            put(foreign, "same");
            put(owned, "ours");
            Path backup = Files.createDirectory(parent.resolve("20250101-000001-v1"));
            Path anchor = Files.createDirectories(backup.resolve("added/blueprints")).resolve("owned.dat");
            Files.createLink(anchor, owned);
            manifest(backup, 2, Arrays.asList(row("screenshots/foreign.png", "-", digest("same")),
                row("blueprints/owned.dat", "-", digest("ours"))),
                Arrays.asList("screenshots/foreign.png", "blueprints/owned.dat"));
            Path alias = backup.resolve("added/screenshots");
            if (linkDirectory(alias, screenshots)) try {
                BackupTransaction.restore(game, backup);
                if (!Files.exists(foreign) || Files.exists(owned))
                    throw new AssertionError("Foreign anchor accepted or healthy owned sibling retained");
            } finally { Files.delete(alias); }

            Path other = Files.createDirectory(game.resolve("outside-backup"));
            Path dateAlias = parent.resolve("20250101-000002-v1");
            if (linkDirectory(dateAlias, other)) try {
                if (BackupTransaction.list(game).contains(dateAlias))
                    throw new AssertionError("Linked date directory listed");
                try { BackupTransaction.restore(game, dateAlias); throw new AssertionError("Linked backup restored"); }
                catch (IOException expected) { }
            } finally { Files.delete(dateAlias); }

            Path normal = Files.createDirectory(parent.resolve("20250101-000003-v1"));
            put(game.resolve("options.txt"), "gamma:0.1");
            put(normal.resolve("files/options.txt"), "gamma:0.2");
            manifest(normal, 1, Collections.singletonList(row("options.txt", digest("gamma:0.2"), digest("gamma:0.1"))),
                Collections.emptyList());
            BackupTransaction.restore(game, normal);
            if (!read(game.resolve("options.txt")).equals("gamma:0.2")) throw new AssertionError("Format 1 restore broken");

            Path dev7 = Files.createDirectory(parent.resolve("20250101-000006-v1"));
            Path dev7Addition = screenshots.resolve("dev7.png");
            put(dev7Addition, "owned by old development backup");
            Path dev7Anchor = Files.createDirectories(dev7.resolve("added/screenshots")).resolve("dev7.png");
            Files.createLink(dev7Anchor, dev7Addition);
            manifest(dev7, 1, Collections.singletonList(row("screenshots/dev7.png", "-",
                digest("owned by old development backup"))), Collections.singletonList("screenshots/dev7.png"));
            if (!BackupTransaction.inspect(dev7).invalid) throw new AssertionError("Unpublished mixed format accepted");
            try { BackupTransaction.restore(game, dev7); throw new AssertionError("Unpublished mixed format restored"); }
            catch (IOException expected) { }
            if (!Files.isSameFile(dev7Anchor, dev7Addition)
                    || !read(dev7Addition).equals("owned by old development backup")
                    || !Files.isRegularFile(dev7.resolve("manifest.json")))
                throw new AssertionError("Rejected development format changed original data");

            Path legacy = Files.createDirectory(parent.resolve("20250101-000004"));
            put(legacy.resolve("screenshots/legacy.png"), "legacy");
            BackupTransaction.RestoreResult result = BackupTransaction.restoreResult(game.resolve("."), legacy, null);
            if (!read(game.resolve("screenshots/legacy.png")).equals("legacy") || result.undoBackup == null
                    || !Files.isSameFile(game.resolve("screenshots/legacy.png"),
                        result.undoBackup.resolve("added/screenshots/legacy.png")))
                throw new AssertionError("Legacy absent path not restored as an owned addition");

            Path malformed = Files.createDirectory(parent.resolve("20250101-000005-v1"));
            manifest(malformed, 1, Collections.singletonList(row("screenshots/noop.png", "-", "-")),
                Collections.emptyList());
            if (!BackupTransaction.inspect(malformed).invalid) throw new AssertionError("Absent-to-absent record accepted");
            try { BackupTransaction.restore(game, malformed); throw new AssertionError("Invalid record restored"); }
            catch (IOException expected) { }
            nativeNames(game.resolve("native"));
            publication(game.resolve("pre-move"), false);
            publication(game.resolve("uncertain"), true);
            liveDestination(game.resolve("commit-link"), false);
            liveDestination(game.resolve("rollback-link"), true);
            ownedAddStreams(game.resolve("owned-streams"));
            ownedAddCollision(game.resolve("owned-collision"));
            ownedAddCollisionDuringCopy(game.resolve("owned-copy-collision"));
            ownedAddTamperedStage(game.resolve("owned-tamper"));
            ownedAddLinkedParent(game.resolve("owned-link"), false);
            ownedAddLinkedParent(game.resolve("owned-same-root-link"), true);
            restoreOwnershipRetry(game.resolve("restore-retry"));
            replacedOwnedAddition(game.resolve("replaced-owned-failure"), true);
            replacedOwnedAddition(game.resolve("replaced-owned-success"), false);
            retainedOriginalConflicts(game.resolve("retained-conflicts"));
            ordinaryDeleteRollbackRepeated(game.resolve("repeated-rollback"));
            replacedByForeignDuringRollback(game.resolve("foreign-replacement"));
            retainStoreClassification();
            changedRootAlias(game.resolve("root-alias"));
        } finally {
            try (java.util.stream.Stream<Path> paths = Files.walk(game)) {
                for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator) Files.deleteIfExists(path);
            }
        }
    }

    private static void nativeNames(Path game) throws Exception {
        Method valid = method("validNativeName", String.class, boolean.class);
        for (String name : Arrays.asList("screenshots/a?.png", "screenshots/CON.png", "screenshots/trailing.")) {
            if (!(Boolean) valid.invoke(null, name, false) || (Boolean) valid.invoke(null, name, true))
                throw new AssertionError("Portable and native backup name policies were conflated");
            try {
                gtnhclienttweaks.migration.source.DataSource.validateZipPath(name);
                throw new AssertionError("Nonportable ZIP name accepted");
            } catch (IOException expected) { }
        }
        for (String name : Arrays.asList("/screenshots/a.png", "screenshots/../a.png", "screenshots//a.png",
                "screenshots/a" + (char) 92 + "b.png", "screenshots/a:b.png", "mods/a.jar")) {
            if ((Boolean) valid.invoke(null, name, false) || (Boolean) valid.invoke(null, name, true))
                throw new AssertionError("Unsafe local manifest name accepted");
        }

        Files.createDirectories(game);
        boolean windows = java.io.File.separatorChar == (char) 92;
        List<String> names = windows ? Collections.singletonList("screenshots/plain.png")
            : Arrays.asList("screenshots/a?.png", "screenshots/CON.png", "screenshots/trailing.");
        Constructor<BackupTransaction> ctor = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
        ctor.setAccessible(true);
        Method write = method("write", Path.class, byte[].class),
            commit = method("commit", MigrationItem.ProgressListener.class);
        try (BackupTransaction tx = ctor.newInstance(game, "native-names")) {
            for (String name : names) {
                Path file = game.resolve(name);
                put(file, "original");
                write.invoke(tx, file, "changed".getBytes(StandardCharsets.UTF_8));
            }
            commit.invoke(tx, (Object) null);
        }
        List<Path> backups = BackupTransaction.list(game);
        if (backups.size() != 1 || !BackupTransaction.inspect(backups.get(0)).readable)
            throw new AssertionError("Native writer created an unreadable backup");
        BackupTransaction.restore(game, backups.get(0));
        for (String name : names) if (!read(game.resolve(name)).equals("original"))
            throw new AssertionError("Native backup round trip failed");

        // Historical added.tsv used either slash direction as a separator.
        Path legacy = Files.createDirectories(game.resolve("clienttweaks/backups/20250101-000006"));
        put(game.resolve("screenshots/old-one.png"), "added");
        put(game.resolve("screenshots/old-two.png"), "added");
        String hash = digest("added");
        put(legacy.resolve("added.tsv"), hash + "\tscreenshots/old-one.png\n"
            + hash + "\tscreenshots" + (char) 92 + "old-two.png\n");
        BackupTransaction.restore(game, legacy);
        if (Files.exists(game.resolve("screenshots/old-one.png")) || Files.exists(game.resolve("screenshots/old-two.png")))
            throw new AssertionError("Historical journal separators no longer accepted");
        if (windows) System.out.println("Native POSIX names verified by policy only; Windows round trip used an ordinary path.");
    }

    private static void publication(Path game, boolean uncertain) throws Exception {
        Files.createDirectories(game);
        Path file = game.resolve("options.txt");
        put(file, "gamma:0.1");
        Constructor<BackupTransaction> ctor = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
        ctor.setAccessible(true);
        Method write = method("write", Path.class, byte[].class), tree = method("newTree", String.class),
            commit = method("commit", MigrationItem.ProgressListener.class);
        try (BackupTransaction tx = ctor.newInstance(game, "import")) {
            write.invoke(tx, file, "gamma:0.2".getBytes(StandardCharsets.UTF_8));
            Path staging = (Path) tree.invoke(tx, "saves/Test");
            int[] calls = {0};
            MigrationItem.ProgressListener listener = message -> {
                if (++calls[0] != 2) return; // File has been applied, before the tree publication.
                try {
                    if (uncertain) Files.delete(staging);
                    else Files.createDirectories(game.resolve("saves/Test"));
                } catch (IOException failure) { throw new RuntimeException(failure); }
            };
            try { commit.invoke(tx, listener); throw new AssertionError("Expected publication failure"); }
            catch (InvocationTargetException expected) {
                if (!(expected.getCause() instanceof IOException)) throw expected;
            }
            if (!read(file).equals("gamma:0.1")) throw new AssertionError("Original did not roll back");
            List<Path> backups = BackupTransaction.list(game);
            if (uncertain) {
                if (backups.size() != 1 || !Files.exists(backups.get(0).resolve("tree-0.starting"))
                        || !BackupTransaction.interrupted(backups.get(0)))
                    throw new AssertionError("Uncertain tree publication hidden");
            } else if (!backups.isEmpty()) throw new AssertionError("Fully rolled-back operation still listed");
        }
    }
    private static void liveDestination(Path base, boolean rollback) throws Exception {
        Path game = Files.createDirectories(base.resolve("game"));
        Path outside = Files.createDirectories(base.resolve("outside"));
        Path folder = Files.createDirectories(game.resolve("screenshots"));
        Path original = folder.resolve("tile.png");
        Path foreign = outside.resolve("tile.png");
        Path moved = base.resolve("saved-original");
        put(original, "original");
        put(foreign, rollback ? "changed" : "original");
        Path probe = base.resolve("probe");
        if (!linkDirectory(probe, outside)) return;
        Files.delete(probe);
        Constructor<BackupTransaction> ctor = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
        ctor.setAccessible(true);
        Method write = method("write", Path.class, byte[].class),
            commit = method("commit", MigrationItem.ProgressListener.class),
            sameOwner = method("sameOwner", Path.class, Path.class);
        try (BackupTransaction tx = ctor.newInstance(game, "live-boundary")) {
            write.invoke(tx, original, "changed".getBytes(StandardCharsets.UTF_8));
            Path anchor = game.resolve("anchor.png");
            Files.createLink(anchor, foreign);
            int[] calls = {0};
            final boolean[] replaced = {false};
            MigrationItem.ProgressListener listener = message -> {
                if (++calls[0] != (rollback ? 2 : 1)) return;
                try {
                    Files.move(folder, moved);
                    if (!linkDirectory(folder, outside)) throw new IOException("Previously supported junction failed");
                    replaced[0] = true;
                    // Same inode, but an internal junction invalidates ownership.
                    if ((Boolean) sameOwner.invoke(tx, anchor, original))
                        throw new AssertionError("Ownership accepted a target through an internal junction");
                    if (rollback) throw new IllegalStateException("Force rollback after directory replacement");
                } catch (Exception e) { throw new RuntimeException(e); }
            };
            try {
                commit.invoke(tx, listener);
                throw new AssertionError("Expected transaction to reject the substituted destination");
            } catch (InvocationTargetException expected) {
                if (!(expected.getCause() instanceof IOException)) throw expected;
            } finally {
                if (replaced[0]) Files.delete(folder);
            }
            if (!replaced[0] || !read(foreign).equals(rollback ? "changed" : "original")
                    || !read(moved.resolve("tile.png")).equals(rollback ? "changed" : "original"))
                throw new AssertionError("External or original file changed by commit/rollback through the junction");
        }
    }

    private static BackupTransaction transaction(Path game) throws Exception {
        Constructor<BackupTransaction> ctor = BackupTransaction.class.getDeclaredConstructor(Path.class, String.class);
        ctor.setAccessible(true);
        return ctor.newInstance(game, "owned-add-fixture");
    }

    private static void stageNew(BackupTransaction tx, Path file, java.io.InputStream input) throws Exception {
        method("writeNew", Path.class, java.io.InputStream.class).invoke(tx, file, input);
    }

    private static void commit(BackupTransaction tx, MigrationItem.ProgressListener listener) throws Exception {
        method("commit", MigrationItem.ProgressListener.class).invoke(tx, listener);
    }

    private static void expectCommitFailure(BackupTransaction tx, MigrationItem.ProgressListener listener) throws Exception {
        try { commit(tx, listener); throw new AssertionError("Expected owned addition to fail closed"); }
        catch (InvocationTargetException expected) {
            if (!(expected.getCause() instanceof IOException)) throw expected;
        }
    }

    private static void ownedAddStreams(Path game) throws Exception {
        Files.createDirectories(game);
        Path small = game.resolve("screenshots/small.png"), empty = game.resolve("screenshots/empty.png");
        Path large = game.resolve("screenshots/deep/nested/large.png");
        byte[] big = new byte[1024 * 1024 + 17];
        new Random(126).nextBytes(big);
        try (BackupTransaction tx = transaction(game)) {
            stageNew(tx, empty, new java.io.ByteArrayInputStream(new byte[0]));
            stageNew(tx, small, new java.io.ByteArrayInputStream(new byte[]{1, 7, 3}));
            stageNew(tx, large, new java.io.ByteArrayInputStream(big) {
                @Override public synchronized int read(byte[] b, int off, int len) {
                    return super.read(b, off, Math.min(len, 1023));
                }
            });
            Path bad = game.resolve("screenshots/bad.png");
            try {
                stageNew(tx, bad, new java.io.InputStream() {
                    int count;
                    @Override public int read() throws IOException {
                        if (count++ >= 5) throw new IOException("Synthetic stream fault");
                        return 42;
                    }
                });
                throw new AssertionError("Expected a failed source stream");
            } catch (InvocationTargetException expected) {
                if (!(expected.getCause() instanceof IOException)) throw expected;
            }
            commit(tx, null);
            if (Files.exists(bad)) throw new AssertionError("Partial failed copy was used as a new file");
        }
        List<Path> backups = BackupTransaction.list(game);
        if (backups.size() != 1 || Files.size(empty) != 0 || !Arrays.equals(Files.readAllBytes(small), new byte[]{1, 7, 3})
                || !Arrays.equals(Files.readAllBytes(large), big))
            throw new AssertionError("Streaming digest/copy did not preserve empty, short and large input");
        Path backup = backups.get(0);
        if (Files.exists(backup.resolve("added/screenshots/bad.png")))
            throw new AssertionError("A partial failed source copy was published inside a healthy backup");
        for (Path file : Arrays.asList(empty, small, large))
            if (!Files.isSameFile(file, backup.resolve("added").resolve(game.relativize(file))))
                throw new AssertionError("Owned addition did not retain identity");
        BackupTransaction.restore(game, backup);
        if (Files.exists(empty) || Files.exists(small) || Files.exists(large))
            throw new AssertionError("Streaming digest records could not restore");
    }

    private static void ownedAddCollision(Path game) throws Exception {
        Files.createDirectories(game);
        Path a = game.resolve("screenshots/a.png"), b = game.resolve("screenshots/b.png");
        try (BackupTransaction tx = transaction(game)) {
            stageNew(tx, a, new java.io.ByteArrayInputStream(new byte[]{1}));
            stageNew(tx, b, new java.io.ByteArrayInputStream(new byte[]{2}));
            int[] called = {0};
            expectCommitFailure(tx, message -> {
                if (++called[0] == 2) try { Files.write(b, new byte[]{2}, StandardOpenOption.CREATE_NEW); }
                catch (IOException e) { throw new RuntimeException(e); }
            });
            if (Files.exists(a) || !Arrays.equals(Files.readAllBytes(b), new byte[]{2}))
                throw new AssertionError("Collision overwrote/deleted a competing same-byte target or failed rollback");
        }
    }

    private static void ownedAddCollisionDuringCopy(Path game) throws Exception {
        Files.createDirectories(game);
        Path file = game.resolve("screenshots/competing.png");
        Files.createDirectories(file.getParent());
        try (BackupTransaction tx = transaction(game)) {
            stageNew(tx, file, new java.io.InputStream() {
                private boolean sent;
                @Override public int read() throws IOException {
                    if (sent) return -1;
                    sent = true;
                    Files.write(file, new byte[]{8}, StandardOpenOption.CREATE_NEW);
                    return 8;
                }
            });
            expectCommitFailure(tx, null);
            if (!Arrays.equals(Files.readAllBytes(file), new byte[]{8}))
                throw new AssertionError("A competing same-byte file appearing during private staging was overwritten");
        }
    }

    private static void ownedAddTamperedStage(Path game) throws Exception {
        Files.createDirectories(game);
        Path file = game.resolve("screenshots/a.png");
        try (BackupTransaction tx = transaction(game)) {
            stageNew(tx, file, new java.io.ByteArrayInputStream(new byte[]{1}));
            Path staged = (Path) method("stagedAnchor", Path.class).invoke(tx, game.relativize(file));
            if (!Files.isRegularFile(staged) || !staged.toString().replace('\\', '/').endsWith("backup/added/screenshots/a.png"))
                throw new AssertionError("Added file should have a single staging anchor");
            Field published = BackupTransaction.class.getDeclaredField("dir");
            published.setAccessible(true);
            boolean[] changed = {false};
            expectCommitFailure(tx, message -> {
                try {
                    Path anchor = ((Path) published.get(tx)).resolve("added/screenshots/a.png");
                    Files.write(anchor, new byte[]{2}, StandardOpenOption.TRUNCATE_EXISTING);
                    changed[0] = true;
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            if (!changed[0] || Files.exists(file)) throw new AssertionError("Altered published anchor was used");
        }
    }

    private static void ownedAddLinkedParent(Path base, boolean sameRoot) throws Exception {
        Path game = Files.createDirectories(base.resolve("game"));
        Path outside = Files.createDirectories((sameRoot ? game : base).resolve("different"));
        Path folder = game.resolve("screenshots");
        Path probe = base.resolve("probe");
        if (!linkDirectory(probe, outside)) return;
        Files.delete(probe);
        Path file = folder.resolve("new.png");
        try (BackupTransaction tx = transaction(game)) {
            stageNew(tx, file, new java.io.ByteArrayInputStream(new byte[]{1}));
            expectCommitFailure(tx, message -> {
                try {
                    if (!linkDirectory(folder, outside)) throw new IOException("Previously supported junction failed");
                } catch (Exception e) { throw new RuntimeException(e); }
            });
            if (Files.exists(outside.resolve("new.png")))
                throw new AssertionError("Owned addition crossed a redirected parent");
        } finally {
            if (Files.exists(folder, LinkOption.NOFOLLOW_LINKS)) Files.delete(folder);
        }
    }

    private static void restoreOwnershipRetry(Path game) throws Exception {
        Path backups = Files.createDirectories(game.resolve("clienttweaks/backups"));
        Path original = Files.createDirectory(backups.resolve("20250101-000010-v1"));
        Path first = game.resolve("screenshots/first.png"), second = game.resolve("screenshots/second.png");
        Path foreign = game.resolve("screenshots/foreign.png");
        put(first, "one"); put(second, "two"); put(foreign, "one");
        Path ownerDir = Files.createDirectories(original.resolve("added/screenshots"));
        Path firstOwner = ownerDir.resolve("first.png"), secondOwner = ownerDir.resolve("second.png");
        Files.createLink(firstOwner, first); Files.createLink(secondOwner, second);
        put(ownerDir.resolve("foreign.png"), "one"); // same bytes but different inode
        manifest(original, 2, Arrays.asList(row("screenshots/first.png", "-", digest("one")),
            row("screenshots/second.png", "-", digest("two")), row("screenshots/foreign.png", "-", digest("one"))),
            Arrays.asList("screenshots/first.png", "screenshots/second.png", "screenshots/foreign.png"));
        String secondApplying = gtnhclienttweaks.common.L10n.tr("gtnhclienttweaks.migration.backup.applying", 2, 2);
        try {
            BackupTransaction.restore(game, original, message -> {
                if (message.equals(secondApplying)) throw new IllegalStateException("Synthetic restore interruption after first removal");
            });
            throw new AssertionError("Expected interrupted restore to roll back");
        } catch (IOException expected) { }
        if (!Files.isSameFile(first, firstOwner) || !Files.isSameFile(second, secondOwner) || !read(foreign).equals("one"))
            throw new AssertionError("Rollback lost original ownership or touched another same-byte file");
        BackupTransaction.restore(game, original);
        if (Files.exists(first) || Files.exists(second) || !read(foreign).equals("one"))
            throw new AssertionError("Original backup could not be retried after rollback");
    }

    private static void replacedOwnedAddition(Path game, boolean fail) throws Exception {
        Files.createDirectories(game);
        Path owned = game.resolve("screenshots/owned.png"), foreign = game.resolve("screenshots/foreign.png");
        Path second = game.resolve("options.txt");
        put(second, "original");
        Field published = BackupTransaction.class.getDeclaredField("dir");
        published.setAccessible(true);
        Path original;
        try (BackupTransaction a = transaction(game)) {
            stageNew(a, owned, new java.io.ByteArrayInputStream("ours".getBytes(StandardCharsets.UTF_8)));
            stageNew(a, foreign, new java.io.ByteArrayInputStream("same".getBytes(StandardCharsets.UTF_8)));
            commit(a, null);
            original = (Path) published.get(a);
        }
        Path anchor = original.resolve("added/screenshots/owned.png");
        Files.delete(foreign);
        put(foreign, "same");
        if (!Files.isSameFile(anchor, owned) || Files.isSameFile(original.resolve("added/screenshots/foreign.png"), foreign))
            throw new AssertionError("Fixture did not distinguish the owned and independently replaced files");

        try (BackupTransaction b = transaction(game)) {
            Method write = method("write", Path.class, byte[].class);
            write.invoke(b, owned, "changed".getBytes(StandardCharsets.UTF_8));
            write.invoke(b, second, "new".getBytes(StandardCharsets.UTF_8));
            if (fail) {
                int[] calls = {0};
                expectCommitFailure(b, message -> {
                    if (++calls[0] == 2) throw new IllegalStateException("Synthetic failure after ordinary replacement");
                });
                if (calls[0] != 2 || !Files.isRegularFile(((Path) published.get(b)).resolve("rolled-back"))
                        || !read(owned).equals("ours") || !read(second).equals("original"))
                    throw new AssertionError("Fixture did not reach the intended successful byte rollback");
            } else {
                commit(b, null);
                if (!read(owned).equals("changed") || !read(second).equals("new"))
                    throw new AssertionError("Ordinary replacement did not commit");
            }
        }

        boolean sameInode = Files.isSameFile(owned, anchor);
        BackupTransaction.restore(game, original);
        if (!read(foreign).equals("same")) throw new AssertionError("Restore touched an unrelated same-byte file");
        if (fail && (!sameInode || Files.exists(owned)))
            throw new AssertionError("Ordinary rollback lost the earlier owned addition: sameInode=" + sameInode
                + ", remainedAfterRestore=" + Files.exists(owned));
        if (!fail && (sameInode || !read(owned).equals("changed")))
            throw new AssertionError("Restore removed a successfully replaced file");
    }

    private static void ordinaryDeleteRollbackRepeated(Path game) throws Exception {
        Files.createDirectories(game);
        Path owned = game.resolve("screenshots/owned.png"), second = game.resolve("options.txt");
        put(second, "original");
        Field published = BackupTransaction.class.getDeclaredField("dir");
        published.setAccessible(true);
        Path original;
        try (BackupTransaction a = transaction(game)) {
            stageNew(a, owned, new java.io.ByteArrayInputStream("ours".getBytes(StandardCharsets.UTF_8)));
            commit(a, null);
            original = (Path) published.get(a);
        }
        Path anchor = original.resolve("added/screenshots/owned.png");
        for (boolean deleting : new boolean[]{true, false, true}) {
            try (BackupTransaction b = transaction(game)) {
                Method write = method("write", Path.class, byte[].class);
                if (deleting) method("remove", Path.class).invoke(b, owned);
                else write.invoke(b, owned, "new".getBytes(StandardCharsets.UTF_8));
                write.invoke(b, second, "second".getBytes(StandardCharsets.UTF_8));
                int[] calls = {0};
                expectCommitFailure(b, message -> {
                    if (++calls[0] == 2) throw new IllegalStateException("Synthetic later failure");
                });
                Path backup = (Path) published.get(b), copy = backup.resolve("files/screenshots/owned.png");
                if (calls[0] != 2 || !Files.isRegularFile(backup.resolve("rolled-back"))
                        || !Files.isSameFile(anchor, owned) || !read(second).equals("original")
                        || Files.isSameFile(copy, anchor) || !read(copy).equals("ours"))
                    throw new AssertionError("Repeated rollback lost inode or aliased persistent backup");
            }
        }
        BackupTransaction.restore(game, original);
        if (Files.exists(owned)) throw new AssertionError("Original owned addition could not be restored");
        put(owned, "ours");
        BackupTransaction.restore(game, original);
        if (!read(owned).equals("ours") || Files.isSameFile(anchor, owned))
            throw new AssertionError("Repeated restore removed independent later file");
    }

    private static void replacedByForeignDuringRollback(Path game) throws Exception {
        Files.createDirectories(game);
        Path owned = game.resolve("screenshots/owned.png"), second = game.resolve("options.txt");
        put(second, "original");
        Field published = BackupTransaction.class.getDeclaredField("dir");
        published.setAccessible(true);
        Path original;
        try (BackupTransaction a = transaction(game)) {
            stageNew(a, owned, new java.io.ByteArrayInputStream("ours".getBytes(StandardCharsets.UTF_8)));
            commit(a, null);
            original = (Path) published.get(a);
        }
        Path anchor = original.resolve("added/screenshots/owned.png");
        Path external = game.resolve("external.png"), proof = game.resolve("external-proof.png");
        put(external, "new");
        Files.createLink(proof, external);
        try (BackupTransaction b = transaction(game)) {
            Method write = method("write", Path.class, byte[].class);
            write.invoke(b, owned, "new".getBytes(StandardCharsets.UTF_8));
            write.invoke(b, second, "changed".getBytes(StandardCharsets.UTF_8));
            int[] calls = {0};
            expectCommitFailure(b, message -> {
                if (++calls[0] != 2) return;
                try {
                    Files.move(external, owned, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException e) { throw new RuntimeException(e); }
                throw new IllegalStateException("Synthetic failure after independent replacement");
            });
            Path backup = (Path) published.get(b);
            if (calls[0] != 2 || Files.exists(backup.resolve("rolled-back")) || Files.exists(backup.resolve("complete"))
                    || !read(backup.resolve("files/screenshots/owned.png")).equals("ours")
                    || !Files.isSameFile(owned, proof) || Files.isSameFile(owned, anchor)
                    || !read(second).equals("original"))
                throw new AssertionError("Rollback overwrote data from an independent same-byte replacement");
        }
        BackupTransaction.restore(game, original);
        if (!Files.isSameFile(owned, proof))
            throw new AssertionError("An older backup claimed an independent file");
    }

    private static void retainedOriginalConflicts(Path base) throws Exception {
        Field work = BackupTransaction.class.getDeclaredField("work"), dir = BackupTransaction.class.getDeclaredField("dir");
        work.setAccessible(true); dir.setAccessible(true);
        for (String mode : Arrays.asList("missing", "replaced", "bytes", "target")) {
            Path game = Files.createDirectories(base.resolve(mode));
            Path first = game.resolve("screenshots/original.png"), second = game.resolve("options.txt");
            put(first, "ours"); put(second, "original");
            try (BackupTransaction tx = transaction(game)) {
                Method write = method("write", Path.class, byte[].class);
                write.invoke(tx, first, "changed".getBytes(StandardCharsets.UTF_8));
                write.invoke(tx, second, "new".getBytes(StandardCharsets.UTF_8));
                int[] calls = {0};
                boolean[] injected = {false};
                expectCommitFailure(tx, message -> {
                    if (++calls[0] != 2) return;
                    try {
                        Path retained = ((Path) work.get(tx)).resolve("retained-originals/screenshots/original.png");
                        if (!Files.isRegularFile(retained)) throw new AssertionError("Fixture requires the actual retained inode");
                        if (mode.equals("missing")) Files.delete(retained);
                        else if (mode.equals("replaced")) {
                            java.nio.file.attribute.FileTime prior = Files.getLastModifiedTime(retained);
                            Files.delete(retained);
                            put(retained, "ours");
                            Files.setLastModifiedTime(retained, java.nio.file.attribute.FileTime.fromMillis(prior.toMillis() + 2000));
                        } else if (mode.equals("bytes")) Files.write(retained, new byte[]{9}, StandardOpenOption.TRUNCATE_EXISTING);
                        else put(first, "external");
                        injected[0] = true;
                        throw new IllegalStateException("Synthetic failure and retained original conflict");
                    } catch (IOException | IllegalAccessException e) { throw new RuntimeException(e); }
                });
                Path recovery = (Path) dir.get(tx);
                if (!injected[0] || Files.exists(recovery.resolve("rolled-back")) || Files.exists(recovery.resolve("complete"))
                        || !read(recovery.resolve("files/screenshots/original.png")).equals("ours")
                        || !read(first).equals(mode.equals("target") ? "external" : "changed")
                        || !read(second).equals("original"))
                    throw new AssertionError("Conflict was not preserved with independent recovery bytes: " + mode);
            }
        }
    }

    private static void retainStoreClassification() throws Exception {
        Method known = method("knownNoHardLinks", String.class);
        for (String kind : Arrays.asList("FAT", "fat32", "exFAT"))
            if (!Boolean.TRUE.equals(known.invoke(null, kind))) throw new AssertionError("Known non-link filesystem: " + kind);
        for (String kind : Arrays.asList("NTFS", "ext4", "unknown", "FAT32-like"))
            if (!Boolean.FALSE.equals(known.invoke(null, kind))) throw new AssertionError("Unknown link support: " + kind);
    }

    private static void changedRootAlias(Path base) throws Exception {
        if (!gtnhclienttweaks.migration.source.DataSource.nativeWindows(base, base)) return;
        Path original = Files.createDirectories(base.resolve("original")), foreign = Files.createDirectories(base.resolve("foreign"));
        put(original.resolve("readme.txt"), "original");
        put(foreign.resolve("readme.txt"), "foreign");
        Path alias = base.resolve("chosen");
        if (!linkDirectory(alias, original)) return;
        Path stageInOriginal = null, stageInForeign = null;
        try (gtnhclienttweaks.migration.source.DataSource source =
                new gtnhclienttweaks.migration.source.DataSource.DirDataSource(alias, "Fixture", "Fixture");
             BackupTransaction tx = transaction(alias)) {
            if (!new String(source.readFile("readme.txt"), StandardCharsets.UTF_8).equals("original"))
                throw new AssertionError("Explicit root alias not accepted initially");
            stageNew(tx, alias.resolve("screenshots/add.png"), new java.io.ByteArrayInputStream(new byte[]{1}));
            Field work = BackupTransaction.class.getDeclaredField("work");
            work.setAccessible(true);
            Path relative = alias.relativize((Path) work.get(tx));
            stageInOriginal = original.resolve(relative);
            stageInForeign = foreign.resolve(relative);
            Files.createDirectories(stageInForeign);
            put(stageInForeign.resolve(".clienttweaks-staging-v1"), "unrelated");
            put(stageInForeign.resolve("keep.txt"), "foreign evidence");
            Files.delete(alias);
            if (!linkDirectory(alias, foreign)) throw new AssertionError("Could not retarget fixture alias");
            try { source.readFile("readme.txt"); throw new AssertionError("Retargeted selected source was read"); }
            catch (IOException expected) {}
            expectCommitFailure(tx, null);
            if (Files.exists(foreign.resolve("screenshots/add.png")))
                throw new AssertionError("Retargeted transaction published to the wrong game");
        } finally {
            Files.deleteIfExists(alias);
        }
        if (stageInOriginal == null || stageInForeign == null || !Files.isDirectory(stageInOriginal)
                || !read(stageInForeign.resolve("keep.txt")).equals("foreign evidence"))
            throw new AssertionError("Closing a retargeted transaction removed unrelated staging data");
    }

    private static Method method(String name, Class<?>... args) throws Exception {
        Method result = BackupTransaction.class.getDeclaredMethod(name, args);
        result.setAccessible(true);
        return result;
    }
    private static List<String> row(String path, String before, String after) { return Arrays.asList(path, before, after); }
    private static void manifest(Path backup, int version, List<List<String>> rows, List<String> owned) throws Exception {
        Map<String,Object> meta = new LinkedHashMap<>();
        meta.put("formatVersion", version);
        meta.put("changes", rows);
        if (!owned.isEmpty()) meta.put("ownedAdds", owned);
        String raw = MiniJson.toJson(meta, false);
        put(backup.resolve("manifest.json"), raw);
        put(backup.resolve("manifest.sha256"), digest(raw));
        put(backup.resolve("complete"), "");
    }
    private static String digest(String value) throws Exception {
        return Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
    private static String read(Path file) throws IOException { return new String(Files.readAllBytes(file), StandardCharsets.UTF_8); }
    private static void put(Path file, String value) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, value.getBytes(StandardCharsets.UTF_8));
    }
    private static boolean linkDirectory(Path link, Path destination) throws Exception {
        return LinkFixtures.create(link, destination);
    }
}
