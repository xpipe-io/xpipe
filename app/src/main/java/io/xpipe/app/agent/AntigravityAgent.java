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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Value
@EqualsAndHashCode(callSuper = false)
@Builder
@Jacksonized
@JsonTypeName("antigravityCli")
public class AntigravityAgent extends McpCliAgent {

    boolean relaxIsolation;
    boolean webAccess;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<AntigravityAgent> property) {
        var relaxIsolation = new SimpleBooleanProperty(property.getValue().isRelaxIsolation());
        var webAccess = new SimpleBooleanProperty(property.getValue().isWebAccess());
        return new OptionsBuilder()
                .nameAndDescription("agentRelaxIsolation")
                .addToggle(relaxIsolation)
                .nameAndDescription("agentWebAccess")
                .addToggle(webAccess)
                .bind(
                        () -> AntigravityAgent.builder()
                                .relaxIsolation(relaxIsolation.get())
                                .webAccess(webAccess.get())
                                .build(),
                        property);
    }

    @Override
    public String getExecutable() {
        return "agy";
    }

    @Override
    public String getWebsite() {
        return "https://antigravity.google";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.AGY);
    }

    @Override
    public boolean supportsInitialPromptTools() {
        // The MCP server is only connected once the first message is sent
        return false;
    }

    @Override
    protected boolean useUniqueMcpServerName() {
        // The workspace configuration is merged with the global one
        return true;
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // The explanation for the automatic first message is part of the rules to keep the visible message short
        writeRules(
                createSystemPrompt(configuration) + "\n# Session start\n\n"
                        + "The session starts with the automatic message \"Connect\", which is not from the user. "
                        + "Only reply to it with one short sentence saying that you are ready. "
                        + "Do not use any tools for it and do not start any task yet.\n",
                host);
        host.writeFile(createMcpConfig(configuration), ".agents", "mcp_config.json");
        var settings = host.writeFile(createSettings(configuration, host), "settings.json");

        // The settings only apply to this session and are not merged into the user settings file
        return CommandBuilder.of()
                .add(getExecutable())
                .add("--settings")
                .addFile(settings)
                // The MCP server is only connected once the first message is sent, so its tools are not
                // available in the first turn. This turn makes them available for the first message of the user
                .add("--prompt-interactive")
                .addLiteral("Connect");
    }

    private void writeRules(String prompt, AgentHost host) throws Exception {
        // The directory is reused, so there might be more rule files from a previous session than needed now
        var rules = host.resolve(".agents", "rules");
        var sc = host.getShellControl();
        if (sc.view().directoryExists(rules)) {
            sc.view().deleteDirectory(rules);
        }

        // Instruction files are silently cut off at 24000 bytes each. The AGENTS.md file is subject to the same
        // limit, so the system prompt is split across multiple rule files that are always loaded
        var parts = new ArrayList<String>();
        var current = new StringBuilder();
        var size = 0;
        for (var line : prompt.lines().toList()) {
            var lineSize = line.getBytes(StandardCharsets.UTF_8).length + 1;
            if (size > 0 && size + lineSize > 20000) {
                parts.add(current.toString());
                current.setLength(0);
                size = 0;
            }
            current.append(line).append("\n");
            size += lineSize;
        }
        parts.add(current.toString());

        for (int i = 0; i < parts.size(); i++) {
            // Rule files without a trigger are ignored
            host.writeFile(
                    "---\ntrigger: always_on\n---\n\n" + parts.get(i), ".agents", "rules", "part" + (i + 1) + ".md");
        }
    }

    private String createMcpConfig(AgentLaunchConfig configuration) {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        var server = root.putObject("mcpServers").putObject(getMcpServerName(configuration));
        server.put("serverUrl", getMcpUrl());
        // Commands can run for an arbitrary amount of time. A negative value disables the timeout
        server.put("timeoutSeconds", -1);
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, getApprovedSession(configuration));
        // By default, the agent has to read the schema of each tool from a local file first,
        // which is not possible as reading local files is denied
        var tools = server.putObject("tools");
        for (var tool : getAllowedTools(configuration)) {
            tools.putObject(tool).put("eager", true);
        }
        return mapper.writeValueAsString(root);
    }

    private String createSettings(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        var mapper = JacksonMapper.getDefault();
        var root = mapper.createObjectNode();
        // The MCP configuration of the directory is not loaded until the user confirms a trust dialog
        root.putArray("trustedWorkspaces").add(host.getDirectory().toString());

        var permissions = root.putObject("permissions");
        var allow = permissions.putArray("allow");
        for (var tool : getAllowedTools(configuration)) {
            allow.add("mcp(" + getMcpServerName(configuration) + "/" + tool + ")");
        }
        // The local built-in tools can't be disabled, and they would operate on the wrong system
        var deny = permissions.putArray("deny");
        for (var action : List.of("command", "execute_url")) {
            deny.add(action + "(*)");
        }
        if (relaxIsolation) {
            // Deny rules can't have exceptions. Without one, file access outside the working directory has to be confirmed
            var home = host.getShellControl().view().userHome();
            for (var dir : List.of(
                    ".agents/skills",
                    ".gemini/skills",
                    ".gemini/config/skills",
                    ".gemini/antigravity-cli/skills")) {
                allow.add("read_file(" + home.join(dir) + ")");
            }
        } else {
            deny.add("read_file(*)").add("write_file(*)");
        }
        if (!webAccess) {
            // There is no permission for the web search
            deny.add("read_url(*)");
        }
        return mapper.writeValueAsString(root);
    }
}
