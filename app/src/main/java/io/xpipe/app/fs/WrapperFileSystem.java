package io.xpipe.app.fs;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.FailableConsumer;
import io.xpipe.app.util.FilePath;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

public class WrapperFileSystem implements FileSystem {

    private final FileSystem fs;

    public WrapperFileSystem(FileSystem fs) {
        this.fs = fs;
    }

    public FileSystem getWrappedFileSystem() {
        return fs;
    }

    private void checkRunning() {
        if (!fs.isRunning()) {
            throw ErrorEventFactory.expected(new IllegalStateException("File system connection is no longer running"));
        }
    }

    public void withFileSystem(FailableConsumer<FileSystem, Exception> consumer) throws Exception {
        if (!fs.isRunning()) {
            return;
        }

        consumer.accept(fs);
    }

    @Override
    public boolean hasAccurateProgress() {
        return fs.hasAccurateProgress();
    }

    @Override
    public boolean writeInstantIfPossible(FileSystem sourceFs, FilePath sourceFile, FilePath targetFile)
            throws Exception {
        if (!fs.isRunning()) {
            return false;
        }

        return fs.writeInstantIfPossible(sourceFs, sourceFile, targetFile);
    }

    @Override
    public boolean readInstantIfPossible(FilePath sourceFile, FileSystem targetFs, FilePath targetFile)
            throws Exception {
        if (!fs.isRunning()) {
            return false;
        }

        return fs.readInstantIfPossible(sourceFile, targetFs, targetFile);
    }

    @Override
    public String getSuffix() {
        return fs.getSuffix();
    }

    @Override
    public boolean isRunning() {
        return fs.isRunning();
    }

    @Override
    public boolean supportsLinkCreation() {
        return fs.supportsLinkCreation();
    }

    @Override
    public boolean supportsOwnerColumn() {
        return fs.supportsOwnerColumn();
    }

    @Override
    public boolean supportsModeColumn() {
        return fs.supportsModeColumn();
    }

    @Override
    public boolean supportsDirectorySizes() {
        return fs.supportsDirectorySizes();
    }

    @Override
    public boolean supportsChmod() {
        return fs.supportsChmod();
    }

    @Override
    public boolean supportsChown() {
        return fs.supportsChown();
    }

    @Override
    public boolean supportsChgrp() {
        return fs.supportsChgrp();
    }

    @Override
    public boolean supportsTerminalOpen() {
        return fs.supportsTerminalOpen();
    }

    @Override
    public boolean supportsTerminalWorkingDirectory() {
        return fs.supportsTerminalWorkingDirectory();
    }

    @Override
    public Optional<ShellControl> getRawShellControl() {
        return fs.getRawShellControl();
    }

    @Override
    public ShellControl getTerminalShellControl() {
        return fs.getTerminalShellControl();
    }

    @Override
    public void chmod(FilePath path, String mode, boolean recursive) throws Exception {
        checkRunning();
        fs.chmod(path, mode, recursive);
    }

    @Override
    public void chown(FilePath path, String uid, boolean recursive) throws Exception {
        checkRunning();
        fs.chown(path, uid, recursive);
    }

    @Override
    public void chgrp(FilePath path, String gid, boolean recursive) throws Exception {
        checkRunning();
        fs.chgrp(path, gid, recursive);
    }

    @Override
    public void kill() {
        if (!fs.isRunning()) {
            return;
        }

        fs.kill();
    }

    @Override
    public void cd(FilePath dir) throws Exception {
        if (!fs.isRunning()) {
            return;
        }

        fs.cd(dir);
    }

    @Override
    public boolean requiresReinit() {
        return fs.requiresReinit();
    }

    @Override
    public void reinitIfNeeded() throws Exception {
        fs.reinitIfNeeded();
    }

    @Override
    public String getFileSeparator() {
        if (!fs.isRunning()) {
            return "/";
        }

        return fs.getFileSeparator();
    }

    @Override
    public FilePath makeFileSystemCompatible(FilePath filePath) {
        if (!fs.isRunning()) {
            return filePath;
        }

        return fs.makeFileSystemCompatible(filePath);
    }

    @Override
    public Optional<FilePath> pwd() throws Exception {
        if (!fs.isRunning()) {
            return Optional.empty();
        }

        return fs.pwd();
    }

    @Override
    public long getFileSize(FilePath file) throws Exception {
        checkRunning();
        return fs.getFileSize(file);
    }

    @Override
    public long getDirectorySize(FilePath file) throws Exception {
        checkRunning();
        return fs.getDirectorySize(file);
    }

    @Override
    public Optional<ShellControl> getShell() {
        return fs.getShell();
    }

    @Override
    public FileSystem open() throws Exception {
        return fs.open();
    }

    @Override
    public InputStream openInput(FilePath file) throws Exception {
        checkRunning();
        return fs.openInput(file);
    }

    @Override
    public OutputStream openOutput(FilePath file, long totalBytes) throws Exception {
        checkRunning();
        return fs.openOutput(file, totalBytes);
    }

    @Override
    public boolean fileExists(FilePath file) throws Exception {
        if (!fs.isRunning()) {
            return false;
        }

        return fs.fileExists(file);
    }

    @Override
    public void delete(FilePath file) throws Exception {
        checkRunning();
        fs.delete(file);
    }

    @Override
    public void copy(FilePath file, FilePath newFile) throws Exception {
        checkRunning();
        fs.copy(file, newFile);
    }

    @Override
    public void move(FilePath file, FilePath newFile) throws Exception {
        checkRunning();
        fs.move(file, newFile);
    }

    @Override
    public void mkdirs(FilePath file) throws Exception {
        checkRunning();
        fs.mkdirs(file);
    }

    @Override
    public void touch(FilePath file) throws Exception {
        checkRunning();
        fs.touch(file);
    }

    @Override
    public void symbolicLink(FilePath linkFile, FilePath targetFile) throws Exception {
        checkRunning();
        fs.symbolicLink(linkFile, targetFile);
    }

    @Override
    public boolean directoryExists(FilePath file) throws Exception {
        if (!fs.isRunning()) {
            return false;
        }

        return fs.directoryExists(file);
    }

    @Override
    public void directoryAccessible(FilePath file) throws Exception {
        checkRunning();
        fs.directoryAccessible(file);
    }

    @Override
    public Optional<FileEntry> getFileInfo(FileSystem system, FilePath file) throws Exception {
        if (!fs.isRunning()) {
            return Optional.empty();
        }

        return fs.getFileInfo(system, file);
    }

    @Override
    public Stream<FileEntry> listFiles(FileSystem system, FilePath file) throws Exception {
        if (!fs.isRunning()) {
            return Stream.empty();
        }

        return fs.listFiles(system, file);
    }

    @Override
    public List<FilePath> listRoots() throws Exception {
        if (!fs.isRunning()) {
            return List.of();
        }

        return fs.listRoots();
    }

    @Override
    public List<FilePath> listCommonDirectories() throws Exception {
        if (!fs.isRunning()) {
            return List.of();
        }

        return fs.listCommonDirectories();
    }

    @Override
    public Optional<UUID> getIdentifier() {
        return fs.getIdentifier();
    }

    @Override
    public void close() throws IOException {
        fs.close();
    }
}
