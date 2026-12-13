package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("sublime")
@Builder
@Jacksonized
public class SublimeEditorType extends ExternalEditorType.MacOsEditor {

    public SublimeEditorType() {
        super("Sublime Text", "https://www.sublimetext.com/");
    }
}
