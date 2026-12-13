package io.xpipe.app.beacon;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.ThreadHelper;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import lombok.SneakyThrows;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class BeaconRequestHandler<T> implements HttpHandler {

    private final BeaconInterface<T> beaconInterface;

    public BeaconRequestHandler(BeaconInterface<T> beaconInterface) {
        this.beaconInterface = beaconInterface;
    }

    @Override
    public void handle(HttpExchange exchange) {
        if (AppOperationMode.isInShutdown() && !beaconInterface.acceptInShutdown()) {
            writeError(exchange, new BeaconClientErrorResponse("Daemon is currently in shutdown"), 400);
            return;
        }

        if (beaconInterface.requiresCompletedStartup()) {
            while (AppOperationMode.isInStartup()) {
                ThreadHelper.sleep(100);
            }
        }

        if (beaconInterface.requiresEnabledApi()
                && !AppPrefs.get().enableHttpApi().get()) {
            writeError(exchange, new BeaconClientErrorResponse("HTTP API is not enabled in the settings menu"), 403);
            return;
        }

        if (!AppPrefs.get().disableApiAuthentication().get() && beaconInterface.requiresAuthentication()) {
            var auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (auth == null) {
                writeError(exchange, new BeaconClientErrorResponse("Missing Authorization header"), 401);
                return;
            }

            var token = auth.replace("Bearer ", "");
            // The API key can be used directly as well, like for the MCP server
            var authorized = AppBeaconServer.secretEquals(AppPrefs.get().apiKeyString(), token)
                    || AppBeaconServer.get().getSessions().stream()
                            .anyMatch(s -> AppBeaconServer.secretEquals(s.getToken(), token));
            if (!authorized) {
                writeError(exchange, new BeaconClientErrorResponse("Authorization with API key or token failed"), 403);
                return;
            }
        }

        handleAuthenticatedRequest(exchange);
    }

    private void handleAuthenticatedRequest(HttpExchange exchange) {
        T object;
        Object response;
        try {
            if (beaconInterface.readRawRequestBody()) {
                object = createDefaultRequest(beaconInterface);
            } else {
                try (InputStream is = exchange.getRequestBody()) {
                    var read = is.readAllBytes();
                    var rawDataRequestClass = beaconInterface.getRequestClass().getDeclaredFields().length == 1
                            && beaconInterface
                                    .getRequestClass()
                                    .getDeclaredFields()[0]
                                    .getType()
                                    .equals(byte[].class);
                    if (!new String(read, StandardCharsets.US_ASCII).strip().startsWith("{") && rawDataRequestClass) {
                        object = createRawDataRequest(beaconInterface, read);
                    } else {
                        try {
                            var tree = JacksonMapper.getDefault().readTree(read);
                            var emptyRequestClass = tree.isEmpty()
                                    && beaconInterface.getRequestClass().getDeclaredFields().length == 0;
                            object = emptyRequestClass
                                    ? createDefaultRequest(beaconInterface)
                                    : JacksonMapper.getDefault()
                                            .treeToValue(tree, beaconInterface.getRequestClass());
                        } catch (JacksonException ex) {
                            // Jackson exceptions are unchecked, so convert any parsing issue into a client error here
                            throw new BeaconClientException(formatRequestParseError(ex));
                        }
                        if (AppProperties.get().isPrintBeaconMessages()) {
                            TrackEvent.trace("Parsed request object:\n"
                                    + getLogMapper().valueToTree(object).toPrettyString());
                        }
                    }
                }
            }

            if (beaconInterface.requiresBody() && object == null) {
                writeError(exchange, new BeaconClientErrorResponse("Request body must not be empty"), 400);
                return;
            }

            try {
                var sync = beaconInterface.getSynchronizationObject();
                if (sync != null) {
                    synchronized (sync) {
                        response = beaconInterface.handle(exchange, object);
                    }
                } else {
                    response = beaconInterface.handle(exchange, object);
                }
            } catch (IOException ioe) {
                // Prevent IO exception from being interpreted as beacon connection issue
                throw new BeaconServerException(ioe);
            }
        } catch (BeaconClientException clientException) {
            ErrorEventFactory.fromThrowable(clientException).omit().expected().handle();
            writeError(exchange, new BeaconClientErrorResponse(clientException.getMessage()), 400);
            return;
        } catch (BeaconServerException serverException) {
            var cause = serverException.getCause() != null ? serverException.getCause() : serverException;
            var event = ErrorEventFactory.fromThrowable(cause).omit().handle();
            var link = event.getLink();
            writeError(exchange, new BeaconServerErrorResponse(cause, link), 500);
            return;
        } catch (IOException ex) {
            // Failing to read the request body means that the connection is broken
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
            return;
        } catch (Throwable other) {
            var event = ErrorEventFactory.fromThrowable(other).omit().expected().handle();
            var link = event.getLink();
            writeError(exchange, new BeaconServerErrorResponse(other, link), 500);
            return;
        }

        try {
            var emptyResponseClass = beaconInterface.getResponseClass().getDeclaredFields().length == 0;
            if (!emptyResponseClass && response != null) {
                if (AppProperties.get().isPrintBeaconMessages()) {
                    TrackEvent.trace("Sending raw response:\n"
                            + getLogMapper().valueToTree(response).toPrettyString());
                }
                var bytes = JacksonMapper.getDefault()
                        .valueToTree(response)
                        .toPrettyString()
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(bytes);
                }
            } else {
                exchange.sendResponseHeaders(200, -1);
            }
        } catch (IOException ioException) {
            // The exchange implementation might have already sent a response manually
            if (!"headers already sent".equals(ioException.getMessage())) {
                ErrorEventFactory.fromThrowable(ioException).omit().expected().handle();
            }
        } catch (Throwable other) {
            var event = ErrorEventFactory.fromThrowable(other).handle();
            var link = event.getLink();
            writeError(exchange, new BeaconServerErrorResponse(other, link), 500);
        }
    }

    private static boolean shouldRedactSecrets() {
        return AppPrefs.get() == null
                || !AppPrefs.get().developerMode().getValue()
                || !AppPrefs.get().developerShowSensitiveCommands().get();
    }

    private static JsonMapper getLogMapper() {
        return shouldRedactSecrets() ? JacksonMapper.getRedactedSecretMapper() : JacksonMapper.getUnredactSecretMapper();
    }

    public static String formatRequestParseError(Exception ex) {
        // Make deserialization error message more readable
        var message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        return message.replace("$RequestBuilder", "")
                .replace("Exchange$Request", "Request")
                .replaceAll("(?s)\\s*at \\[No location information]", "")
                .replaceAll("(?s)\\s*at \\[Source: .*?; (line: \\d+, column: \\d+)]", " ($1)")
                .replaceAll("(?s)\\s*at \\[Source: .*?; byte offset: #\\S+]", "")
                .replaceAll("(\\w+) is marked non-null but is null", "field $1 is missing from object")
                .strip();
    }

    private void writeError(HttpExchange exchange, Object errorMessage, int code) {
        try {
            byte[] bytes;
            try {
                bytes = serializeError(errorMessage);
            } catch (JacksonException ex) {
                // Otherwise, the client would only see a closed connection without any status code
                ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
                exchange.sendResponseHeaders(code, -1);
                return;
            }

            exchange.sendResponseHeaders(code, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        } catch (IOException ex) {
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
        }
    }

    private static byte[] serializeError(Object errorMessage) {
        try {
            return JacksonMapper.getDefault().writeValueAsBytes(errorMessage);
        } catch (JacksonException ex) {
            if (!(errorMessage instanceof BeaconServerErrorResponse r)) {
                throw ex;
            }

            // Arbitrary exceptions can have fields that are not serializable, so only keep the message
            ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
            var plain = new BeaconServerErrorResponse(
                    new BeaconServerException(r.getError().getMessage()), r.getDocumentationLink());
            return JacksonMapper.getDefault().writeValueAsBytes(plain);
        }
    }

    @SneakyThrows
    @SuppressWarnings("unchecked")
    private <REQ> REQ createDefaultRequest(BeaconInterface<?> beaconInterface) {
        var c = beaconInterface.getRequestClass().getDeclaredMethod("builder");
        c.setAccessible(true);
        var b = c.invoke(null);
        var m = b.getClass().getDeclaredMethod("build");
        m.setAccessible(true);
        return (REQ) beaconInterface.getRequestClass().cast(m.invoke(b));
    }

    @SneakyThrows
    @SuppressWarnings("unchecked")
    private <REQ> REQ createRawDataRequest(BeaconInterface<?> beaconInterface, byte[] s) {
        var c = beaconInterface.getRequestClass().getDeclaredMethod("builder");
        c.setAccessible(true);

        var b = c.invoke(null);
        var setMethod = Arrays.stream(b.getClass().getDeclaredMethods())
                .filter(method -> method.getParameterCount() == 1
                        && method.getParameters()[0].getType().equals(byte[].class))
                .findFirst()
                .orElseThrow();
        setMethod.invoke(b, (Object) s);

        var m = b.getClass().getDeclaredMethod("build");
        m.setAccessible(true);
        return (REQ) beaconInterface.getRequestClass().cast(m.invoke(b));
    }
}
