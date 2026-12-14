package io.xpipe.app.core.window;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.platform.GlobalStringProperty;
import io.xpipe.app.util.LicenseProvider;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

import lombok.Getter;

public class AppWindowTitle {

    // Changed by license changes, which happen on background threads
    @Getter
    private static final StringProperty title = new GlobalStringProperty(createTitle());

    public static void init() {
        if (LicenseProvider.get() != null) {
            var t = LicenseProvider.get().licenseTitle();
            t.subscribe(ignored -> {
                title.setValue(createTitle());
            });
        }

        var l = AppI18n.activeLanguage();
        l.subscribe(ignored -> {
            title.setValue(createTitle());
        });
    }

    private static String createTitle() {
        var license = LicenseProvider.get();
        var licenseSuffix = license != null ? " " + license.licenseTitle().getValue() : "";
        var prefix = AppProperties.get().isStaging() ? "[Public Test Build, Not a proper release] " : "";
        return prefix + AppNames.ofMain().getName() + licenseSuffix + " (" + AppProperties.get().getVersion() + ")";
    }
}
