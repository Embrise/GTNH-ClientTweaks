package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.L10n;
import gtnhclienttweaks.migration.model.MigrationItem;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import gtnhclienttweaks.ui.UiChrome;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;

/** Export destination editor, filename validation, and export completion summary state. */
final class ExportForm {
    static final int CARD_HEIGHT = 38;
    static final int EXPORT_CARD_HEIGHT = 72;
    static final int PICK_WIDTH = 72;

    Path destination;
    String exportName = "", exportNote = "", exportNameError = "", manualPath = "";
    boolean editPath, exportNameEdited;
    Path approvedOverwrite;
    GuiTextField nameField, pathField, noteField;
    int nameFieldX, nameFieldW, noteFieldX, noteFieldW;
    int cardHeight = EXPORT_CARD_HEIGHT;
    long doneBytes;
    String doneTime = "", doneOrigin = "", doneNote = "", doneSummary = "";

    void reset() {
        destination = null;
        approvedOverwrite = null;
        editPath = false;
        exportName = "";
        manualPath = "";
        exportNote = "";
        exportNameError = "";
        exportNameEdited = false;
        clearWidgets();
    }

    void clearWidgets() {
        nameField = null;
        pathField = null;
        noteField = null;
        cardHeight = EXPORT_CARD_HEIGHT;
    }

    void ensureDefault(Path gameDir) {
        if (destination == null && !editPath) {
            destination = ExportDestination.defaultExportPath(gameDir);
            approvedOverwrite = null;
            exportName = ExportDestination.stripZipSuffix(destination.getFileName().toString());
            exportNameError = "";
            exportNameEdited = false;
        }
    }

    int layoutReview(FontRenderer fr, int left, int right, int cardTop, int maxBottom) {
        clearWidgets();
        if (!editPath && destination != null && !exportNameEdited) {
            exportName = ExportDestination.stripZipSuffix(destination.getFileName().toString());
        }
        refreshError();
        int rightPad = right - 8;
        int actionLimit = rightPad - PICK_WIDTH - 6;
        String nameLabel = L10n.tr("gtnhclienttweaks.migration.review.nameLabel");
        String locLabel = L10n.tr("gtnhclienttweaks.migration.review.locLabel");
        String noteLabel = L10n.tr("gtnhclienttweaks.migration.review.noteLabel");
        int labelW = Math.max(Math.max(fr.func_78256_a(nameLabel),
            fr.func_78256_a(locLabel)), fr.func_78256_a(noteLabel)) + 6;
        int zipReserved = editPath ? 0 : fr.func_78256_a(".zip") + 5;
        int fieldX = Math.min(left + 8 + labelW, actionLimit - zipReserved - 24);
        int available = maxBottom - cardTop - 6;
        // Directory is a one-line preview; the actual path is always readable in the destination detail.
        boolean showDirectory = !editPath && destination != null && available >= 69;
        cardHeight = showDirectory ? 69 : 49;
        nameFieldX = fieldX;
        nameFieldW = actionLimit - zipReserved - fieldX;
        if (editPath) {
            pathField = field(fr, nameFieldX, cardTop + 8, nameFieldW, 4096, manualPath);
        } else if (destination != null) {
            nameField = field(fr, nameFieldX, cardTop + 8, nameFieldW,
                ExportDestination.MAX_EXPORT_NAME_LENGTH, exportName);
        }
        noteFieldX = fieldX;
        noteFieldW = rightPad - fieldX;
        noteField = field(fr, noteFieldX, cardTop + (showDirectory ? 47 : 28),
            noteFieldW, SourceInfo.MAX_NOTE_LENGTH, exportNote);
        return cardTop + cardHeight + 6;
    }

    private static GuiTextField field(FontRenderer fr, int x, int y, int width, int max, String text) {
        GuiTextField result = new GuiTextField(fr, x, y, width, 16);
        result.func_146203_f(max);
        result.func_146180_a(text);
        return result;
    }

    boolean canConfirm(boolean busy) {
        return !busy && destination != null && exportNameError.isEmpty();
    }

    DetailRenderer.DetailCard destinationDetail() {
        DetailRenderer.DetailCard card = new DetailRenderer.DetailCard(
            L10n.tr("gtnhclienttweaks.migration.review.locLabel"), UiChrome.TEXT_PRIMARY);
        boolean validName = !exportNameEdited || ExportDestination.exportFileNameError(exportName) == null;
        String value = destination != null && (editPath || validName) ? destination.toString()
            : editPath ? manualPath : destination != null ? destination.getParent() + java.io.File.separator + exportName : "";
        if (!value.isEmpty()) card.addPath(L10n.tr("gtnhclienttweaks.migration.review.locLabel"), value, UiChrome.TEXT_SUB);
        if (!exportNote.isEmpty()) card.add(L10n.tr("gtnhclienttweaks.migration.review.noteLabel"), exportNote, UiChrome.TEXT_SUB);
        if (!exportNameError.isEmpty()) card.addText(exportNameError, UiChrome.ACCENT_GOLD);
        return card;
    }

    void drawReview(FontRenderer fr, int left, int right, int cardTop) {
        int borderColor = !exportNameError.isEmpty() ? 0xffcc4444
            : destination != null ? 0xff4f9a4f : 0xffaa8833;
        UiChrome.drawFrame(left, cardTop, right, cardTop + cardHeight, borderColor, 0x94000000);
        int textX = left + 8;
        int labelWidth = nameFieldX - textX - 4;
        String locLabel = L10n.tr("gtnhclienttweaks.migration.review.locLabel");
        if (editPath || nameField != null) {
            UiChrome.drawTrimmed(fr, editPath ? locLabel : L10n.tr("gtnhclienttweaks.migration.review.nameLabel"),
                textX, cardTop + 12, labelWidth, UiChrome.TEXT_SUB);
            if (editPath) pathField.func_146194_f();
            else {
                nameField.func_146194_f();
                UiChrome.drawTrimmed(fr, ".zip", nameFieldX + nameFieldW + 3, cardTop + 12,
                    fr.func_78256_a(".zip"), exportNameError.isEmpty() ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_RED);
            }
        } else {
            UiChrome.drawTrimmed(fr, L10n.tr("gtnhclienttweaks.migration.review.destEmpty"), textX,
                cardTop + 12, right - PICK_WIDTH - textX - 16, UiChrome.ACCENT_GOLD);
        }
        if (cardHeight == 69 && destination != null) {
            UiChrome.drawTrimmed(fr, locLabel, textX, cardTop + 32, labelWidth, UiChrome.TEXT_MUTED);
            UiChrome.drawTrimmed(fr, destination.getParent().toString(), nameFieldX, cardTop + 32,
                right - 8 - nameFieldX, UiChrome.TEXT_SUB);
        }
        int noteLabelY = cardTop + (cardHeight == 69 ? 51 : 32);
        UiChrome.drawTrimmed(fr, L10n.tr("gtnhclienttweaks.migration.review.noteLabel"),
            textX, noteLabelY, labelWidth, UiChrome.TEXT_SUB);
        noteField.func_146194_f();
        if (exportNote.isEmpty() && !noteField.func_146206_l()) {
            UiChrome.drawTrimmed(fr, L10n.tr("gtnhclienttweaks.migration.review.notePlaceholder"),
                noteFieldX + 4, noteLabelY, noteFieldW - 8, 0x6e6e6e);
        }
    }

    boolean mouseClicked(int x, int y, int button, int left, int right, int cardTop, Runnable onPick) {
        if (nameField != null) nameField.func_146192_a(x, y, button);
        if (pathField != null) pathField.func_146192_a(x, y, button);
        if (noteField != null) noteField.func_146192_a(x, y, button);
        if (button == 0 && destination == null && !editPath
                && x >= left && x < right - 8 - PICK_WIDTH && y >= cardTop && y < cardTop + 26) {
            onPick.run();
            return true;
        }
        return false;
    }

    boolean keyTyped(char key, int code, boolean busy, GuiButton confirmBtn, Runnable clearError) {
        GuiTextField fileField = editPath ? pathField : nameField;
        if (code == 15 && fileField != null && noteField != null
                && (fileField.func_146206_l() || noteField.func_146206_l())) {
            boolean toNote = fileField.func_146206_l();
            fileField.func_146195_b(!toNote);
            noteField.func_146195_b(toNote);
            return true;
        }
        if (fileField != null && fileField.func_146206_l()) {
            fileField.func_146201_a(key, code);
            String value = fileField.func_146179_b();
            if (!value.equals(editPath ? manualPath : exportName)) {
                approvedOverwrite = null;
                clearError.run();
                if (editPath) manualPath = value;
                else {
                    exportName = value;
                    exportNameEdited = true;
                }
                refreshError();
                if (confirmBtn != null) confirmBtn.field_146124_l = canConfirm(busy);
            }
            return true;
        }
        if (noteField != null && noteField.func_146206_l()) {
            noteField.func_146201_a(key, code);
            exportNote = noteField.func_146179_b();
            return true;
        }
        return false;
    }

    void applyPicked(Path chosen) {
        chosen = chosen.toAbsolutePath().normalize();
        destination = ExportDestination.fromDialog(chosen);
        exportName = ExportDestination.stripZipSuffix(destination.getFileName().toString());
        exportNameEdited = false;
        approvedOverwrite = ExportDestination.approvedReplacement(chosen, destination);
        editPath = false;
        manualPath = "";
        refreshError();
    }

    void enterManualFallback() {
        if (!editPath) {
            manualPath = destination != null ? destination.toString() : "";
            approvedOverwrite = null;
            editPath = true;
        }
        refreshError();
    }

    Path resolveDestination(Consumer<String> onError) {
        refreshError();
        if (!exportNameError.isEmpty()) {
            onError.accept(exportNameError);
            return null;
        }
        return destination;
    }

    private void refreshError() {
        String error;
        if (editPath) {
            destination = null;
            String raw = manualPath.trim();
            if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) raw = raw.substring(1, raw.length() - 1);
            if (raw.isEmpty()) error = L10n.tr("gtnhclienttweaks.migration.err.emptyPath");
            else {
                try {
                    Path candidate = Paths.get(raw).toAbsolutePath().normalize();
                    if (candidate.getFileName() == null || !ExportDestination.hasZipSuffix(candidate)) {
                        error = L10n.tr("gtnhclienttweaks.migration.err.needZipExt");
                    } else {
                        destination = candidate;
                        error = ExportDestination.validatePicked(candidate, null);
                    }
                } catch (InvalidPathException | SecurityException invalid) {
                    error = L10n.tr("gtnhclienttweaks.migration.err.invalidPath");
                }
            }
        } else if (destination == null) error = L10n.tr("gtnhclienttweaks.migration.err.noDest");
        else if (exportNameEdited) {
            error = ExportDestination.exportFileNameError(exportName);
            if (error == null) {
                destination = ExportDestination.fromName(destination.getParent(), exportName);
                error = ExportDestination.validatePicked(destination, null);
            }
        } else error = ExportDestination.validatePicked(destination, approvedOverwrite);
        exportNameError = error == null ? "" : error;
    }

    String suggestedFileName(Path gameDir) {
        if (editPath && destination != null) return destination.getFileName().toString();
        return ExportDestination.exportFileNameError(exportName) == null
            ? ExportDestination.normalizeExportFileName(exportName)
            : ExportDestination.defaultExportFileName(gameDir);
    }

    void recordDone(Path target, String packVer, String instance, String noteText, List<MigrationItem> items) {
        doneBytes = ExportDestination.size(target);
        doneTime = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date());
        doneOrigin = SourceInfo.formatPackOrigin(packVer, instance);
        doneNote = noteText;
        doneSummary = DetailContent.buildExportSummary(items);
    }

    void fillDoneCard(DetailRenderer.DetailCard card) {
        String fileLine = destination.getFileName().toString()
            + (doneBytes > 0L ? " (" + DetailContent.size(doneBytes) + ")" : "");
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
            card.add(L10n.tr("gtnhclienttweaks.migration.done.originTime"), originTime, UiChrome.ACCENT_BLUE);
        }
        if (!doneNote.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.review.noteLabel"), doneNote, 0xe6c87a);
        }
        if (!doneSummary.isEmpty()) {
            card.add(L10n.tr("gtnhclienttweaks.migration.done.contents"), doneSummary, UiChrome.TEXT_SUB);
        }
    }

}
