package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("clion")
@Builder
@Jacksonized
public class ClionEditorType extends ExternalEditorType.GenericPathType {

    public ClionEditorType() {
        super("clion", false, "https://www.jetbrains.com/clion/");
    }
}
