package io.xpipe.app.editor;

import io.xpipe.app.core.AppSystemInfo;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

// Cli is broken, keep inactive
@JsonTypeName("theiaide")
@Builder
@Jacksonized
public class TheiaIdeEditorType implements ExternalEditorType.WindowsType {

    @Override
    public String getWebsite() {
        return "https://theia-ide.org/";
    }

    @Override
    public boolean detach() {
        return true;
    }

    @Override
    public String getExecutable() {
        return "Theiaide";
    }

    @Override
    public Optional<Path> determineInstallation() {
        return Optional.of(AppSystemInfo.ofWindows()
                        .getLocalAppData()
                        .resolve("Programs")
                        .resolve("TheiaIDE")
                        .resolve("TheiaIDE.exe"))
                .filter(path -> Files.exists(path));
    }
}
