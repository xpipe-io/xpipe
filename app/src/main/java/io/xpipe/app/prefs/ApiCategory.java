package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.InputGroupComp;
import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.platform.ClipboardHelper;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.secret.InPlaceSecretValue;

import javafx.beans.property.SimpleStringProperty;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public class ApiCategory extends AppPrefsCategory {

    @Override
    protected String getId() {
        return "api";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2c-code-json");
    }

    @Override
    protected BaseRegionBuilder<?, ?> create() {
        var prefs = AppPrefs.get();

        var apiKeyText = new SimpleStringProperty(prefs.apiKeyString());
        apiKeyText.addListener((obs, o, n) -> {
            if (!Objects.equals(n, prefs.apiKeyString())) {
                prefs.apiKey.setValue(n != null ? InPlaceSecretValue.of(n) : null);
            }
        });
        Listeners.listenWeak(apiKeyText, prefs.apiKey, (text, n) -> {
            var s = n != null ? n.getSecretValue() : null;
            if (!Objects.equals(s, text.get())) {
                text.set(s);
            }
        });
        var field = new TextFieldComp(apiKeyText).hgrow();
        var copy = new ButtonComp(null, new LabelGraphic.IconGraphic("mdi2c-clipboard-multiple-outline"), () -> {
                    ClipboardHelper.copyPassword(prefs.apiKey.getValue(), true);
                })
                .disable(prefs.apiKey.isNull())
                .describe(d -> d.nameKey("copy"));
        var refresh = new ButtonComp(null, new LabelGraphic.IconGraphic("mdi2r-refresh"), () -> {
                    prefs.apiKey.setValue(InPlaceSecretValue.of(UUID.randomUUID().toString()));
                })
                .describe(d -> d.nameKey("refresh"));
        var apiKeyField = new InputGroupComp(List.of(field, copy, refresh)).setMainReference(field);
        apiKeyField.maxWidth(getCompWidth());

        return new OptionsBuilder()
                .title("apiServer")
                .sub(new OptionsBuilder()
                        .pref(prefs.enableHttpApi)
                        .addToggle(prefs.enableHttpApi)
                        .pref(prefs.apiKey)
                        .addComp(apiKeyField, prefs.apiKey)
                        .pref(prefs.allowExternalApiRequests)
                        .addToggle(prefs.allowExternalApiRequests)
                        .hide("true".equalsIgnoreCase(System.getenv("XPIPE_API_SERVER")))
                        .pref(prefs.disableApiAuthentication)
                        .addToggle(prefs.disableApiAuthentication))
                .buildComp();
    }
}
