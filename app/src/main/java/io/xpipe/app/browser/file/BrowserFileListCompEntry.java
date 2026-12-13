package io.xpipe.app.browser.file;

import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.*;

import javafx.scene.control.TableView;
import javafx.scene.image.Image;
import javafx.scene.input.*;

import javafx.scene.layout.Region;
import lombok.Getter;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Objects;

@Getter
public class BrowserFileListCompEntry {

    private final TableView<BrowserEntry> tv;
    private final Region row;
    private final BrowserEntry item;
    private final BrowserFileListModel model;
    private final ContextMenuWrapper contextMenu;

    private Instant lastHoverUpdate;

    public BrowserFileListCompEntry(
            TableView<BrowserEntry> tv, Region row, BrowserEntry item, BrowserFileListModel model) {
        this.tv = tv;
        this.row = row;
        this.item = item;
        this.model = model;
        this.contextMenu = new ContextMenuWrapper(() -> new BrowserContextMenu(model.getFileSystemModel(), item, false));
    }

    public void onMouseClick(MouseEvent t) {
        if (showContextMenu(t)) {
            contextMenu.show(row, t.getScreenX(), t.getScreenY());
            t.consume();
            return;
        }

        if (t.getButton() == MouseButton.BACK) {
            ThreadHelper.runFailableAsync(() -> {
                BooleanScope.executeExclusive(model.getFileSystemModel().getBusy(), () -> {
                    model.getFileSystemModel().backSync(1);
                });
            });
            t.consume();
            return;
        }

        if (t.getButton() == MouseButton.FORWARD) {
            ThreadHelper.runFailableAsync(() -> {
                BooleanScope.executeExclusive(model.getFileSystemModel().getBusy(), () -> {
                    model.getFileSystemModel().forthSync(1);
                });
            });
            t.consume();
            return;
        }

        if (item == null) {
            // Only clear for normal clicks
            if (t.isStillSincePress()) {
                model.getSelection().clear();
                if (tv != null) {
                    tv.requestFocus();
                }
            }
            t.consume();
            return;
        }

        row.requestFocus();
        if (t.getClickCount() == 2 && t.getButton() == MouseButton.PRIMARY) {
            model.onDoubleClick(item);
            t.consume();
        }

        t.consume();
    }

    private boolean showContextMenu(MouseEvent event) {
        if (item == null) {
            return event.getButton() == MouseButton.SECONDARY;
        }

        if (item.getRawFileEntry().resolved().getKind() == FileKind.DIRECTORY) {
            return event.getButton() == MouseButton.SECONDARY;
        }

        if (item.getRawFileEntry().resolved().getKind() != FileKind.DIRECTORY) {
            return event.getButton() == MouseButton.SECONDARY
                    || !AppPrefs.get().editFilesWithDoubleClick().get()
                            && event.getButton() == MouseButton.PRIMARY
                            && event.getClickCount() == 2;
        }

        return false;
    }

    public void onMouseShiftClick(MouseEvent t) {
        if (t.getButton() != MouseButton.PRIMARY) {
            return;
        }

        var all = tv.getItems();
        var index = item != null ? all.indexOf(item) : all.size() - 1;
        // The list is empty or the item is no longer shown
        if (index < 0) {
            t.consume();
            return;
        }

        var min = Math.min(
                index,
                tv.getSelectionModel().getSelectedIndices().stream()
                        .mapToInt(value -> value)
                        .min()
                        .orElse(0));
        var max = Math.max(
                index,
                tv.getSelectionModel().getSelectedIndices().stream()
                        .mapToInt(value -> value)
                        .max()
                        .orElse(index));

        var toSelect = new ArrayList<BrowserEntry>();
        for (int i = Math.max(min, 0); i <= Math.min(max, all.size() - 1); i++) {
            var entry = all.get(i);
            if (!model.getSelection().contains(entry)) {
                toSelect.add(entry);
            }
        }
        model.getSelection().addAll(toSelect);
        t.consume();
    }

    private boolean acceptsDrop(DragEvent event) {
        // Accept drops from outside the app window
        if (event.getGestureSource() == null) {
            // Don't accept 7zip temp files
            if (OsType.ofLocal() == OsType.WINDOWS
                    && event.getDragboard().getFiles().stream().anyMatch(file -> {
                        try {
                            return file.toPath()
                                            .toRealPath()
                                            .startsWith(
                                                    AppSystemInfo.ofWindows().getTemp())
                                    && file.toPath().getFileName().toString().matches("7z[A-Z0-9]+");
                        } catch (IOException ignored) {
                            return false;
                        }
                    })) {
                return false;
            }

            // There is no target to drop into in the overview
            return model.getFileSystemModel().getCurrentDirectory() != null;
        }

        BrowserClipboard.Instance cb = BrowserClipboard.currentDragClipboard;
        if (cb == null) {
            return false;
        }

        if (model.getFileSystemModel().getCurrentDirectory() == null) {
            return false;
        }

        if (!Objects.equals(
                model.getFileSystemModel().getFileSystem(),
                cb.getEntries().getFirst().getRawFileEntry().getFileSystem())) {
            return true;
        }

        // Prevent drag and drops of files into the current directory
        if (cb.getBaseDirectory() != null
                && cb.getBaseDirectory()
                        .getPath()
                        .equals(model.getFileSystemModel().getCurrentDirectory().getPath())
                && (item == null || item.getRawFileEntry().resolved().getKind() != FileKind.DIRECTORY)) {
            return false;
        }

        // Prevent dropping items onto themselves
        if (item != null && cb.getEntries().contains(item)) {
            return false;
        }

        return true;
    }

    public void onDragDrop(DragEvent event) {
        model.getDraggedOverEmpty().setValue(false);
        model.getDraggedOverDirectory().setValue(null);

        // Accept drops from outside the app window
        if (event.getGestureSource() == null && event.getDragboard().hasFiles()) {
            Dragboard db = event.getDragboard();
            var list = db.getFiles().stream()
                    .map(file -> {
                        try {
                            return file.toPath();
                        } catch (InvalidPathException ignored) {
                            return null;
                        }
                    })
                    .filter(path -> path != null && !path.toString().isEmpty())
                    .toList();
            var target = item != null && item.getRawFileEntry().resolved().getKind() == FileKind.DIRECTORY
                    ? item.getRawFileEntry().resolved()
                    : model.getFileSystemModel().getCurrentDirectory();
            // The file list stays visible shortly after switching to the overview
            if (target == null) {
                return;
            }
            model.getFileSystemModel().dropLocalFilesIntoAsync(target, list);
            event.setDropCompleted(true);
            event.consume();
        }

        // Accept drops from inside the app window
        if (event.getGestureSource() != null) {
            var db = BrowserClipboard.retrieveDrag(event.getDragboard());
            if (db == null) {
                return;
            }

            var files = db.getEntries();
            var target = item != null && item.getRawFileEntry().resolved().getKind() == FileKind.DIRECTORY
                    ? item.getRawFileEntry().resolved()
                    : model.getFileSystemModel().getCurrentDirectory();
            // We could already have changed the current dir
            if (target == null) {
                return;
            }
            model.getFileSystemModel()
                    .dropFilesIntoAsync(
                            target,
                            files.stream().map(BrowserEntry::getRawFileEntry).toList(),
                            db.getMode());
            event.setDropCompleted(true);
            event.consume();
        }
    }

    public void onDragExited(DragEvent event) {
        if (item != null && item.getRawFileEntry().resolved().getKind() == FileKind.DIRECTORY) {
            model.getDraggedOverDirectory().setValue(null);
        } else {
            model.getDraggedOverEmpty().setValue(false);
        }
        lastHoverUpdate = null;
        event.consume();
    }

    public void startDrag(MouseEvent event) {
        if (item == null) {
            return;
        }

        if (event.getButton() != MouseButton.PRIMARY) {
            return;
        }

        if (model.getFileSystemModel().getBrowserModel() instanceof BrowserFullSessionModel sessionModel) {
            sessionModel.getDraggingFiles().setValue(true);
        }
        var selected = model.getSelection();
        Dragboard db = row.startDragAndDrop(TransferMode.COPY);
        db.setContent(BrowserClipboard.startDrag(
                model.getFileSystemModel().getCurrentDirectory(),
                selected,
                event.isAltDown() ? BrowserFileTransferMode.MOVE : BrowserFileTransferMode.NORMAL));

        Image image = BrowserFileSelectionListComp.snapshot(selected);
        db.setDragView(image, -20, 15);

        event.setDragDetect(true);
        event.consume();
    }

    public void onDragDone(DragEvent event) {
        BrowserClipboard.endDrag();
        if (model.getFileSystemModel().getBrowserModel() instanceof BrowserFullSessionModel sessionModel) {
            sessionModel.getDraggingFiles().setValue(false);
            event.consume();
        }
    }

    public void onDragEntered(DragEvent event) {
        event.consume();
        if (!acceptsDrop(event)) {
            return;
        }

        var isDir = item != null && item.getRawFileEntry().resolved().getKind() == FileKind.DIRECTORY;
        model.getDraggedOverEmpty().setValue(!isDir);
        model.getDraggedOverDirectory().setValue(item);
        if (!isDir) {
            return;
        }

        var timestamp = Instant.now();
        lastHoverUpdate = timestamp;
        // Reduce printed window updates
        GlobalTimer.delay(
                () -> {
                    if (!timestamp.equals(lastHoverUpdate)) {
                        return;
                    }

                    if (item != model.getDraggedOverDirectory().getValue()) {
                        return;
                    }

                    model.getFileSystemModel()
                            .cdAsync(item.getRawFileEntry().resolved().getPath());
                },
                Duration.ofMillis(500));
    }

    public void onDragOver(DragEvent event) {
        event.consume();
        if (!acceptsDrop(event)) {
            return;
        }

        event.acceptTransferModes(TransferMode.COPY_OR_MOVE);
        event.consume();
    }

    @SuppressWarnings("unchecked")
    public void onMouseDragEntered(MouseDragEvent event) {
        event.consume();

        if (model.getFileSystemModel().getCurrentDirectory() == null) {
            return;
        }

        if (item == null) {
            return;
        }

        var tv = ((TableView<BrowserEntry>)
                row.getParent().getParent().getParent().getParent());
        tv.getSelectionModel().select(item);
    }
}
