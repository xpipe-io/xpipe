package io.xpipe.app.vnc;

import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.LocalFileTracker;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public abstract class RemoteViewerVncClient implements ExternalVncClient {

    private static String escapeValue(String value) {
        // Values are read with GLib key files
        return value.replace("\\", "\\\\")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    protected abstract void launchApplication(CommandBuilder builder) throws Exception;

    @Override
    public void launch(VncLaunchConfig configuration) throws Exception {
        var file = writeVncConfigFile(configuration);
        LocalFileTracker.deleteOnExit(file);
        launchApplication(CommandBuilder.of().addFile(file));
    }

    private Path writeVncConfigFile(VncLaunchConfig configuration) throws Exception {
        var vv = new StringBuilder();
        vv.append("[virt-viewer]\n");
        vv.append("type=vnc\n");
        vv.append("host=").append(escapeValue(configuration.getHost())).append("\n");
        vv.append("port=").append(configuration.getPort()).append("\n");
        vv.append("title=").append(escapeValue(configuration.getTitle())).append("\n");
        vv.append("delete-this-file=1\n");

        var user = configuration.retrieveUsername();
        if (user.isPresent()) {
            vv.append("username=").append(escapeValue(user.get())).append("\n");
        }

        var pass = configuration.retrievePassword();
        if (pass.isPresent()) {
            vv.append("password=")
                    .append(escapeValue(pass.get().getSecretValue()))
                    .append("\n");
        }

        // Use a unique name per launch so that launches with the same title don't overwrite each other's file
        var file = AppLocalTemp.getLocalTempDataDirectory("vnc").resolve(UUID.randomUUID() + ".vv");
        Files.writeString(file, vv.toString());
        return file;
    }

    @Override
    public String getWebsite() {
        return "https://virt-manager.org";
    }

    @Override
    public boolean supportsPasswordPassing() {
        return true;
    }

    // Also used by the SPICE client, which is part of the same installation
    public static Optional<Path> findWindowsInstallation() {
        var roots = new ArrayList<Path>();
        roots.add(AppSystemInfo.ofWindows().getProgramFiles());
        var x86 = System.getenv("ProgramFiles(x86)");
        if (x86 != null && !x86.isBlank()) {
            roots.add(Path.of(x86));
        }

        for (var root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }

            try (var stream = Files.list(root)) {
                var found = stream.filter(path -> path.getFileName().toString().startsWith("VirtViewer"))
                        .map(path -> path.resolve("bin", "remote-viewer.exe"))
                        .filter(Files::isRegularFile)
                        // Versions are installed side by side in directories like VirtViewer v11.0-256,
                        // so pad all numbers to compare them numerically and pick the newest one
                        .max(Comparator.comparing(path -> Pattern.compile("\\d+")
                                .matcher(path.toString())
                                .replaceAll(r -> "0".repeat(Math.max(0, 10 - r.group().length())) + r.group())));
                if (found.isPresent()) {
                    return found;
                }
            } catch (IOException e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
            }
        }
        return Optional.empty();
    }

    @Builder
    @Jacksonized
    @JsonTypeName("remoteViewer")
    public static class Windows extends RemoteViewerVncClient implements ExternalApplicationType.WindowsType {

        @Override
        public boolean detach() {
            return true;
        }

        @Override
        public String getExecutable() {
            return "remote-viewer.exe";
        }

        @Override
        public Optional<Path> determineInstallation() {
            return findWindowsInstallation();
        }

        @Override
        protected void launchApplication(CommandBuilder builder) throws Exception {
            launch(builder);
        }
    }

    @Builder
    @Jacksonized
    @JsonTypeName("remoteViewer")
    public static class Linux extends RemoteViewerVncClient implements ExternalApplicationType.LinuxApplication {

        @Override
        protected void launchApplication(CommandBuilder builder) throws Exception {
            launch(builder);
        }

        @Override
        public String getExecutable() {
            return "remote-viewer";
        }

        @Override
        public boolean detach() {
            return true;
        }

        @Override
        public String getFlatpakId() {
            return "org.virt_manager.virt-viewer";
        }
    }

    @Builder
    @Jacksonized
    @JsonTypeName("remoteViewer")
    public static class MacOs extends RemoteViewerVncClient implements ExternalApplicationType.PathApplication {

        @Override
        protected void launchApplication(CommandBuilder builder) throws Exception {
            launch(builder);
        }

        @Override
        public String getExecutable() {
            return "remote-viewer";
        }

        @Override
        public boolean detach() {
            return true;
        }
    }
}
