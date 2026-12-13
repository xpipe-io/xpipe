package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("kate")
@Builder
@Jacksonized
public class KateEditorType extends ExternalEditorType.LinuxType {

    public KateEditorType() {
        super("kate", "https://kate-editor.org", "org.kde.kate");
    }
}
