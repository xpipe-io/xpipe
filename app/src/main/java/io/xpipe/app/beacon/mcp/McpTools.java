package io.xpipe.app.beacon.mcp;

import io.xpipe.app.agent.AgentLauncher;
import io.xpipe.app.beacon.*;
import io.xpipe.app.beacon.api.HandshakeExchange;
import io.xpipe.app.core.AppExtensionManager;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.ScriptHelper;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageQuery;
import io.xpipe.app.store.SingletonSessionStore;
import io.xpipe.app.terminal.TerminalLaunch;
import io.xpipe.app.util.CommandDialog;
import io.xpipe.app.util.HttpHelper;
import io.xpipe.app.util.JacksonMapper;

import io.modelcontextprotocol.server.McpServerFeatures;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

public final class McpTools {

    public static McpServerFeatures.SyncToolSpecification tool(String file, McpToolHandler handler)
            throws IOException {
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(McpSchemaFiles.loadTool(file))
                .callHandler(handler)
                .build();
    }

    public static McpServerFeatures.SyncToolSpecification help() throws IOException {
        return tool("help.json", req -> {
            var tools = AppMcpServer.get().getTools().stream()
                    .map(McpServerFeatures.SyncToolSpecification::tool)
                    .filter(tool -> !tool.name().equals("help") && req.isToolAllowed(tool.name()))
                    .toList();
            var toolsList = tools.stream()
                    .map(tool -> "- " + tool.name() + ": " + tool.description())
                    .collect(Collectors.joining("\n"));
            var text = """
                       The XPipe MCP server offers the following tools:
                       %s
                       """.formatted(toolsList);
            // Sessions that only work with an interactive session don't have any tool that takes a system
            var takesSystem = tools.stream()
                    .anyMatch(tool -> tool.inputSchema() != null
                            && tool.inputSchema().properties() != null
                            && tool.inputSchema().properties().keySet().stream()
                                    .anyMatch(key -> key.endsWith("system")));
            var restricted = req.getRestrictedEntries();
            if (restricted.isPresent() && restricted.get().size() == 1) {
                var entry = restricted.get().getFirst();
                text += "\nThis session is restricted to the system "
                        + DataStorage.get().getStoreEntryDisplayName(entry) + "."
                        + (takesSystem ? " Pass \"" + entry.getUuid() + "\" as the system argument to the tools." : "")
                        + "\n";
            } else if (restricted.isPresent()) {
                var systems = restricted.get().stream()
                        .map(e -> "- " + DataStorage.get().getStoreEntryDisplayName(e) + ": " + e.getUuid())
                        .collect(Collectors.joining("\n"));
                text += "\nThis session is restricted to the following systems."
                        + (takesSystem ? " Pass the id of the system as the system argument to the tools." : "")
                        + "\n" + systems + "\n";
            }
            return McpResults.text(text);
        });
    }

    public static McpServerFeatures.SyncToolSpecification callApi() throws IOException {
        return tool("call_api.json", req -> {
            req.checkUnrestricted();
            var path = req.getStringArgument("path");
            var payload = req.getRawRequest().arguments().get("payload");
            var payloadJson = JacksonMapper.getDefault().valueToTree(payload);

            if (!AppPrefs.get().enableHttpApi().get()) {
                throw new BeaconClientException(
                        "The HTTP API is not enabled. It is separate from the MCP server and has to be enabled by the user in the XPipe settings menu under API server -> Enable HTTP API");
            }

            var i = BeaconInterface.byPath(path);
            if (i.isEmpty()) {
                throw new BeaconClientException("No API endpoint found for path " + path);
            }

            var handshakeRequest = HandshakeExchange.Request.builder()
                    .client(BeaconClientInformation.Mcp.builder().build())
                    .auth(BeaconAuthMethod.ApiKey.builder()
                            .key(AppPrefs.get().apiKeyString())
                            .build())
                    .build();
            var handshakeReq = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + AppBeaconServer.get().getPort() + "/handshake"))
                    .POST(HttpRequest.BodyPublishers.ofString(
                            JacksonMapper.getDefault().writeValueAsString(handshakeRequest)))
                    .build();
            var handshakeRes = HttpHelper.client(null, true).send(handshakeReq, HttpResponse.BodyHandlers.ofString());
            var handshakeResJson = JacksonMapper.getDefault().readTree(handshakeRes.body());
            if (handshakeRes.statusCode() >= 400) {
                return McpResults.error(handshakeResJson.toPrettyString());
            }

            var handshakeResObject =
                    JacksonMapper.getDefault().treeToValue(handshakeResJson, HandshakeExchange.Response.class);
            var token = handshakeResObject.getSessionToken();

            var httpReq = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + AppBeaconServer.get().getPort() + path))
                    .header("Authorization", "Bearer " + token)
                    .POST(HttpRequest.BodyPublishers.ofString(payloadJson.toPrettyString()))
                    .build();
            var httpRes = HttpHelper.client(null, true).send(httpReq, HttpResponse.BodyHandlers.ofString());

            var resJson = JacksonMapper.getDefault().readTree(httpRes.body());
            return httpRes.statusCode() >= 400
                    ? McpResults.error(resJson.toPrettyString())
                    : McpResults.text(resJson.toPrettyString());
        });
    }

    public static McpServerFeatures.SyncToolSpecification listSystems() throws IOException {
        return tool("list_systems.json", req -> {
            var filter = req.getOptionalStringArgument("filter").orElse("**");
            var restricted = req.getRestrictedEntries();
            var entries = restricted.isPresent() ? restricted.get() : DataStorageQuery.queryEntry(filter);

            var found = new ArrayList<Map<String, Object>>();
            for (var e : entries) {
                if (!e.getValidity().isUsable() || !e.getProvider().includeInConnectionCount()) {
                    continue;
                }

                if (AgentLauncher.isInteractionDisabled(e)) {
                    continue;
                }

                // New entries only get their wrapper later on the platform thread
                var info = StoreViewState.get()
                        .getEntryWrapperIfPresent(e)
                        .map(w -> w.getShownInformation().getValue())
                        .orElse(null);
                var map = new LinkedHashMap<String, Object>();
                map.put("name", e.getName());
                map.put("id", e.getUuid().toString());
                map.put("path", DataStorage.get().getStorePath(e).toString());
                map.put("information", info != null ? info.toJoinedString() : null);
                map.put("notes", e.getNotes());
                map.values().removeIf(Objects::isNull);
                found.add(map);
            }
            return McpResults.structured(Map.of("found", found));
        });
    }

    public static McpServerFeatures.SyncToolSpecification runScript() throws IOException {
        return tool("run_script.json", req -> {
            var script = req.getDataStoreRef(req.getStringArgument("script"));
            var arguments = req.getOptionalStringArgument("arguments").orElse(null);
            var sc = req.getShellControl("system", true);
            var directory = req.getOptionalFilePath(sc, "directory").orElse(null);

            var clazz = Class.forName(
                    AppExtensionManager.getInstance()
                            .getExtendedLayer()
                            .findModule(AppNames.extModuleName("base"))
                            .orElseThrow(),
                    AppNames.extModuleName("base") + ".script.ScriptStore");
            if (!clazz.isInstance(script.getStore())) {
                throw new BeaconClientException("Connection " + req.getStringArgument("script") + " is not a script");
            }
            var method = clazz.getDeclaredMethod("assembleScriptChain", ShellControl.class, boolean.class);
            var command = (ShellScript) method.invoke(script.getStore(), sc, arguments != null);
            var scriptFile = ScriptHelper.createExecScript(sc, command.getValue());
            var out = sc.command(sc.getShellDialect().runScriptCommand(sc, scriptFile.toString())
                            + (arguments != null ? " " + arguments : ""))
                    .withWorkingDirectory(directory)
                    .readStdoutOrThrow();
            return McpResults.text(CommandDialog.formatOutput(out));
        });
    }

    public static McpServerFeatures.SyncToolSpecification openTerminal() throws IOException {
        return tool("open_terminal.json", req -> {
            var shellStore = req.getShellStoreRef(req.getStringArgument("system"), true);
            var sc = req.getShellControl(shellStore);
            var directory = req.getOptionalFilePath(sc, "directory");

            TerminalLaunch.builder()
                    .entry(shellStore.get())
                    .directory(directory.orElse(null))
                    .command(sc)
                    .launch();
            return McpResults.text("Terminal is launching");
        });
    }

    public static McpServerFeatures.SyncToolSpecification toggleState() throws IOException {
        return tool("toggle_state.json", req -> {
            var state = req.getBooleanArgument("state");
            var ref = req.getDataStoreRef(req.getStringArgument("system"));
            req.checkAllowedEntry(ref.get());

            if (!(ref.getStore() instanceof SingletonSessionStore<?> singletonSessionStore)) {
                throw new BeaconClientException("Not a toggleable connection");
            }
            if (state) {
                singletonSessionStore.startSessionIfNeeded();
            } else {
                singletonSessionStore.stopSessionIfNeeded();
            }
            return McpResults.text("Connection state set to " + state);
        });
    }
}
