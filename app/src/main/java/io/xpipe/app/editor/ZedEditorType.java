package io.xpipe.app.editor;

import io.xpipe.app.core.AppSystemInfo;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

public interface ZedEditorType extends ExternalEditorType {

    @JsonTypeName("zed")
    @Builder
    @Jacksonized
    class Windows implements ExternalEditorType.WindowsType, ZedEditorType {

        @Override
        public String getWebsite() {
            return "https://zed.dev/";
        }

        @Override
        public String getExecutable() {
            return "Zed.exe";
        }

        @Override
        public Optional<Path> determineInstallation() {
            var nightly = AppSystemInfo.ofWindows().getLocalAppData().resolve("Programs", "Zed Nightly", "Zed.exe");
            if (Files.exists(nightly)) {
                return Optional.of(nightly);
            }

            var regular = AppSystemInfo.ofWindows().getLocalAppData().resolve("Programs", "Zed", "Zed.exe");
            if (Files.exists(regular)) {
                return Optional.of(regular);
            }

            return Optional.empty();
        }

        @Override
        public boolean detach() {
            return false;
        }
    }

    @JsonTypeName("zed")
    @Builder
    @Jacksonized
    class Linux extends ExternalEditorType.LinuxType implements ZedEditorType {

        public Linux() {
            super("zed", "https://zed.dev/", "dev.zed.Zed");
        }
    }

    @JsonTypeName("zed")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements ZedEditorType {

        public MacOs() {
            super("Zed", "https://zed.dev/");
        }
    }
}
