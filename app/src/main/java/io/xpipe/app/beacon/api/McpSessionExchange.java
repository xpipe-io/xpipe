package io.xpipe.app.beacon.api;

import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.beacon.BeaconInterface;
import io.xpipe.app.beacon.BeaconServerException;
import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.prefs.AppPrefs;

import com.sun.net.httpserver.HttpExchange;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.UUID;

public class McpSessionExchange extends BeaconInterface<McpSessionExchange.Request> {

    @Override
    public String getPath() {
        return "/mcp/session";
    }

    @Override
    public Object handle(HttpExchange exchange, Request msg) throws Exception {
        if (!AppPrefs.get().enableMcpServer().get()) {
            throw new BeaconClientException("The external MCP server is not enabled in the settings menu");
        }

        var server = AppMcpServer.get();
        if (server == null) {
            throw new BeaconServerException("The MCP server is not initialized yet");
        }

        return Response.builder()
                .session(server.approveUnrestrictedSession())
                .build();
    }

    @Override
    public boolean requiresEnabledApi() {
        return false;
    }

    @Override
    public boolean requiresBody() {
        return false;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Request {}

    @Jacksonized
    @Builder
    @Value
    public static class Response {
        @NonNull
        UUID session;
    }
}
