package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("intellij")
@Builder
@Jacksonized
public class IntellijEditorType extends ExternalEditorType.GenericPathType {

    public IntellijEditorType() {
        super("idea", false, "https://www.jetbrains.com/idea/");
    }
}
