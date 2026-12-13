package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

public interface WindsurfEditorType extends ExternalEditorType {

    @JsonTypeName("windsurf")
    @Builder
    @Jacksonized
    class Windows extends ExternalEditorType.VsCodeWindowsType implements WindsurfEditorType {

        public Windows() {
            super("https://windsurf.com/editor", "Windsurf", "Windsurf.exe");
        }
    }

    @JsonTypeName("windsurf")
    @Builder
    @Jacksonized
    class Linux extends ExternalEditorType.LinuxPathType implements WindsurfEditorType {

        public Linux() {
            super("windsurf", "https://windsurf.com/editor");
        }
    }

    @JsonTypeName("windsurf")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements WindsurfEditorType {

        public MacOs() {
            super("Windsurf", "https://windsurf.com/editor");
        }
    }
}
