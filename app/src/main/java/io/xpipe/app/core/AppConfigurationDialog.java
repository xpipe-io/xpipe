package io.xpipe.app.core;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.comp.base.ScrollComp;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.PlatformState;
import io.xpipe.app.prefs.*;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.OsType;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.scene.layout.Region;

public class AppConfigurationDialog {

    public static void showIfNeeded() {
        if (AppProperties.get().isTest()) {
            return;
        }

        var initial = AppProperties.get().isInitialLaunch();
        // Users of older versions without the agent choice have to be asked once if no installed agent was detected
        var agentSetup = !initial && !AppCache.getBoolean("agentSetupShown", false);
        // New installs start with the default side, only users of older versions are asked once
        var sidebarSetup = !initial && !AppCache.getBoolean("sidebarSetupShown", false);
        if (!initial && !agentSetup && !sidebarSetup) {
            return;
        }

        // We might be running in background mode
        if (PlatformState.getCurrent() != PlatformState.RUNNING) {
            return;
        }

        AppCache.update("agentSetupShown", true);
        AppCache.update("sidebarSetupShown", true);
        var showAgent = initial || (agentSetup && AppPrefs.get().agent().getValue() == null);
        if (!showAgent && !sidebarSetup) {
            return;
        }

        // Enforce that everything is created on the platform thread to align with prefs comp
        Platform.runLater(() -> {
            var options = new OptionsBuilder();
            if (initial) {
                options.sub(PersonalizationCategory.languageChoice())
                        .sub(PersonalizationCategory.themeChoice())
                        .addComp(RegionBuilder.hseparator())
                        .sub(TerminalCategory.terminalChoice(false));

                if (OsType.ofLocal() != OsType.WINDOWS
                        && AppPrefs.get().terminalMultiplexer().getValue() != null) {
                    options.sub(TerminalCategory.terminalMultiplexer());
                }

                options.addComp(RegionBuilder.hseparator());
                options.sub(EditorCategory.editorChoice());
                options.addComp(RegionBuilder.hseparator());
                options.sub(PasswordManagerCategory.passwordManagerChoice());
                if (OsType.ofLocal() == OsType.WINDOWS) {
                    options.addComp(RegionBuilder.hseparator());
                    options.sub(RdpCategory.rdpClientChoice());
                }
            }

            if (sidebarSetup) {
                options.sub(DisplayCategory.sidebarLocationChoice());
            }

            if (showAgent) {
                if (initial || sidebarSetup) {
                    options.addComp(RegionBuilder.hseparator());
                }
                options.sub(AgentCategory.agentChoice());
                options.addComp(AgentCategory.agentProxyChoice()
                        .buildComp()
                        .hide(Bindings.createBooleanBinding(
                                () -> AppPrefs.get().agent().getValue() == null,
                                AppPrefs.get().agent())));
            }

            var optionsComp = options.buildComp();
            optionsComp.style("initial-setup");
            optionsComp.style("prefs-container");

            var scroll = new ScrollComp(optionsComp);
            scroll.apply(struc -> {
                struc.prefHeightProperty().bind(((Region) struc.getContent()).heightProperty());
            });
            scroll.minWidth(650);
            scroll.prefWidth(650);

            var modal = ModalOverlay.of(
                    initial ? "initialSetup" : sidebarSetup ? "newOptions" : "agentConfiguration", scroll);
            if (initial) {
                modal.addButton(new ModalButton(
                        "docs",
                        () -> {
                            DocumentationLink.INTRO.open();
                        },
                        false,
                        false));
            }
            modal.addButton(ModalButton.ok());
            AppDialog.show(modal);
        });
    }
}
