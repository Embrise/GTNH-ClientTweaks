package gtnhclienttweaks.update;

import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.WindowsVolume;
import gtnhclienttweaks.common.Sha256;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.FileStore;
import java.nio.file.FileSystems;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * Zero-dependency standalone helper extracted to a temp directory so it can wait for the
 * Minecraft JVM to exit and safely swap the mod JAR without holding any lock inside mods/.
 */
public final class UpdateApplier {
    static final String ROLLBACK_SUFFIX = ".ct-update-backup";

    private UpdateApplier() {}

    private static boolean standardPendingName(String name) {
        String suffix = PendingRecord.SUFFIX;
        return name.endsWith(suffix)
            && VersionRules.parseReleaseJarName(name.substring(0, name.length() - suffix.length())) != null;
    }

    static final String[] CLASS_RESOURCES = {
        "gtnhclienttweaks/update/UpdateApplier.class",
        "gtnhclienttweaks/update/PendingRecord.class",
        "gtnhclienttweaks/common/Sha256.class",
        "gtnhclienttweaks/common/WindowsVolume.class",
        "gtnhclienttweaks/common/VersionRules.class",
        "gtnhclienttweaks/common/VersionRules$Parsed.class"
    };

    public static void main(String[] args) {
        run(args, 60_000L);
    }

    // The wait budget is independently testable without waiting a minute.
    private static void run(String[] args, long parentWaitMs) {
        if (args == null || args.length < 9) return;
        Path tempDir = Paths.get(args[6]);
        try {
            long pid = parseLongSafe(args[0]);
            if (!args[2].isEmpty()) {
                try {
                    if (args[5].isEmpty()) return;
                    recordAttempt(Paths.get(args[5]), Paths.get(args[1]), args[7], Paths.get(args[2]), args[4]);
                } catch (IOException | RuntimeException invalid) {
                    return;
                }
            }
            if (pid <= 0L || !waitForParentExit(pid, parentWaitMs)) return;
            ProcessBuilder launcher = applyAndPlanRestart(args);
            if (launcher != null) {
                try {
                    launcher.inheritIO().start();
                } catch (IOException | SecurityException ignored) {
                    // Installation succeeded. Leave the new JAR in place for manual launch.
                }
            }
        } finally {
            cleanupTempDir(tempDir);
        }
    }

    // Bounded identity record, independent of the client and untouched JAR/rollback bytes.
    static Path failurePath(Path sidecar) {
        return sidecar.toAbsolutePath().normalize().resolveSibling(sidecar.getFileName() + ".attempt");
    }

    private static String attemptIdentity(Path active, String runningSha, Path pending, String sha) {
        if (active == null || pending == null || runningSha == null || sha == null
            || !runningSha.matches("[0-9a-fA-F]{64}") || !sha.matches("[0-9a-fA-F]{64}")) return null;
        if (!active.toAbsolutePath().normalize().getParent().equals(pending.toAbsolutePath().normalize().getParent()))
            return null;
        String pendingName = pending.getFileName().toString();
        if (!standardPendingName(pendingName))
            return null;
        return runningSha.toLowerCase(Locale.ROOT) + "\n" + pendingName + "\n" + sha.toLowerCase(Locale.ROOT);
    }

    static void recordAttempt(Path sidecar, Path active, String runningSha, Path pending, String sha)
            throws IOException {
        String identity = attemptIdentity(active, runningSha, pending, sha);
        if (identity == null || identity.length() > 1024 || sidecar == null
            || !PendingRecord.SIDECAR_NAME.equals(sidecar.getFileName().toString())
            || !sidecar.toAbsolutePath().normalize().getParent().equals(active.toAbsolutePath().normalize().getParent()))
            throw new IOException("Invalid update attempt identity");
        Path record = failurePath(sidecar);
        // The manager and its extracted helper may record the same attempt.
        // Do not replace a different record; explicit redownload can retire an
        // existing snapshot, but a later competitor has not authorized cleanup.
        if (!Files.notExists(record, LinkOption.NOFOLLOW_LINKS)) {
            if (identity.equals(readAttempt(record))) return;
            throw new IOException("Another update attempt record exists");
        }
        Path directory = Files.createTempDirectory(record.getParent(), "gtnh-attempt-");
        Path staged = directory.resolve("attempt");
        try {
            Files.write(staged, identity.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                java.nio.file.StandardOpenOption.CREATE_NEW);
            try { Files.createLink(record, staged); }
            catch (java.nio.file.FileAlreadyExistsException occupied) {
                if (!identity.equals(readAttempt(record))) throw occupied;
            }
        } finally {
            Files.deleteIfExists(staged);
            Files.deleteIfExists(directory);
        }
    }

    static boolean hasPreviousAttempt(Path sidecar) {
        // An existing attempt, even a different valid one, cannot authorize
        // another automatic exit. Explicit download can retire its captured state.
        try { return !Files.notExists(failurePath(sidecar), LinkOption.NOFOLLOW_LINKS); }
        catch (SecurityException ignored) { return true; }
    }

    static void clearMatchingAttempt(Path sidecar, Path pending, String sha, Path proof, byte[] expected) {
        try {
            String saved = proof == null ? null : readAttempt(proof);
            if (saved != null && saved.endsWith("\n" + pending.getFileName() + "\n" + sha.toLowerCase(Locale.ROOT)))
                retireRecord(failurePath(sidecar), proof, expected);
        } catch (IOException | RuntimeException ignored) {}
    }

    // A private hard link identifies the actual file, including on Windows where
    // BasicFileAttributes.fileKey() may be null. An unavailable identity means
    // retain the recovery record rather than authorizing a path-only deletion.
    static Path captureRecord(Path record) {
        if (record == null) return null;
        Path directory = null, proof = null;
        try {
            Path source = record.toAbsolutePath().normalize();
            if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) return null;
            directory = Files.createTempDirectory(source.getParent(), "gtnh-update-state-");
            proof = directory.resolve("proof");
            Files.createLink(proof, source);
            if (!Files.isRegularFile(proof, LinkOption.NOFOLLOW_LINKS)) {
                releaseRecord(proof);
                return null;
            }
            return proof;
        } catch (IOException | RuntimeException unavailable) {
            if (proof != null) releaseRecord(proof);
            else if (directory != null) try { Files.deleteIfExists(directory); } catch (IOException ignored) {}
            return null;
        }
    }

    static byte[] recordBytes(Path record, int limit) throws IOException {
        if (record == null || !Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)
                || Files.size(record) > limit) return null;
        try (InputStream in = Files.newInputStream(record)) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) >= 0) {
                if (bytes.size() + count > limit) return null;
                bytes.write(buffer, 0, count);
            }
            return bytes.toByteArray();
        }
    }

    static boolean retireRecord(Path record, Path proof, byte[] expected) {
        return expected != null && retireMatching(record, proof, path -> {
            try { return java.util.Arrays.equals(expected, recordBytes(path, expected.length)); }
            catch (IOException unavailable) { return false; }
        });
    }

    static boolean retireVerifiedFile(Path record, Path proof, String sha) {
        return retireMatching(record, proof, path -> {
            try { return matchesSha256(path, sha); }
            catch (IOException unavailable) { return false; }
        });
    }

    private static boolean retireMatching(Path record, Path proof, java.util.function.Predicate<Path> verified) {
        if (proof == null) return false;
        Path retired = proof.resolveSibling("retained-" + record.getFileName());
        boolean moved = false, removed = false;
        try {
            if (!Files.isRegularFile(record, LinkOption.NOFOLLOW_LINKS)
                    || !Files.isSameFile(record, proof) || !verified.test(proof)) return false;
            // Never delete a public path based on a prior lookup. Remove its name
            // into our private workspace, and check the actual file we obtained.
            if (!Files.notExists(retired, LinkOption.NOFOLLOW_LINKS)) return false;
            moveToPrivate(record, retired);
            moved = true;
            if (Files.isRegularFile(retired, LinkOption.NOFOLLOW_LINKS)
                    && Files.isSameFile(retired, proof) && verified.test(retired)) {
                Files.delete(retired);
                removed = true;
                return true;
            }
        } catch (IOException | RuntimeException preserve) {
        } finally {
            // A competing file may have been obtained instead, or the check failed.
            // Restore without replacing any later occupant. Keep the private copy
            // if restoration fails; the original name is not safe to overwrite.
            if (moved && !removed) restoreMoved(record, retired);
        }
        return false;
    }

    static void releaseRecord(Path proof) {
        if (proof == null) return;
        try {
            Files.deleteIfExists(proof);
            // Nonempty means a competing file is retained; never recursively clean.
            Files.deleteIfExists(proof.getParent());
        } catch (IOException | RuntimeException preserve) {}
    }

    private static byte[] installRecord(Path sidecar, Path proof, Path pending, String sha) throws IOException {
        PendingRecord record;
        try {
            record = PendingRecord.parse(sidecar, recordBytes(proof, PendingRecord.MAX_BYTES));
        } catch (IllegalArgumentException invalid) { return null; }
        return record != null && pending.getFileName().toString().equals(record.file.getFileName().toString())
                && sha.equalsIgnoreCase(record.sha) ? record.bytes : null;
    }

    private static String readAttempt(Path record) throws IOException {
        byte[] bytes = recordBytes(record, 4096);
        if (bytes == null) return null;
        String saved = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        String[] fields = saved.split("\n", -1);
        if (fields.length != 3 || !fields[0].matches("[0-9a-f]{64}")
            || !standardPendingName(fields[1]) || !fields[2].matches("[0-9a-f]{64}")) return null;
        return saved;
    }

    private static ProcessBuilder applyAndPlanRestart(String[] args) {
        Path oldJar = Paths.get(args[1]);
        if (args[2].isEmpty()) {
            // The active JAR has already been installed under its original name.
            syncName(oldJar, Paths.get(args[3]), args[7]);
            return null;
        }
        Path pendingJar = Paths.get(args[2]);
        Path newJar = Paths.get(args[3]);
        String expectedSha256 = args[4];
        Path sidecar = args[5].isEmpty() ? null : Paths.get(args[5]);
        String guide = null;
        try {
            byte[] bytes = recordBytes(Paths.get(args[6]).resolve("recovery-guide.txt"), 8192);
            if (bytes != null) guide = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException unavailable) {}
        if (!install(oldJar, pendingJar, newJar, expectedSha256, sidecar, 60_000L, () -> {}, () -> {}, args[7], args[8], guide)) return null;
        return args.length == 10 && readyToRestart(oldJar, newJar, expectedSha256)
            ? prismCommand(oldJar.getParent(), args[9]) : null;
    }

    // The client and the standalone installer must use exactly the same comparison baseline.
    static String updateBase(VersionRules.Parsed running, Path jar) {
        if (running == null || !running.isPublicBuild()) return null;
        if (!running.isSnapshot()) return running.value();
        if (jar == null || !Files.isRegularFile(jar, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return null;
        try (java.util.jar.JarFile file = new java.util.jar.JarFile(jar.toFile(), false)) {
            java.util.jar.Manifest manifest = file.getManifest();
            if (manifest == null) return null;
            java.util.jar.Attributes attributes = manifest.getMainAttributes();
            if (running.track().isEmpty()) {
                VersionRules.Parsed tagged = VersionRules.parseTag(attributes.getValue(VersionRules.SNAPSHOT_TAG_ATTRIBUTE), running.commit());
                if (tagged == null || !running.value().equals(tagged.value())) return null;
                running = tagged;
            }
            VersionRules.Parsed base = VersionRules.parse(attributes.getValue(VersionRules.UPDATE_BASE_ATTRIBUTE));
            return VersionRules.sameTrack(running, base) && base.isTrackedRelease() ? base.value() : null;
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    // A snapshot filename carries no track. The installed bytes must already match the target.
    static boolean standardNames(Path active, Path target) {
        VersionRules.Parsed from = VersionRules.parseInstalledJarName(active.getFileName().toString());
        VersionRules.Parsed to = VersionRules.parseInstalledJarName(target.getFileName().toString());
        return VersionRules.sameTrack(from, to) || from != null && from.track().isEmpty() && to != null && to.isTrackedRelease();
    }

    // A client preflight is only a hint. Recheck in the helper after the game has exited.
    static boolean canSyncName(Path active, Path target) {
        try {
            return supportsNameMove(active, target);
        } catch (IOException | SecurityException | UnsupportedOperationException unavailable) {
            return false;
        }
    }

    private static void syncName(Path active, Path target, String sha) {
        // Windows sharing violations may surface as a generic FileSystemException.
        // Only the helper waits. A later exit can retry if the installed JAR remains locked.
        int retries = java.io.File.separatorChar == '\\' ? 12 : 0;
        while (true) {
            try {
                if (!supportsNameMove(active, target) || !matchesSha256(active, sha)) return;
                // No replace option: the native move rejects an intervening target creator.
                Files.move(active, target);
                return;
            } catch (java.nio.file.AtomicMoveNotSupportedException | java.nio.file.FileAlreadyExistsException
                    | java.nio.file.NoSuchFileException stop) {
                return;
            } catch (java.nio.file.FileSystemException busy) {
                if (retries-- == 0) return;
                try {
                    Thread.sleep(250L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } catch (IOException | SecurityException ignored) {
                return;
            }
        }
    }

    /**
     * Optional filename correction requires a single, native no-replace rename.
     * The verified standard Windows implementation on a same-volume NTFS directory
     * uses MoveFileEx with flags=0 for a plain move; ATOMIC_MOVE instead uses
     * REPLACE_EXISTING. Do not apply the former assumption to other providers.
     */
    private static boolean supportsNameMove(Path active, Path target) throws IOException {
        if (java.io.File.separatorChar != '\\'
                || active == null || target == null || active.equals(target)
                || active.getFileSystem() != FileSystems.getDefault()
                || target.getFileSystem() != FileSystems.getDefault()
                || !"sun.nio.fs.WindowsFileSystemProvider".equals(active.getFileSystem().provider().getClass().getName())
                || !active.isAbsolute() || !active.normalize().equals(active)
                || !target.isAbsolute() || !target.normalize().equals(target)
                || active.getParent() == null || !active.getParent().equals(target.getParent())
                || !standardNames(active, target)
                || !Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return false;
        Path parent = active.getParent();
        String drive = parent.getRoot().toString();
        if (!drive.matches("[A-Za-z]:\\\\")
                || !parent.toRealPath().equals(parent)
                || !Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS)
                || !active.toRealPath().equals(active)) return false;
        FileStore store = Files.getFileStore(parent);
        return "NTFS".equalsIgnoreCase(store.type()) && store.equals(Files.getFileStore(active));
    }

    private static boolean readyToRestart(Path active, Path target, String sha) {
        try {
            Path old = active.toAbsolutePath().normalize(), advertised = target.toAbsolutePath().normalize();
            if (old.equals(advertised)) return matchesSha256(old, sha);
            // A competing standard name remains untouched. A successful byte swap
            // alone cannot authorize restarting a game with two possible load paths.
            return (matchesSha256(old, sha) && Files.notExists(advertised, LinkOption.NOFOLLOW_LINKS))
                || (matchesSha256(advertised, sha) && Files.notExists(old, LinkOption.NOFOLLOW_LINKS));
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    // This standalone helper: recheck the same layout after the game has released its files.
    static ProcessBuilder prismCommand(Path mods, String executable) {
        if (mods == null || executable == null) return null;
        try {
            Path binary = Paths.get(executable);
            if (!binary.isAbsolute() || !Files.isRegularFile(binary) || !Files.isExecutable(binary)) return null;
            String name = binary.getFileName().toString();
            if (!"prismlauncher.exe".equalsIgnoreCase(name) && !"prismlauncher".equalsIgnoreCase(name)) return null;
            if (!mods.isAbsolute() || !mods.endsWith("mods")) return null;
            Path game = mods.getParent();
            if (!game.endsWith(".minecraft") && !game.endsWith("minecraft")) return null;
            Path instance = game.getParent();
            if (instance == null || !Files.isRegularFile(instance.resolve("instance.cfg"))) return null;
            Path instances = instance.getParent();
            if (instances == null || !instances.endsWith("instances")) return null;
            String id = instance.getFileName().toString();
            if (id.startsWith("-") || id.trim().isEmpty() || id.contains("\"")) return null;
            Path root = instances.getParent();
            Path config = root.resolve("prismlauncher.cfg");
            if (!Files.isRegularFile(config) || Files.size(config) > 1024 * 1024) return null;
            for (String line : Files.readAllLines(config, java.nio.charset.StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                if ("InstanceDir".equals(key) && !root.resolve(value).normalize().equals(instances)) return null;
                if ("AdditionalInstanceDirs".equals(key) && !value.isEmpty() && !"[]".equals(value)) return null;
            }
            return new ProcessBuilder(binary.toString(), "--dir", root.toString(), "--launch", id)
                .directory(root.toFile());
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    public static boolean applyNow(
        Path oldJar,
        Path pendingJar,
        Path newJar,
        String expectedSha256,
        Path sidecar,
        long lockWaitMs
    ) {
        return applyNow(oldJar, pendingJar, newJar, expectedSha256, sidecar, lockWaitMs, () -> {});
    }

    static boolean applyNow(Path oldJar, Path pendingJar, Path newJar, String expectedSha256,
                            Path sidecar, long lockWaitMs, Runnable afterBackup) {
        return applyNow(oldJar, pendingJar, newJar, expectedSha256, sidecar, lockWaitMs, afterBackup, () -> {});
    }

    // A deterministic seam for the two native operations, including interrupted recovery.
    static boolean applyNow(Path oldJar, Path pendingJar, Path newJar, String expectedSha256,
                            Path sidecar, long lockWaitMs, Runnable afterBackup, Runnable beforePublish) {
        return install(oldJar, pendingJar, newJar, expectedSha256, sidecar, lockWaitMs, afterBackup, beforePublish, null, null, null);
    }

    private static boolean install(Path oldJar, Path pendingJar, Path newJar, String expectedSha256,
                                   Path sidecar, long lockWaitMs, Runnable afterBackup, Runnable beforePublish,
                                   String runningSha, String backupName, String guide) {
        if (oldJar == null || pendingJar == null || newJar == null || expectedSha256 == null) return false;
        String expected = expectedSha256.trim();
        if (!expected.matches("[0-9a-fA-F]{64}")) return false;
        Path active = oldJar.toAbsolutePath().normalize();
        Path pending = pendingJar.toAbsolutePath().normalize();
        Path advertised = newJar.toAbsolutePath().normalize();
        if (active.getParent() == null || active.equals(pending) || !active.getParent().equals(pending.getParent())
                || !active.getParent().equals(advertised.getParent())
                || !Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(pending, LinkOption.NOFOLLOW_LINKS)
                || !availableName(active, advertised)) return false;
        // The launcher supplies the embedded identity even when the active path differs from the release name.
        if (backupName == null) backupName = active.getFileName().toString();
        VersionRules.Parsed current = VersionRules.parseInstalledJarName(backupName);
        VersionRules.Parsed target = VersionRules.parseReleaseJarName(advertised.getFileName().toString());
        // The definitive track check below uses the original JAR, not an unqualified snapshot filename.
        if (current == null || target == null
                || !pending.getFileName().toString().equals(target.jarFileName() + PendingRecord.SUFFIX)) return false;

        Path transaction = null, oldProof = null, pendingProof = null, incoming = null, held = null, backup = null;
        Path sideProof = null, attemptProof = null, record = null;
        byte[] sideBytes = null, attemptBytes = null;
        String oldSha = null;
        boolean completed = false, canClean = false;
        try {
            // Preserve initial identities and use a private, independently copied incoming
            // file. A later change of either public pathname is not a valid new candidate.
            transaction = Files.createTempDirectory(active.getParent(), "gtnh-update-recovery-");
            oldProof = Files.createLink(transaction.resolve("original.proof"), active);
            pendingProof = Files.createLink(transaction.resolve("pending.proof"), pending);
            oldSha = Sha256.computeSha256(oldProof);
            if (runningSha != null && !oldSha.equalsIgnoreCase(runningSha)) return false;
            if (!VersionRules.isNewerOnSameTrack(target.value(), updateBase(current, oldProof))) return false;
            if (!sameVerified(active, oldProof, oldSha) || !sameVerified(pending, pendingProof, expected)) return false;
            incoming = transaction.resolve("incoming.held");
            Files.copy(pendingProof, incoming);
            if (!matchesSha256(incoming, expected)) return false;
            forceFile(incoming);

            if (sidecar != null && PendingRecord.SIDECAR_NAME.equals(sidecar.getFileName().toString())
                    && active.getParent().equals(sidecar.toAbsolutePath().normalize().getParent())) {
                record = sidecar.toAbsolutePath().normalize();
                sideProof = captureRecord(record);
                attemptProof = captureRecord(failurePath(record));
                try {
                    sideBytes = installRecord(record, sideProof, pending, expected);
                    String expectedAttempt = attemptIdentity(active, oldSha, pending, expected);
                    if (attemptProof != null && expectedAttempt != null && expectedAttempt.equals(readAttempt(attemptProof)))
                        attemptBytes = recordBytes(attemptProof, 4096);
                } catch (IOException | RuntimeException preserve) {}
            }

            backup = active.resolveSibling(backupName + "." + oldSha + ROLLBACK_SUFFIX);
            boolean reuse = !Files.notExists(backup, LinkOption.NOFOLLOW_LINKS);
            if (!reuse) {
                Path staged = transaction.resolve("rollback.copy");
                Files.copy(oldProof, staged);
                if (!matchesSha256(staged, oldSha)) return false;
                forceFile(staged);
                publishRollback(staged, backup);
            }
            if (!validRollback(backup, oldProof, pendingProof, oldSha)) return false;
            if (reuse) {
                // Refresh only the actual verified backup inode, not a later path occupant.
                Path proof = captureRecord(backup);
                try {
                    if (proof != null && sameVerified(backup, proof, oldSha))
                        Files.setLastModifiedTime(proof, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
                } finally { releaseRecord(proof); }
            }
            writeRecovery(transaction, active, advertised, backup, oldSha, expected, guide);
            afterBackup.run();

            held = transaction.resolve("original.held");
            long deadline = System.currentTimeMillis() + Math.max(0L, lockWaitMs);
            // Move only into the owned, non-loadable workspace. Check what was actually
            // obtained after the native move, not merely what was observed beforehand.
            while (true) {
                if (!validRollback(backup, oldProof, pendingProof, oldSha)
                        || !sameVerified(active, oldProof, oldSha)
                        || !sameVerified(pending, pendingProof, expected)
                        || !availableName(active, advertised)) return false;
                try {
                    moveToPrivate(active, held);
                    break;
                } catch (java.nio.file.AtomicMoveNotSupportedException unavailable) {
                    return false;
                } catch (IOException busy) {
                    if (System.currentTimeMillis() >= deadline || !Files.notExists(held, LinkOption.NOFOLLOW_LINKS)) return false;
                    Thread.sleep(250L);
                }
            }
            // Between the two native operations there may briefly be no active JAR.
            // The independently verified backup and recovery instructions already exist.
            beforePublish.run();
            if (!sameVerified(held, oldProof, oldSha)
                    || !validRollback(backup, oldProof, pendingProof, oldSha)
                    || !sameVerified(pending, pendingProof, expected)
                    || !matchesSha256(incoming, expected)
                    || !Files.notExists(active, LinkOption.NOFOLLOW_LINKS)
                    || !availableName(active, advertised)) return false;
            Files.createLink(active, incoming); // Atomic no-replace; never publish public pending bytes.
            if (!sameVerified(active, incoming, expected)
                    || !validRollback(backup, oldProof, pendingProof, oldSha)) return false;
            completed = true;

            // Only the original verified pending inode may be retired. A later file, even
            // with identical bytes, is retained. The incoming file was an independent copy.
            retireVerifiedFile(pending, pendingProof, expected);
            syncName(active, advertised, expected);
            if (record != null) {
                retireRecord(record, sideProof, sideBytes);
                retireRecord(failurePath(record), attemptProof, attemptBytes);
            }
            // Remove recovery workspace only if the installed package and independent
            // rollback are still intact. Otherwise leave both recovery sources available.
            canClean = validRollback(backup, oldProof, pendingProof, oldSha)
                && sameVerified(held, oldProof, oldSha)
                && (sameVerified(active, incoming, expected) || sameVerified(advertised, incoming, expected));
            return canClean;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        } finally {
            releaseRecord(sideProof);
            releaseRecord(attemptProof);
            if (transaction != null) {
                if (!completed) {
                    canClean = recoverFailedInstall(active, held, oldProof, incoming, oldSha, expected, transaction);
                }
                if (canClean) cleanupInstallWorkspace(transaction);
            }
        }
    }

    private static boolean availableName(Path active, Path advertised) {
        return active.equals(advertised) || Files.notExists(advertised, LinkOption.NOFOLLOW_LINKS);
    }

    private static boolean sameVerified(Path path, Path proof, String sha) throws IOException {
        return path != null && proof != null && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
            && Files.isRegularFile(proof, LinkOption.NOFOLLOW_LINKS)
            && Files.isSameFile(path, proof) && matchesSha256(proof, sha);
    }

    private static boolean validRollback(Path backup, Path oldProof, Path pendingProof, String oldSha) throws IOException {
        return matchesSha256(backup, oldSha) && !Files.isSameFile(backup, oldProof)
            && !Files.isSameFile(backup, pendingProof);
    }

    private static void forceFile(Path file) throws IOException {
        try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private static void writeRecovery(Path transaction, Path active, Path advertised, Path backup,
                                      String oldSha, String newSha, String guide) throws IOException {
        Path instructions = transaction.resolve("RECOVERY.txt");
        String text = "GTNH-ClientTweaks interrupted update recovery\n"
            + "Close the game and wait for the update helper to exit. Do not overwrite any file.\n"
            + "If a working ClientTweaks JAR is already present, do not add another.\n"
            + "Original load filename (in the parent mods directory): " + active.getFileName() + "\n"
            + "Intended update filename: " + advertised.getFileName() + "\n"
            + "Verified previous SHA-256: " + oldSha + "\n"
            + "Verified new SHA-256: " + newSha + "\n"
            + "Previous backup (in the parent mods directory): " + backup.getFileName() + "\n"
            + "Only if no active ClientTweaks JAR remains, verify the backup SHA-256,\n"
            + "then COPY it to the original load filename without overwriting. Keep the backup.\n"
            + "If the backup is missing, original.held or original.proof may retain the old file;\n"
            + "verify the previous SHA-256 before using either. If conflicting files exist, stop.\n"
            + "Check the restored SHA-256 and that exactly one ClientTweaks JAR will load.\n"
            + "Windows PowerShell: Get-FileHash -Algorithm SHA256 -LiteralPath <backup file>\n";
        if (guide != null && !guide.trim().isEmpty()) text += "\n" + guide + "\n";
        Files.write(instructions, text.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            java.nio.file.StandardOpenOption.CREATE_NEW);
        forceFile(instructions);
    }

    private static boolean nativeNoReplace(Path source, Path destination, Path privateDirectory) throws IOException {
        return java.io.File.separatorChar == '\\'
            && source.getFileSystem() == FileSystems.getDefault() && destination.getFileSystem() == FileSystems.getDefault()
            && "sun.nio.fs.WindowsFileSystemProvider".equals(source.getFileSystem().provider().getClass().getName())
            && source.getParent().toRealPath().equals(source.getParent())
            && destination.getParent().toRealPath().equals(destination.getParent())
            && source.getRoot().toString().matches("[A-Za-z]:\\\\")
            && "NTFS".equalsIgnoreCase(Files.getFileStore(source.getParent()).type())
            && WindowsVolume.same(privateDirectory, privateDirectory.equals(source.getParent()) ? destination.getParent() : source.getParent());
    }

    private static void moveToPrivate(Path source, Path destination) throws IOException {
        if (!Files.notExists(destination, LinkOption.NOFOLLOW_LINKS))
            throw new java.nio.file.FileAlreadyExistsException(destination.toString());
        if (nativeNoReplace(source, destination, destination.getParent())) Files.move(source, destination);
        else if (java.io.File.separatorChar != '\\' && source.getFileSystem() == FileSystems.getDefault()
                && destination.getFileSystem() == FileSystems.getDefault()) {
            // Atomic move only into an owned private path; never an external load name.
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } else throw new java.nio.file.AtomicMoveNotSupportedException(source.toString(), destination.toString(),
                "Unverified file movement provider");
    }

    // Never replace a public pathname while attempting to restore an acquired file.
    // Non-regular entries are only moved back on the verified native no-replace provider.
    private static boolean restoreMoved(Path original, Path moved) {
        try {
            if (Files.notExists(moved, LinkOption.NOFOLLOW_LINKS)) return false;
            if (!Files.notExists(original, LinkOption.NOFOLLOW_LINKS)) return false;
            if (Files.isRegularFile(moved, LinkOption.NOFOLLOW_LINKS)) {
                Files.createLink(original, moved);
                if (!Files.isSameFile(original, moved)) return false;
                Files.delete(moved);
                return true;
            }
            if (nativeNoReplace(moved, original, moved.getParent())) {
                Files.move(moved, original);
                return true;
            }
        } catch (IOException | RuntimeException preserve) {}
        return false;
    }

    private static boolean recoverFailedInstall(Path active, Path held, Path oldProof, Path incoming,
                                                String oldSha, String expected, Path transaction) {
        try {
            if (held == null || Files.notExists(held, LinkOption.NOFOLLOW_LINKS)) {
                // No acquired active file: there is no commit gap to recover.
                return (oldProof == null || Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS)
                    && Files.isSameFile(active, oldProof))
                    && (incoming == null || Files.notExists(incoming, LinkOption.NOFOLLOW_LINKS)
                        || matchesSha256(incoming, expected));
            }
            boolean originallyOwned = sameVerified(held, oldProof, oldSha);
            // If our linked incoming was published but verification failed, withdraw
            // only the actual same inode, keeping any uncertain bytes in the workspace.
            if (incoming != null && Files.isRegularFile(active, LinkOption.NOFOLLOW_LINKS)
                    && Files.isSameFile(active, incoming)) {
                Path failed = transaction.resolve("failed-incoming.held");
                moveToPrivate(active, failed);
                if (!Files.isRegularFile(failed, LinkOption.NOFOLLOW_LINKS) || !Files.isSameFile(failed, incoming)) {
                    restoreMoved(active, failed);
                    return false;
                }
            }
            // This may restore a foreign file obtained by the move rather than our
            // original. Never replace another occupant even during failure recovery.
            boolean restored = restoreMoved(active, held);
            return restored && originallyOwned && sameVerified(active, oldProof, oldSha)
                && (incoming == null || matchesSha256(incoming, expected))
                && Files.notExists(transaction.resolve("failed-incoming.held"), LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException preserve) {
            return false;
        }
    }

    private static void cleanupInstallWorkspace(Path directory) {
        // Exactly our private names only; a retained competing/recovery file keeps
        // its directory. Do not recursively clean or touch any public load path.
        java.util.List<String> own = java.util.Arrays.asList("original.proof", "pending.proof", "incoming.held",
            "original.held", "rollback.copy", "RECOVERY.txt");
        try {
            try (java.nio.file.DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
                for (Path entry : entries)
                    if (!own.contains(entry.getFileName().toString())) return;
            }
            for (String name : own) Files.deleteIfExists(directory.resolve(name));
            Files.deleteIfExists(directory);
        } catch (IOException | RuntimeException preserve) {}
    }

    private static void publishRollback(Path staged, Path backup) throws IOException {
        // ATOMIC_MOVE without REPLACE_EXISTING can still replace a competing file. Create
        // a link to our independently copied old bytes instead, never overwrite an existing path.
        try {
            Files.createLink(backup, staged);
        } catch (java.nio.file.FileAlreadyExistsException competing) {
            // The caller verifies the actual existing file and digest before any swap.
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            throw new IOException("Cannot safely publish the update rollback", unavailable);
        }
    }

    private static boolean matchesSha256(Path file, String sha) throws IOException {
        return sha != null && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
            && Sha256.computeSha256(file).equalsIgnoreCase(sha.trim());
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (RuntimeException e) {
            return -1L;
        }
    }

    private static boolean waitForParentExit(long pid, long timeoutMs) {
        try {
            Class<?> phClass = Class.forName("java.lang.ProcessHandle");
            Method ofMethod = phClass.getMethod("of", long.class);
            Object opt = ofMethod.invoke(null, pid);
            Class<?> optClass = Class.forName("java.util.Optional");
            boolean present = ((Boolean) optClass.getMethod("isPresent").invoke(opt)).booleanValue();
            if (!present) return true;
            Object handle = optClass.getMethod("get").invoke(opt);
            Method isAlive = phClass.getMethod("isAlive");
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                boolean alive = ((Boolean) isAlive.invoke(handle)).booleanValue();
                if (!alive) return true;
                Thread.sleep(250L);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
        }
        return false;
    }

    static void cleanupTempDir(Path tempDir) {
        if (tempDir == null) return;
        try {
            for (String resource : CLASS_RESOURCES) Files.deleteIfExists(tempDir.resolve(resource));
            Files.deleteIfExists(tempDir.resolve("gtnhclienttweaks/update"));
            Files.deleteIfExists(tempDir.resolve("gtnhclienttweaks/common"));
            Files.deleteIfExists(tempDir.resolve("gtnhclienttweaks"));
            Files.deleteIfExists(tempDir.resolve("recovery-guide.txt"));
            Files.deleteIfExists(tempDir);
        } catch (IOException ignored) {
        }
    }
}
