package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("bbedit")
@Builder
@Jacksonized
public class BbEditEditorType extends ExternalEditorType.MacOsEditor {

    public BbEditEditorType() {
        super("BBEdit", "https://www.barebones.com/products/bbedit/");
    }
}
