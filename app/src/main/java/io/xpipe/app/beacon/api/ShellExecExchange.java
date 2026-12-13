package io.xpipe.app.beacon.api;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.beacon.BeaconInterface;

import com.sun.net.httpserver.HttpExchange;
import lombok.Builder;
import lombok.NonNull;
import lombok.SneakyThrows;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.UUID;

public class ShellExecExchange extends BeaconInterface<ShellExecExchange.Request> {

    @Override
    public String getPath() {
        return "/shell/exec";
    }

    @Override
    @SneakyThrows
    public Object handle(HttpExchange exchange, Request msg) {
        var existing = AppBeaconServer.get().getCache().getRunningShellSession(msg.getStore());
        var command = existing.getControl().command(msg.getCommand());
        var r = command.readStdoutAndStderr();
        return Response.builder()
                .stdout(r[0])
                .stderr(r[1])
                .exitCode(command.getExitCode())
                .build();
    }

    @Jacksonized
    @Builder
    @Value
    public static class Request {
        @NonNull
        UUID store;

        @NonNull
        String command;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Response {
        long exitCode;

        @NonNull
        String stdout;

        @NonNull
        String stderr;
    }
}
