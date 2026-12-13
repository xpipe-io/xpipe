package io.xpipe.app.beacon.api;

import io.xpipe.app.beacon.BeaconInterface;
import io.xpipe.app.terminal.TerminalLauncherManager;

import com.sun.net.httpserver.HttpExchange;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.UUID;

public class TerminalExitExchange extends BeaconInterface<TerminalExitExchange.Request> {

    @Override
    public String getPath() {
        return "/terminal/exit";
    }

    @Override
    public Object handle(HttpExchange exchange, Request msg) {
        TerminalLauncherManager.exitExchange(msg.getRequest(), msg.getExitCode());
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
        UUID request;

        int exitCode;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Response {}
}
