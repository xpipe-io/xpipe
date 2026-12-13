package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("webstorm")
@Builder
@Jacksonized
public class WebstormEditorType extends ExternalEditorType.GenericPathType {

    public WebstormEditorType() {
        super("webstorm", false, "https://www.jetbrains.com/webstorm/");
    }
}
