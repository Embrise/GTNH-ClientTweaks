package gtnhclienttweaks.update;

import gtnhclienttweaks.common.BuildVersion;
import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.common.VersionRules;
import gtnhclienttweaks.common.VersionRules.Parsed;
import gtnhclienttweaks.codec.MiniJson;
import gtnhclienttweaks.common.Sha256;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import gtnhclienttweaks.common.PropertyFiles;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import static gtnhclienttweaks.update.UpdateManager.SIDECAR_NAME;

/** Files and update records for a single running installation. */
final class UpdateInstallation {
    final Path activeModsDir, activeRunningJar, correctedName;
    final String currentVersion, runningSha;
    private final boolean tracked;

    UpdateInstallation(Path modsDir, Path runningJar, String curVer) {
        activeModsDir = modsDir != null ? modsDir.toAbsolutePath().normalize() : null;
        activeRunningJar = runningJar != null ? runningJar.toAbsolutePath().normalize() : null;
        currentVersion = curVer != null ? curVer : BuildVersion.VALUE;
        Parsed running = VersionRules.parse(currentVersion);
        tracked = running != null && running.isTrackedRelease() && activeModsDir != null && Files.isDirectory(activeModsDir);
        runningSha = tracked ? identifyJar() : null;
        Path target = runningSha == null ? null : activeModsDir.resolve(running.jarFileName());
        correctedName = target != null && !target.equals(activeRunningJar) && UpdateApplier.standardNames(activeRunningJar, target)
            ? target : null;
    }

    private String identifyJar() {
        if (activeRunningJar == null || !activeModsDir.equals(activeRunningJar.getParent())
                || !Files.isRegularFile(activeRunningJar, LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            String digest = Sha256.computeSha256(activeRunningJar);
            return UpdateFiles.verifyJar(activeRunningJar, currentVersion, digest) ? digest : null;
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
    }

    boolean canReplace() { return runningSha != null; }

    private boolean replacementVerified(Path mods, Path jar) {
        return canReplace() && activeRunningJar.equals(jar) && activeModsDir.equals(mods)
            && UpdateFiles.verifyJar(jar, currentVersion, runningSha);
    }

    static final class StagedUpdate {
        final Path file;
        final String version, sha, release;

        StagedUpdate(Path file, String version, String sha, String release) {
            this.file = file;
            this.version = version;
            this.sha = sha.toLowerCase(Locale.ROOT);
            this.release = release == null || release.isEmpty() ? UpdateManifest.FALLBACK_RELEASE_URL : release;
        }
    }

    /** Only a standard name, matching version and digest can establish pending-file ownership. */
    private static final class PendingRecord {
        final byte[] bytes;
        final Properties props;
        final Path file;
        final String version, sha;

        private PendingRecord(byte[] bytes, Properties props, Path file, String version, String sha) {
            this.bytes = bytes;
            this.props = props;
            this.file = file;
            this.version = version;
            this.sha = sha;
        }

        static PendingRecord read(Path sidecar) throws IOException {
            return read(sidecar, sidecar);
        }

        static PendingRecord read(Path sidecar, Path input) throws IOException {
            byte[] bytes = UpdateApplier.recordBytes(input, 2 * 1024 * 1024);
            if (bytes == null) throw new IOException("Invalid update recovery record");
            Properties p = new Properties();
            try (Reader r = new java.io.StringReader(new String(bytes, StandardCharsets.UTF_8))) {
                p.load(r);
            }
            String version = p.getProperty("version", "").trim();
            String name = p.getProperty("fileName", "").trim();
            String sha = p.getProperty("sha256", "").trim();
            if (!VersionRules.matchesReleaseJarName(version, name) || !Sha256.isValidSha256(sha))
                throw new IOException("Invalid update recovery identity");
            return new PendingRecord(bytes, p, sidecar.resolveSibling(name + ".pending"), version, sha);
        }

        boolean owned() { return UpdateFiles.verifyJar(file, version, sha); }

        boolean unchanged(Path sidecar) throws IOException {
            return java.util.Arrays.equals(bytes, read(sidecar).bytes);
        }
    }

    private static void clearOwnedRecord(Path sidecar, PendingRecord record, Path proof,
                                         Path attemptProof, byte[] attemptBytes) {
        if (UpdateApplier.retireRecord(sidecar, proof, record.bytes))
            UpdateApplier.clearMatchingAttempt(sidecar, record.file, record.sha, attemptProof, attemptBytes);
    }

    StagedUpdate recover(Map<String, String> installedMods) throws IOException {
        // Internal builds must leave all release files and records untouched.
        if (!tracked) return null;
        Path sidecar = activeModsDir.resolve(SIDECAR_NAME);
        if (Files.notExists(sidecar, LinkOption.NOFOLLOW_LINKS)) return null;

        Path sideProof = UpdateApplier.captureRecord(sidecar);
        Path attemptProof = UpdateApplier.captureRecord(UpdateApplier.failurePath(sidecar));
        try {
            return recoverPendingRecord(sidecar, sideProof, attemptProof, installedMods);
        } finally {
            UpdateApplier.releaseRecord(sideProof);
            UpdateApplier.releaseRecord(attemptProof);
        }
    }

    private StagedUpdate recoverPendingRecord(Path sidecar, Path sideProof, Path attemptProof,
            Map<String, String> installedMods) throws IOException {
        PendingRecord record;
        byte[] attemptBytes = null;
        try { attemptBytes = UpdateApplier.recordBytes(attemptProof, 4096); } catch (IOException ignored) {}
        try { record = PendingRecord.read(sidecar, sideProof == null ? sidecar : sideProof); }
        catch (IOException | RuntimeException invalid) { record = null; }
        if (record == null || !VersionRules.extractTrack(record.version).equals(VersionRules.extractTrack(currentVersion))) {
            throw unverified();
        }
        String pVer = record.version;
        String pFile = record.props.getProperty("fileName").trim();
        String pSha = record.sha;
        String pUrl = record.props.getProperty("releaseUrl", UpdateManifest.FALLBACK_RELEASE_URL).trim();
        Path pending = record.file;

        // A record without its payload cannot authorize an installation or be blocked by an obsolete attempt.
        if (Files.notExists(pending, LinkOption.NOFOLLOW_LINKS)) {
            clearOwnedRecord(sidecar, record, sideProof, attemptProof, attemptBytes);
            return null;
        }
        if (!record.owned()) {
            throw unverified();
        }
        if (!VersionRules.isNewerOnSameTrack(pVer, currentVersion)) {
            Path proof = UpdateApplier.captureRecord(pending);
            try {
                if (proof != null && sideProof != null && Files.isSameFile(sidecar, sideProof)
                        && record.unchanged(sidecar) && UpdateFiles.verifyJar(proof, record.version, record.sha))
                    UpdateApplier.retireVerifiedFile(pending, proof, record.sha);
            } catch (IOException | RuntimeException ignored) {
            } finally { UpdateApplier.releaseRecord(proof); }
            if (Files.notExists(pending, LinkOption.NOFOLLOW_LINKS)) clearOwnedRecord(sidecar, record, sideProof, attemptProof, attemptBytes);
            return null;
        }
        if (!canReplace()) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));

        String conflict;
        try {
            String declaration = record.props.getProperty("requiredMods");
            if (declaration == null) throw new IOException("Missing compatibility declaration");
            Map<String, String[]> required = UpdateManifest.parseRequiredMods(MiniJson.parseMetadata(declaration));
            UpdateManifest recovered = new UpdateManifest(pVer, pUrl, "", pFile, pSha, 0, "", "", required);
            conflict = recovered.checkCompatibility(installedMods);
            if (sideProof != null && (!Files.isSameFile(sidecar, sideProof) || !record.unchanged(sidecar)))
                throw unverified();
        } catch (IOException | RuntimeException invalid) {
            throw unverified();
        }
        if (conflict != null) throw new IOException(conflict);
        if (UpdateApplier.previousFailure(sidecar, activeRunningJar, runningSha, pending, pSha))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyFailed"));
        return new StagedUpdate(pending, pVer, pSha, pUrl);
    }

    private static IOException unverified() {
        return new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
    }

    StagedUpdate download(UpdateManifest m, Path modsDir, Path runningJar, UpdateHttp.Progress progress) throws IOException {
        if (VersionRules.isDevelopment(currentVersion))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.internalReadOnly"));
        if (m == null) throw new IllegalArgumentException(L10n.tr("gtnhclienttweaks.update.mgr.noManifestDownload"));
        Parsed release = VersionRules.parse(m.version), running = VersionRules.parse(currentVersion);
        if (!VersionRules.sameTrack(release, running) || !release.isTrackedRelease()
                || release.compareProductVersion(running) <= 0)
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));
        if (modsDir == null) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.noModsDir"));
        if (!release.jarFileName().equals(m.fileName))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidFileName", m.fileName));
        if (!Sha256.isValidSha256(m.sha256)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidSha"));
        if (!UpdateFiles.isHttpUrl(m.downloadUrl)) throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.invalidUrl"));

        modsDir = modsDir.toAbsolutePath().normalize();
        runningJar = runningJar == null ? null : runningJar.toAbsolutePath().normalize();
        if (!replacementVerified(modsDir, runningJar))
            throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));
        Path downloadDir = null, tmp = null;
        boolean ownsTmp = false;
        Path sidecar = modsDir.resolve(SIDECAR_NAME);
        Path pending = modsDir.resolve(m.fileName + ".pending");
        Path attempt = UpdateApplier.failurePath(sidecar);
        Path attemptProof = UpdateApplier.captureRecord(attempt);
        Path oldProof = UpdateApplier.captureRecord(sidecar), oldPendingProof = null;
        byte[] previousAttempt = null;
        boolean staging = false;
        try {
            previousAttempt = UpdateApplier.recordBytes(attemptProof, 4096);
        } catch (IOException ignored) {}
        try {
            byte[] oldBytes = UpdateApplier.recordBytes(oldProof, 2 * 1024 * 1024);
            if (oldBytes == null && !Files.notExists(sidecar, LinkOption.NOFOLLOW_LINKS))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
            PendingRecord old = null;
            try { if (oldProof != null) old = PendingRecord.read(sidecar, oldProof); }
            catch (IOException | RuntimeException invalid) {}
            if (old != null && !old.file.equals(pending)) oldPendingProof = UpdateApplier.captureRecord(old.file);
            downloadDir = Files.createTempDirectory(modsDir, "gtnh-update-download-");
            tmp = downloadDir.resolve("payload.tmp");
            try (OutputStream output = Files.newOutputStream(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                ownsTmp = true;
                UpdateHttp.download(m, output, progress);
            }
            if (!UpdateFiles.verifyJar(tmp, m.version, m.sha256))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));

            staging = true;
            stageDownload(m, modsDir, runningJar, tmp, pending, sidecar, old, oldProof, oldBytes, oldPendingProof);
            UpdateApplier.retireRecord(attempt, attemptProof, previousAttempt);
        } finally {
            UpdateApplier.releaseRecord(attemptProof);
            if (!staging) {
                UpdateApplier.releaseRecord(oldProof);
                UpdateApplier.releaseRecord(oldPendingProof);
            }
            // Never clean the legacy shared name or a file whose exclusive creation failed.
            try {
                if (ownsTmp) Files.deleteIfExists(tmp);
                if (downloadDir != null) Files.deleteIfExists(downloadDir);
            } catch (IOException | SecurityException ignored) {}
        }
        return new StagedUpdate(pending, m.version, m.sha256, m.releaseUrl);
    }

    /** Publish recovery state without replacing an intervening independent record. */
    private void stageDownload(UpdateManifest m, Path modsDir, Path runningJar, Path tmp,
                                      Path pending, Path sidecar, PendingRecord old, Path oldProof,
                                      byte[] oldBytes, Path oldPendingProof) throws IOException {
        Path publishedProof = null;
        boolean retired = false, published = false, completed = false;
        byte[] publishedBytes = null;
        try {
            if (oldBytes == null && !Files.notExists(sidecar, LinkOption.NOFOLLOW_LINKS))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
            boolean reuse = Files.isRegularFile(pending, LinkOption.NOFOLLOW_LINKS)
                && UpdateFiles.verifyJar(pending, m.version, m.sha256);
            if (!reuse && !Files.notExists(pending, LinkOption.NOFOLLOW_LINKS))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));
            if (!replacementVerified(modsDir, runningJar))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.applyUnavailable"));
            Properties sidecarProps = new Properties();
            sidecarProps.setProperty("requiredMods", m.requiredModsJson());
            sidecarProps.setProperty("version", m.version);
            sidecarProps.setProperty("fileName", m.fileName);
            sidecarProps.setProperty("sha256", m.sha256.toLowerCase(Locale.ROOT));
            sidecarProps.setProperty("releaseUrl", m.releaseUrl != null ? m.releaseUrl : UpdateManifest.FALLBACK_RELEASE_URL);
            publishedProof = Files.createTempDirectory(modsDir, "gtnh-update-state-").resolve("proof");
            PropertyFiles.store(publishedProof, sidecarProps, "GTNH-ClientTweaks pending update");
            publishedBytes = UpdateApplier.recordBytes(publishedProof, 2 * 1024 * 1024);
            if (oldBytes != null) {
                if (!UpdateApplier.retireRecord(sidecar, oldProof, oldBytes))
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
                retired = true;
            }
            Files.createLink(sidecar, publishedProof);
            published = true;
            PendingRecord next = PendingRecord.read(sidecar, publishedProof);
            if (!next.file.equals(pending) || !next.sha.equalsIgnoreCase(m.sha256))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.pendingUnverified"));
            if (!reuse) {
                try { Files.createLink(pending, tmp); }
                catch (IOException | SecurityException | UnsupportedOperationException unavailable) {
                    throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.stageUnavailable"), unavailable);
                }
            }
            if (!next.owned() || !Files.isSameFile(sidecar, publishedProof) || !next.unchanged(sidecar))
                throw new IOException(L10n.tr("gtnhclienttweaks.update.mgr.verifyFailed"));
            if (old != null && oldPendingProof != null && UpdateFiles.verifyJar(oldPendingProof, old.version, old.sha))
                UpdateApplier.retireVerifiedFile(old.file, oldPendingProof, old.sha);
            completed = true;
        } finally {
            if (!completed) {
                if (published) UpdateApplier.retireRecord(sidecar, publishedProof, publishedBytes);
                if (retired) {
                    try {
                        Files.createLink(sidecar, oldProof);
                        retired = false;
                    } catch (IOException | RuntimeException preserve) {
                        // Another record owns the public name; keep the old proof.
                    }
                }
            }
            if (completed || !retired) UpdateApplier.releaseRecord(oldProof);
            UpdateApplier.releaseRecord(oldPendingProof);
            UpdateApplier.releaseRecord(publishedProof);
        }
    }

    boolean launch(StagedUpdate update, boolean restart) throws IOException {
        Parsed pending = VersionRules.parse(update.version);
        Path oldJar = activeRunningJar;
        long pid = ApplierLauncher.currentPid();
        if (pending == null || !pending.isTrackedRelease() || pid <= 0L || !ApplierLauncher.hasProcessHandle()
                || !UpdateFiles.verifyJar(update.file, update.version, update.sha)
                || !replacementVerified(activeModsDir, oldJar)) return false;
        UpdateApplier.recordAttempt(activeModsDir.resolve(SIDECAR_NAME), oldJar, runningSha, update.file, update.sha);
        ApplierLauncher.launch(pid, oldJar, runningSha, currentVersion, update.file, update.sha,
            activeModsDir.resolve(pending.jarFileName()), restart);
        return true;
    }

}
