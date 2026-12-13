package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

public interface AntigravityEditorType extends ExternalEditorType {

    @JsonTypeName("antigravity")
    @Builder
    @Jacksonized
    class Windows extends ExternalEditorType.VsCodeWindowsType implements AntigravityEditorType {

        public Windows() {
            super("https://antigravity.google/", "Antigravity", "Antigravity.exe");
        }
    }

    @JsonTypeName("antigravity")
    @Builder
    @Jacksonized
    class Linux extends ExternalEditorType.LinuxType implements AntigravityEditorType {

        public Linux() {
            super("antigravity", "https://antigravity.google/", null);
        }
    }

    @JsonTypeName("antigravity")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements AntigravityEditorType {

        public MacOs() {
            super("Antigravity", "https://antigravity.google/");
        }
    }
}
