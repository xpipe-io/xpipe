package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.base.ChoiceComp;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;

public class UpdatesCategory extends AppPrefsCategory {

    @Override
    protected String getId() {
        return "updates";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2d-download-box-outline");
    }

    public BaseRegionBuilder<?, ?> create() {
        var prefs = AppPrefs.get();
        var builder = new OptionsBuilder();
        builder.title("updates")
                .sub(new OptionsBuilder()
                        .pref(prefs.updateChannel)
                        .addComp(ChoiceComp.ofTranslatable(
                                        prefs.updateChannel,
                                        PrefsChoiceValue.getSupported(UpdateChannel.class),
                                        false)
                                .maxWidth(getCompWidth())));
        return builder.buildComp();
    }
}
