package io.xpipe.app.browser;

import io.xpipe.app.browser.file.BrowserEntry;
import io.xpipe.app.browser.file.BrowserFileSystemTabModel;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.fs.FileSystem;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.FileSystemStore;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.FailableFunction;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.FileReference;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

@Getter
public class BrowserFileChooserSessionModel extends BrowserAbstractSessionModel<BrowserFileSystemTabModel> {

    private final ObservableList<BrowserEntry> fileSelection = FXCollections.observableArrayList();
    private final boolean directory;

    @Setter
    private Consumer<List<FileReference>> onFinish;

    public BrowserFileChooserSessionModel(boolean directory) {
        this.directory = directory;
        selectedEntry.addListener((modelObservable, oldModel, newModel) -> {
            // Entries of the previous system must not be returned for the new one
            fileSelection.clear();
            if (newModel == null) {
                return;
            }

            newModel.getFileList().getSelection().addListener((ListChangeListener<? super BrowserEntry>) c -> {
                // The listener stays registered on a model that has been replaced by another system
                if (selectedEntry.getValue() != newModel) {
                    return;
                }

                var updated = newModel.getFileList()
                        .getSelection()
                        .filtered(browserEntry -> (directory
                                        && browserEntry.getRawFileEntry().getKind() == FileKind.DIRECTORY)
                                || (!directory && browserEntry.getRawFileEntry().getKind() != FileKind.DIRECTORY));
                if (!updated.isEmpty()) {
                    fileSelection.setAll(updated);
                } else if (directory && newModel.getCurrentDirectory() != null) {
                    fileSelection.setAll(new BrowserEntry(newModel.getCurrentDirectory(), newModel.getFileList()));
                } else {
                    fileSelection.clear();
                }
            });

            if (directory) {
                if (newModel.getCurrentDirectory() != null) {
                    fileSelection.setAll(new BrowserEntry(newModel.getCurrentDirectory(), newModel.getFileList()));
                }
                newModel.getCurrentPath().addListener((observable, oldValue, newValue) -> {
                    if (selectedEntry.getValue() != newModel) {
                        return;
                    }

                    if (newModel.getCurrentDirectory() != null) {
                        fileSelection.setAll(new BrowserEntry(newModel.getCurrentDirectory(), newModel.getFileList()));
                    } else {
                        fileSelection.clear();
                    }
                });
            }
        });
    }

    public void finishChooser() {
        var chosen = new ArrayList<>(
                fileSelection.stream().map(be -> be.getRawFileEntry().getPath()).toList());

        synchronized (BrowserFileChooserSessionModel.this) {
            var open = selectedEntry.getValue();
            if (open != null) {
                if (chosen.isEmpty() && directory) {
                    var current = open.getCurrentDirectory();
                    if (current != null) {
                        chosen.add(current.getPath());
                    }
                }

                ThreadHelper.runAsync(() -> {
                    open.close();
                });
            }
        }

        var stores = chosen.stream()
                .map(entry -> new FileReference(selectedEntry.getValue().getEntry(), entry))
                .toList();
        onFinish.accept(stores);
    }

    public void closeFileSystem() {
        synchronized (BrowserFileChooserSessionModel.this) {
            var open = selectedEntry.getValue();
            if (open != null) {
                ThreadHelper.runAsync(() -> {
                    open.close();
                });
            }
        }
    }

    public void openFileSystemAsync(
            DataStoreEntryRef<? extends FileSystemStore> store,
            FailableFunction<DataStoreEntryRef<FileSystemStore>, FileSystem, Exception> customFileSystemFactory,
            FailableFunction<BrowserFileSystemTabModel, FilePath, Exception> path,
            BooleanProperty externalBusy) {
        if (store == null) {
            return;
        }

        ThreadHelper.runFailableAsync(() -> {
            BrowserFileSystemTabModel model;

            try (var ignored =
                    new BooleanScope(externalBusy != null ? externalBusy : new SimpleBooleanProperty()).start()) {
                model = new BrowserFileSystemTabModel(
                        this,
                        store,
                        customFileSystemFactory != null
                                ? customFileSystemFactory
                                : ref -> ref.getStore().createFileSystem());
                model.init();
                BrowserFileSystemTabModel previous;
                // Prevent multiple calls from interfering with each other
                synchronized (BrowserFileChooserSessionModel.this) {
                    previous = selectedEntry.getValue();
                    selectedEntry.setValue(model);
                    sessionEntries.add(model);
                }

                // The chooser only shows one system at a time
                if (previous != null) {
                    ThreadHelper.runAsync(() -> {
                        closeSync(previous);
                    });
                }

                if (path != null) {
                    var initialPath = path.apply(model);
                    if (initialPath != null) {
                        model.initWithGivenDirectory(initialPath.toDirectory());
                        return;
                    }
                }
                model.initWithDefaultDirectory();
            }
        });
    }
}
