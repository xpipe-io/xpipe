package io.xpipe.app.agent;

import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import tools.jackson.databind.node.ArrayNode;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@Builder
@Jacksonized
@JsonTypeName("openCode")
public class OpenCodeAgent extends McpCliAgent {

    @Override
    public String getExecutable() {
        return "opencode";
    }

    @Override
    public String getWebsite() {
        return "https://opencode.ai";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.OPENCODE);
    }

    @Override
    public boolean supportsExclusiveMcpAccess() {
        return true;
    }

    @Override
    public boolean supportsInitialPromptTools() {
        // The initial prompt is processed before the MCP server is connected
        return false;
    }

    @Override
    protected boolean useUniqueMcpServerName() {
        // The project configuration is merged with the global one
        return true;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // OpenCode reads the AGENTS.md file of the working directory as instructions
        host.writeFile(createSystemPrompt(configuration), "AGENTS.md");
        host.writeFile(createProjectConfig(configuration), "opencode.json");

        // A private server always loads the current project configuration, a running background service might not
        return CommandBuilder.of()
                .fixedEnvironment("OPENCODE_CLI_CONFIG_CONTENT", createInterfaceConfig())
                .add(getExecutable())
                .add("--standalone");
    }

    private String createInterfaceConfig() {
        var root = JacksonMapper.getDefault().createObjectNode();
        // The session tabs would show other sessions as well
        root.putObject("tabs").put("mode", "off");
        // Keep the terminal title set by XPipe
        root.putObject("terminal").put("title", false);
        // The environment variable value has to be on a single line
        return root.toString();
    }

    private String createProjectConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        root.put("$schema", "https://opencode.ai/config.json");

        var serverName = getMcpServerName(configuration);
        var server = root.putObject("mcp").putObject("servers").putObject(serverName);
        server.put("type", "remote");
        server.put("url", getMcpUrl());
        // Expose the tools directly instead of only via the code mode execute tool
        server.put("codemode", false);
        // Commands can run for an arbitrary amount of time. Higher values would overflow the timer
        server.putObject("timeout").put("execution", Integer.MAX_VALUE);
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, getApprovedSession(configuration));

        // The last matching rule wins. Deny everything first so that neither the local built-in tools
        // nor any other configured MCP servers can be used
        var permissions = root.putArray("permissions");
        addPermission(permissions, "*", "deny");
        addPermission(permissions, "question", "allow");
        addPermission(permissions, serverName + "_*", "ask");
        for (var tool : getAllowedTools(configuration)) {
            addPermission(permissions, serverName + "_" + tool, "allow");
        }
        return mapper.writeValueAsString(root);
    }

    private void addPermission(ArrayNode permissions, String action, String effect) {
        permissions.addObject().put("action", action).put("resource", "*").put("effect", effect);
    }
}
