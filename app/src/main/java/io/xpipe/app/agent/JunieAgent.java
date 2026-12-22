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

@Value
@EqualsAndHashCode(callSuper = false)
@Builder
@Jacksonized
@JsonTypeName("junie")
public class JunieAgent extends McpCliAgent {

    boolean relaxIsolation;
    boolean webAccess;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<JunieAgent> property) {
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        var webAccess = new SimpleBooleanProperty(property.getValue().isWebAccess());
        return new OptionsBuilder()
                .nameAndDescription("agentRelaxIsolation")
                .addToggle(relaxIsolation)
                .nameAndDescription("agentWebAccess")
                .addToggle(webAccess)
                .bind(
                        () -> JunieAgent.builder()
                                .relaxIsolation(relaxIsolation.get())
                                .webAccess(webAccess.get())
                                .build(),
                        property);
    }

    @Override
    public String getExecutable() {
        return "junie";
    }

    @Override
    public String getWebsite() {
        return "https://junie.jetbrains.com";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.JUNIE);
    }

    @Override
    public boolean supportsExclusiveMcpAccess() {
        return true;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // Explicitly passed locations are also loaded for untrusted projects
        var guidelines = host.writeFile(createSystemPrompt(configuration), "guidelines.md");
        var mcpDir = "mcp";
        host.writeFile(createMcpConfig(configuration), mcpDir, "mcp.json");
        var config = host.writeFile(createConfig(configuration), "config.json");

        var command = CommandBuilder.of()
                .add(getExecutable())
                .add("--ide-guidelines")
                .addFile(guidelines)
                .add("--mcp-default-locations", "false")
                .add("--mcp-location")
                .addFile(host.resolve(mcpDir))
                .add("--config-location")
                .addFile(config);
        // Same as --prompt. The Windows executable can't receive double quotes in arguments, no matter how they are escaped
        if (configuration.getInitialPrompt() != null) {
            command.fixedEnvironment("JUNIE_PROMPT", configuration.getInitialPrompt());
        }
        return command;
    }

    private String createMcpConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        var server = root.putObject("mcpServers").putObject(getMcpServerName(configuration));
        server.put("url", getMcpUrl());
        // Commands can run for an arbitrary amount of time, but anything above one hour is rejected
        server.put("timeout", 3600000);
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, getApprovedSession(configuration));
        return mapper.writeValueAsString(root);
    }

    private String createConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        var hooks = root.putObject("hooks");

        // There is no option to disable the built-in tools, but hooks can block them.
        // Hooks see some tools by their normalized name and others by their raw action name
        var blocked = String.join(
                "|",
                "Bash",
                "Read",
                "Write",
                "Edit",
                "Glob",
                "Grep",
                "Agent",
                "bash",
                "open",
                "open_entire_file",
                "scroll_down",
                "scroll_up",
                "get_file_structure",
                "create",
                "search_replace",
                "apply_patch",
                "multi_edit",
                "undo_edit",
                "rename_element",
                "search_project",
                "glob_search",
                "search_paths_by_glob",
                "grep_search",
                "search_contents_by_grep",
                "spawn_subagent");
        if (!relaxIsolation) {
            blocked += "|agent_skill_read_doc";
        }
        if (!webAccess) {
            blocked += "|WebFetch|WebSearch";
        }
        // The exit codes work in both sh and cmd, which run the hooks
        var block = hooks.putArray("PreToolUse").addObject();
        block.put("matcher", "^(" + blocked + ")$");
        block.putArray("hooks").addObject().put("type", "command").put("command", "exit 2");

        // MCP tools might be reported with or without the server name
        var approved = String.join("|", getAllowedTools(configuration));
        var approve = hooks.putArray("PermissionRequest").addObject();
        approve.put("matcher", "^(.*" + getMcpServerName(configuration) + ".*|(mcp_.*_)?(" + approved + "))$");
        approve.putArray("hooks").addObject().put("type", "command").put("command", "exit 0");
        return mapper.writeValueAsString(root);
    }
}
