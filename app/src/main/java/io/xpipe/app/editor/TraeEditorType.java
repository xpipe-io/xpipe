package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

public interface TraeEditorType extends ExternalEditorType {

    @JsonTypeName("trae")
    @Builder
    @Jacksonized
    class Windows extends ExternalEditorType.VsCodeWindowsType implements TraeEditorType {

        public Windows() {
            super("https://www.trae.ai/", "Trae", "Trae.exe");
        }
    }

    @JsonTypeName("trae")
    @Builder
    @Jacksonized
    class MacOs extends ExternalEditorType.MacOsEditor implements TraeEditorType {

        public MacOs() {
            super("Trae", "https://www.trae.ai/");
        }
    }
}
