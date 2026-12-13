package io.xpipe.app.beacon.api;

import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.beacon.BeaconInterface;
import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.secret.InPlaceSecretValue;
import io.xpipe.app.secret.SecretManager;
import io.xpipe.app.secret.SecretQueryState;
import io.xpipe.app.terminal.TerminalView;
import io.xpipe.app.util.AskpassAlert;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.SecretValue;

import javafx.beans.property.ReadOnlyStringWrapper;

import com.sun.net.httpserver.HttpExchange;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

public class AskpassExchange extends BeaconInterface<AskpassExchange.Request> {

    @Override
    public boolean acceptInShutdown() {
        return true;
    }

    @Override
    public String getPath() {
        return "/askpass";
    }

    @Override
    public boolean requiresCompletedStartup() {
        return false;
    }

    @Override
    public Object handle(HttpExchange exchange, Request msg) throws BeaconClientException {
        // SSH auth with a smartcard will prompt to confirm user presence
        // Maybe we can show some dialog for this in the future
        if (msg.getPrompt() != null && msg.getPrompt().toLowerCase(Locale.ROOT).contains("confirm user presence")) {
            // Not available before startup has finished or after shutdown reset
            var layout = AppLayoutModel.get();
            var shown = layout == null
                    || layout.getQueueEntries().stream()
                            .anyMatch(queueEntry -> msg.getPrompt().equals(queueEntry.getName().getValue()));
            if (!shown) {
                var dialogShown = AppCache.getBoolean("touchDialogShown", false);
                if (!dialogShown) {
                    AppDialog.information("touchNotice");
                    AppCache.update("touchDialogShown", true);
                }

                var qe = new AppLayoutModel.QueueEntry(
                        new ReadOnlyStringWrapper(msg.getPrompt()),
                        new LabelGraphic.IconGraphic("mdi2f-fingerprint"),
                        () -> true);
                layout.showQueueEntry(qe);
                GlobalTimer.delay(
                        () -> {
                            layout.hideQueueEntry(qe);
                        },
                        Duration.ofSeconds(15));
            }
            return Response.builder().value(InPlaceSecretValue.of("")).build();
        }

        var prompt = msg.getPrompt() != null ? msg.getPrompt() : "Enter secret";
        // sudo-rs uses a different prefix which we don't really need
        prompt = prompt.replace("[sudo: authenticate]", "[sudo]");

        if (msg.getRequest() == null) {
            var r = AskpassAlert.queryRaw(prompt, null, false);
            return Response.builder()
                    .value(r.getState() == SecretQueryState.NORMAL ? r.getSecret() : InPlaceSecretValue.of(""))
                    .build();
        }

        var found = msg.getSecretId() != null
                ? SecretManager.getProgress(msg.getRequest(), msg.getSecretId())
                : SecretManager.getProgress(msg.getRequest());
        if (found.isEmpty()) {
            throw new BeaconClientException("Unknown askpass request");
        }

        var p = found.get();
        var secret = p.process(prompt);
        if (p.getState() != SecretQueryState.NORMAL) {
            var ex = new BeaconClientException(SecretQueryState.toErrorMessage(p.getState()));
            ErrorEventFactory.preconfigure(ErrorEventFactory.fromThrowable(ex).ignore());
            throw ex;
        }
        focusTerminalIfNeeded(msg.getPid());
        return Response.builder().value(secret.inPlace()).build();
    }

    @Override
    public boolean requiresEnabledApi() {
        return false;
    }

    private void focusTerminalIfNeeded(long pid) {
        if (TerminalView.get() == null) {
            return;
        }

        var found = TerminalView.get().findSession(pid);
        if (found.isEmpty()) {
            return;
        }

        var term = TerminalView.get().getTerminalInstances().stream()
                .filter(instance -> instance.equals(found.get().getTerminal()))
                .findFirst();
        if (term.isEmpty()) {
            return;
        }
        TerminalView.focus(term.get());
    }

    @Jacksonized
    @Builder
    @Value
    public static class Request {
        long pid;

        UUID secretId;

        UUID request;

        String prompt;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Response {
        @NonNull
        SecretValue value;
    }
}
