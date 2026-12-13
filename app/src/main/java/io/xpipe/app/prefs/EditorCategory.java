package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.editor.ExternalEditorType;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.util.*;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import org.kordamp.ikonli.javafx.FontIcon;

public class EditorCategory extends AppPrefsCategory {

    public static OptionsBuilder editorChoice() {
        var prefs = AppPrefs.get();
        var editorTest = new ButtonComp(AppI18n.observable("test"), new FontIcon("mdi2p-play"), () -> {
                    ThreadHelper.runFailableAsync(() -> {
                        var editor = AppPrefs.get().externalEditor().getValue();
                        if (editor != null) {
                            FileOpener.openReadOnlyString("If you can read this, the editor integration works");
                        }
                    });
                })
                .padding(new Insets(6, 11, 6, 5))
                .apply(struc -> struc.setAlignment(Pos.CENTER_LEFT));

        var choiceBuilder = OptionsChoiceBuilder.builder()
                .property(prefs.externalEditor)
                .available(ExternalEditorType.getClasses())
                .allowNull(false)
                .transformer(entryComboBox -> {
                    var visit = new ButtonComp(AppI18n.observable("website"), new FontIcon("mdi2w-web"), () -> {
                                var t = prefs.externalEditor().getValue();
                                if (t == null || t.getWebsite() == null) {
                                    return;
                                }

                                Hyperlinks.open(t.getWebsite());
                            })
                            .minWidth(Region.USE_PREF_SIZE);

                    var hbox = new HBox(entryComboBox, visit.build());
                    hbox.setAlignment(Pos.CENTER_LEFT);
                    hbox.setSpacing(10);
                    hbox.setMaxWidth(600);
                    HBox.setHgrow(entryComboBox, Priority.ALWAYS);
                    return hbox;
                })
                .build();
        var choice = choiceBuilder.build().buildComp();
        choice.maxWidth(600);

        return new OptionsBuilder()
                .nameAndDescription("editorProgram")
                .addComp(choice, prefs.externalEditor)
                .addComp(editorTest);
    }

    @Override
    protected String getId() {
        return "editor";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2f-file-document-edit-outline");
    }

    @Override
    protected BaseRegionBuilder<?, ?> create() {
        return new OptionsBuilder()
                .title("editorConfiguration")
                .sub(editorChoice())
                .buildComp();
    }
}
