package io.xpipe.app.editor;

import io.xpipe.app.util.WindowsRegistry;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Path;
import java.util.Optional;

@JsonTypeName("notepad++")
@Builder
@Jacksonized
public class NotepadPlusPlusEditorType implements ExternalEditorType.WindowsType {

    @Override
    public String getWebsite() {
        return "https://notepad-plus-plus.org/";
    }

    @Override
    public boolean detach() {
        return false;
    }

    @Override
    public String getExecutable() {
        return "notepad++";
    }

    @Override
    public Optional<Path> determineInstallation() {
        var found = WindowsRegistry.local()
                .readStringValueIfPresent(WindowsRegistry.HKEY_LOCAL_MACHINE, "SOFTWARE\\Notepad++", null);

        // Check 32 bit install
        if (found.isEmpty()) {
            found = WindowsRegistry.local()
                    .readStringValueIfPresent(
                            WindowsRegistry.HKEY_LOCAL_MACHINE, "SOFTWARE\\WOW6432Node\\Notepad++", null);
        }
        return found.map(p -> p + "\\notepad++.exe").map(Path::of);
    }
}
