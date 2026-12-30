package io.xpipe.app.core.window;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.platform.GlobalStringProperty;
import io.xpipe.app.prefs.WorkspaceManager;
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
                update();
            });
        }

        var l = AppI18n.activeLanguage();
        l.subscribe(ignored -> {
            update();
        });
    }

    // Synchronized so that a concurrent update can't overwrite the title with an outdated one
    public static synchronized void update() {
        title.setValue(createTitle());
    }

    private static String createTitle() {
        var license = LicenseProvider.get();
        var licenseSuffix = license != null ? " " + license.licenseTitle().getValue() : "";
        var prefix = AppProperties.get().isStaging() ? "[Public Test Build, Not a proper release] " : "";
        return createWorkspacePrefix() + prefix + AppNames.ofMain().getName() + licenseSuffix + " ("
                + AppProperties.get().getVersion() + ")";
    }

    private static String createWorkspacePrefix() {
        var manager = WorkspaceManager.get();
        var workspace = manager != null ? manager.getCurrent() : null;
        if (workspace == null || workspace.getDir().equals(AppProperties.get().getDefaultDataDir())) {
            return "";
        }

        return workspace.getName() + " - ";
    }
}
