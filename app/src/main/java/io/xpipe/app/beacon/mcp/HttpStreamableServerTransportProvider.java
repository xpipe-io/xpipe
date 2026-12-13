package io.xpipe.app.beacon.mcp;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.util.JacksonMapper;

import com.sun.net.httpserver.HttpExchange;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.TypeRef;
import io.modelcontextprotocol.spec.*;
import io.modelcontextprotocol.util.Assert;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Mono;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Predicate;

public class HttpStreamableServerTransportProvider implements McpStreamableServerTransportProvider {

    public static final String MESSAGE_EVENT_TYPE = "message";

    public static final String APPLICATION_JSON = "application/json";
    public static final String APPLICATION_JSON_UTF_8 = "application/json; charset=utf-8";
    public static final String TEXT_EVENT_STREAM = "text/event-stream";
    public static final String FAILED_TO_SEND_ERROR_RESPONSE = "Failed to send error response: {}";
    private static final Logger logger = LoggerFactory.getLogger(HttpStreamableServerTransportProvider.class);

    private static final String ACCEPT = "Accept";

    private final String mcpEndpoint;

    private final McpJsonMapper jsonMapper;

    private final ConcurrentHashMap<String, McpStreamableServerSession> sessions = new ConcurrentHashMap<>();

    private final Function<HttpExchange, McpSessionContext> contextExtractor;
    private McpStreamableServerSession.Factory sessionFactory;

    private volatile boolean isClosing = false;

    HttpStreamableServerTransportProvider(
            McpJsonMapper jsonMapper, String mcpEndpoint, Function<HttpExchange, McpSessionContext> contextExtractor) {
        Assert.notNull(jsonMapper, "ObjectMapper must not be null");
        Assert.notNull(mcpEndpoint, "MCP endpoint must not be null");
        Assert.notNull(contextExtractor, "Context extractor must not be null");

        this.jsonMapper = jsonMapper;
        this.mcpEndpoint = mcpEndpoint;
        this.contextExtractor = contextExtractor;
    }

    public List<String> protocolVersions() {
        return List.of(
                ProtocolVersions.MCP_2025_03_26, ProtocolVersions.MCP_2025_06_18, ProtocolVersions.MCP_2025_11_25);
    }

    @Override
    public void setSessionFactory(McpStreamableServerSession.Factory sessionFactory) {
        this.sessionFactory = sessionFactory;
    }

    @Override
    public Mono<Void> notifyClients(String method, Object params) {
        if (this.sessions.isEmpty()) {
            logger.debug("No active sessions to broadcast message to");
            return Mono.empty();
        }

        logger.debug("Attempting to broadcast message to {} active sessions", this.sessions.size());

        return Mono.fromRunnable(() -> {
            this.sessions.values().parallelStream().forEach(session -> {
                try {
                    session.sendNotification(method, params).block();
                } catch (Exception e) {
                    logger.error("Failed to send message to session {}: {}", session.getId(), e.getMessage());
                }
            });
        });
    }

    @Override
    public Mono<Void> closeGracefully() {
        return Mono.fromRunnable(() -> {
            this.isClosing = true;
            logger.debug("Initiating graceful shutdown with {} active sessions", this.sessions.size());

            this.sessions.values().parallelStream().forEach(session -> {
                try {
                    session.closeGracefully().block();
                } catch (Exception e) {
                    logger.error("Failed to close session {}: {}", session.getId(), e.getMessage());
                }
            });

            this.sessions.clear();
            logger.debug("Graceful shutdown completed");
        });
    }

    public void sendError(HttpExchange exchange, int code, String message) throws IOException {
        var b = message != null ? message.getBytes(StandardCharsets.UTF_8) : new byte[0];
        if (b.length != 0) {
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
        }
        exchange.sendResponseHeaders(code, b.length != 0 ? b.length : -1);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(b);
        }

        TrackEvent.withError("MCP server error " + code).tag("message", message).handle();
    }

    public void sendMethodNotAllowed(HttpExchange exchange) throws IOException {
        sendError(exchange, 405, "Unsupported HTTP method: " + exchange.getRequestMethod());
    }

    private void sendMcpError(HttpExchange exchange, int httpCode, Object requestId, int errorCode, String message)
            throws IOException {
        exchange.getResponseHeaders().add("Content-Type", APPLICATION_JSON_UTF_8);
        // Wrap in a proper JSON-RPC response, serializing the exception itself would include the stack trace
        var error = McpError.builder(errorCode).message(message).build().getJsonRpcError();
        var jsonError = jsonMapper.writeValueAsString(
                new McpSchema.JSONRPCResponse(McpSchema.JSONRPC_VERSION, requestId, null, error));
        var b = jsonError.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(httpCode, b.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(b);
        }
        TrackEvent.withError("MCP server error " + httpCode)
                .tag("error", JacksonMapper.getDefault().readTree(jsonError).toPrettyString())
                .handle();
    }

    private boolean checkAvailable(HttpExchange exchange) throws IOException {
        if (!exchange.getRequestURI().getPath().endsWith(mcpEndpoint)) {
            sendError(exchange, 404, null);
            return false;
        }

        if (this.isClosing) {
            sendError(exchange, 503, "Server is shutting down");
            return false;
        }

        return true;
    }

    public void doPost(HttpExchange exchange) throws IOException {
        if (!checkAvailable(exchange)) {
            return;
        }

        List<String> badRequestErrors = new ArrayList<>();

        String accept = exchange.getRequestHeaders().getFirst(ACCEPT);
        if (accept == null || !accept.contains(TEXT_EVENT_STREAM)) {
            badRequestErrors.add("text/event-stream required in Accept header");
        }
        if (accept == null || !accept.contains(APPLICATION_JSON)) {
            badRequestErrors.add("application/json required in Accept header");
        }

        var sessionContext = this.contextExtractor.apply(exchange);
        McpTransportContext transportContext = sessionContext.toTransportContext();

        Object requestId = null;
        try {
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (AppProperties.get().isPrintBeaconMessages()) {
                TrackEvent.withTrace("Received MCP request")
                        .tag("request", "POST")
                        .tag("data", JacksonMapper.getDefault().readTree(body).toPrettyString())
                        .handle();
            }

            McpSchema.JSONRPCMessage message = McpSchema.deserializeJsonRpcMessage(jsonMapper, body);
            if (message instanceof McpSchema.JSONRPCRequest r) {
                requestId = r.id();
            }

            var initialize = message instanceof McpSchema.JSONRPCRequest r
                    && r.method().equals(McpSchema.METHOD_INITIALIZE);
            String sessionId = exchange.getRequestHeaders().getFirst(HttpHeaders.MCP_SESSION_ID);
            if (!initialize && (sessionId == null || sessionId.isBlank())) {
                badRequestErrors.add("Session ID required in mcp-session-id header");
            }

            if (!badRequestErrors.isEmpty()) {
                this.sendMcpError(
                        exchange,
                        400,
                        requestId,
                        McpSchema.ErrorCodes.INVALID_REQUEST,
                        String.join("; ", badRequestErrors));
                return;
            }

            if (initialize) {
                initialize(exchange, (McpSchema.JSONRPCRequest) message, sessionContext);
                return;
            }

            McpStreamableServerSession session = this.sessions.get(sessionId);
            if (session == null) {
                this.sendMcpError(
                        exchange,
                        404,
                        requestId,
                        McpSchema.ErrorCodes.INTERNAL_ERROR,
                        "Session not found: " + sessionId + ". Was the session not refreshed?");
                return;
            }

            if (message instanceof McpSchema.JSONRPCResponse jsonrpcResponse) {
                session.accept(jsonrpcResponse)
                        .contextWrite(ctx -> ctx.put(McpTransportContext.KEY, transportContext))
                        .block();
                sendAccepted(exchange, sessionId);
            } else if (message instanceof McpSchema.JSONRPCNotification jsonrpcNotification) {
                // The SDK does not handle cancellations, so blocked tool calls would otherwise keep running
                if (jsonrpcNotification.method().equals("notifications/cancelled")) {
                    if (jsonrpcNotification.params() instanceof Map<?, ?> params) {
                        McpCancellation.cancel(sessionId, params.get("requestId"));
                    }
                } else {
                    session.accept(jsonrpcNotification)
                            .contextWrite(ctx -> ctx.put(McpTransportContext.KEY, transportContext))
                            .block();
                }
                sendAccepted(exchange, sessionId);
            } else if (message instanceof McpSchema.JSONRPCRequest jsonrpcRequest) {
                streamResponse(exchange, session, jsonrpcRequest, sessionContext);
            } else {
                this.sendMcpError(
                        exchange, 400, requestId, McpSchema.ErrorCodes.INVALID_REQUEST, "Unknown message type");
            }
        } catch (IllegalArgumentException | IOException e) {
            logger.error("Failed to deserialize message: {}", e.getMessage());
            this.sendMcpError(
                    exchange,
                    400,
                    requestId,
                    McpSchema.ErrorCodes.INVALID_REQUEST,
                    "Invalid message format: " + e.getMessage());
        } catch (Exception e) {
            logger.error("Error handling message: {}", e.getMessage());
            try {
                this.sendMcpError(
                        exchange,
                        500,
                        requestId,
                        McpSchema.ErrorCodes.INTERNAL_ERROR,
                        "Error processing message: " + e.getMessage());
            } catch (IOException ex) {
                logger.error(FAILED_TO_SEND_ERROR_RESPONSE, ex.getMessage());
                sendError(exchange, 500, "Error processing message");
            }
        }
    }

    private void initialize(HttpExchange exchange, McpSchema.JSONRPCRequest request, McpSessionContext context)
            throws IOException {
        McpSchema.InitializeRequest initializeRequest = jsonMapper.convertValue(request.params(), new TypeRef<>() {});
        McpStreamableServerSession.McpStreamableServerSessionInit init =
                this.sessionFactory.startSession(initializeRequest);
        var sessionId = init.session().getId();
        this.sessions.put(sessionId, init.session());

        try {
            McpSchema.InitializeResult initResult = init.initResult().block();
            if (AppMcpServer.get() != null) {
                initResult = new McpSchema.InitializeResult(
                        initResult.protocolVersion(),
                        initResult.capabilities(),
                        initResult.serverInfo(),
                        AppMcpServer.get().getServerInstructions(context.getAllowedTools()),
                        initResult.meta());
            }

            String jsonResponse = jsonMapper.writeValueAsString(
                    new McpSchema.JSONRPCResponse(McpSchema.JSONRPC_VERSION, request.id(), initResult, null));
            var jsonBytes = jsonResponse.getBytes(StandardCharsets.UTF_8);

            if (AppProperties.get().isPrintBeaconMessages()) {
                TrackEvent.withTrace("Sending MCP response")
                        .tag("id", sessionId)
                        .tag(
                                "data",
                                JacksonMapper.getDefault().readTree(jsonResponse).toPrettyString())
                        .handle();
            }

            exchange.getResponseHeaders().add("Content-Type", APPLICATION_JSON_UTF_8);
            exchange.getResponseHeaders().add(HttpHeaders.MCP_SESSION_ID, sessionId);
            exchange.sendResponseHeaders(200, jsonBytes.length);
            exchange.getResponseBody().write(jsonBytes);
            if (AppMcpServer.get() != null && context.getSession() != null) {
                AppMcpServer.get().onSessionInitialized(context.getSession());
            }
        } catch (Exception e) {
            // The client never received the session id, so the session can't be used or deleted anymore
            this.sessions.remove(sessionId);
            logger.error("Failed to initialize session: {}", e.getMessage());
            this.sendMcpError(
                    exchange,
                    500,
                    request.id(),
                    McpSchema.ErrorCodes.INTERNAL_ERROR,
                    "Failed to initialize session: " + e.getMessage());
        }
    }

    private void sendAccepted(HttpExchange exchange, String sessionId) throws IOException {
        exchange.sendResponseHeaders(202, -1);
        if (AppProperties.get().isPrintBeaconMessages()) {
            TrackEvent.withTrace("Sending MCP response")
                    .tag("id", sessionId)
                    .tag("request", "POST")
                    .tag("data", "<empty>")
                    .handle();
        }
    }

    private void streamResponse(
            HttpExchange exchange,
            McpStreamableServerSession session,
            McpSchema.JSONRPCRequest request,
            McpSessionContext context)
            throws IOException {
        var sessionId = session.getId();
        exchange.getResponseHeaders().add("Content-Type", TEXT_EVENT_STREAM);
        exchange.getResponseHeaders().add("Cache-Control", "no-cache");
        exchange.getResponseHeaders().add("Connection", "keep-alive");
        exchange.sendResponseHeaders(200, 0);
        // The headers are otherwise buffered until the result is sent, and clients time out waiting for them
        exchange.getResponseBody().flush();

        var writer = new PrintWriter(exchange.getResponseBody());

        // Tools that the session can't use are not listed, so that agents don't try them
        Predicate<String> toolFilter =
                request.method().equals(McpSchema.METHOD_TOOLS_LIST) ? context::isToolAllowed : null;
        HttpServletStreamableMcpSessionTransport sessionTransport =
                new HttpServletStreamableMcpSessionTransport(sessionId, exchange, writer, toolFilter);

        var cancellation = McpCancellation.register(sessionId, request.id());
        var requestContext =
                context.toBuilder().cancellation(cancellation).build().toTransportContext();
        try {
            session.responseStream(request, sessionTransport)
                    .contextWrite(ctx -> ctx.put(McpTransportContext.KEY, requestContext))
                    .block();
        } catch (Exception e) {
            logger.error("Failed to handle request stream: {}", e.getMessage());
            exchange.close();
        } finally {
            McpCancellation.unregister(sessionId, request.id());
        }
    }

    protected void doDelete(HttpExchange exchange) throws IOException {
        var log = AppProperties.get().isPrintBeaconMessages();
        if (log) {
            TrackEvent.withTrace("Received MCP request")
                    .tag("request", "DELETE")
                    .tag("data", "<empty>")
                    .handle();
        }

        if (!checkAvailable(exchange)) {
            return;
        }

        McpTransportContext transportContext =
                this.contextExtractor.apply(exchange).toTransportContext();

        String sessionId = exchange.getRequestHeaders().getFirst(HttpHeaders.MCP_SESSION_ID);
        if (sessionId == null) {
            this.sendMcpError(
                    exchange,
                    400,
                    null,
                    McpSchema.ErrorCodes.INVALID_REQUEST,
                    "Session ID required in mcp-session-id header");
            return;
        }

        McpStreamableServerSession session = this.sessions.get(sessionId);
        if (session == null) {
            sendError(exchange, 404, null);
            return;
        }

        try {
            session.delete()
                    .contextWrite(ctx -> ctx.put(McpTransportContext.KEY, transportContext))
                    .block();
            this.sessions.remove(sessionId);
            exchange.sendResponseHeaders(200, -1);
            if (log) {
                TrackEvent.withTrace("Sending MCP response")
                        .tag("id", sessionId)
                        .tag("request", "DELETE")
                        .tag("data", "<empty>")
                        .handle();
            }
        } catch (Exception e) {
            logger.error("Failed to delete session {}: {}", sessionId, e.getMessage());
            try {
                this.sendMcpError(exchange, 500, null, McpSchema.ErrorCodes.INTERNAL_ERROR, e.getMessage());
            } catch (IOException ex) {
                logger.error(FAILED_TO_SEND_ERROR_RESPONSE, ex.getMessage());
                sendError(exchange, 500, "Error deleting session");
            }
        }
    }

    private void sendEvent(PrintWriter writer, String eventType, String data, String id) throws IOException {
        var log = AppProperties.get().isPrintBeaconMessages();
        if (log) {
            TrackEvent.withTrace("Sending MCP response")
                    .tag("id", id)
                    .tag("event", eventType)
                    .tag("data", JacksonMapper.getDefault().readTree(data).toPrettyString())
                    .handle();
        }

        if (id != null) {
            writer.write("id: " + id + "\n");
        }
        writer.write("event: " + eventType + "\n");
        writer.write("data: " + data + "\n\n");
        writer.flush();

        if (writer.checkError()) {
            throw new IOException("Client disconnected");
        }
    }

    private class HttpServletStreamableMcpSessionTransport implements McpStreamableServerTransport {

        private final String sessionId;

        private final HttpExchange exchange;

        private final PrintWriter writer;
        private final Predicate<String> toolFilter;
        private final ReentrantLock lock = new ReentrantLock();
        private volatile boolean closed = false;

        HttpServletStreamableMcpSessionTransport(
                String sessionId, HttpExchange exchange, PrintWriter writer, Predicate<String> toolFilter) {
            this.sessionId = sessionId;
            this.exchange = exchange;
            this.writer = writer;
            this.toolFilter = toolFilter;
            logger.debug("Streamable session transport {} initialized with SSE writer", sessionId);
        }

        @Override
        public <T> T unmarshalFrom(Object data, TypeRef<T> typeRef) {
            return jsonMapper.convertValue(data, typeRef);
        }

        @Override
        public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message, String messageId) {
            return Mono.fromRunnable(() -> {
                if (this.closed) {
                    logger.debug("Attempted to send message to closed session: {}", this.sessionId);
                    return;
                }

                lock.lock();
                try {
                    if (this.closed) {
                        logger.debug("Session {} was closed during message send attempt", this.sessionId);
                        return;
                    }

                    String jsonText = jsonMapper.writeValueAsString(filterTools(message));
                    HttpStreamableServerTransportProvider.this.sendEvent(
                            writer, MESSAGE_EVENT_TYPE, jsonText, messageId != null ? messageId : this.sessionId);
                    logger.debug("Message sent to session {} with ID {}", this.sessionId, messageId);
                } catch (Exception e) {
                    var clientDisconnected = "Client disconnected".equals(e.getMessage());
                    if (!clientDisconnected) {
                        logger.error("Failed to send message to session {}: {}", this.sessionId, e.getMessage());
                        exchange.close();
                    }
                } finally {
                    lock.unlock();
                }
            });
        }

        private McpSchema.JSONRPCMessage filterTools(McpSchema.JSONRPCMessage message) {
            if (toolFilter == null
                    || !(message instanceof McpSchema.JSONRPCResponse response)
                    || response.result() == null) {
                return message;
            }

            McpSchema.ListToolsResult list = jsonMapper.convertValue(response.result(), new TypeRef<>() {});
            var filtered = list.tools().stream()
                    .filter(tool -> toolFilter.test(tool.name()))
                    .toList();
            return new McpSchema.JSONRPCResponse(
                    response.jsonrpc(),
                    response.id(),
                    new McpSchema.ListToolsResult(filtered, list.nextCursor(), list.meta()),
                    null);
        }

        @Override
        public void close() {
            lock.lock();
            try {
                if (this.closed) {
                    logger.debug("Session transport {} already closed", this.sessionId);
                    return;
                }

                this.closed = true;
                exchange.close();
                logger.debug("Successfully completed async context for session {}", sessionId);
            } catch (Exception e) {
                logger.warn("Failed to complete async context for session {}: {}", sessionId, e.getMessage());
            } finally {
                lock.unlock();
            }
        }

        @Override
        public Mono<Void> closeGracefully() {
            return Mono.fromRunnable(() -> {
                HttpServletStreamableMcpSessionTransport.this.close();
            });
        }

        @Override
        public Mono<Void> sendMessage(McpSchema.JSONRPCMessage message) {
            return sendMessage(message, null);
        }
    }
}
