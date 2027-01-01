package gtnhclienttweaks.ui.migration;

import gtnhclienttweaks.common.L10n;
import gtnhclienttweaks.migration.source.SourceInfo;
import gtnhclienttweaks.migration.transfer.ExportDestination;
import gtnhclienttweaks.ui.shared.UiChrome;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Consumer;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;

/** Export destination and note editor. Completed output belongs to the receipt, not the input widgets. */
final class ExportForm {
    static final int EXPORT_CARD_HEIGHT = 72;
    static final int PICK_WIDTH = 72;

    Path destination;
    String exportName = "", exportNote = "", exportNameError = "", manualPath = "";
    boolean editPath, exportNameEdited;
    ExportDestination.Replacement approvedOverwrite;
    GuiTextField nameField, pathField, noteField;
    int nameFieldX, nameFieldW, noteFieldX, noteFieldW;
    int cardHeight = EXPORT_CARD_HEIGHT;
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
        int labelW = Math.max(Math.max(fr.getStringWidth(nameLabel),
            fr.getStringWidth(locLabel)), fr.getStringWidth(noteLabel)) + 6;
        int zipReserved = editPath ? 0 : fr.getStringWidth(".zip") + 5;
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
        result.setMaxStringLength(max);
        result.setText(text);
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
        if (!value.isEmpty()) card.addPath("", value, UiChrome.TEXT_SUB);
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
            if (editPath) pathField.drawTextBox();
            else {
                nameField.drawTextBox();
                UiChrome.drawTrimmed(fr, ".zip", nameFieldX + nameFieldW + 3, cardTop + 12,
                    fr.getStringWidth(".zip"), exportNameError.isEmpty() ? UiChrome.ACCENT_GREEN : UiChrome.ACCENT_RED);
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
        noteField.drawTextBox();
        if (exportNote.isEmpty() && !noteField.isFocused()) {
            UiChrome.drawTrimmed(fr, L10n.tr("gtnhclienttweaks.migration.review.notePlaceholder"),
                noteFieldX + 4, noteLabelY, noteFieldW - 8, 0x6e6e6e);
        }
    }

    boolean mouseClicked(int x, int y, int button, int left, int right, int cardTop, Runnable onPick) {
        if (nameField != null) nameField.mouseClicked(x, y, button);
        if (pathField != null) pathField.mouseClicked(x, y, button);
        if (noteField != null) noteField.mouseClicked(x, y, button);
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
                && (fileField.isFocused() || noteField.isFocused())) {
            boolean toNote = fileField.isFocused();
            fileField.setFocused(!toNote);
            noteField.setFocused(toNote);
            return true;
        }
        if (fileField != null && fileField.isFocused()) {
            fileField.textboxKeyTyped(key, code);
            String value = fileField.getText();
            if (!value.equals(editPath ? manualPath : exportName)) {
                approvedOverwrite = null;
                clearError.run();
                if (editPath) manualPath = value;
                else {
                    exportName = value;
                    exportNameEdited = true;
                }
                refreshError();
                if (confirmBtn != null) confirmBtn.enabled = canConfirm(busy);
            }
            return true;
        }
        if (noteField != null && noteField.isFocused()) {
            noteField.textboxKeyTyped(key, code);
            exportNote = noteField.getText();
            return true;
        }
        return false;
    }

    void applyPicked(Path chosen, ExportDestination.Replacement approved) {
        chosen = chosen.toAbsolutePath().normalize();
        destination = ExportDestination.fromDialog(chosen);
        exportName = ExportDestination.stripZipSuffix(destination.getFileName().toString());
        exportNameEdited = false;
        approvedOverwrite = chosen.equals(destination) ? approved : null;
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
                        error = ExportDestination.validatePickedSyntax(candidate);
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
                error = ExportDestination.validatePickedSyntax(destination);
            }
        } else error = ExportDestination.validatePickedSyntax(destination);
        exportNameError = error == null ? "" : error;
    }

    String suggestedFileName(Path gameDir) {
        if (editPath && destination != null) return destination.getFileName().toString();
        return ExportDestination.exportFileNameError(exportName) == null
            ? ExportDestination.normalizeExportFileName(exportName)
            : ExportDestination.defaultExportFileName(gameDir);
    }

}
