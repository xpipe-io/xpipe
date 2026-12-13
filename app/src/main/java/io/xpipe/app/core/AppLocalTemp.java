package io.xpipe.app.core;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.OsFileSystem;
import io.xpipe.app.util.OsType;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;

public class AppLocalTemp {

    private static final SecureRandom RANDOM = new SecureRandom();

    public static Path getLocalTempDataDirectory() {
        // On Windows and macOS, we already have user specific temp directories
        // Even on macOS as root we will have a unique directory (in contrast to shell controls)
        if (OsType.ofLocal() == OsType.LINUX) {
            // Domain user names can contain a backslash, this has to match the shell temp directory
            var temp = AppSystemInfo.ofCurrent().getTemp()
                    .resolve(AppNames.ofCurrent().getKebapName() + "-"
                            + OsFileSystem.ofLocal().makeFileSystemCompatible(AppSystemInfo.ofLinux().getUser()));
            try {
                Files.createDirectories(temp);
            } catch (Throwable e) {
                // We can go on without a temp dir, but we can't go on with an existing temp dir that we don't own
                ErrorEventFactory.fromThrowable(e).omit().expected().handle();
            }

            if (Files.isSymbolicLink(temp)) {
                ErrorEventFactory.fromThrowable(new IOException("Invalid file type for " + temp))
                        .term()
                        .handle();
                return temp;
            }

            try {
                if (Files.isDirectory(temp)) {
                    var owner = Files.getOwner(temp).getName();
                    var user = AppSystemInfo.ofLinux().getUser();
                    if (!owner.equals(user)) {
                        var perms = PosixFilePermissions.toString(Files.getPosixFilePermissions(temp));
                        throw new IOException("Invalid temp dir owner for " + temp + ". It is owned by user " + owner
                                + " with permissions " + perms + ", but the current user is " + user
                                + ". Please delete this directory or change its owner to " + user);
                    }

                    Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rwx------"));
                }
                return temp;
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).description("Unable to set temp dir permissions " + temp).term().handle();
                return temp;
            }
        } else {
            var temp =
                    AppSystemInfo.ofCurrent().getTemp().resolve(AppNames.ofCurrent().getKebapName());
            try {
                Files.createDirectories(temp);
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().expected().handle();
            }
            return temp;
        }
    }

    public static Path createTempFile(String prefix, String suffix) throws IOException {
        return createTempFile(AppSystemInfo.ofCurrent().getTemp(), prefix, suffix);
    }

    // Files.createTempFile always initializes the default temp dir from java.io.tmpdir, even when a directory is passed.
    // If that property is invalid, every call fails, so we use our own temp dir resolution instead
    public static Path createTempFile(Path dir, String prefix, String suffix) throws IOException {
        FileAttribute<?>[] attributes = OsType.ofLocal() != OsType.WINDOWS
                ? new FileAttribute<?>[] {
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
                }
                : new FileAttribute<?>[0];
        while (true) {
            var name = (prefix != null ? prefix : "") + Long.toUnsignedString(RANDOM.nextLong())
                    + (suffix != null ? suffix : ".tmp");
            try {
                return Files.createFile(dir.resolve(name), attributes);
            } catch (FileAlreadyExistsException ignored) {
            }
        }
    }

    public static Path getLocalTempDataDirectory(String sub) {
        var path = getLocalTempDataDirectory().resolve(sub);
        try {
            Files.createDirectories(path);
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).expected().omit().handle();
        }
        return path;
    }
}
