package io.xpipe.app.core.check;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.OsType;

import org.apache.commons.io.FileUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

public class AppDirectoryPermissionsCheck {

    public static void checkDirectory(Path dataDirectory) {
        // Only check this for the daemon to prevent issues with concurrent file creations
        if (Boolean.getBoolean("io.xpipe.app.isCli")) {
            return;
        }

        try {
            FileUtils.forceMkdir(dataDirectory.toFile());
            // Directories outside the user home might be shared with other users on purpose
            var userHome = AppSystemInfo.ofCurrent().getUserHome().normalize();
            if (dataDirectory.normalize().startsWith(userHome)) {
                restrictToOwner(dataDirectory);
            }

            var testDirectory = dataDirectory.resolve("permissions_check");

            // Maybe we have a broken leftover from a previous attempt?
            if (Files.exists(testDirectory)) {
                return;
            }

            FileUtils.forceMkdir(testDirectory.toFile());
            if (!Files.exists(testDirectory)) {
                throw new IOException("Directory creation in " + dataDirectory + " failed silently");
            }
            Files.delete(testDirectory);

            // For cloud providers like OneDrive, we need another check to guarantee that all files are synced
            // The file operation might fail if the directory is designated to sync but the actual file is not
            // downloaded yet
            var testFile = dataDirectory.resolve("sync_file");
            if (!Files.exists(testFile)) {
                Files.createFile(testFile);
            }
            Files.readString(testFile);
        } catch (IOException e) {
            var message = "Unable to access directory " + dataDirectory + ".";
            if (OsType.ofLocal() == OsType.WINDOWS) {
                message +=
                        " Please make sure that you have the appropriate permissions and no Antivirus program is blocking the access. "
                                + "In case you use cloud storage, verify that your cloud storage is working and you are logged in.";
            }
            ErrorEventFactory.fromThrowable(message, e).term().expected().handle();
        }
    }

    private static void restrictToOwner(Path dir) {
        if (OsType.ofLocal() == OsType.WINDOWS) {
            return;
        }

        try {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"));
        } catch (Exception e) {
            // Not all file systems support POSIX permissions
            ErrorEventFactory.fromThrowable(e).omit().expected().handle();
        }
    }
}
