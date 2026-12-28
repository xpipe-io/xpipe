package io.xpipe.app.agent;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.beacon.BeaconServer;
import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Builder
@Jacksonized
@JsonTypeName("warpAgentCli")
public class WarpAgent extends McpCliAgent {

    private static final String SESSION_ENV_VAR = "XPIPE_MCP_SESSION";
    private static final Map<UUID, AgentHost> ACTIVE_SESSIONS = new HashMap<>();

    public static void init() {
        removeLeftoverMcpServer(null);
    }

    // The server is still there if XPipe was not shut down properly or the connection to the proxy was lost
    private static void removeLeftoverMcpServer(DataStoreEntryRef<ShellStore> proxy) {
        synchronized (ACTIVE_SESSIONS) {
            if (ACTIVE_SESSIONS.values().stream().anyMatch(host -> Objects.equals(host.getProxy(), proxy))) {
                return;
            }

            var host = new AgentHost(proxy, null);
            var leftover = new ArrayList<String>();
            try {
                var sc = host.getShellControl();
                for (var server : getServers(readMcpConfig(sc, getMcpConfigFile(sc))).properties()) {
                    if (!server.getKey().matches(Pattern.quote(getGlobalMcpServerPrefix()) + "\\d+")) {
                        continue;
                    }

                    // Other running instances, e.g. for a different workspace, use another port
                    var port = URI.create(server.getValue().path("url").asString("")).getPort();
                    var ownPort = AppBeaconServer.get() != null && AppBeaconServer.get().getPort() == port;
                    // A proxy might also be used by instances on other systems, for which this can't be checked
                    if (ownPort || (proxy == null && (port == -1 || !BeaconServer.isReachable(port)))) {
                        leftover.add(server.getKey());
                    }
                }
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable("Warp MCP configuration check failed", e)
                        .omit()
                        .handle();
                return;
            }

            if (!leftover.isEmpty()) {
                removeMcpServers(host, leftover);
            }
        }
    }

    public static void reset() {
        synchronized (ACTIVE_SESSIONS) {
            var hosts = List.copyOf(ACTIVE_SESSIONS.values());
            ACTIVE_SESSIONS.clear();
            for (var host : hosts) {
                // Don't establish a new connection just for the cleanup
                if (host.getProxy() == null || host.getProxy().getStore().isSessionRunning()) {
                    removeMcpServers(host, List.of(getGlobalMcpServerName()));
                }
            }
        }
    }

    @Override
    public void prepareProxy(DataStoreEntryRef<ShellStore> proxy) {
        removeLeftoverMcpServer(proxy);
    }

    @Override
    public String getExecutable() {
        return "warp";
    }

    @Override
    public String getWebsite() {
        return "https://www.warp.dev/agent-cli";
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.WARP_AGENT);
    }

    @Override
    public boolean supportsInitialPromptTools() {
        // There is no option to pass a prompt on launch
        return false;
    }

    @Override
    protected String getMcpServerName(AgentLaunchConfig configuration) {
        return getGlobalMcpServerName();
    }

    @Override
    protected CommandBuilder createCommand(AgentLaunchConfig configuration, AgentHost host) throws Exception {
        // The local built-in tools can't be disabled
        host.writeFile(
                createSystemPrompt(configuration) + "\n# Built-in tools\n\n"
                        + "Your built-in tools for shell commands and files operate on the wrong system. "
                        + "Never use them, not even as a fallback.\n",
                "AGENTS.md");
        // The AGENTS.md file is only loaded within git repositories, which are detected by this file
        host.writeFile("ref: refs/heads/main\n", ".git", "HEAD");

        synchronized (ACTIVE_SESSIONS) {
            ACTIVE_SESSIONS.put(configuration.getMcpSession(), host);
            addMcpServer(host);
        }

        return CommandBuilder.of()
                .fixedEnvironment(SESSION_ENV_VAR, getApprovedSession(configuration))
                .add(getExecutable());
    }

    @Override
    protected void onSessionClosed(AgentLaunchConfig configuration) {
        ThreadHelper.runAsync(() -> {
            synchronized (ACTIVE_SESSIONS) {
                var host = ACTIVE_SESSIONS.remove(configuration.getMcpSession());
                // Warp reloads the file while it is running, so the server has to stay until the last session is closed
                if (host != null
                        && ACTIVE_SESSIONS.values().stream()
                                .noneMatch(other -> Objects.equals(other.getProxy(), host.getProxy()))) {
                    removeMcpServers(host, List.of(getGlobalMcpServerName()));
                }
            }
        });
    }

    private static String getGlobalMcpServerPrefix() {
        // The global configuration might already contain a server with the normal name that was added by the user
        return AppNames.ofCurrent().getKebapName() + "-agent-";
    }

    private static String getGlobalMcpServerName() {
        // Multiple instances can use the same configuration at once, e.g. for different workspaces
        return getGlobalMcpServerPrefix() + AppBeaconServer.get().getPort();
    }

    // MCP servers can only be configured globally. All running Warp instances load this server, so the session is
    // referenced by an environment variable to not give them access to the sessions of each other.
    // Warp refuses to load the whole file if the variable is not set, so the server can't be kept permanently
    private void addMcpServer(AgentHost host) throws Exception {
        var sc = host.getShellControl();
        var file = getMcpConfigFile(sc);
        var root = readMcpConfig(sc, file);
        var original = root.deepCopy();

        var server = getServers(root).putObject(getGlobalMcpServerName());
        server.put("url", getMcpUrl());
        server.putObject("headers").put(AppMcpServer.APPROVED_SESSION_HEADER, "${" + SESSION_ENV_VAR + "}");
        if (root.equals(original)) {
            return;
        }

        sc.view().mkdir(file.getParent());
        sc.view().writeTextFile(file, JacksonMapper.getDefault().writeValueAsString(root));
    }

    private static void removeMcpServers(AgentHost host, List<String> names) {
        try {
            var sc = host.getShellControl();
            var file = getMcpConfigFile(sc);
            var root = readMcpConfig(sc, file);
            var servers = getServers(root);
            var count = servers.size();
            servers.remove(names);
            if (servers.size() == count) {
                return;
            }

            if (servers.isEmpty() && root.size() == 1 && root.has("mcpServers")) {
                sc.view().deleteFile(file);
            } else {
                sc.view().writeTextFile(file, JacksonMapper.getDefault().writeValueAsString(root));
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable("Warp MCP configuration cleanup failed", e)
                    .omit()
                    .handle();
        }
    }

    private static ObjectNode readMcpConfig(ShellControl sc, FilePath file) throws Exception {
        var mapper = JacksonMapper.getDefault();
        var content = sc.view().fileExists(file) ? sc.view().readTextFile(file) : "";
        if (content.isBlank()) {
            return mapper.createObjectNode();
        }

        try {
            if (mapper.readTree(content) instanceof ObjectNode root) {
                return root;
            }
        } catch (JacksonException ignored) {
        }
        throw ErrorEventFactory.expected(
                new IllegalStateException("The Warp MCP configuration file " + file + " is not a valid JSON object"));
    }

    private static ObjectNode getServers(ObjectNode root) {
        // Warp only uses the first one of these that exists
        for (var pointer : List.of("/mcp/servers", "/servers", "/mcpServers", "/mcp_servers")) {
            if (root.at(pointer) instanceof ObjectNode servers) {
                return servers;
            }
        }
        return root.putObject("mcpServers");
    }

    private static FilePath getMcpConfigFile(ShellControl sc) throws Exception {
        return getConfigDirectory(sc).join(".mcp.json");
    }

    private static FilePath getConfigDirectory(ShellControl sc) throws Exception {
        if (sc.getOsType() == OsType.WINDOWS) {
            return sc.view().windowsLocalAppData().join("warp", "Warp", "config", "cli");
        }

        if (sc.getOsType() == OsType.MACOS) {
            return sc.view().userHome().join(".warp_cli");
        }

        var env = sc.view().getEnvironmentVariable("XDG_CONFIG_HOME");
        var config = env.isPresent() && !env.get().isBlank()
                ? FilePath.of(env.get())
                : sc.view().userHome().join(".config");
        return config.join("warp-terminal", "cli");
    }
}
