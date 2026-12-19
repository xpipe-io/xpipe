package io.xpipe.app.core;

import io.xpipe.app.core.window.AppMainWindow;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.webtop.WebtopDisplayScale;

import javafx.stage.Screen;

import java.util.Comparator;
import java.util.stream.IntStream;

public class AppDisplayScale {

    private static Double primaryScreenScale;
    private static Boolean defaultUiScale;

    public static void init() {
        try {
            Screen primary = Screen.getPrimary();
            if (primary != null) {
                primaryScreenScale = primary.getOutputScaleX();
            }

            var s = getConfiguredUiScale();
            if (s != null && s == 100) {
                defaultUiScale = true;
            }

            var allScreensDefault = Screen.getScreens().stream().allMatch(screen -> screen.getOutputScaleX() == 1.0);
            if (allScreensDefault) {
                defaultUiScale = true;
            }

            var renderScale = AppProperties.get().getRenderScale();
            if (renderScale != null) {
                defaultUiScale = renderScale == 1.0;
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().expected().handle();
        }
    }

    public static Integer snapUiScale(Integer input) {
        if (input == null) {
            return null;
        }

        var rest = input % 25;
        if (rest == 0) {
            return input;
        }

        var r = input - rest;
        if (r == 0) {
            return 25;
        } else {
            return r;
        }
    }

    public static boolean isDefaultUiScale() {
        return defaultUiScale != null ? defaultUiScale : false;
    }

    public static Integer getConfiguredUiScale() {
        // Webtops are always scaled according to the DPI of the connected client
        if (AppDistributionType.get() == AppDistributionType.WEBTOP) {
            return WebtopDisplayScale.getStartupScale();
        }

        return AppPrefs.get() != null ? AppPrefs.get().uiScale().getValue() : null;
    }

    // The scale XPipe's own UI is rendered at
    public static double getUiScale() {
        var renderScale = AppProperties.get().getRenderScale();
        if (renderScale != null) {
            return renderScale;
        }

        var s = getConfiguredUiScale();
        if (s != null) {
            var i = Math.clamp(s, 25, 300);
            return i / 100.0;
        }

        return primaryScreenScale != null ? primaryScreenScale : 1.0;
    }

    // The actual DPI scale of the screen the main window is on, independent of the configured UI scale.
    // External windows like terminals are scaled by this
    public static double getScreenScale() {
        var window = AppMainWindow.get();
        if (window != null && window.getStage().getOutputScaleX() > 0) {
            return window.getStage().getOutputScaleX();
        }

        return primaryScreenScale != null ? primaryScreenScale : 1.0;
    }

    public static int roundToRdpScalePercent(double scale) {
        var percent = (int) Math.round(scale * 100);
        // mstsc only accepts these values
        return IntStream.of(100, 125, 150, 175, 200, 250, 300, 400, 500)
                .boxed()
                .min(Comparator.comparingInt(v -> Math.abs(v - percent)))
                .orElseThrow();
    }
}
