package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("westonEditor")
@Builder
@Jacksonized
public class WestonEditorType extends ExternalEditorType.LinuxPathType {

    public WestonEditorType() {
        super("weston-editor", "https://wayland.pages.freedesktop.org/weston/");
    }
}
