package io.xpipe.app.rdp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.util.Hyperlinks;
import javafx.beans.property.Property;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;
import org.apache.commons.io.FileUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

@JsonTypeName("windowsAppMsrdc")
@Jacksonized
@SuperBuilder(toBuilder = true)
public class WindowsAppMsrdcRdpClient extends MicrosoftRdpClient {

    @SuppressWarnings("unused")
    public static WindowsAppMsrdcRdpClient createDefault() {
        return WindowsAppMsrdcRdpClient.builder().useSystemDisplayScale(true).build();
    }

    @SuppressWarnings("unused")
    public static OptionsBuilder createOptions(Property<WindowsAppMsrdcRdpClient> property) {
        return MicrosoftRdpClient.createSharedOptions(property);
    }

    private static Path library;

    @Value
    private static class AppxInstall {

        Path installPath;
        String version;
    }

    private static Optional<AppxInstall> locateAppxInstall() throws Exception {
        var pw = LocalShell.getLocalPowershell();
        if (pw.isEmpty()) {
            return Optional.empty();
        }

        var out = pw.get().command(CommandBuilder.of().add("Get-AppxPackage").addQuoted("MicrosoftCorporationII.Windows365")
                .add("|", "%", "{", "echo", "$_.InstallLocation", "$_.Version", "}")).readStdoutIfPossible();
        if (out.isEmpty()) {
            return Optional.empty();
        }

        // Prints nothing if the package is not installed
        var lines = out.get().lines().toList();
        if (lines.size() < 2) {
            return Optional.empty();
        }

        var path = Path.of(lines.getFirst());
        if (!Files.exists(path)) {
            return Optional.empty();
        }

        var version = lines.get(1);
        return Optional.of(new AppxInstall(path, version));
    }

    private static Path getCopyDir() {
        return AppCache.getBasePath().resolve("msrdc");
    }

    // Libraries can't be loaded from the package directory, so the control is copied once per package version
    private static synchronized boolean prepareCopy() throws Exception {
        if (library != null && Files.isRegularFile(library)) {
            return true;
        }

        var install = locateAppxInstall();
        if (install.isEmpty()) {
            return false;
        }

        // A directory per version, as the library of an older copy can still be loaded by another running instance
        var copyDir = getCopyDir().resolve(install.get().getVersion());
        var completeFile = copyDir.resolve("complete");
        if (!Files.exists(completeFile)) {
            Files.createDirectories(copyDir);
            // The control only depends on system libraries, but it loads its localized resources from its directory
            var source = install.get().getInstallPath().resolve("msrdc");
            try (var files = Files.walk(source)) {
                for (var file : files.toList()) {
                    var name = file.getFileName().toString();
                    if (!name.equalsIgnoreCase("rdclientax.dll") && !name.equalsIgnoreCase("rdclientax.dll.mui")) {
                        continue;
                    }

                    var target = copyDir.resolve(source.relativize(file).toString());
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.writeString(completeFile, "");
        }

        try (var others = Files.list(getCopyDir())) {
            others.filter(p -> !p.equals(copyDir)).forEach(WindowsAppMsrdcRdpClient::deleteOldCopy);
        }

        library = copyDir.resolve("rdclientax.dll");
        return true;
    }

    private static void deleteOldCopy(Path dir) {
        // Keep the copy intact if another running instance still has the library loaded
        try {
            Files.deleteIfExists(dir.resolve("rdclientax.dll"));
        } catch (IOException e) {
            return;
        }
        FileUtils.deleteQuietly(dir.toFile());
    }

    // The copy is only created on the first launch, so check for the package data directory of the current user
    @Override
    public boolean isAvailable() {
        return Files.isDirectory(AppSystemInfo.ofWindows()
                .getLocalAppData()
                .resolve("Packages", "MicrosoftCorporationII.Windows365_8wekyb3d8bbwe"));
    }

    // The data directory alone doesn't guarantee that a launch finds the package, but this is too slow for isAvailable
    @Override
    public void checkAvailable() throws Exception {
        if (locateAppxInstall().isEmpty()) {
            throw createNotFoundException();
        }
    }

    private static UnsupportedOperationException createNotFoundException() {
        return ErrorEventFactory.expected(
                new UnsupportedOperationException("Unable to find installation of Windows App"));
    }

    @Override
    public void launch(RdpLaunchConfig configuration) throws Exception {
        if (!prepareCopy()) {
            Hyperlinks.open(getWebsite());
            throw createNotFoundException();
        }

        super.launch(configuration);
    }

    @Override
    public String getWebsite() {
        return "https://apps.microsoft.com/detail/9n1f85v9t8bn";
    }

    @Override
    protected Path getActiveXLibrary() {
        return library;
    }

    @Override
    protected boolean requestsNewOutputPresenter() {
        return true;
    }
}
