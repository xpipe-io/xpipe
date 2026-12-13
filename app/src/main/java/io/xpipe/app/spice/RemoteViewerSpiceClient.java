package io.xpipe.app.spice;

import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.vnc.RemoteViewerVncClient;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Path;
import java.util.Optional;

public abstract class RemoteViewerSpiceClient implements ExternalSpiceClient {

    protected abstract void launchApplication(CommandBuilder builder) throws Exception;

    @Override
    public void launch(SpiceLaunchConfig configuration) throws Exception {
        launchApplication(CommandBuilder.of().addFile(configuration.getFile()));
    }

    @Override
    public String getWebsite() {
        return "https://virt-manager.org";
    }

    @Builder
    @Jacksonized
    @JsonTypeName("remoteViewer")
    public static class Windows extends RemoteViewerSpiceClient implements ExternalApplicationType.WindowsType {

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
            return RemoteViewerVncClient.findWindowsInstallation();
        }

        @Override
        protected void launchApplication(CommandBuilder builder) throws Exception {
            launch(builder);
        }
    }

    @Builder
    @Jacksonized
    @JsonTypeName("remoteViewer")
    public static class Linux extends RemoteViewerSpiceClient implements ExternalApplicationType.LinuxApplication {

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
    public static class MacOs extends RemoteViewerSpiceClient implements ExternalApplicationType.PathApplication {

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
