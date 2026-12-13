package io.xpipe.app.beacon.api;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.action.ActionJacksonMapper;
import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.beacon.BeaconInterface;
import io.xpipe.app.beacon.BeaconRequestHandler;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.window.AppDialog;

import com.sun.net.httpserver.HttpExchange;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

public class ActionExchange extends BeaconInterface<ActionExchange.Request> {

    @Override
    public String getPath() {
        return "/action";
    }

    @Override
    public Object handle(HttpExchange exchange, Request msg) throws Exception {
        AbstractAction action;
        try {
            action = ActionJacksonMapper.parse(msg.getAction());
        } catch (IllegalArgumentException ex) {
            throw new BeaconClientException(ex.getMessage());
        } catch (JacksonException ex) {
            throw new BeaconClientException(
                    "Unable to parse action: " + BeaconRequestHandler.formatRequestParseError(ex));
        }
        if (action == null) {
            throw new BeaconClientException("Unable to parse action into known schema");
        }

        if (!checkPermission()) {
            throw new BeaconClientException("External actions are not allowed by the user");
        }

        action.executeSyncImpl(msg.isConfirm());
        return Response.builder().build();
    }

    private boolean checkPermission() {
        var cache = AppCache.getBoolean("externalActionPermitted", false);
        if (cache) {
            return true;
        }

        var r = AppDialog.confirm("externalAction");
        if (r) {
            AppCache.update("externalActionPermitted", true);
        }
        return r;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Request {
        @NonNull
        JsonNode action;

        boolean confirm;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Response {}
}
