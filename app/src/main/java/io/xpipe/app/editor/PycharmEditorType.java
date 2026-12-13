package io.xpipe.app.editor;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("pycharm")
@Builder
@Jacksonized
public class PycharmEditorType extends ExternalEditorType.GenericPathType {

    public PycharmEditorType() {
        super("pycharm", false, "https://www.jetbrains.com/pycharm/");
    }
}
