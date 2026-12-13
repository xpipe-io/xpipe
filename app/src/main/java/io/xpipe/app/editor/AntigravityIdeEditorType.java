package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("antigravityIde")
@Builder
@Jacksonized
public class AntigravityIdeEditorType extends ExternalEditorType.VsCodeWindowsType {

    public AntigravityIdeEditorType() {
        super("https://antigravity.google/", "Antigravity IDE", "Antigravity IDE.exe");
    }
}
