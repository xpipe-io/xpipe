package io.xpipe.app.beacon.api;

import com.sun.net.httpserver.HttpExchange;
import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.beacon.BeaconInterface;
import io.xpipe.app.util.ElevatedExec;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;
import java.util.UUID;

public class ElevatedExecCallbackExchange extends BeaconInterface<ElevatedExecCallbackExchange.Request> {

    @Override
    public String getPath() {
        return "/exec/elevated-callback";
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
    public Object handle(HttpExchange exchange, Request msg) throws Exception {
        if (!ElevatedExec.matchesSecret(msg.getSecret())) {
            throw new BeaconClientException("Invalid elevated exec secret");
        }

        // The exec might have already timed out, in which case the result is no longer needed
        ElevatedExec.completeElevatedExec(msg.getId(), msg.getStdout(), msg.getStderr(), msg.getExitCode());
        return Response.builder().build();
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
        UUID id;

        @NonNull
        String stdout;

        @NonNull
        String stderr;

        long exitCode;

        @NonNull
        String secret;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Response {}
}
