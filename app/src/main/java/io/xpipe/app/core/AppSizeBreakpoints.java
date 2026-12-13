package io.xpipe.app.core;

import io.xpipe.app.core.window.AppMainWindow;

import io.xpipe.app.platform.GlobalBooleanProperty;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.value.ObservableBooleanValue;

public class AppSizeBreakpoints {

    private static final BooleanProperty compactMode = new GlobalBooleanProperty();
    private static final BooleanProperty portraitMode = new GlobalBooleanProperty();

    public static ObservableBooleanValue compactMode() {
        return compactMode;
    }

    public static ObservableBooleanValue portraitMode() {
        return portraitMode;
    }

    public static void init() {
        // No window exists if the platform is not initialized, e.g. in unattended Linux runs
        var window = AppMainWindow.get();
        if (window == null || window.getStage() == null) {
            return;
        }

        var stage = window.getStage();
        compactMode.bind(Bindings.createBooleanBinding(() -> stage.getWidth() <= 1000, stage.widthProperty()));
        portraitMode.bind(Bindings.createBooleanBinding(() -> stage.getWidth() <= 700, stage.widthProperty()));
    }
}
