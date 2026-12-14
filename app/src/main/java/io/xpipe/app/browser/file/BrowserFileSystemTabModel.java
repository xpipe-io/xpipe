package io.xpipe.app.browser.file;

import io.xpipe.app.action.ActionProvider;
import io.xpipe.app.platform.GlobalBooleanProperty;
import io.xpipe.app.platform.GlobalObjectProperty;
import io.xpipe.app.platform.GlobalStringProperty;
import io.xpipe.app.browser.BrowserAbstractSessionModel;
import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.browser.BrowserStoreSessionTab;
import io.xpipe.app.browser.action.impl.TransferFilesActionProvider;
import io.xpipe.app.browser.menu.BrowserMenuItemProvider;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.ext.*;
import io.xpipe.app.fs.FileEntry;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.fs.FileSystem;
import io.xpipe.app.fs.WrapperFileSystem;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.*;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.FileSystemStore;
import io.xpipe.app.terminal.*;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.FailableFunction;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import lombok.Getter;
import lombok.NonNull;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Getter
public final class BrowserFileSystemTabModel extends BrowserStoreSessionTab<FileSystemStore> {

    private static boolean wasTerminalDocked;

    // The Global properties are changed by background threads while tab comps add and remove listeners
    private final Property<String> filter = new GlobalStringProperty();
    private final BrowserFileListModel fileList;
    private final ReadOnlyObjectWrapper<FilePath> currentPath = new ReadOnlyObjectWrapper<>();
    private final BrowserFileSystemHistory history = new BrowserFileSystemHistory();
    private final ObservableBooleanValue inOverview = Bindings.createBooleanBinding(
            () -> {
                return currentPath.get() == null;
            },
            currentPath);
    private final ObservableList<UUID> terminalRequests = FXCollections.synchronizedObservableList(FXCollections.observableArrayList());
    private final BooleanProperty transferCancelled = new GlobalBooleanProperty();
    private final Property<BrowserTransferProgress> progress = new GlobalObjectProperty<>();
    private final ObservableList<BrowserTransferProgress> progressesIntervalHistory =
            FXCollections.observableArrayList();
    private final LongProperty progressTransferSpeed = new SimpleLongProperty();
    private final Property<Duration> progressRemaining = new GlobalObjectProperty<>();
    private final FailableFunction<DataStoreEntryRef<FileSystemStore>, FileSystem, Exception> fileSystemFactory;
    private final StringProperty fileSystemNameSuffix = new SimpleStringProperty();
    private WrapperFileSystem fileSystem;
    private BrowserFileSystemSavedState savedState;
    private boolean transferActive;

    public BrowserFileSystemTabModel(
            BrowserAbstractSessionModel<?> model,
            DataStoreEntryRef<? extends FileSystemStore> entry,
            FailableFunction<DataStoreEntryRef<FileSystemStore>, FileSystem, Exception> fileSystemFactory) {
        super(model, entry);
        this.fileList = new BrowserFileListModel(this);
        this.fileSystemFactory = fileSystemFactory;
    }

    @Override
    public ObservableValue<String> getName() {
        var name = super.getName();
        return Bindings.createStringBinding(() -> {
            var suffix = fileSystemNameSuffix.get();
            return name.getValue() + (suffix != null ? " [" + suffix + "]" : "");
        }, name, fileSystemNameSuffix);
    }

    public synchronized void updateProgress(BrowserTransferProgress n) {
        // Every transfer operation ends with a null progress, also on failure
        // File chooser dialogs have no browser sidebar entry to show this on
        if ((n == null) == transferActive && browserModel instanceof BrowserFullSessionModel full) {
            transferActive = n != null;
            if (transferActive) {
                full.transferStarted();
            } else {
                full.transferFinished();
            }
        }

        if (n == null) {
            progress.setValue(null);
            progressesIntervalHistory.clear();
            progressTransferSpeed.setValue(0);
            return;
        }

        if (n.getTransferred() == 0) {
            progress.setValue(n);
            return;
        }

        var changedHistory = false;
        if (progress.getValue() != null) {
            var last = progressesIntervalHistory.isEmpty()
                    ? Instant.EPOCH
                    : progressesIntervalHistory.getLast().getTimestamp();
            var elapsed = Duration.between(last, n.getTimestamp());
            if (elapsed.toMillis() >= 1000) {
                progressesIntervalHistory.add(progress.getValue());
                changedHistory = true;
            }
        }

        progress.setValue(n);
        if (progressesIntervalHistory.isEmpty()) {
            return;
        }

        if (changedHistory && progressesIntervalHistory.size() >= 2) {
            var speed = BrowserTransferProgress.estimateTransferSpeed(progressesIntervalHistory, n);
            progressTransferSpeed.setValue(speed);
            var remaining = n.getTotal() - n.getTransferred();
            var estimate = remaining / (double) speed;

            var newDuration = Duration.ofMillis((long) (estimate * 1000.0));
            var smooth = progressRemaining.getValue() != null
                    && progressRemaining.getValue().toSeconds() + 1 == newDuration.toSeconds();
            if (!smooth) {
                progressRemaining.setValue(newDuration);
            }
        }
    }

    public ObservableValue<BrowserTransferProgress> getProgress() {
        return progress;
    }

    public Optional<FileEntry> findFile(FilePath path) {
        return getFileList().getAll().getValue().stream()
                .filter(browserEntry -> browserEntry.getFileName().equals(path.toString())
                        || browserEntry.getRawFileEntry().getPath().equals(path))
                .findFirst()
                .map(browserEntry -> browserEntry.getRawFileEntry());
    }

    @Override
    public BaseRegionBuilder<?, ?> comp() {
        return new BrowserFileSystemTabComp(this, true);
    }

    @Override
    public boolean canImmediatelyClose() {
        if (fileSystem.getShell().isEmpty()
                || !fileSystem.getShell().get().getLock().isLocked()) {
            return true;
        }

        return progress.getValue() == null || progress.getValue().done();
    }

    @Override
    public void init() throws Exception {
        BooleanScope.executeExclusive(busy, () -> {
            var fs = new WrapperFileSystem(fileSystemFactory.apply(getEntry().asNeeded()));
            try {
                Platform.runLater(() -> {
                    getFileSystemNameSuffix().set(fs.getSuffix());
                });
                if (fs.getShell().isPresent()) {
                    ProcModuleProvider.get().withDefaultScripts(fs.getShell().get());
                }
                fs.open();

                // Listen to kill after init as the shell might get killed during init for certain reasons
                if (fs.getRawShellControl().isPresent()) {
                    fs.getRawShellControl().get().onKill(() -> {
                        browserModel.closeAsync(this);
                    });
                }
                this.fileSystem = fs;

                // Cache for later usage
                if (fs.getShell().isPresent()) {
                    fs.getShell().get().view().getPasswdFile();
                    fs.getShell().get().view().getGroupFile();
                }

                for (var a : ActionProvider.ALL) {
                    if (a instanceof BrowserMenuItemProvider ba) {
                        ba.init(this);
                    }
                }
            } catch (Exception e) {
                fs.close();
                throw e;
            }
        });
        this.savedState = BrowserFileSystemSavedState.loadForStore(this);
    }

    @Override
    public void close() {
        BooleanScope.executeExclusive(busy, () -> {
            var current = currentPath.getValue();
            if (savedState != null && current != null) {
                savedState.cd(current);
                BrowserHistorySavedStateImpl.get()
                        .add(new BrowserHistorySavedState.Entry(getEntry().get().getUuid(), current));
                BrowserHistorySavedStateImpl.get().save();
            }
            try {
                fileSystem.close();
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable(e).handle();
            }
        });
    }

    public void startIfNeeded() throws Exception {
        fileSystem.reinitIfNeeded();
    }

    public void killTransfer() {
        transferCancelled.set(true);
    }

    public void refreshSync() {
        cdSyncWithoutCheck(currentPath.get());
    }

    public void refreshBrowserEntriesSync(List<BrowserEntry> entries) {
        refreshFileEntriesSync(
                entries.stream().map(BrowserEntry::getRawFileEntry).collect(Collectors.toList()));
    }

    public void refreshFileEntriesSync(List<FileEntry> entries) {
        if (fileList.getAll().getValue().size() < 10) {
            refreshSync();
            return;
        }

        if (entries.size() > 10 && fileList.getAll().getValue().size() < 100) {
            refreshSync();
            return;
        }

        var all = new ArrayList<FileEntry>();
        all.addAll(entries);
        for (BrowserEntry browserEntry : fileList.getAll().getValue()) {
            var fe = browserEntry.getRawFileEntry();
            if (fe.getKind() == FileKind.LINK
                    && entries.stream()
                            .anyMatch(o -> o.getPath().equals(fe.resolved().getPath()))) {
                all.add(fe);
            }
        }

        for (FileEntry fileEntry : entries) {
            if (fileEntry.getKind() == FileKind.LINK) {
                all.add(fileEntry.resolved());
            }
        }

        try {
            for (var e : all) {
                var refresh = fileSystem.getFileInfo(fileSystem, e.getPath());
                fileList.updateEntry(e.getPath(), refresh.orElse(null));
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
    }

    public FileEntry getCurrentParentDirectory() {
        if (currentPath.get() == null) {
            return null;
        }

        var parent = currentPath.get().getParent();
        if (parent == null) {
            return null;
        }

        return new FileEntry(fileSystem, parent, null, null, null, FileKind.DIRECTORY);
    }

    public FileEntry getCurrentDirectory() {
        if (currentPath.get() == null) {
            return null;
        }

        return new FileEntry(fileSystem, currentPath.get(), null, null, null, FileKind.DIRECTORY);
    }

    public FilePath getTargetDirectoryPath(BrowserEntry fallbackFile) {
        if (getCurrentDirectory() != null) {
            return getCurrentDirectory().getPath();
        }

        return fallbackFile.getRawFileEntry().getPath().getParent();
    }

    public FileEntry getTargetDirectory(BrowserEntry fallbackFile) {
        if (getCurrentDirectory() != null) {
            return getCurrentDirectory();
        }

        return FileEntry.ofDirectory(
                getFileSystem(), fallbackFile.getRawFileEntry().getPath().getParent());
    }

    public void cdAsync(FilePath path) {
        cdAsync(path != null ? path.toString() : null);
    }

    public void cdAsync(String path) {
        ThreadHelper.runFailableAsync(() -> {
            BooleanScope.executeExclusive(busy, () -> {
                cdSync(path);
            });
        });
    }

    public void cdSync(String path) {
        cdSyncOrRetry(path, false).ifPresent(s -> cdSyncOrRetry(s, false));
    }

    private boolean shouldLaunchSplitTerminal() {
        if (!AppPrefs.get().enableFileBrowserTerminalDocking().get()) {
            return false;
        }

        if (OsType.ofLocal() != OsType.WINDOWS) {
            return false;
        }

        if (AppMainWindow.get().getStage().getWidth() <= 1380) {
            return false;
        }

        var term = AppPrefs.get().terminalType().getValue();
        if (term == null || term.getOpenFormat() == TerminalOpenFormat.TABBED) {
            return false;
        }

        if (!(browserModel instanceof BrowserFullSessionModel f)) {
            return false;
        }

        // Check if the right side is already occupied
        var existingSplit = f.getEffectiveRightTab().getValue();
        if (existingSplit == this) {
            return false;
        }
        if (existingSplit != null && !(existingSplit instanceof BrowserTerminalDockTabModel)) {
            return false;
        }

        return true;
    }

    public Optional<String> cdSyncOrRetry(String path, boolean customInput) {
        if (!fileSystem.isRunning()) {
            return Optional.empty();
        }

        var cps = currentPath.get() != null ? currentPath.get().toString() : null;
        if (Objects.equals(path, cps)) {
            return Optional.empty();
        }

        if (path == null) {
            savedState.cd(null);
            currentPath.set(null);
            fileList.setAll(Stream.of());
            return Optional.empty();
        }

        try {
            // Start shell in case we exited
            startIfNeeded();
        } catch (Exception ex) {
            ErrorEventFactory.fromThrowable(ex).handle();
            return Optional.ofNullable(cps);
        }

        // Fix common issues with paths
        var adjustedPath = BrowserFileSystemHelper.adjustPath(this, path);
        if (!Objects.equals(path, adjustedPath)) {
            return Optional.of(adjustedPath);
        }

        // Open UNC paths in another tab if needed
        if (handleUncPath(path)) {
            return Optional.ofNullable(cps);
        }

        // Evaluate optional expressions
        String evaluatedPath;
        if (customInput) {
            try {
                evaluatedPath = BrowserFileSystemHelper.evaluatePath(this, adjustedPath);
            } catch (Exception ex) {
                ErrorEventFactory.fromThrowable(ex).handle();
                return Optional.ofNullable(cps);
            }
        } else {
            evaluatedPath = adjustedPath;
        }

        if (evaluatedPath == null) {
            return Optional.empty();
        }

        // Handle commands typed into navigation bar
        if (customInput
                && !evaluatedPath.isBlank()
                && !FilePath.of(evaluatedPath).isAbsolute()
                && fileSystem.getShell().isPresent()) {
            var directory = currentPath.get();
            var name = adjustedPath;
            // Only match whole executable names, e.g. shutdown should not be treated as sh
            var firstWord = adjustedPath.strip().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
            ThreadHelper.runFailableAsync(() -> {
                if (ShellDialects.getStartableDialects().stream().anyMatch(dialect -> {
                    var executable = dialect.getExecutableName().toLowerCase(Locale.ROOT);
                    return firstWord.equals(executable) || firstWord.equals(executable + ".exe");
                })) {
                    var sub = fileSystem.getShell().get().subShell();
                    var open = new ShellOpenFunction() {

                        @Override
                        public CommandBuilder prepareWithoutInitCommand() {
                            return CommandBuilder.ofString(adjustedPath);
                        }

                        @Override
                        public CommandBuilder prepareWithInitCommand(@NonNull String command) {
                            return CommandBuilder.ofString(command);
                        }
                    };
                    sub.setDumbOpen(open);
                    sub.setTerminalOpen(open);
                    ThreadHelper.runFailableAsync(() -> {
                        BooleanScope.executeExclusive(busy, () -> {
                            try (var ignored = sub.start()) {
                                openTerminalSync(name, directory, sub, true);
                            }
                        });
                    });
                } else {
                    ThreadHelper.runFailableAsync(() -> {
                        BooleanScope.executeExclusive(busy, () -> {
                            openTerminalSync(
                                    name, directory, fileSystem.getShell().get().command(adjustedPath), true);
                        });
                    });
                }
            });
            return Optional.ofNullable(cps);
        }

        // Evaluate optional links
        FilePath resolvedPath;
        try {
            resolvedPath = BrowserFileSystemHelper.resolveDirectoryPath(this, FilePath.of(evaluatedPath), customInput);
        } catch (Exception ex) {
            ErrorEventFactory.fromThrowable(ex).handle();
            return Optional.ofNullable(cps);
        }

        if (!Objects.equals(path, resolvedPath.toString())) {
            return Optional.of(resolvedPath.toString());
        }

        try {
            BrowserFileSystemHelper.validateDirectoryPath(fileSystem, resolvedPath, true);
            cdSyncWithoutCheck(resolvedPath);
        } catch (Exception ex) {
            ErrorEventFactory.fromThrowable(ex).handle();
            return Optional.ofNullable(cps);
        }

        return Optional.empty();
    }

    private boolean handleUncPath(String path) {
        if (path.startsWith("\\\\")
                && getBrowserModel() instanceof BrowserFullSessionModel bm
                && getFileSystem()
                                .getShell()
                                .map(shellControl -> shellControl.getShellDialect())
                                .orElse(null)
                        == ShellDialects.CMD) {
            var env = ProcModuleProvider.get().subShellEnvironment(getEntry().asNeeded(), ShellDialects.POWERSHELL);
            var entry = DataStoreEntry.createNew("PowerShell", env);
            entry.setColor(DataStorage.get().getEffectiveColor(getEntry().get()));
            entry.setCategoryUuid(getEntry().get().getCategoryUuid());
            bm.openFileSystemAsync(entry.ref(), null, m -> FilePath.of(path), null);
            return true;
        } else {
            return false;
        }
    }

    private void cdSyncWithoutCheck(FilePath path) {

        // Assume that the path is normalized to improve performance!
        // path = FileSystemHelper.normalizeDirectoryPath(this, path);

        var loaded = loadFilesSync(path);
        if (loaded && path != null) {
            try {
                getFileSystem().cd(path);
            } catch (Exception e) {
                // This shouldn't happen as we checked the dir before
                ErrorEventFactory.fromThrowable(e).handle();
            }
        }
        filter.setValue(null);
        savedState.cd(path);
        history.updateCurrent(path);
        currentPath.set(path);
    }

    private boolean loadFilesSync(FilePath dir) {
        try {
            startIfNeeded();
            var fs = getFileSystem();
            if (dir != null) {
                var stream = fs.listFiles(fs, dir);
                fileList.setAll(stream);
            } else {
                fileList.setAll(Stream.of());
            }
            return true;
        } catch (Exception e) {
            fileList.setAll(Stream.of());
            ErrorEventFactory.fromThrowable(e).handle();
            return false;
        }
    }

    public void dropLocalFilesIntoAsync(FileEntry entry, List<Path> files) {
        ThreadHelper.runFailableAsync(() -> {
            BooleanScope.executeExclusive(busy, () -> {
                startIfNeeded();
                var op = BrowserFileTransferOperation.ofLocal(
                        entry, files, BrowserFileTransferMode.COPY, true, p -> updateProgress(p), transferCancelled);
                var action = TransferFilesActionProvider.Action.builder()
                        .operation(op)
                        .target(this.entry.asNeeded())
                        .build();
                // Might have been killed
                if (action.executeSync() && fileSystem != null && fileSystem.isRunning()) {
                    refreshSync();
                }
            });
        });
    }

    public void dropFilesIntoAsync(FileEntry target, List<FileEntry> files, BrowserFileTransferMode mode) {
        // We don't have to do anything in this case
        if (files.isEmpty()) {
            return;
        }

        ThreadHelper.runFailableAsync(() -> {
            BooleanScope.executeExclusive(busy, () -> {
                startIfNeeded();
                var op = new BrowserFileTransferOperation(
                        target, files, mode, true, this::updateProgress, transferCancelled);
                var action = TransferFilesActionProvider.Action.builder()
                        .operation(op)
                        .target(entry.asNeeded())
                        .build();
                action.executeSync();
                refreshSync();
            });
        });
    }

    public void duplicateFile(FileEntry entry) {
        // Technically we would have to create an action to allow confirmations for this
        // But in practice, this is almost a non mutable action, so we will save the effort
        ThreadHelper.runFailableAsync(() -> {
            BooleanScope.executeExclusive(busy, () -> {
                startIfNeeded();
                var adjusted = BrowserFileDuplicates.renameFileDuplicate(
                        fileSystem, entry.getPath(), entry.getKind() == FileKind.DIRECTORY);
                fileSystem.copy(entry.getPath(), adjusted);
                refreshSync();
            });
        });
    }

    public void initWithGivenDirectory(FilePath dir) {
        cdSync(dir != null ? dir.toString() : null);
    }

    public void initWithDefaultDirectory() {
        savedState.cd(null);
        history.updateCurrent(null);
    }

    public void openTerminalAsync(
            String name, FilePath directory, ProcessControl processControl, boolean dockIfPossible) {
        ThreadHelper.runFailableAsync(() -> {
            BooleanScope.executeExclusive(busy, () -> {
                openTerminalSync(name, directory, processControl, dockIfPossible);
            });
        });
    }

    public void openTerminalSync(String name, FilePath directory, ProcessControl processControl, boolean dockIfPossible)
            throws Exception {
        openTerminalSync(
                TerminalLaunch.builder()
                        .entry(entry.get())
                        .title(name)
                        .directory(directory)
                        .command(processControl)
                        .request(UUID.randomUUID())
                        .build(),
                dockIfPossible);

        // Restart connection as we will have to start it anyway, so we speed it up by doing it preemptively
        startIfNeeded();
    }

    public void openTerminalSync(TerminalLaunch launch, boolean dockIfPossible) throws Exception {
        var dock = shouldLaunchSplitTerminal() && dockIfPossible;
        if (dock
                && browserModel instanceof BrowserFullSessionModel fullSessionModel
                && !(fullSessionModel.getSplits().get(this) instanceof BrowserTerminalDockTabModel)) {
            synchronized (terminalRequests) {
                terminalRequests.add(launch.getRequest());
            }
            fullSessionModel.splitTab(this, new BrowserTerminalDockTabModel(browserModel, this, terminalRequests));
        }

        // If we docked once, we don't want to break it by opening new tabs in maybe still docked tabs
        var preferTabs = !TerminalDockHubManager.get().getDockModel().isRunning() && !wasTerminalDocked && !dock;
        wasTerminalDocked = wasTerminalDocked || dock;

        launch.toBuilder().preferTabs(preferTabs).build().launch();
    }

    public void backSync(int i) {
        var b = history.back(i);
        if (b != null) {
            cdSync(b.toString());
        }
    }

    public void forthSync(int i) {
        var f = history.forth(i);
        if (f != null) {
            cdSync(f.toString());
        }
    }
}
