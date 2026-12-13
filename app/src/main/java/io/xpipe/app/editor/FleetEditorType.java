package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("fleet")
@Builder
@Jacksonized
public class FleetEditorType extends ExternalEditorType.GenericPathType {

    public FleetEditorType() {
        super("fleet", false, "https://www.jetbrains.com/fleet/");
    }
}
