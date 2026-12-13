package io.xpipe.app.vnc;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

@Builder
@Jacksonized
@JsonTypeName("tightVnc")
public class TightVncClient implements ExternalApplicationType.WindowsType, ExternalVncClient {

    @Override
    public boolean detach() {
        return false;
    }

    @Override
    public String getExecutable() {
        return "tvnviewer.exe";
    }

    @Override
    public Optional<Path> determineInstallation() {
        return Optional.of(AppSystemInfo.ofWindows()
                        .getProgramFiles()
                        .resolve("TightVNC")
                        .resolve("tvnviewer.exe"))
                .filter(path -> Files.exists(path));
    }

    @Override
    public void launch(VncLaunchConfig configuration) throws Exception {
        var builder = CommandBuilder.of()
                .addQuotedKeyValue("-host", configuration.getHost())
                .addQuotedKeyValue("-port", "" + configuration.getPort());
        var pw = configuration.retrievePassword();
        pw.ifPresent(secretValue -> builder.addQuotedKeyValue("-password", secretValue.getSecretValue())
                .sensitive());
        launch(builder);
    }

    @Override
    public boolean supportsPasswordPassing() {
        return true;
    }

    @Override
    public String getWebsite() {
        return "https://www.tightvnc.com";
    }
}
