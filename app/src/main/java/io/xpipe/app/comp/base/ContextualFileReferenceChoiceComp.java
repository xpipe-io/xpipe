package io.xpipe.app.comp.base;

import io.xpipe.app.browser.BrowserFileChooserSessionComp;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.FileSystemStore;
import io.xpipe.app.util.ContextualFileReference;
import io.xpipe.app.util.FilePath;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.scene.control.ListCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import lombok.Setter;
import lombok.Value;
import org.kordamp.ikonli.javafx.FontIcon;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

public class ContextualFileReferenceChoiceComp extends RegionBuilder<HBox> {

    private final Property<DataStoreEntryRef<? extends FileSystemStore>> fileSystem;
    private final Property<FilePath> filePath;
    private final ContextualFileReferenceSync sync;
    private final List<PreviousFileReference> previousFileReferences;
    private final Predicate<DataStoreEntry> filter;
    private final boolean directory;

    @Setter
    private ObservableValue<FilePath> prompt;

    public <T extends FileSystemStore> ContextualFileReferenceChoiceComp(
            ObservableValue<DataStoreEntryRef<T>> fileSystem,
            Property<FilePath> filePath,
            ContextualFileReferenceSync sync,
            List<PreviousFileReference> previousFileReferences,
            Predicate<DataStoreEntry> filter,
            boolean directory) {
        this.sync = sync;
        this.previousFileReferences = previousFileReferences;
        this.filter = filter;
        this.directory = directory;
        this.fileSystem = new SimpleObjectProperty<>();
        fileSystem.subscribe(val -> {
            this.fileSystem.setValue(val);
        });
        this.filePath = filePath;
    }

    @Override
    public HBox createSimple() {
        var suggestions = new ArrayList<>(previousFileReferences);
        if (sync != null) {
            suggestions.addAll(sync.getExistingFiles());
        }
        var path = suggestions.isEmpty() ? createTextField() : createComboBox(suggestions);
        var busy = new SimpleBooleanProperty();
        var fileBrowseButton = new ButtonComp(null, new FontIcon("mdi2f-folder-open-outline"), () -> {
            var replacement = ProcModuleProvider.get().replace(fileSystem.getValue());
            BrowserFileChooserSessionComp.open(
                    () -> replacement,
                    () -> filePath.getValue() != null ? filePath.getValue().getParent() : null,
                    fileStore -> {
                        if (fileStore != null) {
                            filePath.setValue(fileStore.getPath());
                        }
                    },
                    false,
                    directory,
                    filter,
                    busy);
        });
        fileBrowseButton.describe(d -> d.nameKey(directory ? "browseDirectory" : "browseFile"));
        fileBrowseButton.disable(busy);

        var gitShareButton = new ButtonComp(null, new FontIcon("mdi2g-git"), () -> {
            sync.syncFile(filePath.getValue()).ifPresent(synced -> {
                Platform.runLater(() -> {
                    filePath.setValue(synced);
                });
            });
        });
        gitShareButton.style("git-sync-file-button");
        gitShareButton.describe(d -> d.nameKey("gitShareFileTooltip"));
        gitShareButton.disable(Bindings.createBooleanBinding(
                () -> {
                    return filePath.getValue() == null
                            || ContextualFileReference.of(filePath.getValue()).isInDataDirectory();
                },
                filePath));

        var nodes = new ArrayList<BaseRegionBuilder<?, ?>>();
        nodes.add(path);
        nodes.add(fileBrowseButton);
        if (sync != null) {
            nodes.add(gitShareButton);
        }
        var layout = new InputGroupComp(nodes).setMainReference(path).apply(struc -> struc.setFillHeight(true));

        layout.apply(struc -> {
            struc.focusedProperty().addListener((observable, oldValue, newValue) -> {
                if (newValue) {
                    struc.getChildren().getFirst().requestFocus();
                }
            });
        });

        return layout.build();
    }

    private BaseRegionBuilder<?, ?> createComboBox(List<PreviousFileReference> suggestions) {
        var items = FXCollections.<String>observableArrayList();
        // The suggestions are all local files, and the file system can change while this is shown
        fileSystem.subscribe(fs -> {
            var local = fs == null || fs.get().equals(DataStorage.get().local());
            var available = local
                    ? suggestions.stream().map(ref -> ref.getPath().toString()).toList()
                    : List.<String>of();
            PlatformThread.runLaterIfNeeded(() -> {
                // The combo box clears its value if the selected item is removed
                var current = filePath.getValue();
                items.setAll(available);
                filePath.setValue(current);
            });
        });
        var prop = new SimpleStringProperty();
        Listeners.subscribeWeak(prop, filePath, (p, s) -> PlatformThread.runLaterIfNeeded(() -> {
            p.set(s != null ? s.toString() : null);
        }));
        var combo = new ComboTextFieldComp(prop, items, () -> {
            return new ListCell<>() {
                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    if (empty) {
                        return;
                    }

                    var display = suggestions.stream()
                            .filter(ref -> ref.path.toString().equals(item))
                            .findFirst()
                            .map(previousFileReference -> previousFileReference.getDisplayName())
                            .orElse(item);
                    setText(display);
                }
            };
        });
        combo.setPrompt(Bindings.createStringBinding(
                () -> {
                    return filePath.getValue() != null ? filePath.getValue().toString() : null;
                },
                filePath));
        combo.apply(struc -> {
            // The combo box updates its value on every key press, so wait until a typed path is complete
            prop.addListener((observable, oldValue, newValue) -> {
                if (!struc.isFocused() || items.contains(newValue)) {
                    filePath.setValue(parsePath(newValue));
                }
            });

            struc.focusedProperty().addListener((observable, oldValue, newValue) -> {
                if (!newValue) {
                    filePath.setValue(parsePath(prop.getValue()));
                }
            });
        });
        combo.hgrow();
        return combo;
    }

    private BaseRegionBuilder<?, ?> createTextField() {
        var prop = new SimpleStringProperty();
        Listeners.subscribeWeak(prop, filePath, (p, s) -> PlatformThread.runLaterIfNeeded(() -> {
            p.set(s != null ? s.toString() : null);
        }));
        var fileNameComp = new TextFieldComp(prop).apply(struc -> HBox.setHgrow(struc, Priority.ALWAYS));

        fileNameComp.apply(struc -> {
            if (prompt != null) {
                prompt.subscribe(filePath -> {
                    PlatformThread.runLaterIfNeeded(() -> {
                        struc.setPromptText(filePath != null ? filePath.toString() : null);
                    });
                });
            }

            prop.addListener((observable, oldValue, newValue) -> {
                if (!struc.isFocused()) {
                    filePath.setValue(parsePath(newValue));
                }
            });

            struc.focusedProperty().addListener((observable, oldValue, newValue) -> {
                if (!newValue) {
                    filePath.setValue(parsePath(prop.getValue()));
                }
            });
        });

        return fileNameComp;
    }

    private static FilePath parsePath(String s) {
        if (s == null) {
            return null;
        }

        var stripped = s.strip();
        // Pasted paths are often quoted, e.g. by the copy as path action on Windows
        var quoted = stripped.length() > 1
                && ((stripped.startsWith("\"") && stripped.endsWith("\""))
                        || (stripped.startsWith("'") && stripped.endsWith("'")));
        if (quoted) {
            stripped = stripped.substring(1, stripped.length() - 1).strip();
        }
        return !stripped.isEmpty() ? FilePath.of(stripped) : null;
    }

    @Value
    public static class PreviousFileReference {

        String displayName;
        Path path;

        public static PreviousFileReference of(Path file) {
            return new PreviousFileReference(file.toString(), file);
        }
    }
}
