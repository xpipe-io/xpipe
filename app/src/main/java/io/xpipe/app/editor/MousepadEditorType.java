package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("mousepad")
@Builder
@Jacksonized
public class MousepadEditorType extends ExternalEditorType.LinuxType {

    public MousepadEditorType() {
        super("mousepad", "https://docs.xfce.org/apps/mousepad/start", "org.xfce.mousepad");
    }
}
