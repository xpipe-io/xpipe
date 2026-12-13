package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("gnomeTextEditor")
@Builder
@Jacksonized
public class GnomeTextEditorType extends ExternalEditorType.LinuxType {

    public GnomeTextEditorType() {
        super("gnome-text-editor", "LinuxType", "org.gnome.TextEditor");
    }
}
