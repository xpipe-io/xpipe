package io.xpipe.app.util;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.beacon.BeaconClient;
import io.xpipe.app.beacon.BeaconClientInformation;
import io.xpipe.app.beacon.api.ElevatedExecCallbackExchange;
import io.xpipe.app.beacon.api.ElevatedExecQueryExchange;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;

import lombok.Value;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public class ElevatedExecClient {

    public static void runLoop() {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            return;
        }

        if (AppBeaconServer.get() != null) {
            return;
        }

        var secret = AppProperties.get().getElevatedExecSecret();
        var parentPid = AppProperties.get().getElevatedExecParentPid();
        // Only use the port passed by the parent as the environment of the elevated process is user-controlled
        var rawPort = System.getProperty(AppNames.propertyName("beaconPort"));
        if (secret == null || parentPid == null || rawPort == null) {
            return;
        }

        var parent = ProcessHandle.of(parentPid);
        if (parent.isEmpty()) {
            return;
        }

        try {
            var port = Integer.parseInt(rawPort);
            var client = BeaconClient.establishConnection(
                    port, BeaconClientInformation.Daemon.builder().build(), AppProperties.get().getBeaconAuthFile());

            while (true) {
                if (!parent.get().isAlive()) {
                    TrackEvent.info("Parent process exited, stopping elevated daemon");
                    break;
                }

                ElevatedExecQueryExchange.Response response = client.performRequest(
                        ElevatedExecQueryExchange.Request.builder().secret(secret).build());
                if (response.isExit()) {
                    TrackEvent.info("Elevated daemon was asked to exit");
                    break;
                }

                // Only accept operations from the instance that started us
                if (response.getSecret() == null
                        || !MessageDigest.isEqual(
                                secret.getBytes(StandardCharsets.UTF_8),
                                response.getSecret().getBytes(StandardCharsets.UTF_8))) {
                    TrackEvent.warn("Received elevated operation from an unknown instance, exiting");
                    break;
                }

                if (response.getId() == null) {
                    continue;
                }

                var result = execute(response.getOperation());
                client.performRequest(ElevatedExecCallbackExchange.Request.builder()
                        .id(response.getId())
                        .stdout(result.getStdout())
                        .stderr(result.getStderr())
                        .exitCode(result.getExitCode())
                        .secret(secret)
                        .build());
            }
        } catch (Throwable e) {
            ErrorEventFactory.fromThrowable(e).expected().omit().term().handle();
        }
    }

    @Value
    private static class Result {
        String stdout;
        String stderr;
        long exitCode;
    }

    private static Result execute(String operationJson) {
        try {
            var operation = JacksonMapper.getDefault().readValue(operationJson, ElevatedOperation.class);
            if (operation == null) {
                throw new IllegalArgumentException("Unknown elevated operation");
            }

            operation.validate();
            // Don't go through a shell as its startup can be influenced without elevation, e.g. via cmd AutoRun
            var out = LocalExec.readStdoutAndStderr(operation.buildCommand());
            return new Result(out.getStdout(), out.getStderr(), out.getExitCode());
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
            return new Result("", e.getMessage() != null ? e.getMessage() : e.toString(), -1);
        }
    }
}
