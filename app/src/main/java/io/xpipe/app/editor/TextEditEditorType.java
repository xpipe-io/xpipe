package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("textEdit")
@Builder
@Jacksonized
public class TextEditEditorType extends ExternalEditorType.MacOsEditor {

    public TextEditEditorType() {
        super("TextEdit", "https://support.apple.com/en-gb/guide/textedit/welcome/mac");
    }
}
