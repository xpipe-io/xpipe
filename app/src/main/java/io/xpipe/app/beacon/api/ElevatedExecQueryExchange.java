package io.xpipe.app.beacon.api;

import com.sun.net.httpserver.HttpExchange;
import io.xpipe.app.beacon.BeaconInterface;
import io.xpipe.app.util.ElevatedExec;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.UUID;

public class ElevatedExecQueryExchange extends BeaconInterface<ElevatedExecQueryExchange.Request> {

    @Override
    public String getPath() {
        return "/exec/elevated-query";
    }

    @Override
    public boolean acceptInShutdown() {
        return true;
    }

    @Override
    public boolean requiresCompletedStartup() {
        return false;
    }

    @Override
    public Object handle(HttpExchange exchange, Request msg) {
        if (!ElevatedExec.matchesSecret(msg.getSecret())) {
            return Response.builder().exit(true).build();
        }

        var found = ElevatedExec.getNextElevatedExec();
        if (found.isEmpty()) {
            return Response.builder().secret(ElevatedExec.getSecret()).build();
        } else {
            return Response.builder().id(found.get().getId()).operation(found.get().getOperation()).secret(ElevatedExec.getSecret()).build();
        }
    }

    @Override
    public boolean requiresEnabledApi() {
        return false;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Request {

        @NonNull
        String secret;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Response {

        UUID id;

        String operation;

        String secret;

        boolean exit;
    }
}
