package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("leafpad")
@Builder
@Jacksonized
public class LeafpadEditorType extends ExternalEditorType.LinuxPathType {

    public LeafpadEditorType() {
        super("leafpad", "https://snapcraft.io/leafpad");
    }
}
