package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.List;
import java.util.stream.Collectors;

@Value
@EqualsAndHashCode(callSuper = false)
@Builder
@Jacksonized
@JsonTypeName("piAgent")
public class PiAgent extends McpCliAgent {

    boolean relaxIsolation;

    // There is no option for web access as Pi doesn't have any built-in web tools
    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<PiAgent> property) {
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        return new OptionsBuilder()
                .nameAndDescription("agentRelaxIsolation")
                .addToggle(relaxIsolation)
                .bind(
                        () -> PiAgent.builder()
                                .relaxIsolation(relaxIsolation.get())
                                .build(),
                        property);
    }

    @Override
    public String getExecutable() {
        return "pi";
    }

    @Override
    public String getWebsite() {
        return "https://pi.dev";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.PI);
    }

    @Override
    public boolean supportsExclusiveMcpAccess() {
        return true;
    }

    @Override
    protected String getMcpToolPermissionName(AgentLaunchConfig configuration, String tool) {
        // Pi replaces dashes in tool names
        return super.getMcpToolPermissionName(configuration, tool).replace("-", "_");
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // Pi reads the AGENTS.md file of the working directory as project instructions
        host.writeFile(createSystemPrompt(configuration), "AGENTS.md");
        host.writeFile(createMcpConfig(configuration), ".pi", "mcp.json");
        host.writeFile(createProjectSettings(), ".pi", "settings.json");

        // Pi never asks for confirmation, so only the tools in this list are available, also from extensions
        var tools = getAllowedTools(configuration).stream()
                .map(tool -> getMcpToolPermissionName(configuration, tool))
                .collect(Collectors.joining(","));
        var command = CommandBuilder.of()
                .add(getExecutable())
                // Load the project configuration without asking to trust the working directory
                .add("--approve")
                // The user might have disabled it. Older versions without MCP support also fail to launch with this,
                // instead of starting without any tools
                .add("--extension", "builtin:mcp")
                // The terminal title can't be disabled and would otherwise only contain the name of the working directory
                .add("--name")
                .addLiteral(configuration.getShortDisplayName())
                .add("--tools")
                // Skills are loaded with the read tool. There are no built-in memories
                .addQuoted(tools + (relaxIsolation ? ",read" : ""));
        if (!relaxIsolation) {
            command.add("--no-skills");
        }
        if (configuration.getInitialPrompt() != null) {
            command.addLiteral(configuration.getInitialPrompt());
        }
        return command;
    }

    private String createMcpConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        var server = root.putObject("mcpServers").putObject(getMcpServerName(configuration));
        server.put("url", getMcpUrl());
        // Expose the tools directly instead of only via code mode scripts
        server.put("exposure", "direct");
        // Commands can run for an arbitrary amount of time. Higher values in seconds would overflow the timer
        server.put("timeout", Integer.MAX_VALUE / 1000);
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, getApprovedSession(configuration));
        return mapper.writeValueAsString(root);
    }

    private String createProjectSettings() {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        // This also applies to MCP servers and would abort tool calls after 5 minutes, regardless of their timeout
        root.put("httpIdleTimeoutMs", 0);
        return mapper.writeValueAsString(root);
    }
}
