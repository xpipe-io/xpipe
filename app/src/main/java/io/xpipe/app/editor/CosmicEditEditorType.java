package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("cosmicEdit")
@Builder
@Jacksonized
public class CosmicEditEditorType extends ExternalEditorType.LinuxPathType {

    public CosmicEditEditorType() {
        super("cosmic-edit", "https://github.com/pop-os/cosmic-edit");
    }
}
