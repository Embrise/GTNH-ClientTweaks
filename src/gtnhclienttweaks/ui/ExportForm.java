package gtnhclienttweaks.ui;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.MigrationEngine;
import gtnhclienttweaks.migration.MigrationItem;
import gtnhclienttweaks.migration.SourceInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;

/** Export destination editor, filename validation, and export completion summary state. */
final class ExportForm {
    static final int CARD_HEIGHT = 38;
    static final int EXPORT_CARD_HEIGHT = 72;
    static final int PICK_WIDTH = 72;

    Path destination;
    String exportName = "", exportNote = "", exportNameError = "";
    boolean editPath, exportNameEdited;
    Path approvedOverwrite;
    GuiTextField nameField, noteField;
    int nameFieldX, nameFieldW, noteFieldX, noteFieldW;
    int cardHeight = EXPORT_CARD_HEIGHT;
    List<String> dirLines = Collections.emptyList();
    long doneBytes;
    String doneTime = "", doneOrigin = "", doneNote = "", doneSummary = "";

    void reset() {
        destination = null;
        approvedOverwrite = null;
        editPath = false;
        exportName = "";
        exportNote = "";
        exportNameError = "";
        exportNameEdited = false;
        clearWidgets();
    }

    void clearWidgets() {
        nameField = null;
        noteField = null;
        cardHeight = EXPORT_CARD_HEIGHT;
        dirLines = Collections.emptyList();
    }

    void ensureDefault(Path gameDir) {
        if (destination == null && !editPath) {
            destination = MigrationEngine.defaultExportPath(gameDir);
            approvedOverwrite = null;
            exportName = MigrationEngine.stripZipSuffix(destination.getFileName().toString());
            exportNameError = "";
            exportNameEdited = false;
        }
    }

    int layoutReview(FontRenderer fr, int left, int right, int cardTop) {
        int rightPad = right - 8;
        if (destination == null) {
            exportNameError = "";
            return cardTop + CARD_HEIGHT + 6;
        }
        if (!exportNameEdited) {
            exportName = MigrationEngine.stripZipSuffix(destination.getFileName().toString());
        }
        String nameErr = destinationError();
        exportNameError = nameErr == null ? "" : nameErr;
        String nameLabel = L10n.tr("gtnhclienttweaks.migration.review.nameLabel");
        String locLabel = L10n.tr("gtnhclienttweaks.migration.review.locLabel");
        String noteLabel = L10n.tr("gtnhclienttweaks.migration.review.noteLabel");
        int labelW = Math.max(Math.max(fr.func_78256_a(nameLabel),
            fr.func_78256_a(locLabel)), fr.func_78256_a(noteLabel)) + 8;
        int fieldX = left + 10 + labelW;
        int zipReserved = fr.func_78256_a(".zip") + 13;
        nameFieldX = fieldX;
        nameFieldW = Math.max(40, (rightPad - PICK_WIDTH - zipReserved) - fieldX);
        nameField = new GuiTextField(fr, nameFieldX, cardTop + 9, nameFieldW, 16);
        nameField.func_146203_f(MigrationEngine.MAX_EXPORT_NAME_LENGTH);
        nameField.func_146180_a(exportName);

        String dirStr = destination.getParent() != null
            ? destination.getParent().toString() : destination.toString();
        int dirW = Math.max(40, rightPad - fieldX);
        List<String> wrappedDir = UiChrome.wrapPath(fr, dirStr, dirW);
        if (wrappedDir.isEmpty()) wrappedDir = Collections.singletonList(dirStr);
        if (wrappedDir.size() > 3) {
            List<String> capped = new ArrayList<>(3);
            capped.add(wrappedDir.get(0));
            capped.add(wrappedDir.get(1));
            StringBuilder rest = new StringBuilder();
            for (int i = 2; i < wrappedDir.size(); i++) rest.append(wrappedDir.get(i));
            capped.add(UiChrome.ellipsis(fr, rest.toString(), dirW));
            wrappedDir = capped;
        }
        dirLines = wrappedDir;
        int extraLocH = Math.max(0, dirLines.size() - 1) * 11;
        cardHeight = EXPORT_CARD_HEIGHT + extraLocH;

        noteFieldX = fieldX;
        noteFieldW = Math.max(40, rightPad - fieldX);
        noteField = new GuiTextField(fr, noteFieldX, cardTop + 47 + extraLocH, noteFieldW, 16);
        noteField.func_146203_f(SourceInfo.MAX_NOTE_LENGTH);
        noteField.func_146180_a(exportNote);
        return cardTop + cardHeight + 6;
    }

    boolean canConfirm(boolean busy, String manualInput) {
        return !busy && ((destination != null && exportNameError.isEmpty())
            || (editPath && !manualInput.trim().isEmpty()));
    }

    void drawReview(FontRenderer fr, int left, int right, int cardTop) {
        boolean chosen = destination != null;
        int cardH = chosen ? cardHeight : CARD_HEIGHT;
        int borderColor = !chosen ? 0xffaa8833 : exportNameError.isEmpty() ? 0xff4f9a4f : 0xffcc4444;
        UiChrome.drawFrame(left, cardTop, right, cardTop + cardH, borderColor, 0x94000000);
        if (chosen) {
            String nameLabel = L10n.tr("gtnhclienttweaks.migration.review.nameLabel");
            String locLabel = L10n.tr("gtnhclienttweaks.migration.review.locLabel");
            String noteLabel = L10n.tr("gtnhclienttweaks.migration.review.noteLabel");
            UiChrome.drawTrimmed(fr, nameLabel, left + 10, cardTop + 13, nameFieldX - left - 14, UiChrome.TEXT_SUB);
            if (nameField != null) nameField.func_146194_f();
            UiChrome.drawTrimmed(fr, ".zip", nameFieldX + nameFieldW + 5, cardTop + 13,
                right - 8 - PICK_WIDTH - (nameFieldX + nameFieldW + 5),
                exportNameError.isEmpty() ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_RED);

            int dirW = Math.max(40, (right - 8) - nameFieldX);
            UiChrome.drawTrimmed(fr, locLabel, left + 10, cardTop + 32, nameFieldX - left - 14, UiChrome.TEXT_MUTED);
            for (int i = 0; i < dirLines.size(); i++) {
                UiChrome.drawTrimmed(fr, dirLines.get(i),
                    nameFieldX, cardTop + 32 + i * 11, dirW, UiChrome.TEXT_SUB);
            }

            int noteLabelY = cardTop + 51 + Math.max(0, dirLines.size() - 1) * 11;
            UiChrome.drawTrimmed(fr, noteLabel, left + 10, noteLabelY, noteFieldX - left - 14, UiChrome.TEXT_SUB);
            if (noteField != null) {
                noteField.func_146194_f();
                if (exportNote.isEmpty() && !noteField.func_146206_l()) {
                    UiChrome.drawTrimmed(fr,
                        L10n.tr("gtnhclienttweaks.migration.review.notePlaceholder"),
                        noteFieldX + 4, noteLabelY, noteFieldW - 8, 0x6e6e6e);
                }
            }
        } else {
            int textX = left + 10;
            int textW = (right - 8 - PICK_WIDTH) - textX - 8;
            UiChrome.drawTrimmed(fr, L10n.tr("gtnhclienttweaks.migration.review.destEmpty"),
                textX, cardTop + 7, textW, UiChrome.ACCENT_GOLD);
            UiChrome.drawTrimmed(fr,
                L10n.tr(editPath
                    ? "gtnhclienttweaks.migration.review.destEditHint"
                    : "gtnhclienttweaks.migration.review.destPickHint"),
                textX, cardTop + 21, textW, UiChrome.TEXT_SUB);
        }
    }

    boolean mouseClicked(int x, int y, int button, int left, int right, int cardTop, Runnable onPick) {
        if (nameField != null) nameField.func_146192_a(x, y, button);
        if (noteField != null) noteField.func_146192_a(x, y, button);
        if (button == 0 && destination == null && !editPath
                && x >= left && x < right - 8 - PICK_WIDTH && y >= cardTop && y < cardTop + CARD_HEIGHT) {
            onPick.run();
            return true;
        }
        return false;
    }

    boolean keyTyped(char key, int code, boolean busy, GuiButton confirmBtn, Runnable clearError) {
        if (code == 15 && nameField != null && noteField != null
                && (nameField.func_146206_l() || noteField.func_146206_l())) {
            boolean toNote = nameField.func_146206_l();
            nameField.func_146195_b(!toNote);
            noteField.func_146195_b(toNote);
            return true;
        }
        if (nameField != null && nameField.func_146206_l()) {
            nameField.func_146201_a(key, code);
            onNameChanged(nameField.func_146179_b(), busy, confirmBtn, clearError);
            return true;
        }
        if (noteField != null && noteField.func_146206_l()) {
            noteField.func_146201_a(key, code);
            exportNote = noteField.func_146179_b();
            return true;
        }
        return false;
    }

    private void onNameChanged(String value, boolean busy, GuiButton confirmBtn, Runnable clearError) {
        exportName = value == null ? "" : value;
        exportNameEdited = true;
        approvedOverwrite = null;
        clearError.run();
        Path parentDir = destination != null ? destination.getParent() : null;
        String err = validateName(exportName, parentDir, false);
        exportNameError = err == null ? "" : err;
        if (err == null && destination != null) {
            String fileName = MigrationEngine.normalizeExportFileName(exportName);
            destination = parentDir != null
                ? parentDir.resolve(fileName)
                : Paths.get(fileName).toAbsolutePath().normalize();
        }
        if (confirmBtn != null && !editPath) {
            confirmBtn.field_146124_l = !busy && destination != null && exportNameError.isEmpty();
        }
    }

    void applyPicked(Path chosen) {
        destination = chosen.toString().toLowerCase(Locale.ROOT).endsWith(".zip")
            ? chosen : chosen.resolveSibling(chosen.getFileName() + ".zip");
        exportName = MigrationEngine.stripZipSuffix(destination.getFileName().toString());
        exportNameError = "";
        exportNameEdited = false;
        approvedOverwrite = destination.equals(chosen) && Files.isRegularFile(chosen) ? chosen : null;
        editPath = false;
    }

    void enterManualFallback() {
        destination = null;
        approvedOverwrite = null;
        editPath = true;
    }

    Path resolveDestination(Supplier<Path> manualPath, Consumer<String> onError) {
        if (editPath) {
            Path candidate = manualPath.get();
            if (candidate == null) return null;
            if (!candidate.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                onError.accept(L10n.tr("gtnhclienttweaks.migration.err.needZipExt"));
                return null;
            }
            destination = candidate;
            approvedOverwrite = null;
            return destination;
        }
        if (destination != null) {
            String nameErr = destinationError();
            if (nameErr != null) {
                exportNameError = nameErr;
                onError.accept(nameErr);
                return null;
            }
            if (!exportNameEdited) return destination;
            String fileName = MigrationEngine.normalizeExportFileName(exportName);
            Path parentDir = destination.getParent();
            destination = parentDir != null
                ? parentDir.resolve(fileName)
                : Paths.get(fileName).toAbsolutePath().normalize();
        }
        if (destination == null) {
            onError.accept(L10n.tr("gtnhclienttweaks.migration.err.noDest"));
            return null;
        }
        if (!destination.toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            onError.accept(L10n.tr("gtnhclienttweaks.migration.err.needZipExt"));
            return null;
        }
        return destination;
    }

    String suggestedFileName(Path gameDir) {
        return MigrationEngine.exportFileNameError(exportName) == null
            ? MigrationEngine.normalizeExportFileName(exportName)
            : MigrationEngine.defaultExportFileName(gameDir);
    }

    void recordDone(Path target, String packVer, String instance, String noteText, List<MigrationItem> items) {
        try {
            doneBytes = Files.size(target);
        } catch (IOException ignored) {
            doneBytes = 0L;
        }
        doneTime = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date());
        doneOrigin = SourceInfo.formatPackOrigin(packVer, instance);
        doneNote = noteText;
        doneSummary = MigrationDetails.buildExportSummary(items);
    }

    void fillDoneCard(UiChrome.DetailCard card) {
        String fileLine = destination.getFileName().toString()
            + (doneBytes > 0L ? " (" + MigrationDetails.size(doneBytes) + ")" : "");
        card.add(L10n.tr("gtnhclienttweaks.migration.done.exportFile"), fileLine, UiChrome.TEXT_PRIMARY);
        if (destination.getParent() != null) {
            card.addPath(L10n.tr("gtnhclienttweaks.migration.done.saveDir"),
                destination.getParent().toString(), 0xb8b8b8);
        }
        String originTime;
        if (!doneTime.isEmpty() && !doneOrigin.isEmpty()) {
            originTime = doneTime + " | " + doneOrigin;
        } else if (!doneTime.isEmpty()) {
            originTime = doneTime;
        } else {
            originTime = doneOrigin;
        }
        if (!originTime.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.done.originTime"), originTime, 0x7ec8e3);
        }
        if (!doneNote.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.review.noteLabel"), doneNote, 0xe6c87a);
        }
        if (!doneSummary.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.done.contents"), doneSummary, UiChrome.TEXT_SUB);
        }
    }

    private String destinationError() {
        if (exportNameEdited) return validateName(exportName, destination.getParent(), false);
        String error = MigrationEngine.exportFileNameError(exportName);
        if (error != null) return error;
        return !destination.equals(approvedOverwrite) && Files.exists(destination)
            ? L10n.tr("gtnhclienttweaks.migration.exportExists") : null;
    }

    static String validateName(String rawName, Path parentDir, boolean allowOverwrite) {
        String err = MigrationEngine.exportFileNameError(rawName);
        if (err != null) return err;
        if (!allowOverwrite && parentDir != null) {
            Path candidate = parentDir.resolve(MigrationEngine.normalizeExportFileName(rawName));
            if (Files.exists(candidate)) {
                return L10n.tr("gtnhclienttweaks.migration.exportExists");
            }
        }
        return null;
    }
}
