package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("gedit")
@Builder
@Jacksonized
public class GeditEditorType extends ExternalEditorType.LinuxType {

    public GeditEditorType() {
        super("gedit", "https://gedit-text-editor.org/", "org.gnome.gedit");
    }
}
