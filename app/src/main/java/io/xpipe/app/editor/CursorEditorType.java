package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

public interface CursorEditorType extends ExternalEditorType {

    @JsonTypeName("cursor")
    @Builder
    @Jacksonized
    class Windows extends ExternalEditorType.VsCodeWindowsType implements CursorEditorType {

        public Windows() {
            super("https://cursor.com/", "cursor", "Cursor.exe");
        }
    }

    @JsonTypeName("cursor")
    @Builder
    @Jacksonized
    class Linux extends ExternalEditorType.LinuxPathType implements CursorEditorType {

        public Linux() {
            super("cursor", "https://cursor.com/");
        }
    }

    @JsonTypeName("cursor")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements CursorEditorType {

        public MacOs() {
            super("Cursor", "https://cursor.com/");
        }
    }
}
