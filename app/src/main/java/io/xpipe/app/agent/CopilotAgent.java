package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Value
@EqualsAndHashCode(callSuper = false)
@Builder
@Jacksonized
@JsonTypeName("copilotCli")
public class CopilotAgent extends McpCliAgent {

    // These can only be configured in the user settings, which are read on startup
    private static final Map<String, String> STARTUP_SETTINGS = Map.of("tabs.enabled", "false");
    private static final Map<String, String> ORIGINAL_SETTINGS = new HashMap<>();
    private static final Set<String> APPLIED_SETTINGS = new HashSet<>();
    private static int pendingRestores;

    boolean relaxIsolation;
    boolean webAccess;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<CopilotAgent> property) {
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        var webAccess = new SimpleBooleanProperty(property.getValue().isWebAccess());
        return new OptionsBuilder()
                .nameAndDescription("agentRelaxIsolation")
                .addToggle(relaxIsolation)
                .nameAndDescription("agentWebAccess")
                .addToggle(webAccess)
                .bind(
                        () -> CopilotAgent.builder()
                                .relaxIsolation(relaxIsolation.get())
                                .webAccess(webAccess.get())
                                .build(),
                        property);
    }

    @Override
    public String getExecutable() {
        return "copilot";
    }

    @Override
    public String getWebsite() {
        return "https://github.com/features/copilot/cli";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.COPILOT);
    }

    @Override
    protected boolean useUniqueMcpServerName() {
        // The additional configuration is merged with the configured servers of the user
        return true;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // Copilot reads the AGENTS.md file of the working directory as custom instructions
        host.writeFile(createSystemPrompt(configuration), "AGENTS.md");
        var mcpConfig = host.writeFile(createMcpConfig(configuration), "mcp-config.json");

        applyStartupSettings(host);

        var server = getMcpServerName(configuration);
        var command = CommandBuilder.of()
                // Keep the terminal title set by XPipe
                .fixedEnvironment("COPILOT_DISABLE_TERMINAL_TITLE", "true")
                // Only the tools below are available, so this approves just those.
                // It also trusts the working directory, which would otherwise be asked for on first launch
                .fixedEnvironment("COPILOT_ALLOW_ALL", "true")
                .add(getExecutable())
                .add("--additional-mcp-config")
                .addQuoted("@" + mcpConfig)
                .add("--disable-builtin-mcps")
                .addQuoted("--available-tools="
                        + getAllowedTools(configuration).stream()
                                .map(tool -> "mcp:" + server + "-" + tool)
                                .collect(Collectors.joining(","))
                        // Memories are stored in the GitHub account, so this doesn't need any local file access
                        + (relaxIsolation ? ",skill,store_memory" : "")
                        + (webAccess ? ",web_fetch" : ""));
        if (configuration.getInitialPrompt() != null) {
            command.add("-i").addLiteral(configuration.getInitialPrompt());
        }
        return command;
    }

    private void applyStartupSettings(AgentHost host) throws Exception {
        // Concurrent launches share one restore so that they don't restore each other's temporary values
        synchronized (CopilotAgent.class) {
            if (pendingRestores == 0) {
                ORIGINAL_SETTINGS.clear();
                APPLIED_SETTINGS.clear();
                for (var e : STARTUP_SETTINGS.entrySet()) {
                    host.getShellControl()
                            .command(CommandBuilder.of().add(getExecutable(), "config", e.getKey()))
                            .readStdoutIfPossible()
                            .map(String::strip)
                            .ifPresent(v -> ORIGINAL_SETTINGS.put(e.getKey(), v));
                    // Older versions don't know the config command or some keys, the launch still works without them
                    try {
                        host.getShellControl()
                                .command(CommandBuilder.of().add(getExecutable(), "config", e.getKey(), e.getValue()))
                                .execute();
                        APPLIED_SETTINGS.add(e.getKey());
                    } catch (Exception ex) {
                        ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
                    }
                }
            }
            pendingRestores++;
        }

        // A fixed delay is expected to cover the startup in most cases. If Copilot starts later, e.g. after the tutorial
        // or with a slow proxy, it only shows its tabs again, which is acceptable
        ThreadHelper.runAsync(() -> {
            ThreadHelper.sleep(15000);
            synchronized (CopilotAgent.class) {
                pendingRestores--;
                if (pendingRestores > 0) {
                    return;
                }

                for (var key : APPLIED_SETTINGS) {
                    var original = ORIGINAL_SETTINGS.get(key);
                    var restore = original != null
                            ? CommandBuilder.of().add(getExecutable(), "config", key, original)
                            : CommandBuilder.of().add(getExecutable(), "config", "--rm", key);
                    try {
                        host.getShellControl().command(restore).execute();
                    } catch (Exception e) {
                        ErrorEventFactory.fromThrowable(e).handle();
                    }
                }
            }
        });
    }

    private String createMcpConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        var server = root.putObject("mcpServers").putObject(getMcpServerName(configuration));
        server.put("type", "http");
        server.put("url", getMcpUrl());
        // Commands can run for an arbitrary amount of time and there is no value to disable the timeout
        server.put("timeout", Integer.MAX_VALUE);
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, getApprovedSession(configuration));
        server.putArray("tools").add("*");
        return mapper.writeValueAsString(root);
    }
}
