package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

public interface VoidEditorType extends ExternalEditorType {

    @JsonTypeName("void")
    @Builder
    @Jacksonized
    class Windows extends ExternalEditorType.VsCodeWindowsType implements VoidEditorType {

        public Windows() {
            super("https://voideditor.com/", "Void", "Void.exe");
        }
    }

    @JsonTypeName("void")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements VoidEditorType {

        public MacOs() {
            super("Void", "https://voideditor.com/");
        }
    }
}
