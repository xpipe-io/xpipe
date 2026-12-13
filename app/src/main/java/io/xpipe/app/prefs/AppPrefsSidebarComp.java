package io.xpipe.app.prefs;

import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.SimpleRegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.IconTileComp;
import io.xpipe.app.comp.base.LabelComp;
import io.xpipe.app.comp.base.ScrollComp;
import io.xpipe.app.comp.base.VerticalComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppRestart;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.Listeners;
import io.xpipe.app.platform.PlatformThread;

import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.layout.Region;
import javafx.scene.text.TextAlignment;

import org.kordamp.ikonli.javafx.FontIcon;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class AppPrefsSidebarComp extends SimpleRegionBuilder {

    private static final Map<Class<?>, String> GROUP_STARTS = Map.of(
            SyncCategory.class, "prefsGroupVault",
            TerminalCategory.class, "prefsGroupIntegrations",
            AgentCategory.class, "prefsGroupAutomation",
            ConnectionHubCategory.class, "prefsGroupInterface",
            WorkspacesCategory.class, "prefsGroupOther");

    @Override
    protected Region createSimple() {
        var effectiveCategories = AppPrefs.get().getCategories().stream()
                .filter(appPrefsCategory -> appPrefsCategory.show())
                .toList();
        var buttons = new ArrayList<BaseRegionBuilder<?, ?>>();
        for (var appPrefsCategory : effectiveCategories) {
            var group = GROUP_STARTS.get(appPrefsCategory.getClass());
            if (!buttons.isEmpty() && group != null) {
                var title = new LabelComp(AppI18n.observable(group));
                title.style("group-title");
                buttons.add(new VerticalComp(
                        List.of(RegionBuilder.hseparator().padding(new Insets(3, 8, 0, 8)), title)));
            }

            buttons.add(new ButtonComp(
                                    AppI18n.observable(appPrefsCategory.getId()),
                                    new ReadOnlyObjectWrapper<>(new LabelGraphic.NodeGraphic(
                                            () -> new IconTileComp(appPrefsCategory.getIcon()).build())),
                                    () -> {
                                        AppPrefs.get().getSelectedCategory().setValue(appPrefsCategory);
                                    })
                            .apply(struc -> {
                                struc.setGraphicTextGap(9);
                                struc.setTextAlignment(TextAlignment.LEFT);
                                struc.setAlignment(Pos.CENTER_LEFT);
                                Listeners.subscribeWeak(struc, AppPrefs.get().getSelectedCategory(), (s, val) -> {
                                    s.pseudoClassStateChanged(
                                            PseudoClass.getPseudoClass("selected"), appPrefsCategory.equals(val));
                                });
                            })
                            .maxWidth(2000));
        }

        var categoryButtons = new VerticalComp(buttons);
        categoryButtons.apply(struc -> {
            Listeners.subscribeWeak(struc, AppPrefs.get().getSelectedCategory(), (s, val) -> {
                // Null is only set temporarily to reset the scroll position
                if (val == null) {
                    return;
                }

                PlatformThread.runLaterIfNeeded(() -> {
                    var index = effectiveCategories.indexOf(val);
                    var categoryNodes = s.getChildren().stream()
                            .filter(node -> node instanceof Button)
                            .toList();
                    if (index < 0 || index >= categoryNodes.size()) {
                        return;
                    }

                    ((Button) categoryNodes.get(index)).fire();
                });
            });
        });

        var restartButton = new ButtonComp(AppI18n.observable("restartApp"), new FontIcon("mdi2r-restart"), () -> {
            AppRestart.restart();
        });
        restartButton.maxWidth(2000);
        restartButton.show(AppPrefs.get().getRequiresRestart());
        restartButton.padding(new Insets(6, 10, 6, 6));

        var vbox = new VerticalComp(List.of(categoryButtons, RegionBuilder.vspacer(), restartButton));
        vbox.style("sidebar");

        // The box is scrolled as a whole so that the scrollbar is shown outside of it
        var scroll = new ScrollComp(vbox);
        scroll.apply(sp -> sp.setFitToHeight(true));
        return scroll.build();
    }
}
