package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.TestButtonComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.rdp.ExternalRdpClient;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.Hyperlinks;

import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import org.kordamp.ikonli.javafx.FontIcon;

public class RdpCategory extends AppPrefsCategory {

    public static OptionsBuilder rdpClientChoice() {

        var prefs = AppPrefs.get();

        var choiceBuilder = OptionsChoiceBuilder.builder()
                .property(prefs.rdpClientType)
                .available(ExternalRdpClient.getClasses())
                .allowNull(false)
                .transformer(entryComboBox -> {
                    var websiteLinkButton =
                            new ButtonComp(AppI18n.observable("website"), new FontIcon("mdi2w-web"), () -> {
                                var c = prefs.rdpClientType.getValue();
                                if (c != null && c.getWebsite() != null) {
                                    Hyperlinks.open(c.getWebsite());
                                }
                            });
                    websiteLinkButton.minWidth(Region.USE_PREF_SIZE);

                    var hbox = new HBox(entryComboBox, websiteLinkButton.build());
                    hbox.setMaxWidth(600);
                    HBox.setHgrow(entryComboBox, Priority.ALWAYS);
                    hbox.setSpacing(10);
                    var vbox = PrefsCapabilitiesComp.withPaneBelow(hbox, prefs.rdpClientType);
                    vbox.getChildren()
                            .add(TestButtonComp.ofAvailability(prefs.rdpClientType).build());
                    return vbox;
                })
                .build();

        return new OptionsBuilder()
                        .nameAndDescription("rdpClient")
                        .documentationLink(DocumentationLink.RDP)
                        .sub(choiceBuilder.build(), prefs.rdpClientType);
    }

    @Override
    protected String getId() {
        return "rdp";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2r-remote-desktop");
    }

    @Override
    protected BaseRegionBuilder<?, ?> create() {
        return new OptionsBuilder()
                .title("rdpConfiguration")
                .sub(rdpClientChoice())
                .buildComp();
    }
}
