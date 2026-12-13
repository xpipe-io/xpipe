package io.xpipe.app.prefs;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.IntegratedTextAreaComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;

public class McpCategory extends AppPrefsCategory {

    @Override
    protected String getId() {
        return "mcp";
    }

    @Override
    protected LabelGraphic getIcon() {
        return new LabelGraphic.IconGraphic("mdi2c-chat-processing-outline");
    }

    private ObservableValue<String> createMcpConfig(String format) {
        var prefs = AppPrefs.get();
        return Bindings.createStringBinding(
                () -> {
                    return format.formatted(
                                    AppNames.ofCurrent().getKebapName(),
                                    AppBeaconServer.get().getPort(),
                                    prefs.apiKeyString() != null ? prefs.apiKeyString() : "?")
                            .strip();
                },
                prefs.apiKey());
    }

    private Tab createTab(String nameKey, ObservableValue<String> template) {
        var textArea = new TextArea();
        textArea.setEditable(false);
        textArea.textProperty().bind(template);
        textArea.setPrefRowCount(12);
        var tab = new Tab();
        tab.textProperty().bind(AppI18n.observable(nameKey));
        tab.setContent(textArea);
        tab.setClosable(false);
        return tab;
    }

    @Override
    protected BaseRegionBuilder<?, ?> create() {
        var prefs = AppPrefs.get();

        var vsCodeTemplate = createMcpConfig("""
             {
               "servers": {
                 "%s": {
                   "type": "http",
                   "url": "http://localhost:%s/mcp",
                   "headers": {
                     "Authorization": "Bearer %s"
                   }
                 }
               }
             }
             """);

        var cursorTemplate = createMcpConfig("""
               {
                 "mcpServers": {
                   "%s": {
                     "type": "streamable-http",
                     "url": "http://localhost:%s/mcp",
                     "headers": {
                       "Authorization": "Bearer %s"
                     }
                   }
                 }
               }
               """);

        var warpTemplate = createMcpConfig("""
               {
                 "%s": {
                   "serverUrl": "http://localhost:%s/mcp",
                   "headers": {
                     "Authorization": "Bearer %s"
                   }
                 }
               }
               """);

        var serverUrlTemplate = createMcpConfig("""
               {
                 "mcpServers": {
                   "%s": {
                     "serverUrl": "http://localhost:%s/mcp",
                     "headers": {
                       "Authorization": "Bearer %s"
                     }
                   }
                 }
               }
               """);

        var zedTemplate = createMcpConfig("""
               {
                 "context_servers": {
                   "%s": {
                     "url": "http://localhost:%s/mcp",
                     "headers": {
                       "Authorization": "Bearer %s"
                     }
                   }
                 }
               }
               """);

        var urlHeadersTemplate = createMcpConfig("""
               {
                 "mcpServers": {
                   "%s": {
                     "url": "http://localhost:%s/mcp",
                     "headers": {
                       "Authorization": "Bearer %s"
                     }
                   }
                 }
               }
               """);

        var tabComp = RegionBuilder.of(() -> {
            var tabPane = new TabPane();
            tabPane.getTabs()
                    .addAll(
                            createTab("vscode", vsCodeTemplate),
                            createTab("visualStudio", vsCodeTemplate),
                            createTab("cursor", cursorTemplate),
                            createTab("windsurf", serverUrlTemplate),
                            createTab("zed", zedTemplate),
                            createTab("jetBrainsIdes", urlHeadersTemplate),
                            createTab("lmStudio", urlHeadersTemplate),
                            createTab("warp", warpTemplate),
                            createTab("antigravity", serverUrlTemplate));
            return tabPane;
        });

        return new OptionsBuilder()
                .title("mcpServer")
                .sub(new OptionsBuilder()
                        // Agent sessions always have access, this only shows that state
                        .nameAndDescription("basicMcpServer")
                        .addToggle(new SimpleBooleanProperty(true))
                        .disable()
                        .hide(Bindings.createBooleanBinding(() -> prefs.agent.getValue() == null, prefs.agent))
                        .pref(prefs.enableMcpServer)
                        .addToggle(prefs.enableMcpServer)
                        .nameAndDescription("mcpClientConfigurationDetails")
                        .addComp(tabComp)
                        .hide(prefs.enableMcpServer.not())
                        .pref(prefs.allowExternalApiRequests)
                        .addToggle(prefs.allowExternalApiRequests)
                        .hide("true".equalsIgnoreCase(System.getenv("XPIPE_API_SERVER")))
                )
                .title("agentContext")
                .sub(new OptionsBuilder()
                        .pref(prefs.mcpAdditionalContext)
                        .addComp(new IntegratedTextAreaComp(
                                        prefs.mcpAdditionalContext,
                                        "prompt",
                                        new ReadOnlyStringWrapper("txt"),
                                        true)
                                .applyStructure(structure -> {
                                    structure
                                            .getTextArea()
                                            .promptTextProperty()
                                            .bind(AppI18n.observable("mcpAdditionalContextSample"));
                                })
                                .maxWidth(getCompWidth())))
                .buildComp();
    }
}
