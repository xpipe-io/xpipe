package io.xpipe.app.browser.file;

import io.xpipe.app.browser.icon.BrowserIconManager;
import io.xpipe.app.comp.base.LazyTextFieldComp;
import io.xpipe.app.comp.base.PrettyImageHelper;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.platform.InputHelper;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.ContextMenuWrapper;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.ThreadHelper;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableStringValue;
import javafx.css.PseudoClass;
import javafx.event.EventHandler;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.Subscription;

import atlantafx.base.controls.Spacer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

class BrowserFileListNameCell extends TableCell<BrowserEntry, String> {

    private final BrowserFileListModel fileList;
    private final ObservableStringValue typedSelection;
    private final StringProperty img = new SimpleStringProperty();
    private final StringProperty text = new SimpleStringProperty();

    private final BooleanProperty updating = new SimpleBooleanProperty();

    private final ContextMenuWrapper contextMenu;

    public BrowserFileListNameCell(
            BrowserFileListModel fileList,
            ObservableStringValue typedSelection,
            TableView<BrowserEntry> tableView) {
        this.fileList = fileList;
        this.typedSelection = typedSelection;
        this.contextMenu = new ContextMenuWrapper(() -> new BrowserContextMenu(
                fileList.getFileSystemModel(), getTableRow().getItem(), false));

        accessibleTextProperty()
                .bind(Bindings.createStringBinding(
                        () -> {
                            return getItem() != null ? getItem() : null;
                        },
                        itemProperty()));
        setAccessibleRole(AccessibleRole.TEXT);

        var lazyTextField = new LazyTextFieldComp(text).minWidth(USE_PREF_SIZE).buildStructure();
        var textField = lazyTextField.getTextField();
        var quickAccess = createQuickAccessButton();
        setupShortcuts(tableView, (ButtonBase) quickAccess, lazyTextField.getLabel());
        setupRename(fileList, textField);

        Node imageView = PrettyImageHelper.ofFixedSize(img, 24, 24).build();
        HBox graphic = new HBox(imageView, new Spacer(5), quickAccess, new Spacer(1), lazyTextField.get());
        quickAccess.prefHeightProperty().bind(graphic.heightProperty());
        graphic.setAlignment(Pos.CENTER_LEFT);
        graphic.setPrefHeight(34);
        HBox.setHgrow(lazyTextField.get(), Priority.ALWAYS);
        graphic.setAlignment(Pos.CENTER_LEFT);
        setGraphic(graphic);
    }

    private Region createQuickAccessButton() {
        var quickAccess = new BrowserQuickAccessButtonComp(() -> getTableRow().getItem(), fileList.getFileSystemModel())
                .hide(Bindings.createBooleanBinding(
                        () -> {
                            if (getTableRow() == null) {
                                return true;
                            }

                            var item = getTableRow().getItem();
                            if (item == null) {
                                return false;
                            }

                            var notDir = item.getRawFileEntry().resolved().getKind() != FileKind.DIRECTORY;
                            var isParentLink = item.getRawFileEntry()
                                    .equals(fileList.getFileSystemModel().getCurrentParentDirectory());
                            return notDir || isParentLink;
                        },
                        itemProperty()))
                .build();
        return quickAccess;
    }

    private void setupShortcuts(TableView<BrowserEntry> tableView, ButtonBase quickAccess, Label textDisplay) {
        // Table refreshes discard cells by removing them from the scene, so only keep handlers on the table while attached
        var subscriptions = new ArrayList<Subscription>();
        sceneProperty().subscribe(scene -> {
            subscriptions.forEach(Subscription::unsubscribe);
            subscriptions.clear();
            if (scene != null) {
                subscriptions.addAll(registerShortcuts(tableView, quickAccess, textDisplay));
            }
        });
    }

    private List<Subscription> registerShortcuts(
            TableView<BrowserEntry> tableView, ButtonBase quickAccess, Label textDisplay) {
        var right = InputHelper.onExactKeyCode(tableView, KeyCode.RIGHT, false, event -> {
            var selected = fileList.getSelection();
            if (selected.size() == 1 && selected.getFirst() == getTableRow().getItem()) {
                quickAccess.fire();
                event.consume();
            }
        });
        var space = InputHelper.onExactKeyCode(tableView, KeyCode.SPACE, true, event -> {
            // Don't show when renaming files
            if (fileList.getEditing().getValue() != null) {
                return;
            }

            if (typedSelection.get() != null) {
                var selection = (typedSelection.get() + " ").toLowerCase(Locale.ROOT);
                var found = fileList.getShown().getValue().stream()
                        .filter(browserEntry ->
                                browserEntry.getFileName().toLowerCase(Locale.ROOT).startsWith(selection))
                        .findFirst();
                // Ugly fix to prevent space from showing the menu when there is a file matching
                // Due to the table view input map, these events always get sent and consumed, not allowing us to
                // differentiate between these cases
                if (found.isPresent()) {
                    return;
                }
            }

            var selected = fileList.getSelection();
            // Only show one menu across all selected entries
            if (selected.size() > 0 && selected.getLast() == getTableRow().getItem()) {
                contextMenu.show(textDisplay, Side.RIGHT);
                event.consume();
            }
        });
        var menuKey = InputHelper.onMenuKey(tableView, true, event -> {
            if (fileList.getEditing().getValue() != null) {
                return;
            }

            var selected = fileList.getSelection();
            if (selected.size() > 0 && selected.getLast() == getTableRow().getItem()) {
                if (!ContextMenuWrapper.hideAll()) {
                    contextMenu.show(textDisplay, Side.RIGHT);
                }
                event.consume();
            }
        });
        return List.of(right, space, menuKey);
    }

    private void setupRename(BrowserFileListModel fileList, TextField textField) {
        ChangeListener<String> listener = (observable, oldValue, newValue) -> {
            if (updating.get()) {
                return;
            }

            getTableRow().requestFocus();
            var it = getTableRow().getItem();
            fileList.getEditing().setValue(null);
            ThreadHelper.runFailableAsync(() -> {
                if (it == null) {
                    return;
                }

                var r = fileList.rename(it, newValue);
                Platform.runLater(() -> {
                    updateItem(getItem(), isEmpty());
                    fileList.getSelection().setAll(r);
                });
            });
        };
        text.addListener(listener);

        Listeners.attachWithScene(this, fileList.getEditing(), e -> {
            var item = getTableRow().getItem();
            if (item != null && item.equals(e)) {
                PlatformThread.runLaterIfNeeded(() -> {
                    textField.setDisable(false);
                    textField.requestFocus();

                    var content = textField.getText();
                    if (content != null && !content.isEmpty() && !content.startsWith(".")) {
                        var name = FilePath.of(content);
                        var baseNameEnd = item.getRawFileEntry().getKind() == FileKind.DIRECTORY
                                ? content.length()
                                : name.getBaseName().toString().length();
                        textField.selectRange(0, baseNameEnd);
                    }
                });
            } else {
                PlatformThread.runLaterIfNeeded(() -> {
                    textField.setDisable(true);
                });
            }
        });

        textField.disabledProperty().addListener((observable, oldValue, newValue) -> {
            if (!oldValue && newValue) {
                Platform.runLater(() -> {
                    fileList.getEditing().setValue(null);
                });
            }
        });
    }

    @Override
    protected void updateItem(String newName, boolean empty) {
        // Cancel rename on any change
        fileList.getEditing().setValue(null);

        if (updating.get()) {
            super.updateItem(newName, empty);
            return;
        }

        try (var ignored = new BooleanScope(updating).start()) {
            super.updateItem(newName, empty);
            if (empty || newName == null || getTableRow().getItem() == null) {
                // Don't set image as that would trigger image comp update
                // and cells are emptied on each change, leading to unnecessary changes
                // img.set(null);

                // Visibility seems to be bugged, so use opacity
                setOpacity(0.0);
            } else {
                var i = getTableRow().getItem();
                var fileEntry = i.getRawFileEntry();

                var icon = i.getIcon();
                BrowserIconManager.loadIfNecessary(icon);
                img.set(icon);

                var isDirectory = fileEntry.getKind() == FileKind.DIRECTORY;
                pseudoClassStateChanged(PseudoClass.getPseudoClass("folder"), isDirectory);

                String fileName;
                if (fileEntry.getKind() == FileKind.LINK) {
                    var target = fileEntry
                            .resolved()
                            .getPath();
                    var currentPath = fileList.getFileSystemModel().getCurrentDirectory();
                    var shownTarget = currentPath != null && target.startsWith(currentPath.getPath().toDirectory())
                            ? (target.equals(currentPath.getPath())
                                    ? "."
                                    : "./" + target.relativize(currentPath.getPath()))
                            : target;
                    fileName = i.getFileName() + " -> " + shownTarget;
                } else {
                    fileName = i.getFileName();
                }

                var info = fileEntry.getInfo();
                var hidden = (info != null && info.explicitlyHidden()) || fileName.startsWith(".");
                getTableRow().pseudoClassStateChanged(PseudoClass.getPseudoClass("hidden"), hidden);
                text.set(fileName);

                // Visibility seems to be bugged, so use opacity
                setOpacity(1.0);
            }
        }
    }
}
