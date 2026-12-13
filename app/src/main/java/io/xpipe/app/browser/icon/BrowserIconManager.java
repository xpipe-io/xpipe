package io.xpipe.app.browser.icon;

import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.core.AppImages;
import io.xpipe.app.core.AppResources;

import org.apache.commons.io.FilenameUtils;

public class BrowserIconManager {

    private static boolean loaded;

    public static synchronized void init() {
        if (!loaded) {
            BrowserIconFileType.loadDefinitions();
            BrowserIconDirectoryType.loadDefinitions();
            loaded = true;
        }
    }

    public static synchronized void reset() {
        BrowserIconFileType.reset();
        BrowserIconDirectoryType.reset();
        loaded = false;
    }

    public static void loadIfNecessary(String s) {
        var res = AppDisplayScale.isDefaultUiScale() ? "24" : "40";
        var key = "browser/" + FilenameUtils.getBaseName(s) + "-" + res + ".png";
        if (AppImages.hasImage(key)) {
            return;
        }

        AppResources.with(AppResources.MAIN_MODULE, key, file -> {
            AppImages.loadImage(file, key);
        });
    }
}
