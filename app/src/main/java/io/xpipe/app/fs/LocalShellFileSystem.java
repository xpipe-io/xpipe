package io.xpipe.app.fs;

import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.FilePath;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class LocalShellFileSystem extends ShellFileSystem {

    public LocalShellFileSystem(ShellControl shellControl) {
        super(shellControl);
    }

    @Override
    public InputStream openInput(FilePath file) throws Exception {
        return new BufferedInputStream(Files.newInputStream(file.asLocalPath()));
    }

    @Override
    public OutputStream openOutput(FilePath file, long totalBytes) throws Exception {
        return new BufferedOutputStream(Files.newOutputStream(file.asLocalPath()));
    }

    @Override
    public boolean fileExists(FilePath file) throws Exception {
        return file.asLocalPathIfPossible().map(Files::isRegularFile).orElse(false);
    }

    @Override
    public void mkdirs(FilePath file) throws Exception {
        Files.createDirectories(file.asLocalPath());
    }

    @Override
    public boolean directoryExists(FilePath file) throws Exception {
        return file.asLocalPathIfPossible().map(Files::isDirectory).orElse(false);
    }

    @Override
    public long getFileSize(FilePath file) throws Exception {
        return Files.size(file.asLocalPath());
    }

    @Override
    public void touch(FilePath file) throws Exception {
        var path = file.asLocalPath();
        try {
            Files.createFile(path);
        } catch (FileAlreadyExistsException e) {
            Files.setLastModifiedTime(path, FileTime.from(Instant.now()));
        }
    }

    @Override
    public void symbolicLink(FilePath linkFile, FilePath targetFile) throws Exception {
        Files.createSymbolicLink(linkFile.asLocalPath(), targetFile.asLocalPath());
    }

    @Override
    public void directoryAccessible(FilePath file) throws Exception {
        try (var ignored = Files.newDirectoryStream(file.asLocalPath())) {}
    }

    @Override
    public List<FilePath> listRoots() throws Exception {
        var roots = new ArrayList<FilePath>();
        for (var root : FileSystems.getDefault().getRootDirectories()) {
            roots.add(FilePath.of(root.toString()));
        }
        return roots;
    }
}
