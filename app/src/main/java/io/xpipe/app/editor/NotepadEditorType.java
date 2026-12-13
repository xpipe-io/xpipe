package io.xpipe.app.editor;

import io.xpipe.app.core.AppSystemInfo;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Path;
import java.util.Optional;

@JsonTypeName("notepad")
@Builder
@Jacksonized
public class NotepadEditorType implements ExternalEditorType.WindowsType {

    @Override
    public String getWebsite() {
        return "https://apps.microsoft.com/detail/9msmlrh6lzf3?hl=en-US&gl=US";
    }

    @Override
    public boolean detach() {
        return false;
    }

    @Override
    public String getExecutable() {
        return "notepad";
    }

    @Override
    public Optional<Path> determineInstallation() {
        return Optional.of(AppSystemInfo.ofWindows().getSystemRoot().resolve("System32", "notepad.exe"));
    }
}
