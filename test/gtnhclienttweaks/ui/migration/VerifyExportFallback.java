package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.migration.transfer.BackupTransaction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiTextField;

/** Form re-entry and backup list safety using only generated test fixtures. */
public final class VerifyExportFallback {
    private static void check(boolean value, String description) {
        if (!value) throw new AssertionError(description);
    }

    public static void run() throws Exception {
        Path temp = Files.createTempDirectory("ct-export-fallback");
        try {
            form(temp);
            backups(temp);
            VerifyReviewFailure.run(temp);
        } finally {
            try (Stream<Path> paths = Files.walk(temp)) {
                Path[] order = paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
                for (Path path : order) Files.deleteIfExists(path);
            }
        }
    }

    private static void form(Path temp) throws Exception {
        ExportForm form = new ExportForm();
        Path original = temp.resolve("initial.zip");
        form.applyPicked(original, null);
        form.exportNote = "migration note";
        form.enterManualFallback();
        FontRenderer fr = new FontRenderer();
        int left = 16, right = 300, top = 58, maxBottom = 135;
        int listTop = form.layoutReview(fr, left, right, top, maxBottom);
        check(listTop <= maxBottom && form.nameField == null && form.pathField != null
            && form.noteField != null, "Manual form must have one editable path and a note");
        check(form.pathField.xPos + form.pathField.width <= right - 8 - ExportForm.PICK_WIDTH
            && form.pathField.yPos + form.pathField.height <= form.noteField.yPos
            && form.noteField.yPos + form.noteField.height <= listTop - 6,
            "Manual path, pick button, note and list must not overlap");
        List<String> errors = new ArrayList<>();
        check(original.equals(form.resolveDestination(errors::add)) && errors.isEmpty(), "Initial fallback path valid");
        // Simulate a later failure and redraw, then edit the same path and note through the form.
        form.enterManualFallback();
        form.layoutReview(fr, left, right, top, maxBottom);
        check(form.pathField.func_146179_b().equals(original.toString()), "Fallback preserves typed path");
        check(form.noteField.func_146179_b().equals("migration note"), "Fallback preserves note");
        Path next = temp.resolve("retry.zip");
        form.pathField.func_146195_b(true);
        form.pathField.func_146180_a(next.toString());
        form.keyTyped((char) 0, 0, false, null, () -> {});
        check(next.equals(form.resolveDestination(errors::add)), "Actual retry uses edited path");
        check(form.destinationDetail().entries.stream().anyMatch(e -> e.isPath && next.toString().equals(e.value)),
            "Destination detail shows actual edited path");
        form.layoutReview(fr, left, right, top, maxBottom);
        check(form.pathField.func_146179_b().equals(next.toString()) && form.nameField == null,
            "Layout after valid edit cannot resurrect second filename editor");
        Files.write(next, new byte[]{1});
        check(next.equals(form.resolveDestination(errors::add)) && form.approvedOverwrite == null
                && gtnhclienttweaks.migration.transfer.ExportDestination.validatePicked(next, null) != null,
            "Typing is syntax-only; the worker still refuses overwrite of an existing manual path");
        form.applyPicked(next, gtnhclienttweaks.migration.transfer.ExportDestination.approvedReplacement(next, next));
        check(next.equals(form.approvedOverwrite) && next.equals(form.resolveDestination(errors::add)),
            "Explicit native exact-path selection may overwrite");
        form.layoutReview(fr, left, right, top, maxBottom);
        check(form.nameField != null && form.pathField == null, "Native mode has only filename editor");
        form.nameField.func_146195_b(true);
        form.nameField.func_146180_a("retry-edited");
        form.keyTyped((char) 0, 0, false, null, () -> {});
        check(form.approvedOverwrite == null && temp.resolve("retry-edited.zip").equals(form.resolveDestination(errors::add)),
            "Filename edit drops old authorization and changes actual destination");
        form.enterManualFallback();
        form.layoutReview(fr, left, right, top, maxBottom);
        form.pathField.func_146195_b(true);
        form.pathField.func_146180_a(temp.resolve("invalid.txt").toString());
        form.keyTyped((char) 0, 0, false, null, () -> {});
        check(!form.canConfirm(false) && form.resolveDestination(errors::add) == null,
            "Invalid extension cannot be confirmed");
        check(form.exportNote.equals("migration note"), "All retries preserve note");
    }

    private static void backups(Path temp) throws Exception {
        Path valid = Files.createDirectory(temp.resolve("20261225-010000-v1"));
        String digest = Base64.getEncoder().encodeToString(new byte[32]);
        String json = "{\"formatVersion\":1,\"changes\":[[\"options.txt\",\"-\",\"" + digest + "\"]]}";
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        Files.write(valid.resolve("manifest.json"), bytes);
        Files.write(valid.resolve("manifest.sha256"),
            Base64.getEncoder().encode(MessageDigest.getInstance("SHA-256").digest(bytes)));
        BackupTransaction.BackupInfo info = BackupTransaction.inspect(valid);
        check(info.readable && !info.invalid && info.interrupted && info.addedCount == 1,
            "Valid interrupted modern backup remains identifiable and recoverable");
        check(PageCards.backupRow(valid, info, () -> {}).click != null, "Interrupted backup keeps restore action");
        Files.write(valid.resolve("complete"), new byte[0]);
        check(!BackupTransaction.inspect(valid).interrupted, "Complete valid backup remains normal");
        Files.write(valid.resolve("manifest.json"), new byte[]{1});
        info = BackupTransaction.inspect(valid);
        check(info.invalid && !info.readable, "Proven checksum mismatch is not normal backup");
        check(PageCards.backupRow(valid, info, () -> {}).click == null, "Invalid backup has no restore action");
        // Recompute the hash so this exercises structural/path validation, not merely checksum rejection.
        Path malformed = Files.createDirectory(temp.resolve("20261225-010003-v1"));
        for (String path : new String[]{"resourcepacks/../options.txt", "resourcepacks//a.zip",
                "resourcepacks/./a.zip", "/resourcepacks/a.zip", "C:" + "/" + "resourcepacks/a.zip", "resourcepacks/a.zip/"}) {
            writeManifest(malformed, "{\"formatVersion\":1,\"changes\":[[\"" + path + "\",\"-\",\"" + digest + "\"]]}");
            check(BackupTransaction.inspect(malformed).invalid, "Noncanonical manifest path is invalid: " + path);
        }
        String upper = "resourcepacks/A.zip", lower = "resourcepacks/a.zip";
        writeManifest(malformed, "{\"formatVersion\":1,\"changes\":[[\"" + upper + "\",\"-\",\"" + digest
            + "\"],[\"" + lower + "\",\"-\",\"" + digest + "\"]]}");
        check(BackupTransaction.inspect(malformed).invalid == Paths.get(upper).equals(Paths.get(lower)),
            "Manifest duplicate identity follows the native Path equality, as actual restore does");
        writeManifest(malformed, "{\"formatVersion\":1,\"changes\":[],\"worldTrees\":[\"saves/ImportedWorld\"]}");
        info = BackupTransaction.inspect(malformed);
        check(info.readable && info.interrupted && !info.invalid && info.totalFiles() == 0,
            "Valid worldTrees-only interrupted backup remains a real recovery entry");
        Path missing = Files.createDirectory(temp.resolve("20261225-010001-v1"));
        info = BackupTransaction.inspect(missing);
        check(info.invalid && !info.readable && info.interrupted, "Missing modern manifest is invalid, not valid recovery");
        Path legacy = Files.createDirectory(temp.resolve("20261225-010002"));
        Files.write(legacy.resolve("options.txt"), new byte[]{1});
        info = BackupTransaction.inspect(legacy);
        check(info.legacy && info.readable && !info.invalid && PageCards.backupRow(legacy, info, () -> {}).click != null,
            "Legacy backup retains actual recovery entry");
    }
    private static void writeManifest(Path folder, String json) throws Exception {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        Files.write(folder.resolve("manifest.json"), bytes);
        Files.write(folder.resolve("manifest.sha256"),
            Base64.getEncoder().encode(MessageDigest.getInstance("SHA-256").digest(bytes)));
    }

}
