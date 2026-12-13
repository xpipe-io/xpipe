package io.xpipe.app.editor;

import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

public interface VsCodiumEditorType extends ExternalEditorType {

    @JsonTypeName("vscodium")
    @Builder
    @Jacksonized
    class Windows extends ExternalEditorType.VsCodeWindowsType implements VsCodiumEditorType {

        public Windows() {
            super("https://vscodium.com/", "VSCodium", "VSCodium.exe");
        }
    }

    @JsonTypeName("vscodium")
    @Builder
    @Jacksonized
    class Linux extends ExternalEditorType.LinuxType implements VsCodiumEditorType {

        public Linux() {
            super("codium", "https://vscodium.com/", "com.vscodium.codium");
        }

        @Override
        public List<WebtopApp> getRequiredWebtopApps() {
            return List.of(WebtopApp.VSCODIUM);
        }
    }

    @JsonTypeName("vscodium")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements VsCodiumEditorType {

        public MacOs() {
            super("VSCodium", "https://vscodium.com/");
        }
    }
}
