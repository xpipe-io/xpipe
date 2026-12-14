package io.xpipe.app.browser.file;

import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.fs.FileEntry;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.fs.FileSystem;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.HumanReadableFormat;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.property.BooleanProperty;
import javafx.beans.value.ChangeListener;

import lombok.Getter;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public class BrowserFileTransferOperation {

    private static final int DEFAULT_BUFFER_SIZE = 1024;
    private static final int MAX_UNKNOWN_SIZE_TRANSFER = 64 * 1024 * 1024;

    @Getter
    private final FileEntry target;

    @Getter
    private final List<FileEntry> files;

    private final BrowserFileTransferMode transferMode;
    private final boolean checkConflicts;
    private final Consumer<BrowserTransferProgress> progress;
    private final BooleanProperty cancelled;
    BrowserDialogs.FileConflictChoice lastConflictChoice;

    public BrowserFileTransferOperation(
            FileEntry target,
            List<FileEntry> files,
            BrowserFileTransferMode transferMode,
            boolean checkConflicts,
            Consumer<BrowserTransferProgress> progress,
            BooleanProperty cancelled) {
        this.target = target;
        this.files = files;
        this.transferMode = transferMode;
        this.checkConflicts = checkConflicts;
        this.progress = progress;
        this.cancelled = cancelled;
    }

    public static BrowserFileTransferOperation ofLocal(
            FileEntry target,
            List<Path> files,
            BrowserFileTransferMode transferMode,
            boolean checkConflicts,
            Consumer<BrowserTransferProgress> progress,
            BooleanProperty cancelled) {
        var entries = files.stream()
                .map(path -> {
                    if (!Files.exists(path)) {
                        return null;
                    }

                    try {
                        return BrowserLocalFileSystem.getLocalFileEntry(path);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                })
                .filter(entry -> entry != null)
                .toList();
        return new BrowserFileTransferOperation(target, entries, transferMode, checkConflicts, progress, cancelled);
    }

    private void reinitFileSystemsIfNeeded() throws Exception {
        getFiles().getFirst().getFileSystem().reinitIfNeeded();
        getTarget().getFileSystem().reinitIfNeeded();
    }

    private void updateProgress(BrowserTransferProgress progress) {
        this.progress.accept(progress);
    }

    private BrowserDialogs.FileConflictChoice handleChoice(FileSystem fileSystem, FilePath target, boolean multiple)
            throws Exception {
        if (lastConflictChoice == BrowserDialogs.FileConflictChoice.CANCEL) {
            return BrowserDialogs.FileConflictChoice.CANCEL;
        }

        if (lastConflictChoice == BrowserDialogs.FileConflictChoice.REPLACE_ALL) {
            return BrowserDialogs.FileConflictChoice.REPLACE;
        }

        if (fileSystem.fileExists(target)) {
            if (lastConflictChoice == BrowserDialogs.FileConflictChoice.SKIP_ALL) {
                return BrowserDialogs.FileConflictChoice.SKIP;
            }

            if (lastConflictChoice == BrowserDialogs.FileConflictChoice.RENAME_ALL) {
                return BrowserDialogs.FileConflictChoice.RENAME;
            }

            var choice = BrowserDialogs.showFileConflictDialog(target, multiple);
            if (choice == BrowserDialogs.FileConflictChoice.CANCEL) {
                lastConflictChoice = BrowserDialogs.FileConflictChoice.CANCEL;
                return BrowserDialogs.FileConflictChoice.CANCEL;
            }

            if (choice == BrowserDialogs.FileConflictChoice.SKIP) {
                return BrowserDialogs.FileConflictChoice.SKIP;
            }

            if (choice == BrowserDialogs.FileConflictChoice.SKIP_ALL) {
                lastConflictChoice = BrowserDialogs.FileConflictChoice.SKIP_ALL;
                return BrowserDialogs.FileConflictChoice.SKIP;
            }

            if (choice == BrowserDialogs.FileConflictChoice.REPLACE_ALL) {
                lastConflictChoice = BrowserDialogs.FileConflictChoice.REPLACE_ALL;
                return BrowserDialogs.FileConflictChoice.REPLACE;
            }

            if (choice == BrowserDialogs.FileConflictChoice.RENAME_ALL) {
                lastConflictChoice = BrowserDialogs.FileConflictChoice.RENAME_ALL;
                return BrowserDialogs.FileConflictChoice.RENAME;
            }

            return choice;
        }
        return BrowserDialogs.FileConflictChoice.REPLACE;
    }

    private boolean cancelled() {
        return cancelled.get() || AppOperationMode.isInShutdown();
    }

    public boolean isMove() {
        if (files.isEmpty()) {
            return false;
        }

        var same = files.getFirst().getFileSystem().equals(target.getFileSystem());
        var doesMove = transferMode == BrowserFileTransferMode.MOVE
                || (same && transferMode == BrowserFileTransferMode.NORMAL);
        return doesMove;
    }

    public void execute() throws Exception {
        cancelled.set(false);

        if (files.isEmpty()) {
            updateProgress(null);
            return;
        }

        reinitFileSystemsIfNeeded();

        if (target.getKind() != FileKind.DIRECTORY) {
            throw new IllegalStateException("Target " + target.getPath() + " is not a directory");
        }

        BrowserFileSystemHelper.validateDirectoryPath(target.getFileSystem(), target.getPath(), true);

        if (cancelled()) {
            updateProgress(null);
            return;
        }

        var same = files.getFirst().getFileSystem().equals(target.getFileSystem());
        var doesMove = transferMode == BrowserFileTransferMode.MOVE
                || (same && transferMode == BrowserFileTransferMode.NORMAL);
        // Only sources that were fully transferred should be deleted when moving
        // Keep track of them for later
        var fullyTransferred = new ArrayList<FileEntry>();
        try {
            for (var file : files) {
                if (cancelled() || lastConflictChoice == BrowserDialogs.FileConflictChoice.CANCEL) {
                    break;
                }

                if (same) {
                    handleSingleOnSameFileSystem(file);
                } else {
                    // Transfers might change the working directory
                    var currentDir = file.getFileSystem().pwd();
                    var complete = handleSingleAcrossFileSystems(file);
                    if (complete) {
                        fullyTransferred.add(file);
                    }

                    // Expect a kill
                    if (currentDir.isPresent() && !file.getFileSystem().requiresReinit()) {
                        file.getFileSystem().cd(currentDir.get());
                    }
                }
            }

            if (!same && doesMove) {
                for (var file : fullyTransferred) {
                    if (cancelled()) {
                        break;
                    }

                    deleteSingle(file);
                }
            }
        } finally {
            updateProgress(null);
        }
    }

    private void handleSingleOnSameFileSystem(FileEntry source) throws Exception {
        var doesMove = transferMode == BrowserFileTransferMode.MOVE || transferMode == BrowserFileTransferMode.NORMAL;

        // Prevent dropping a directory into itself
        if (source.getKind() == FileKind.DIRECTORY && source.getPath().equals(target.getPath())) {
            return;
        }

        // Moving an entry into its own parent directory does nothing, but copying it creates a duplicate below
        if (doesMove && source.getPath().getParent().equals(target.getPath())) {
            return;
        }

        var sourceFile = source.getPath();
        var targetFile = target.getPath().join(sourceFile.getFileName());

        if (sourceFile.equals(targetFile)) {
            // Duplicate file by renaming it
            targetFile = BrowserFileDuplicates.renameFileDuplicate(
                    target.getFileSystem(), targetFile, source.getKind() == FileKind.DIRECTORY);
        }

        if (source.getKind() == FileKind.DIRECTORY && target.getFileSystem().directoryExists(targetFile)) {
            throw ErrorEventFactory.expected(
                    new IllegalArgumentException("Target directory " + targetFile + " does already exist"));
        }

        if (checkConflicts) {
            var fileConflictChoice = handleChoice(target.getFileSystem(), targetFile, files.size() > 1);
            if (fileConflictChoice == BrowserDialogs.FileConflictChoice.SKIP
                    || fileConflictChoice == BrowserDialogs.FileConflictChoice.CANCEL) {
                return;
            }

            if (fileConflictChoice == BrowserDialogs.FileConflictChoice.RENAME) {
                targetFile = BrowserFileDuplicates.renameFileDuplicate(
                        target.getFileSystem(), targetFile, source.getKind() == FileKind.DIRECTORY);
            }
        }

        if (doesMove) {
            target.getFileSystem().move(sourceFile, targetFile);
        } else {
            target.getFileSystem().copy(sourceFile, targetFile);
        }
    }

    private boolean handleSingleAcrossFileSystems(FileEntry source) throws Exception {
        var flatFiles = new LinkedHashMap<FileEntry, FilePath>();

        // Prevent dropping directory into itself
        if (source.getFileSystem().equals(target.getFileSystem())
                && target.getPath().startsWith(source.getPath())) {
            return false;
        }

        AtomicLong totalSize = new AtomicLong();
        if (source.getKind() == FileKind.DIRECTORY) {
            // Source might have been deleted meanwhile
            var exists = source.getFileSystem().directoryExists(source.getPath());
            if (!exists) {
                updateProgress(BrowserTransferProgress.finished(source.getName(), 0));
                return false;
            }

            var directoryName = source.getPath().getFileName();
            if (!source.getPath().isRoot()) {
                flatFiles.put(source, FilePath.of(directoryName));
            }

            var baseRelative = source.getPath().getParent().toDirectory();
            source.getFileSystem().traverseFilesRecursively(source.getFileSystem(), source.getPath(), fileEntry -> {
                if (cancelled()) {
                    updateProgress(BrowserTransferProgress.finished(source.getName() + " ...", totalSize.get()));
                    return false;
                }

                // Somehow we can move outside the base dir?
                // Not able to reproduce this issue yet
                if (!fileEntry.getPath().startsWith(baseRelative)) {
                    return true;
                }

                var rel = fileEntry.getPath().relativize(baseRelative).toUnix();
                flatFiles.put(fileEntry, rel);
                if (fileEntry.getKind() == FileKind.FILE) {
                    // This one is up-to-date and does not need to be recalculated
                    // If we don't have a size, it doesn't matter that much as the total size is only for display
                    totalSize.addAndGet(fileEntry.getFileSizeLong().orElse(0));
                    updateProgress(new BrowserTransferProgress(source.getName() + " ...", 0, totalSize.get()));
                }
                return true;
            });
        } else if (source.getKind() == FileKind.FILE) {
            // Source might have been deleted meanwhile
            var exists = source.getFileSystem().fileExists(source.getPath());
            if (!exists) {
                updateProgress(BrowserTransferProgress.finished(source.getName(), 0));
                return false;
            }

            flatFiles.put(source, FilePath.of(source.getPath().getFileName()));
            // If we don't have a size, it doesn't matter that much as the total size is only for display
            totalSize.addAndGet(source.getFileSizeLong().orElse(0));
        } else {
            // Unsupported type, e.g. a link or a socket
            updateProgress(BrowserTransferProgress.finished(source.getName(), 0));
            return false;
        }

        // A root directory is not added itself, so this is empty if it has no contents or the traversal was cancelled
        if (flatFiles.isEmpty()) {
            updateProgress(BrowserTransferProgress.finished(source.getName(), totalSize.get()));
            return false;
        }

        var sourceFs = flatFiles.keySet().iterator().next().getFileSystem();
        if (!flatFiles.keySet().stream()
                .allMatch(fileEntry -> fileEntry.getFileSystem().equals(sourceFs))) {
            throw new IllegalArgumentException("Mixed source file systems");
        }

        var targetFs = target.getFileSystem();

        try {
            AtomicLong transferred = new AtomicLong();
            var skipped = false;
            for (var e : flatFiles.entrySet()) {
                if (cancelled()) {
                    return false;
                }

                var sourceFile = e.getKey();
                var fixedRelPath = targetFs.makeFileSystemCompatible(e.getValue());
                var targetFile = target.getPath().join(fixedRelPath.toString());
                if (sourceFile.getFileSystem().equals(targetFs)) {
                    throw new IllegalStateException();
                }

                var accurateTransferProgress =
                        sourceFs.hasAccurateProgress() && targetFs.hasAccurateProgress();
                if (sourceFile.getKind() == FileKind.DIRECTORY) {
                    targetFs.mkdirs(targetFile);
                } else if (sourceFile.getKind() == FileKind.FILE) {
                    if (checkConflicts) {
                        var fileConflictChoice =
                                handleChoice(targetFs, targetFile, files.size() > 1 || flatFiles.size() > 1);
                        if (fileConflictChoice == BrowserDialogs.FileConflictChoice.CANCEL) {
                            return false;
                        }

                        if (fileConflictChoice == BrowserDialogs.FileConflictChoice.SKIP) {
                            skipped = true;
                            continue;
                        }

                        if (fileConflictChoice == BrowserDialogs.FileConflictChoice.RENAME) {
                            targetFile = BrowserFileDuplicates.renameFileDuplicate(targetFs, targetFile, false);
                        }
                    }

                    var transferRunning = new AtomicBoolean(true);
                    var sourceId = sourceFs.getIdentifier();
                    var targetId = targetFs.getIdentifier();
                    var fileSize = sourceFs.getFileSize(sourceFile.getPath());
                    var startTransferred = transferred.get();
                    var canCacheProgressInfo = sourceId.isPresent() && targetId.isPresent();
                    if (!accurateTransferProgress && canCacheProgressInfo) {
                        var mapKey = sourceId.get() + "-" + targetId.get();
                        Long cachedSpeed =
                                AppCache.getNonNullMapEntry("transferSpeedEstimate", mapKey, Long.class, () -> null);
                        var counter = new AtomicInteger();
                        if (cachedSpeed != null) {
                            GlobalTimer.scheduleUntil(Duration.ofMillis(100), false, () -> {
                                if (!transferRunning.get()) {
                                    return true;
                                }

                                // Divide by 9 and not 10 to overreport progress a bit. Better than underreporting
                                var addedProgress =
                                        Math.min(fileSize, (long) counter.incrementAndGet() * cachedSpeed / 9);
                                updateProgress(new BrowserTransferProgress(
                                        sourceFile.getName(), startTransferred + addedProgress, totalSize.get()));
                                return false;
                            });
                        } else {
                            updateProgress(new BrowserTransferProgress(sourceFile.getName(), 0, 0));
                        }
                    } else if (!accurateTransferProgress) {
                        updateProgress(new BrowserTransferProgress(sourceFile.getName(), 0, 0));
                    }

                    var startProgress =
                            new BrowserTransferProgress(source.getName(), transferred.get(), totalSize.get());
                    try {
                        transfer(
                                sourceFile.getPath(),
                                sourceFs,
                                targetFile,
                                targetFs,
                                transferred,
                                totalSize,
                                fileSize,
                                accurateTransferProgress);
                    } finally {
                        transferRunning.set(false);
                    }

                    // A cancelled or empty transfer would store a speed of 0, which disables the progress estimation
                    if (canCacheProgressInfo
                            && !cancelled()
                            && transferred.get() > startProgress.getTransferred()) {
                        var mapKey = sourceId.get() + "-" + targetId.get();
                        var speed = BrowserTransferProgress.estimateTransferSpeed(
                                List.of(startProgress),
                                new BrowserTransferProgress(sourceFile.getName(), transferred.get(), totalSize.get()));
                        AppCache.updateMapEntry("transferSpeedEstimate", mapKey, speed);
                    }
                }
            }

            return !skipped && !cancelled();
        } finally {
            updateProgress(BrowserTransferProgress.finished(source.getName(), totalSize.get()));
        }
    }

    private boolean transferInline(FilePath sourceFile, FileSystem sourceFs, FilePath targetFile, FileSystem targetFs)
            throws Exception {
        var wasRun = new AtomicBoolean(false);
        var active = new AtomicBoolean(true);
        var ex = new AtomicReference<Exception>();
        ThreadHelper.runAsync(() -> {
            try {
                if (targetFs.writeInstantIfPossible(sourceFs, sourceFile, targetFile)
                        || sourceFs.readInstantIfPossible(sourceFile, targetFs, targetFile)) {
                    wasRun.set(true);
                }
                active.set(false);
            } catch (Exception e) {
                wasRun.set(true);
                active.set(false);
                ex.set(e);
            }
        });

        while (active.get()) {
            if (cancelled()) {
                sourceFs.kill();
                targetFs.kill();
                break;
            }

            ThreadHelper.sleep(10);
        }

        if (ex.get() != null) {
            throw ex.get();
        }

        return wasRun.get();
    }

    private void transfer(
            FilePath sourceFile,
            FileSystem sourceFs,
            FilePath targetFile,
            FileSystem targetFs,
            AtomicLong transferred,
            AtomicLong totalSize,
            long fileSize,
            boolean reportProgress)
            throws Exception {
        if (cancelled()) {
            return;
        }

        if (reportProgress) {
            updateProgress(new BrowserTransferProgress(sourceFile.getFileName(), transferred.get(), totalSize.get()));
        }

        if (transferInline(sourceFile, sourceFs, targetFile, targetFs) || cancelled()) {
            if (!cancelled()) {
                transferred.addAndGet(fileSize);
                updateProgress(
                        new BrowserTransferProgress(sourceFile.getFileName(), transferred.get(), totalSize.get()));
            }
            return;
        }

        InputStream inputStream = null;
        OutputStream outputStream = null;
        try {

            // Read the first few bytes to figure out possible command failure early
            // before creating the output stream
            inputStream = new BufferedInputStream(sourceFs.openInput(sourceFile), 1024);
            inputStream.mark(1024);
            var streamStart = new byte[1024];
            var streamStartLength = inputStream.readNBytes(streamStart, 0, 1024);
            if (streamStartLength < 1024) {
                inputStream.close();
                inputStream = new ByteArrayInputStream(streamStart, 0, streamStartLength);
            } else {
                inputStream.reset();
            }

            // Pseudo files like /proc/cpuinfo report a size of 0 but still have content
            if (fileSize == 0 && streamStartLength > 0) {
                if (streamStartLength < 1024) {
                    // The input stream already contains the complete content
                    fileSize = streamStartLength;
                } else {
                    var content = inputStream.readNBytes(MAX_UNKNOWN_SIZE_TRANSFER + 1);
                    inputStream.close();
                    if (content.length > MAX_UNKNOWN_SIZE_TRANSFER) {
                        throw ErrorEventFactory.expected(new IOException("Source file " + sourceFile
                                + " reports a size of 0 but contains more than " + HumanReadableFormat.byteCount(MAX_UNKNOWN_SIZE_TRANSFER)
                                + " bytes"));
                    }

                    inputStream = new ByteArrayInputStream(content);
                    fileSize = content.length;
                }
                totalSize.addAndGet(fileSize);
            }

            outputStream = targetFs.openOutput(targetFile, fileSize);
            transferFile(
                    sourceFile,
                    sourceFs,
                    targetFs,
                    inputStream,
                    outputStream,
                    transferred,
                    totalSize,
                    fileSize,
                    reportProgress);
        } catch (Exception ex) {
            // Mark progress as finished to reset any progress display
            updateProgress(BrowserTransferProgress.finished(sourceFile.getFileName(), transferred.get()));

            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (Exception om) {
                    // This is expected as the process control has to be killed
                    // When calling close, it will throw an exception when it has to kill
                    ErrorEventFactory.fromThrowable(om).expected().omit().handle();
                }
            }
            if (outputStream != null) {
                try {
                    outputStream.close();
                } catch (Exception om) {
                    // This is expected as the process control has to be killed
                    // When calling close, it will throw an exception when it has to kill
                    ErrorEventFactory.fromThrowable(om).expected().omit().handle();
                }
            }
            throw ex;
        }

        // If we receive a cancel while we are closing, there's a good chance that the close is stuck
        // Then, we just straight up kill the shells
        ChangeListener<Boolean> closeCancelListener = (observableValue, oldValue, newValue) -> {
            if (!newValue) {
                return;
            }

            sourceFs.kill();
            targetFs.kill();
        };
        cancelled.addListener(closeCancelListener);

        Exception exception = null;
        try {
            inputStream.close();
        } catch (Exception om) {
            exception = om;
        }
        try {
            outputStream.close();
        } catch (Exception om) {
            if (exception != null) {
                exception.addSuppressed(om);
            } else {
                exception = om;
            }
        }

        cancelled.removeListener(closeCancelListener);

        if (exception != null) {
            // Don't touch the flags otherwise, the exception might already have been marked as expected
            if (cancelled()) {
                ErrorEventFactory.preconfigure(
                        ErrorEventFactory.fromThrowable(exception).expected().omit());
            }
            throw exception;
        }
    }

    private void deleteSingle(FileEntry source) throws Exception {
        source.getFileSystem().delete(source.getPath());
    }

    private void transferFile(
            FilePath sourceFile,
            FileSystem sourceFs,
            FileSystem targetFs,
            InputStream inputStream,
            OutputStream outputStream,
            AtomicLong transferred,
            AtomicLong total,
            long expectedFileSize,
            boolean reportProgress)
            throws Exception {
        if (reportProgress) {
            // Initialize progress immediately prior to reading anything
            updateProgress(new BrowserTransferProgress(sourceFile.getFileName(), transferred.get(), total.get()));
        }

        var killStreams = new AtomicBoolean(false);
        var exception = new AtomicReference<Exception>();
        var readCount = new AtomicLong();
        var thread = ThreadHelper.createPlatformThread("transfer", true, () -> {
            try {
                var bs = (int) Math.min(DEFAULT_BUFFER_SIZE, expectedFileSize);
                byte[] buffer = new byte[bs];
                int read;
                while ((read = inputStream.read(buffer, 0, bs)) > 0) {
                    if (cancelled()) {
                        killStreams.set(true);
                        break;
                    }

                    if (!checkTransferValidity(sourceFs, targetFs)) {
                        exception.set(createInterruptedException(sourceFile, null));
                        killStreams.set(true);
                        break;
                    }

                    outputStream.write(buffer, 0, read);
                    transferred.addAndGet(read);
                    readCount.addAndGet(read);
                    if (reportProgress) {
                        updateProgress(
                                new BrowserTransferProgress(sourceFile.getFileName(), transferred.get(), total.get()));
                    }
                }

                if (killStreams.get()) {
                    return;
                }

                outputStream.flush();
                inputStream.transferTo(OutputStream.nullOutputStream());

                var incomplete = !killStreams.get() && readCount.get() < expectedFileSize;
                if (incomplete) {
                    throw ErrorEventFactory.expected(new IOException("Source file " + sourceFile
                            + " input size mismatch: Expected " + expectedFileSize + " but got " + readCount.get()
                            + ". Did the source file get updated?"));
                }
            } catch (Exception ex) {
                // The connection can die between the validity check and the write, resulting in a broken pipe
                if (ex instanceof IOException && !checkTransferValidity(sourceFs, targetFs)) {
                    exception.set(createInterruptedException(sourceFile, ex));
                } else {
                    exception.set(ex);
                }
                killStreams.set(true);
            }
        });

        thread.start();
        while (true) {
            var alive = thread.isAlive();
            var cancelled = cancelled();

            if (alive) {
                if (cancelled) {
                    killStreams(sourceFs, targetFs, thread, readCount, false);
                    break;
                }

                Thread.sleep(100);
                continue;
            }

            if (killStreams.get()) {
                killStreams(sourceFs, targetFs, thread, readCount, true);
            }

            if (cancelled) {
                break;
            }

            var ex = exception.get();
            if (ex != null) {
                throw ex;
            } else {
                break;
            }
        }
    }

    private IOException createInterruptedException(FilePath sourceFile, Exception cause) {
        return ErrorEventFactory.expected(
                new IOException("Connection was interrupted during the transfer of " + sourceFile, cause));
    }

    private boolean checkTransferValidity(FileSystem sourceFs, FileSystem targetFs) {
        return !sourceFs.requiresReinit() && !targetFs.requiresReinit();
    }

    private void killStreams(
            FileSystem sourceFs, FileSystem targetFs, Thread thread, AtomicLong transferred, boolean instant)
            throws Exception {
        if (!instant && checkTransferValidity(sourceFs, targetFs)) {
            var initialTransferred = transferred.get();
            if (!thread.join(Duration.ofMillis(2000))) {
                var nowTransferred = transferred.get();
                var stuck = initialTransferred == nowTransferred;
                if (stuck) {
                    sourceFs.kill();
                    targetFs.kill();
                    return;
                }
            }
        }

        if (sourceFs.getShell().isPresent()) {
            try {
                sourceFs.getShell().get().closeStdout();
            } catch (Exception ignored) {
            }
        }

        if (targetFs.getShell().isPresent()) {
            try {
                targetFs.getShell().get().closeStdin();
            } catch (Exception ignored) {
            }
        }
    }
}
