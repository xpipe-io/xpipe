package io.xpipe.app.vnc;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.ExternalApplicationHelper;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

public abstract class RealVncClient implements ExternalVncClient {

    @Override
    public boolean supportsPasswordPassing() {
        return false;
    }

    @Override
    public String getWebsite() {
        return "https://www.realvnc.com/";
    }

    protected CommandBuilder createBuilder(VncLaunchConfig configuration) throws Exception {
        var builder = CommandBuilder.of()
                // A single colon is interpreted as a display number for values below 100
                .addQuoted(configuration.getBracketedHost() + "::" + configuration.getPort())
                .addQuotedKeyValue("-ColorLevel", "full")
                .addQuotedKeyValue("-SecurityNotificationTimeout", "0")
                .addQuotedKeyValue("-WarnUnencrypted", configuration.isTunneled() ? "0" : "1");
        configuration.retrieveUsername().ifPresent(s -> builder.addQuotedKeyValue("-UserName", s));
        return builder;
    }

    @Builder
    @Jacksonized
    @JsonTypeName("realVnc")
    public static class Windows extends RealVncClient implements ExternalApplicationType.WindowsType {

        @Override
        public boolean detach() {
            return true;
        }

        @Override
        public String getExecutable() {
            return "vncviewer.exe";
        }

        @Override
        public Optional<Path> determineInstallation() {
            return Optional.of(AppSystemInfo.ofWindows()
                            .getProgramFiles()
                            .resolve("RealVNC")
                            .resolve("VNC Viewer")
                            .resolve("vncviewer.exe"))
                    .filter(path -> Files.exists(path));
        }

        @Override
        public Optional<Path> determineFromPath() {
            var found = WindowsType.super.determineFromPath();
            return found.filter(path -> path.toString().contains("RealVNC"));
        }

        @Override
        public void launch(VncLaunchConfig configuration) throws Exception {
            var builder = createBuilder(configuration);
            launch(builder);
        }
    }

    @Builder
    @Jacksonized
    @JsonTypeName("realVnc")
    public static class Linux extends RealVncClient implements ExternalApplicationType.PathApplication {

        @Override
        public boolean isAvailable() {
            try {
                return LinuxVncViewers.findRealVnc().isPresent();
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
                return false;
            }
        }

        @Override
        public String getExecutable() {
            return "vncviewer";
        }

        @Override
        public boolean detach() {
            return true;
        }

        @Override
        public void launch(VncLaunchConfig configuration) throws Exception {
            var executable = LinuxVncViewers.findRealVnc()
                    .orElseThrow(() -> ErrorEventFactory.expected(new IOException(
                            "Unable to find a RealVNC Viewer installation. The vncviewer executable in the PATH is either missing or belongs to a different VNC client")));
            var builder = createBuilder(configuration);
            builder.add(0, sc -> sc.getShellDialect().fileArgument(executable.toString()));
            ExternalApplicationHelper.startAsync(builder);
        }
    }

    @Builder
    @Jacksonized
    @JsonTypeName("realVnc")
    public static class MacOs extends RealVncClient implements ExternalApplicationType.InstallLocationType {

        @Override
        public void launch(VncLaunchConfig configuration) throws Exception {
            var loc = findExecutable();
            var builder = createBuilder(configuration);
            var open = CommandBuilder.of().add("open", "-a").addFile(loc).add("--args");
            builder.add(0, open);
            LocalShell.getShell().command(builder).execute();
        }

        @Override
        public String getExecutable() {
            return "RealVNC Connect Viewer";
        }

        @Override
        public Optional<Path> determineInstallation() {
            try (var appsStream = Files.list(Path.of("/Applications"))) {
                var dirs = appsStream.toList();
                return dirs.stream()
                        .filter(path -> path.getFileName().toString().startsWith("VNC Viewer")
                                || path.getFileName().toString().startsWith("RealVNC Connect Viewer"))
                        .findFirst();
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable(e).handle();
                return Optional.empty();
            }
        }
    }
}
