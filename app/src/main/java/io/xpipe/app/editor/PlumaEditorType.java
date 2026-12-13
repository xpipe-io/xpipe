package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("pluma")
@Builder
@Jacksonized
public class PlumaEditorType extends ExternalEditorType.LinuxPathType {

    public PlumaEditorType() {
        super("pluma", "https://github.com/mate-desktop/pluma");
    }
}
