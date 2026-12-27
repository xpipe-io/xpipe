package io.xpipe.app.beacon.mcp;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.util.ThreadHelper;

import com.sun.net.httpserver.HttpExchange;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.HttpHeaders;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.SneakyThrows;
import lombok.Value;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Value
public class AppMcpServer {

    // Sessions launched by XPipe itself can use the MCP server even if it is not enabled
    public static final String APPROVED_SESSION_HEADER = "X-XPipe-Session";

    private static AppMcpServer INSTANCE;

    McpSyncServer mcpSyncServer;
    HttpStreamableServerTransportProvider transportProvider;
    List<McpServerFeatures.SyncToolSpecification> tools;
    String prompt;
    Map<UUID, ApprovedSession> approvedSessions = new ConcurrentHashMap<>();
    Set<UUID> initializedSessions = ConcurrentHashMap.newKeySet();
    AtomicBoolean showingError = new AtomicBoolean();

    public static AppMcpServer get() {
        return INSTANCE;
    }

    // The server is already gone if something is still running during the shutdown
    public static AppMcpServer getOrThrow() {
        var server = INSTANCE;
        if (server == null) {
            throw ErrorEventFactory.expected(new IllegalStateException("The MCP server is not running"));
        }
        return server;
    }

    @SneakyThrows
    public static void init() {
        var transportProvider = new HttpStreamableServerTransportProvider(
                new JacksonMcpJsonMapper(JsonMapper.builder().build()), "/mcp", exchange -> {
                    var server = AppMcpServer.get();
                    // An empty context would grant access to everything
                    return server != null ? server.createSessionContext(exchange) : McpSessionContext.denyAll();
                });

        // The instructions are filled in for each session when it is initialized
        McpSyncServer syncServer = io.modelcontextprotocol.server.McpServer.sync(transportProvider)
                .serverInfo(AppNames.ofCurrent().getName(), AppProperties.get().getVersion())
                .capabilities(
                        McpSchema.ServerCapabilities.builder().tools(false).build())
                .build();

        var tools = new ArrayList<>(List.of(McpTools.help(), McpTools.listSystems(), McpFileTools.readFile(), McpFileTools.listFiles(), McpFileTools.findFile(),
                McpFileTools.getFileInfo(), McpTools.openTerminal(), McpFileTools.createFile(), McpFileTools.writeFile(), McpFileTools.createDirectory(),
                McpFileTools.transferFile()));
        tools.addAll(ProcModuleProvider.get().createMcpCommandTools());
        tools.addAll(List.of(McpTools.runScript(), McpTools.toggleState(), McpTools.callApi()));
        tools.forEach(syncServer::addTool);

        INSTANCE = new AppMcpServer(syncServer, transportProvider, tools, McpSchemaFiles.load("prompt.md"));
    }

    public static void reset() {
        if (INSTANCE == null) {
            return;
        }

        ProcModuleProvider.get().stopMcpAsyncCommands(null);
        INSTANCE.mcpSyncServer.close();
        INSTANCE = null;
    }

    // Paragraphs that only apply to certain tools are marked with them, e.g. <!-- tools: run_command -->
    public String getInstructions(Set<String> allowedTools) {
        var marker = Pattern.compile("^<!--\\s*tools:([^>]*)-->\\s*");
        var filtered = Arrays.stream(prompt.split("\\R\\s*\\R"))
                .map(paragraph -> {
                    var matcher = marker.matcher(paragraph);
                    if (!matcher.find()) {
                        return paragraph;
                    }

                    var required = Arrays.stream(matcher.group(1).split(","))
                            .map(String::strip)
                            .toList();
                    // Paragraphs about tools that a restricted session can't use would only make agents try them
                    return allowedTools == null || allowedTools.containsAll(required)
                            ? paragraph.substring(matcher.end())
                            : null;
                })
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n\n"));

        // Read for every session so that changes apply without a restart
        var customContext = AppPrefs.get().mcpAdditionalContext().getValue();
        return filtered.replace("__CUSTOM__", customContext != null ? customContext : "")
                .strip();
    }

    // Clients cut long server instructions, e.g. Claude Code after 4096 characters, or don't load them at all.
    // Agents launched by XPipe, which are the only ones with restricted tools, get them in their system prompt instead
    public String getServerInstructions(Set<String> allowedTools) {
        if (allowedTools != null) {
            return "The instructions for using this MCP server are part of your system prompt.";
        }

        return getInstructions(null);
    }

    public void approveSession(UUID id, Set<UUID> entries, Set<String> allowedTools) {
        approvedSessions.put(id, new ApprovedSession(Set.copyOf(entries), Set.copyOf(allowedTools)));
    }

    public UUID approveUnrestrictedSession() {
        var id = UUID.randomUUID();
        approvedSessions.put(id, new ApprovedSession(null, null));
        return id;
    }

    public void revokeSession(UUID id) {
        approvedSessions.remove(id);
        initializedSessions.remove(id);
        // This is called when the agent terminal closes, which must not wait for e.g. a console stop command
        // that runs on the host connection
        ThreadHelper.runAsync(() -> {
            ProcModuleProvider.get().stopMcpAsyncCommands(id);
            var server = AppBeaconServer.get();
            if (server != null) {
                server.getCache().closeShellSessions(id);
            }
        });
    }

    void onSessionInitialized(UUID id) {
        if (approvedSessions.containsKey(id)) {
            initializedSessions.add(id);
        }
    }

    // A client connects once it has read its configuration, e.g. the files written for an agent
    public boolean isSessionStarting(UUID id) {
        return approvedSessions.containsKey(id) && !initializedSessions.contains(id);
    }

    private Optional<UUID> getApprovedSessionId(HttpExchange exchange) {
        if (!exchange.getRemoteAddress().getAddress().isLoopbackAddress()) {
            return Optional.empty();
        }

        var header = exchange.getRequestHeaders().getFirst(APPROVED_SESSION_HEADER);
        if (header == null) {
            return Optional.empty();
        }

        try {
            var id = UUID.fromString(header.strip());
            return approvedSessions.containsKey(id) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private List<DataStoreEntry> getExistingEntries(ApprovedSession session) {
        if (DataStorage.get() == null) {
            return List.of();
        }

        return session.getEntries().stream()
                .map(uuid -> DataStorage.get().getStoreEntryIfPresent(uuid))
                .flatMap(Optional::stream)
                .toList();
    }

    private McpSessionContext createSessionContext(HttpExchange exchange) {
        var id = getApprovedSessionId(exchange);
        var session = id.map(approvedSessions::get);
        if (session.isEmpty()) {
            // The request handler rejects invalid sessions, but the session might become invalid after that check.
            // An empty context would grant access to everything, so the request is not allowed to do anything instead
            return exchange.getRequestHeaders().containsKey(APPROVED_SESSION_HEADER)
                    ? McpSessionContext.denyAll()
                    : McpSessionContext.builder().build();
        }

        if (session.get().getEntries() == null) {
            return McpSessionContext.builder().session(id.get()).build();
        }

        var entries = getExistingEntries(session.get());
        if (entries.isEmpty()) {
            return McpSessionContext.denyAll();
        }

        return McpSessionContext.builder()
                .session(id.get())
                .restrictedEntries(entries)
                .allowedTools(session.get().getAllowedTools())
                .build();
    }

    @Value
    private static class ApprovedSession {

        Set<UUID> entries;
        Set<String> allowedTools;
    }

    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (AppPrefs.get() == null) {
                transportProvider.sendError(exchange, 503, "Not initialized");
                return;
            }

            // Approved sessions are authenticated by their session id
            var session = getApprovedSessionId(exchange)
                    .map(approvedSessions::get)
                    .filter(s -> s.getEntries() == null || !getExistingEntries(s).isEmpty());
            // Agents can outlive their session, e.g. in a background process
            if (session.isEmpty() && exchange.getRequestHeaders().containsKey(APPROVED_SESSION_HEADER)) {
                transportProvider.sendError(exchange, 401, "Session is no longer valid");
                return;
            }

            // Unrestricted sessions are created via the CLI, which requires the MCP server to be enabled
            var agentSession = session.map(s -> s.getEntries() != null).orElse(false);
            if (!AppPrefs.get().enableMcpServer().get() && !agentSession) {
                reject(
                        exchange,
                        403,
                        "The external MCP server is not enabled in the settings menu",
                        "An external request was made to the XPipe MCP server, however the external MCP server "
                                + "is not enabled in the settings menu");
                return;
            }

            if (!AppPrefs.get().disableApiAuthentication().get() && session.isEmpty()) {
                var apiKey = exchange.getRequestHeaders().getFirst("Authorization");
                if (apiKey == null) {
                    reject(
                            exchange,
                            401,
                            "Header Authorization is not set",
                            "An external request was made to the XPipe MCP server without the header Authorization set. "
                                    + "Please configure your MCP client with the Bearer API token you can find the API "
                                    + "settings menu");
                    return;
                }

                if (!AppBeaconServer.secretEquals(AppPrefs.get().apiKeyString(), apiKey.replace("Bearer ", ""))) {
                    reject(
                            exchange,
                            401,
                            "Invalid API key",
                            "The Authorization header sent by the MCP client is not correct");
                    return;
                }
            }

            switch (exchange.getRequestMethod()) {
                // Some clients probe the endpoint first and would otherwise fall back to a GET request
                case "HEAD" -> exchange.sendResponseHeaders(200, -1);
                case "POST" -> transportProvider.doPost(exchange);
                case "DELETE" -> transportProvider.doDelete(exchange);
                case "GET" -> {
                    if (exchange.getRequestHeaders().getFirst(HttpHeaders.MCP_SESSION_ID) != null) {
                        // The stream for messages that are not a response to a request is not offered
                        transportProvider.sendMethodNotAllowed(exchange);
                        return;
                    }

                    var msg = "Session ID required in mcp-session-id header."
                            + " Check whether you are using the streamable HTTP transport and not something else like SSE.";
                    transportProvider.sendError(exchange, 400, msg);
                    showErrorOnce(exchange, msg);
                }
                default -> transportProvider.sendMethodNotAllowed(exchange);
            }
        }
    }

    private void reject(HttpExchange exchange, int code, String message, String dialogMessage) throws IOException {
        transportProvider.sendError(exchange, code, message);
        if (exchange.getRequestMethod().equals("POST")) {
            showErrorOnce(exchange, dialogMessage);
        }
    }

    // Clients usually retry failed requests, which would otherwise show the same error many times
    private void showErrorOnce(HttpExchange exchange, String message) {
        // Requests arrive concurrently, e.g. retries of a client, so the flag is claimed atomically
        if (!showingError.compareAndSet(false, true)) {
            return;
        }

        var userAgent = exchange.getRequestHeaders().getFirst("User-Agent");
        var text = userAgent != null ? message + " (User agent: " + userAgent + ")" : message;
        ThreadHelper.runAsync(() -> {
            try {
                ErrorEventFactory.fromMessage(text).expected().handle();
            } finally {
                showingError.set(false);
            }
        });
    }
}
