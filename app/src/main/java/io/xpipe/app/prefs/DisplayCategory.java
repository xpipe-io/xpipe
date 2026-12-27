package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.ChoiceComp;
import io.xpipe.app.comp.base.IntFieldComp;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.OsType;

import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.control.Slider;

import atlantafx.base.controls.ProgressSliderSkin;
import atlantafx.base.theme.Styles;

import java.util.List;

public class DisplayCategory extends AppPrefsCategory {

    public static OptionsBuilder sidebarLocationChoice() {
        var prefs = AppPrefs.get();
        return new OptionsBuilder()
                .pref(prefs.sidebarLocation)
                .addComp(ChoiceComp.ofTranslatable(
                                prefs.sidebarLocation, List.of(SidebarLocation.LEFT, SidebarLocation.RIGHT), false)
                        .maxWidth(400));
    }

    @Override
    protected String getId() {
        return "display";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2m-monitor-screenshot");
    }

    @Override
    protected BaseRegionBuilder<?, ?> create() {
        var prefs = AppPrefs.get();
        return new OptionsBuilder()
                .title("displayOptions")
                .sub(new OptionsBuilder()
                        .pref(prefs.disableHardwareAcceleration)
                        .addToggle(prefs.disableHardwareAcceleration)
                        .hide(!prefs.disableHardwareAcceleration().get())
                        .pref(prefs.uiScale)
                        .addComp(
                                new IntFieldComp(prefs.uiScale).maxWidth(100).apply(struc -> {
                                    struc.setPromptText("100");
                                }),
                                prefs.uiScale)
                        .hide(new ReadOnlyBooleanWrapper(OsType.ofLocal() == OsType.MACOS
                                || AppDistributionType.get() == AppDistributionType.WEBTOP))
                        .sub(sidebarLocationChoice())
                        .pref(prefs.useSystemFont)
                        .addToggle(prefs.useSystemFont)
                        .pref(prefs.reduceColorAccents)
                        .addToggle(prefs.reduceColorAccents)
                        .pref(prefs.censorMode)
                        .addToggle(prefs.censorMode)
                        .pref(prefs.limitedTouchscreenMode)
                        .addToggle(prefs.limitedTouchscreenMode)
                        .hide(OsType.ofLocal() != OsType.LINUX
                                || AppDistributionType.get() == AppDistributionType.WEBTOP))
                .title("windowOptions")
                .sub(new OptionsBuilder()
                        .pref(prefs.windowOpacity)
                        .addComp(
                                RegionBuilder.of(() -> {
                                            var s = new Slider(0.3, 1.0, prefs.windowOpacity.get());
                                            s.getStyleClass().add(Styles.SMALL);
                                            // Don't bind, the prefs would retain the slider
                                            s.valueProperty().addListener((obs, o, n) -> {
                                                prefs.windowOpacity.set(n.doubleValue());
                                            });
                                            s.setSkin(new ProgressSliderSkin(s));
                                            return s;
                                        })
                                        .maxWidth(getCompWidth()),
                                prefs.windowOpacity)
                        .pref(prefs.saveWindowLocation)
                        .addToggle(prefs.saveWindowLocation)
                        .pref(prefs.focusWindowOnNotifications)
                        .addToggle(prefs.focusWindowOnNotifications))
                .title("applicationBehaviour")
                .sub(new OptionsBuilder()
                        .pref(prefs.startupBehaviour)
                        .addComp(ChoiceComp.ofTranslatable(
                                        prefs.startupBehaviour,
                                        PrefsChoiceValue.getSupported(StartupBehaviour.class),
                                        false)
                                .maxWidth(getCompWidth()))
                        .pref(prefs.closeBehaviour)
                        .addComp(ChoiceComp.ofTranslatable(
                                        prefs.closeBehaviour,
                                        PrefsChoiceValue.getSupported(CloseBehaviour.class),
                                        false)
                                .maxWidth(getCompWidth()))
                        .pref(prefs.hibernateBehaviour)
                        .addComp(ChoiceComp.ofTranslatable(
                                        prefs.hibernateBehaviour,
                                        PrefsChoiceValue.getSupported(HibernateBehaviour.class),
                                        true)
                                .maxWidth(getCompWidth())))
                .buildComp();
    }
}
