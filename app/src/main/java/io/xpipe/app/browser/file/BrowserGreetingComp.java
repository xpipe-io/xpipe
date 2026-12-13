package io.xpipe.app.browser.file;

import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.core.AppFontSizes;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;

import javafx.scene.control.Label;
import javafx.scene.layout.Region;

import atlantafx.base.theme.Styles;

import java.time.LocalDateTime;

public class BrowserGreetingComp extends SimpleRegionBuilder {

    @Override
    protected Region createSimple() {
        var r = new Label(getText());
        Listeners.listenWeak(r, AppLayoutModel.get().getSelected(), (label, ignored) -> {
            PlatformThread.runLaterIfNeeded(() -> {
                label.setText(getText());
            });
        });
        Listeners.listenWeak(r, AppI18n.activeLanguage(), (label, ignored) -> {
            PlatformThread.runLaterIfNeeded(() -> {
                label.setText(getText());
            });
        });
        AppFontSizes.title(r);
        r.getStyleClass().add(Styles.TEXT_BOLD);
        return r;
    }

    private String getText() {
        var ldt = LocalDateTime.now();
        var hour = ldt.getHour();
        String text;
        if (hour > 18 || hour < 5) {
            text = AppI18n.get("goodEvening");
        } else if (hour < 12) {
            text = AppI18n.get("goodMorning");
        } else {
            text = AppI18n.get("goodAfternoon");
        }
        return text;
    }
}
