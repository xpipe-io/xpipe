package io.xpipe.app.fs;

import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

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
    public Stream<FileEntry> listFiles(FileSystem system, FilePath file) throws Exception {
        var dir = file.asLocalPathIfPossible();
        // Other systems need the shell for the user and group information.
        // Paths of POSIX shells on Windows like /c/Users are not absolute for Java
        if (OsType.ofLocal() != OsType.WINDOWS || dir.isEmpty() || !dir.get().isAbsolute()) {
            return super.listFiles(system, file);
        }

        // cmd can't list UNC paths and paths that exceed the length limit
        var entries = new ArrayList<FileEntry>();
        try (var stream = Files.newDirectoryStream(dir.get())) {
            for (var path : stream) {
                DosFileAttributes attributes;
                boolean directory;
                try {
                    attributes = Files.readAttributes(path, DosFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    directory = attributes.isDirectory();
                    if (attributes.isSymbolicLink() || attributes.isOther()) {
                        // Links and junctions to directories are not reported as directories by Java, so check for
                        // FILE_ATTRIBUTE_DIRECTORY
                        var raw = (int) Files.getAttribute(path, "dos:attributes", LinkOption.NOFOLLOW_LINKS);
                        directory = (raw & 0x10) != 0;
                    }
                } catch (IOException e) {
                    // Might have been deleted in the meantime
                    continue;
                }

                if (directory
                        && (attributes.isSymbolicLink() || attributes.isOther())
                        && leadsToOtherLocation(path)) {
                    continue;
                }

                entries.add(new FileEntry(
                        system,
                        FilePath.of(path),
                        attributes.lastModifiedTime().toInstant(),
                        directory ? null : String.valueOf(attributes.size()),
                        new FileInfo.Windows((directory ? "d" : "-")
                                + (attributes.isArchive() ? "a" : "-")
                                + (attributes.isReadOnly() ? "r" : "-")
                                + (attributes.isHidden() ? "h" : "-")
                                + (attributes.isSystem() ? "s" : "-")),
                        directory ? FileKind.DIRECTORY : FileKind.FILE));
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        return entries.stream();
    }

    // Cloud storage directories, e.g. from OneDrive, can be reparse points as well, but don't lead anywhere else
    private boolean leadsToOtherLocation(Path path) {
        try {
            var expected = path.getParent().toRealPath().resolve(path.getFileName());
            return !path.toRealPath().equals(expected);
        } catch (IOException e) {
            return true;
        }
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
