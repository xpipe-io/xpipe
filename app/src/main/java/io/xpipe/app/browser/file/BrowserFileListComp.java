package io.xpipe.app.browser.file;

import io.xpipe.app.browser.menu.BrowserMenuProviders;
import io.xpipe.app.comp.RegionDescriptor;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppSizeBreakpoints;
import io.xpipe.app.fs.FileEntry;
import io.xpipe.app.fs.FileInfo;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.platform.InputHelper;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.FileBrowserDateFormat;
import io.xpipe.app.util.*;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.css.PseudoClass;
import javafx.geometry.Bounds;
import javafx.scene.control.*;
import javafx.scene.control.skin.TableViewSkin;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.*;
import javafx.scene.layout.Region;

import atlantafx.base.theme.Styles;
import lombok.SneakyThrows;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static io.xpipe.app.util.HumanReadableFormat.byteCount;
import static javafx.scene.control.TableColumn.SortType.ASCENDING;

public final class BrowserFileListComp extends SimpleRegionBuilder {

    private static final PseudoClass EMPTY = PseudoClass.getPseudoClass("empty");
    private static final PseudoClass FILE = PseudoClass.getPseudoClass("file");
    private static final PseudoClass FOLDER = PseudoClass.getPseudoClass("folder");
    private static final PseudoClass DRAG_OVER = PseudoClass.getPseudoClass("drag-over");
    private static final PseudoClass DRAG_INTO_CURRENT = PseudoClass.getPseudoClass("drag-into-current");

    private final BrowserFileListModel fileList;
    private final StringProperty typedSelection = new SimpleStringProperty();

    public BrowserFileListComp(BrowserFileListModel fileList) {
        this.fileList = fileList;
    }

    @Override
    protected Region createSimple() {
        return createTable();
    }

    @SuppressWarnings("unchecked")
    private TableView<BrowserEntry> createTable() {
        var filenameCol = new TableColumn<BrowserEntry, String>();
        filenameCol.textProperty().bind(AppI18n.observable("name"));
        filenameCol.setCellValueFactory(param -> new ReadOnlyStringWrapper(
                param.getValue() != null
                        ? param.getValue().getRawFileEntry().getPath().getFileName()
                        : null));
        filenameCol.setComparator(Comparator.comparing(String::toLowerCase));
        filenameCol.setSortType(ASCENDING);
        filenameCol.setCellFactory(col ->
                new BrowserFileListNameCell(fileList, typedSelection, col.getTableView()));
        filenameCol.setReorderable(false);
        filenameCol.setResizable(false);

        var sizeCol = new TableColumn<BrowserEntry, String>();
        sizeCol.textProperty().bind(AppI18n.observable("size"));
        sizeCol.setCellValueFactory(param -> new ReadOnlyStringWrapper(
                param.getValue().getRawFileEntry().resolved().getSize()));
        sizeCol.setComparator((size1, size2) -> {
            if (size1 == null && size2 == null) {
                return 0;
            }
            if (size1 == null) {
                return -1;
            }
            if (size2 == null) {
                return 1;
            }

            try {
                long long1 = Long.parseLong(size1);
                long long2 = Long.parseLong(size2);
                return Long.compare(long1, long2);
            } catch (NumberFormatException e) {
                return size1.compareTo(size2);
            }
        });
        sizeCol.setCellFactory(col -> new FileSizeCell());
        sizeCol.setResizable(false);
        sizeCol.setReorderable(false);

        var mtimeCol = new TableColumn<BrowserEntry, Instant>();
        mtimeCol.textProperty().bind(AppI18n.observable("modified"));
        mtimeCol.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(
                param.getValue().getRawFileEntry().resolved().getDate()));
        mtimeCol.setCellFactory(col -> new FileTimeCell());
        mtimeCol.setResizable(false);
        mtimeCol.setPrefWidth(getDateColumnWidth(0));
        mtimeCol.setReorderable(false);

        var modeCol = new TableColumn<BrowserEntry, String>();
        modeCol.textProperty().bind(AppI18n.observable("attributes"));
        modeCol.setCellValueFactory(param -> new ReadOnlyObjectWrapper<>(
                param.getValue().getRawFileEntry().resolved().getInfo() instanceof FileInfo.Unix u
                        ? u.getPermissions()
                        : null));
        modeCol.setCellFactory(col -> new FileModeCell());
        modeCol.setResizable(false);
        modeCol.setPrefWidth(120);
        modeCol.setSortable(false);
        modeCol.setReorderable(false);

        var ownerCol = new TableColumn<BrowserEntry, String>();
        ownerCol.textProperty().bind(AppI18n.observable("owner"));
        ownerCol.setCellValueFactory(param -> {
            return new ReadOnlyObjectWrapper<>(formatOwner(param.getValue()));
        });
        ownerCol.setCellFactory(col -> new FileOwnerCell());
        ownerCol.setSortable(false);
        ownerCol.setReorderable(false);
        ownerCol.setResizable(false);

        var table = new TableView<BrowserEntry>();
        table.setSkin(new TableViewSkin<>(table));
        RegionDescriptor.builder()
                .nameKey("directoryContents")
                .showTooltips(false)
                .build()
                .apply(table);

        var placeholder = new Label();
        var placeholderText = Bindings.createStringBinding(
                () -> {
                    if (fileList.getFileSystemModel().getCurrentPath().get() == null) {
                        return null;
                    }

                    if (fileList.getFileSystemModel().getBusy().get()) {
                        return null;
                    }

                    if (fileList.getFileSystemModel().getFilter().getValue() != null) {
                        return AppI18n.get("emptyFilteredDirectory");
                    }

                    return AppI18n.get("emptyDirectory");
                },
                AppI18n.activeLanguage(),
                fileList.getFileSystemModel().getBusy(),
                fileList.getFileSystemModel().getCurrentPath(),
                fileList.getFileSystemModel().getFilter());
        placeholder.textProperty().bind(PlatformThread.sync(placeholderText));
        table.setPlaceholder(placeholder);
        AppFontSizes.base(placeholder);

        table.getStyleClass().add(Styles.STRIPED);
        table.getColumns().setAll(filenameCol, mtimeCol, modeCol, ownerCol, sizeCol);
        Listeners.listenWeak(table, AppPrefs.get().fileBrowserDateFormat(), (t, ignored) -> {
            PlatformThread.runLaterIfNeeded(() -> {
                t.getColumns().get(1).setPrefWidth(getDateColumnWidth(t.getWidth()));
                t.getColumns().getFirst().setPrefWidth(getFilenameWidth(t));
                t.refresh();
            });
        });
        table.getSortOrder().add(filenameCol);
        table.setFocusTraversable(true);
        table.setSortPolicy(param -> {
            fileList.setComparator(table.getComparator());
            return true;
        });
        table.setFixedCellSize(30.0);

        prepareColumnVisibility(table, filenameCol, mtimeCol, modeCol, ownerCol, sizeCol);
        prepareTableSelectionModel(table);
        prepareTableShortcuts(table);
        prepareTableEntries(table);
        prepareTableChanges(table, filenameCol, mtimeCol, modeCol, ownerCol);
        prepareTypedSelectionModel(table);
        table.setMinWidth(0);
        return table;
    }

    private void prepareColumnVisibility(
            TableView<BrowserEntry> table,
            TableColumn<BrowserEntry, String> filenameCol,
            TableColumn<BrowserEntry, Instant> mtimeCol,
            TableColumn<BrowserEntry, String> modeCol,
            TableColumn<BrowserEntry, String> ownerCol,
            TableColumn<BrowserEntry, String> sizeCol) {
        table.widthProperty().subscribe((newValue) -> {
            if (fileList.getFileSystemModel().getFileSystem().supportsOwnerColumn()) {
                ownerCol.setVisible(!AppSizeBreakpoints.compactMode().get());
            }

            if (fileList.getFileSystemModel().getFileSystem().supportsModeColumn()) {
                modeCol.setVisible(newValue.doubleValue() > 600);
            }

            mtimeCol.setPrefWidth(getDateColumnWidth(newValue.doubleValue()));
            sizeCol.setPrefWidth(newValue.doubleValue() == 0.0 || newValue.doubleValue() > 600 ? 120 : 90);

            var width = getFilenameWidth(table);
            filenameCol.setPrefWidth(width);
        });
    }

    private static double getDateColumnWidth(double tableWidth) {
        var format = AppPrefs.get().fileBrowserDateFormat().getValue();
        var width = (format != null ? format : FileBrowserDateFormat.COMPACT).getColumnWidth();
        return tableWidth == 0.0 || tableWidth > 600 ? width : Math.min(width, 110);
    }

    private static double getFilenameWidth(TableView<?> tableView) {
        var sum = tableView.getColumns().stream()
                        .filter(tableColumn -> tableColumn.isVisible()
                                && tableView.getColumns().indexOf(tableColumn) != 0)
                        .mapToDouble(value -> value.getPrefWidth())
                        .sum()
                + 7;
        return Math.max(200, tableView.getWidth() - sum);
    }

    @SneakyThrows
    private String formatOwner(BrowserEntry param) {
        FileInfo.Unix unix = param.getRawFileEntry().resolved().getInfo() instanceof FileInfo.Unix u ? u : null;
        if (unix == null) {
            return null;
        }

        if (unix.getUid() == null && unix.getGid() == null && unix.getUser() == null && unix.getGroup() == null) {
            return null;
        }

        var m = fileList.getFileSystemModel();
        var v = m.getFileSystem().getShell().isPresent()
                ? m.getFileSystem().getShell().get().view()
                : null;

        var user = unix.getUser() != null
                ? unix.getUser()
                : v != null ? v.getPasswdFile().getUsers().getOrDefault(unix.getUid(), "?") : null;
        var group = unix.getGroup() != null
                ? unix.getGroup()
                : v != null ? v.getGroupFile().getGroups().getOrDefault(unix.getGid(), "?") : null;
        // Always use strings so that the ids can be compared below
        String uid = unix.getUid() != null
                ? String.valueOf(unix.getUid())
                : v != null ? v.getPasswdFile().getUidForUserIfPresent(user).map(String::valueOf).orElse(null) : null;
        String gid = unix.getGid() != null
                ? String.valueOf(unix.getGid())
                : v != null ? v.getGroupFile().getGidForGroupIfPresent(group).map(String::valueOf).orElse(null) : null;

        var userFormat = formatOwnerPart(user, uid);
        var groupFormat = formatOwnerPart(group, gid);

        if (uid != null && uid.equals(gid) && Objects.equals(user, group)) {
            return userFormat;
        }

        if (uid == null && gid == null && user != null && user.equals(group)) {
            return userFormat;
        }

        return userFormat + "  / " + groupFormat;
    }

    private static String formatOwnerPart(String name, String id) {
        if (name == null && id == null) {
            return "?";
        }

        // Show an unknown name or id as ? if the other one is known
        return (name != null ? name : "?") + " [" + (id != null ? id : "?") + "]";
    }

    private void prepareTypedSelectionModel(TableView<BrowserEntry> table) {
        AtomicReference<Instant> lastFail = new AtomicReference<>();
        table.addEventHandler(KeyEvent.KEY_PRESSED, event -> {
            updateTypedSelection(table, lastFail, event, false);
        });

        table.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            typedSelection.set(null);
            lastFail.set(null);
        });

        fileList.getFileSystemModel().getCurrentPath().addListener((observable, oldValue, newValue) -> {
            typedSelection.set(null);
            lastFail.set(null);
        });

        table.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                typedSelection.set(null);
                lastFail.set(null);
            }
        });
    }

    private void updateTypedSelection(
            TableView<BrowserEntry> table, AtomicReference<Instant> lastType, KeyEvent event, boolean recursive) {
        var typed = event.getText();
        if (typed.isEmpty()) {
            return;
        }

        if (event.isControlDown() || event.isShiftDown() || event.isAltDown() || event.isMetaDown()) {
            return;
        }

        if (typedSelection.get() == null && typed.equals(" ")) {
            return;
        }

        var updated = (typedSelection.get() != null ? typedSelection.get() : "") + typed;
        var found = fileList.getShown().getValue().stream()
                .filter(browserEntry -> browserEntry.getFileName().toLowerCase(Locale.ROOT).startsWith(updated.toLowerCase(Locale.ROOT)))
                .findFirst();
        if (found.isEmpty()) {
            if (typedSelection.get() == null) {
                return;
            }

            var inCooldown = lastType.get() != null
                    && Duration.between(lastType.get(), Instant.now()).toMillis() < 1000;
            if (inCooldown) {
                lastType.set(Instant.now());
                event.consume();
            } else {
                lastType.set(null);
                typedSelection.set(null);
                table.getSelectionModel().clearSelection();
                if (!recursive) {
                    updateTypedSelection(table, lastType, event, true);
                }
            }
            return;
        }

        lastType.set(Instant.now());
        typedSelection.set(updated);
        table.scrollTo(found.get());
        table.getSelectionModel().clearAndSelect(fileList.getShown().getValue().indexOf(found.get()));
        event.consume();
    }

    private void prepareTableSelectionModel(TableView<BrowserEntry> table) {
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.getSelectionModel().setCellSelectionEnabled(false);

        var updateFromModel = new BooleanScope(new SimpleBooleanProperty());
        table.getSelectionModel().getSelectedItems().addListener((ListChangeListener<? super BrowserEntry>) c -> {
            if (updateFromModel.get()) {
                return;
            }

            try (var ignored = updateFromModel) {
                // Attempt to preserve ordering. Works at least when selecting single entries
                var existing = new HashSet<>(fileList.getSelection());
                c.getList().forEach(browserEntry -> {
                    if (!existing.contains(browserEntry)) {
                        fileList.getSelection().add(browserEntry);
                    }
                });
                var hashed = new HashSet<>(c.getList());
                fileList.getSelection().removeIf(browserEntry -> !hashed.contains(browserEntry));
            }
        });

        fileList.getSelection().addListener((ListChangeListener<? super BrowserEntry>) c -> {
            var existing = new HashSet<>(table.getSelectionModel().getSelectedItems());
            var toApply = new HashSet<>(c.getList());
            if (existing.equals(toApply)) {
                return;
            }

            Platform.runLater(() -> {
                var tableIndices = table.getSelectionModel().getSelectedItems().stream()
                        .mapToInt(entry -> table.getItems().indexOf(entry))
                        .toArray();
                var indices = c.getList().stream()
                        .mapToInt(entry -> table.getItems().indexOf(entry))
                        .toArray();
                if (Arrays.equals(indices, tableIndices)) {
                    return;
                }

                if (indices.length == 0) {
                    table.getSelectionModel().clearSelection();
                    return;
                }

                if (indices.length == 1) {
                    table.getSelectionModel().clearAndSelect(indices[0]);
                } else {
                    table.getSelectionModel().clearSelection();
                    table.getSelectionModel().selectIndices(indices[0], indices);
                }
            });
        });
    }

    private void prepareTableShortcuts(TableView<BrowserEntry> table) {
        table.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            // Don't apply actions while renaming
            if (fileList.getEditing().getValue() != null) {
                return;
            }

            var selected = fileList.getSelection();
            var action = BrowserMenuProviders.getFlattened(fileList.getFileSystemModel(), selected).stream()
                    .filter(browserAction -> browserAction.isApplicable(fileList.getFileSystemModel(), selected)
                            && browserAction.isActive(fileList.getFileSystemModel()))
                    .filter(browserAction -> browserAction.getShortcut() != null)
                    .filter(browserAction -> browserAction.getShortcut().match(event))
                    .findAny();
            action.ifPresent(browserAction -> {
                // Prevent concurrent modification by creating copy on platform thread
                var selectionCopy = new ArrayList<>(selected);
                browserAction.execute(fileList.getFileSystemModel(), selectionCopy);
                ContextMenuWrapper.hideAll();
                event.consume();
            });
            if (action.isPresent()) {
                return;
            }

            if (event.getCode() == KeyCode.ESCAPE) {
                table.getSelectionModel().clearSelection();
                event.consume();
            }
        });
    }

    private void prepareTableEntries(TableView<BrowserEntry> table) {
        var emptyEntry = new BrowserFileListCompEntry(table, table, null, fileList);
        table.setOnMouseClicked(event -> {
            emptyEntry.onMouseClick(event);
        });
        // The name cells handle this key if there is a selection
        InputHelper.onMenuKey(table, true, event -> {
            if (fileList.getEditing().getValue() != null || !fileList.getSelection().isEmpty()) {
                return;
            }

            if (!ContextMenuWrapper.hideAll()) {
                var bounds = table.localToScreen(table.getBoundsInLocal());
                emptyEntry
                        .getContextMenu()
                        .show(table, bounds.getMinX() + bounds.getWidth() / 4, bounds.getCenterY());
            }
            event.consume();
        });
        table.setOnMouseDragEntered(event -> {
            emptyEntry.onMouseDragEntered(event);
        });
        table.setOnDragOver(event -> {
            emptyEntry.onDragOver(event);
        });
        table.setOnDragEntered(event -> {
            emptyEntry.onDragEntered(event);
        });
        table.setOnDragDetected(event -> {
            emptyEntry.startDrag(event);
        });
        table.setOnDragExited(event -> {
            emptyEntry.onDragExited(event);
        });
        table.setOnDragDropped(event -> {
            emptyEntry.onDragDrop(event);
        });
        table.setOnDragDone(event -> {
            emptyEntry.onDragDone(event);
        });

        // Don't let the list view see this event
        // otherwise it unselects everything as it doesn't understand shift clicks
        table.addEventFilter(MouseEvent.MOUSE_CLICKED, t -> {
            if (t.getButton() == MouseButton.PRIMARY && t.isShiftDown() && t.getClickCount() == 1) {
                t.consume();
            }
        });

        table.setRowFactory(param -> {
            TableRow<BrowserEntry> row = new TableRow<>();
            row.accessibleTextProperty()
                    .bind(Bindings.createStringBinding(
                            () -> {
                                return row.getItem() != null ? row.getItem().getFileName() : null;
                            },
                            row.itemProperty()));
            row.focusTraversableProperty()
                    .bind(Bindings.createBooleanBinding(
                            () -> {
                                return row.getItem() != null;
                            },
                            row.itemProperty()));
            var listEntry = Bindings.createObjectBinding(
                    () -> new BrowserFileListCompEntry(table, row, row.getItem(), fileList), row.itemProperty());

            // Don't let the list view see this event
            // otherwise it unselects everything as it doesn't understand shift clicks
            row.addEventFilter(MouseEvent.MOUSE_PRESSED, t -> {
                if (t.getButton() == MouseButton.PRIMARY && t.isShiftDown()) {
                    listEntry.get().onMouseShiftClick(t);
                }
            });

            row.itemProperty().addListener((observable, oldValue, newValue) -> {
                row.pseudoClassStateChanged(DRAG_OVER, false);
            });

            row.itemProperty().addListener((observable, oldValue, newValue) -> {
                row.pseudoClassStateChanged(EMPTY, newValue == null);
                row.pseudoClassStateChanged(
                        FILE, newValue != null && newValue.getRawFileEntry().getKind() != FileKind.DIRECTORY);
                row.pseudoClassStateChanged(
                        FOLDER, newValue != null && newValue.getRawFileEntry().getKind() == FileKind.DIRECTORY);
            });

            Listeners.attachWithScene(row, fileList.getDraggedOverDirectory(), newValue -> {
                row.pseudoClassStateChanged(DRAG_OVER, newValue != null && newValue == row.getItem());
            });

            Listeners.attachWithScene(row, fileList.getDraggedOverEmpty(), newValue -> {
                table.pseudoClassStateChanged(DRAG_INTO_CURRENT, newValue);
            });

            row.setOnMouseClicked(event -> {
                listEntry.get().onMouseClick(event);
            });
            row.setOnMouseDragEntered(event -> {
                listEntry.get().onMouseDragEntered(event);
            });
            row.setOnDragEntered(event -> {
                listEntry.get().onDragEntered(event);
            });
            row.setOnDragOver(event -> {
                borderScroll(table, event);
                listEntry.get().onDragOver(event);
            });
            row.setOnDragDetected(event -> {
                listEntry.get().startDrag(event);
            });
            row.setOnDragExited(event -> {
                listEntry.get().onDragExited(event);
            });
            row.setOnDragDropped(event -> {
                listEntry.get().onDragDrop(event);
            });
            row.setOnDragDone(event -> {
                listEntry.get().onDragDone(event);
            });

            return row;
        });
    }

    private void prepareTableChanges(
            TableView<BrowserEntry> table,
            TableColumn<BrowserEntry, String> filenameCol,
            TableColumn<BrowserEntry, Instant> mtimeCol,
            TableColumn<BrowserEntry, String> modeCol,
            TableColumn<BrowserEntry, String> ownerCol) {
        var lastDir = new SimpleObjectProperty<FileEntry>();
        BiConsumer<List<BrowserEntry>, List<BrowserEntry>> updateHandler = (o, n) -> {
            PlatformThread.runLaterIfNeeded(() -> {
                // Optimization for single entry updates
                if (o != null && n != null && o.size() == n.size()) {
                    var left = new HashSet<>(n);
                    o.forEach(left::remove);
                    if (left.size() == 1) {
                        var updatedEntry = left.iterator().next();
                        var found = o.stream()
                                .filter(browserEntry -> browserEntry
                                        .getRawFileEntry()
                                        .getPath()
                                        .equals(updatedEntry.getRawFileEntry().getPath()))
                                .findFirst();
                        if (found.isPresent()) {
                            var index = table.getItems().indexOf(found.get());
                            // The updated entry might have moved in the sort order, e.g. when sorting by date
                            // Then the table order has to be fully updated to match the shown list
                            if (index != -1 && index == n.indexOf(updatedEntry)) {
                                table.refresh();
                                table.getItems().set(index, updatedEntry);
                                return;
                            }

                            if (index == -1) {
                                return;
                            }
                        }
                    }
                }

                table.setDisable(true);
                var newItems = new ArrayList<>(fileList.getShown().getValue());
                table.getItems().clear();

                var hasModifiedDate = newItems.size() == 0
                        || newItems.stream()
                                .anyMatch(entry -> entry.getRawFileEntry().getDate() != null);
                if (!hasModifiedDate) {
                    mtimeCol.setVisible(false);
                } else {
                    mtimeCol.setVisible(true);
                }

                var hasOwner = fileList.getAll().getValue().stream()
                        .map(browserEntry -> formatOwner(browserEntry))
                        .anyMatch(s -> s != null);
                if (hasOwner) {
                    // Short values like numeric ids would otherwise make the column narrower than its header
                    ownerCol.setPrefWidth(Math.max(
                            100,
                            fileList.getAll().getValue().stream()
                                    .map(browserEntry -> formatOwner(browserEntry))
                                    .map(s -> s != null ? s.length() * 9 : 0)
                                    .max(Comparator.naturalOrder())
                                    .orElse(150)));
                } else {
                    ownerCol.setPrefWidth(0);
                }

                if (!fileList.getFileSystemModel().getFileSystem().supportsModeColumn()) {
                    modeCol.setVisible(false);
                } else {
                    modeCol.setVisible(table.getWidth() > 600);
                }

                if (!fileList.getFileSystemModel().getFileSystem().supportsOwnerColumn()) {
                    ownerCol.setVisible(false);
                } else {
                    if (table.getWidth() > 1000) {
                        ownerCol.setVisible(hasOwner);
                    } else if (!hasOwner) {
                        ownerCol.setVisible(false);
                    }
                }

                // Sort the list ourselves as sorting the table would incur a lot of cell updates
                var obs = FXCollections.observableList(newItems);
                table.getItems().setAll(obs);

                var width = getFilenameWidth(table);
                filenameCol.setPrefWidth(width);

                TableViewSkin<?> skin = (TableViewSkin<?>) table.getSkin();
                var currentDirectory = fileList.getFileSystemModel().getCurrentDirectory();
                if (skin != null && !Objects.equals(lastDir.get(), currentDirectory)) {
                    VirtualFlow<?> flow = (VirtualFlow<?>) skin.getChildren().get(1);
                    ScrollBar vbar = (ScrollBar) flow.getChildrenUnmodifiable().get(2);
                    if (vbar.getValue() != 0.0) {
                        table.scrollTo(0);
                    }
                }
                lastDir.setValue(currentDirectory);
                table.setDisable(false);
            });
        };

        updateHandler.accept(null, null);
        fileList.getShown().addListener((observable, oldValue, newValue) -> {
            // Delay to prevent internal tableview exceptions when sorting
            var isSortChange = oldValue.size() == newValue.size() && new HashSet<>(oldValue).containsAll(newValue);
            if (isSortChange) {
                Platform.runLater(() -> {
                    updateHandler.accept(oldValue, newValue);
                });
            } else {
                updateHandler.accept(oldValue, newValue);
            }
        });
        fileList.getFileSystemModel().getCurrentPath().addListener((observable, oldValue, newValue) -> {
            if (oldValue == null) {
                updateHandler.accept(null, null);
            }
        });
    }

    private void borderScroll(TableView<?> tableView, DragEvent event) {
        TableViewSkin<?> skin = (TableViewSkin<?>) tableView.getSkin();
        if (skin == null) {
            return;
        }

        VirtualFlow<?> flow = (VirtualFlow<?>) skin.getChildren().get(1);
        ScrollBar vbar = (ScrollBar) flow.getChildrenUnmodifiable().get(2);

        if (!vbar.isVisible()) {
            return;
        }

        double proximity = 100;
        Bounds tableBounds = tableView.localToScene(tableView.getBoundsInLocal());
        double dragY = event.getSceneY();
        // Include table header as well in calculations
        double topYProximity = tableBounds.getMinY() + proximity + 20;
        double bottomYProximity = tableBounds.getMaxY() - proximity;

        // clamp new values between 0 and 1 to prevent scrollbar flicking around at the edges
        if (dragY < topYProximity) {
            var scrollValue = Math.min(topYProximity - dragY, 100) / 10000.0;
            vbar.setValue(Math.max(vbar.getValue() - scrollValue, 0));
        } else if (dragY > bottomYProximity) {
            var scrollValue = Math.min(dragY - bottomYProximity, 100) / 10000.0;
            vbar.setValue(Math.min(vbar.getValue() + scrollValue, 1.0));
        }
    }

    private static class FileSizeCell extends TableCell<BrowserEntry, String> {

        public FileSizeCell() {
            getStyleClass().add("file-detail-cell");
        }

        @Override
        protected void updateItem(String fileSize, boolean empty) {
            super.updateItem(fileSize, empty);
            if (empty || getTableRow() == null || getTableRow().getItem() == null) {
                setText(null);
            } else {
                if (fileSize != null) {
                    try {
                        var l = Long.parseLong(fileSize);
                        setText(byteCount(l));
                    } catch (NumberFormatException e) {
                        setText(fileSize);
                    }
                } else {
                    setText(null);
                }
            }
        }
    }

    private static class FileModeCell extends TableCell<BrowserEntry, String> {

        @Override
        protected void updateItem(String mode, boolean empty) {
            super.updateItem(mode, empty);
            if (empty || getTableRow() == null || getTableRow().getItem() == null) {
                setText(null);
            } else {
                setText(mode);
            }
        }
    }

    private static class FileOwnerCell extends TableCell<BrowserEntry, String> {

        public FileOwnerCell() {
            setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        }

        @Override
        protected void updateItem(String owner, boolean empty) {
            super.updateItem(owner, empty);
            if (empty || getTableRow() == null || getTableRow().getItem() == null) {
                setText(null);
            } else {
                setText(owner);
            }
        }
    }

    private static class FileTimeCell extends TableCell<BrowserEntry, Instant> {

        public FileTimeCell() {
            getStyleClass().add("file-detail-cell");
        }

        @Override
        protected void updateItem(Instant fileTime, boolean empty) {
            super.updateItem(fileTime, empty);
            if (empty) {
                setText(null);
            } else {
                var format = AppPrefs.get().fileBrowserDateFormat().getValue();
                if (format == null) {
                    format = FileBrowserDateFormat.COMPACT;
                }
                setText(
                        fileTime != null
                                ? format.format(fileTime.atZone(ZoneId.systemDefault()).toLocalDateTime())
                                : "");
            }
        }
    }
}
