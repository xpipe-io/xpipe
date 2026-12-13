package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

public interface KiroEditorType extends ExternalEditorType {

    @JsonTypeName("kiro")
    @Builder
    @Jacksonized
    class Windows extends ExternalEditorType.VsCodeWindowsType implements KiroEditorType {

        public Windows() {
            super("https://kiro.dev/", "Kiro", "Kiro.exe");
        }
    }

    @JsonTypeName("kiro")
    @Builder
    @Jacksonized
    class Linux extends ExternalEditorType.LinuxPathType implements KiroEditorType {

        public Linux() {
            super("kiro", "https://kiro.dev/");
        }
    }

    @JsonTypeName("kiro")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements KiroEditorType {

        public MacOs() {
            super("Kiro", "https://kiro.dev/");
        }
    }
}
