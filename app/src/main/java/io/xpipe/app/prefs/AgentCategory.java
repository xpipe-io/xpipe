package io.xpipe.app.prefs;

import io.xpipe.app.agent.AgentLaunchConfig;
import io.xpipe.app.agent.AgentProxyManager;
import io.xpipe.app.agent.AgentLauncher;
import io.xpipe.app.agent.ExternalAgent;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.DelayedInitComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.Hyperlinks;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import org.kordamp.ikonli.javafx.FontIcon;

import java.util.List;

public class AgentCategory extends AppPrefsCategory {

    public static OptionsBuilder agentChoice() {
        var prefs = AppPrefs.get();

        var test = new ButtonComp(AppI18n.observable("test"), new FontIcon("mdi2p-play"), () -> {
                    ThreadHelper.runFailableAsync(() -> {
                        var agent = prefs.agent.getValue();
                        if (agent == null) {
                            return;
                        }

                        AgentLauncher.launch(AgentLaunchConfig.builder()
                                .entry(DataStorage.get().local())
                                .initialPrompt("Verify that the integration works by running echo \"Hello world\" with the "
                                        + "run_command tool on the target system. Report the output.")
                                .build());
                    });
                })
                .padding(new Insets(6, 11, 6, 5))
                .apply(struc -> struc.setAlignment(Pos.CENTER_LEFT))
                .disable(Bindings.createBooleanBinding(() -> prefs.agent.getValue() == null, prefs.agent));

        // The test button is part of the choice so that it is shown above the options of the selected agent
        var choiceBuilder = OptionsChoiceBuilder.builder()
                .property(prefs.agent)
                .available(ExternalAgent.getClasses())
                .allowNull(true)
                .transformer(entryComboBox -> {
                    var websiteLinkButton =
                            new ButtonComp(AppI18n.observable("website"), new FontIcon("mdi2w-web"), () -> {
                                var c = prefs.agent.getValue();
                                if (c != null && c.getWebsite() != null) {
                                    Hyperlinks.open(c.getWebsite());
                                }
                            });
                    websiteLinkButton.minWidth(Region.USE_PREF_SIZE);

                    var hbox = new HBox(entryComboBox, websiteLinkButton.build());
                    hbox.setMaxWidth(600);
                    HBox.setHgrow(entryComboBox, Priority.ALWAYS);
                    hbox.setSpacing(10);
                    var vbox = PrefsCapabilitiesComp.withPaneBelow(
                            hbox, new PrefsCapabilitiesComp(prefs.agent, List.of(prefs.agentProxy)));
                    vbox.getChildren().add(test.build());
                    return vbox;
                })
                .build();

        return new OptionsBuilder().nameAndDescription("agentCli").sub(choiceBuilder.build(), prefs.agent);
    }

    public static OptionsBuilder agentProxyChoice() {
        var prefs = AppPrefs.get();
        var ref= new SimpleObjectProperty<DataStoreEntryRef<ShellStore>>(
                prefs.agentProxy().getValue() != null
                        ? DataStorage.get()
                                .getStoreEntryIfPresent(prefs.agentProxy().getValue())
                                .orElse(DataStorage.get().local())
                                .ref()
                        : DataStorage.get().local().ref());
        ref.addListener((observable, oldValue, newValue) -> {
            prefs.agentProxy.setValue(
                    newValue != null && !newValue.get().equals(DataStorage.get().local())
                            ? newValue.get().getUuid()
                            : null);
        });
        var proxyChoice = new DelayedInitComp(
                RegionBuilder.of(() -> {
                    var choice = new StoreChoiceComp<>(
                            null,
                            ref,
                            ShellStore.class,
                            r -> r.get().equals(DataStorage.get().local()) || AgentProxyManager.canUseAsProxy(r),
                            StoreViewState.get().getAllConnectionsCategory(),
                            null)
                            .resetTo(DataStorage.get().local().ref());
                    return choice.build();
                }),
                () -> StoreViewState.get() != null && StoreViewState.get().isInitialized());
        proxyChoice.maxWidth(600);

        return new OptionsBuilder()
                .name("agentProxy")
                .description(
                        OsType.ofLocal() == OsType.WINDOWS ? "agentProxyWindowsDescription" : "agentProxyDescription")
                .addComp(proxyChoice, ref);
    }

    private static OptionsBuilder agentProxy() {
        var prefs = AppPrefs.get();

        // For agents that are not launched by XPipe but use the MCP server in the agent environment
        var busy = new SimpleBooleanProperty();
        // Only proxies without a shared network have a tunnel that can be stopped again
        var running = AgentProxyManager.tunnelRunningProperty();
        var forward = new ButtonComp(
                        running.flatMap(r -> AppI18n.observable(
                                r ? "agentProxyStopForwardMcpButton" : "agentProxyForwardMcpButton")),
                        running.map(r -> (LabelGraphic)
                                new LabelGraphic.IconGraphic(r ? "mdi2l-lan-disconnect" : "mdi2l-lan-connect")),
                        () -> {
                            ThreadHelper.runFailableAsync(() -> {
                                BooleanScope.executeExclusive(busy, () -> {
                                    if (running.getValue()) {
                                        AgentProxyManager.stopMcpAccess();
                                    } else {
                                        AgentProxyManager.startMcpAccess();
                                    }
                                });
                            });
                        })
                .padding(new Insets(6, 11, 6, 5))
                .apply(struc -> struc.setAlignment(Pos.CENTER_LEFT))
                .disable(Bindings.createBooleanBinding(
                        () -> busy.get() || prefs.agentProxy.getValue() == null, busy, prefs.agentProxy));

        return agentProxyChoice()
                .nameAndDescription("agentProxyForwardMcp")
                .addComp(forward);
    }

    @Override
    protected String getId() {
        return "agent";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2r-robot-outline");
    }

    @Override
    protected BaseRegionBuilder<?, ?> create() {
        return new OptionsBuilder()
                .title("agentConfiguration")
                .sub(agentChoice())
                .sub(agentProxy())
                .buildComp();
    }
}
