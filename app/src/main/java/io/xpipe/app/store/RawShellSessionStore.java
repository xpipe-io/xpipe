package io.xpipe.app.store;

import io.xpipe.app.identity.UsernameStrategy;
import io.xpipe.app.process.CommandControl;
import io.xpipe.app.process.PseudoTerminal;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.secret.SecretRetrievalStrategy;
import io.xpipe.app.util.FailableFunction;
import io.xpipe.app.util.FailableRunnable;
import io.xpipe.app.util.FailableSupplier;

import lombok.Value;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

// Systems that can be used interactively through the plain command line they open in a terminal,
// e.g. network devices, limited systems, or serial consoles
public interface RawShellSessionStore extends DataStore {

    // Whether the system can only be used through a raw session, so that connecting with a shell session is pointless
    default boolean requiresRawShellSession() {
        return false;
    }

    default Optional<Instance> prepareRawShellSession() throws Exception {
        return Optional.empty();
    }

    // Credentials that agents can use in the raw session, e.g. at a login prompt
    default Optional<Credentials> getRawShellSessionCredentials() {
        return Optional.empty();
    }

    // Whether credentials can be configured for the system, so that the user can add them if there are none
    default boolean supportsRawShellSessionCredentials() {
        return false;
    }

    @Value
    class Credentials {
        UsernameStrategy username;
        SecretRetrievalStrategy password;
    }

    @Value
    class Instance {
        // Not started yet, so that the caller can configure it first
        ShellControl parent;
        FailableFunction<ShellControl, CommandControl, Exception> command;
        // Ends the program from outside if killing the parent is not enough, can be null
        FailableRunnable<Exception> stop;

        // A program in a pseudo-terminal on a remote system outlives a closed connection
        // until it writes something again, which an idle console might never do.
        // So it is stopped through another session to the same system
        public static Instance inPseudoTerminal(
                ShellControl parent,
                FailableSupplier<ShellControl> otherSession,
                FailableFunction<ShellControl, CommandControl, Exception> command) {
            var id = "xpipe-" + UUID.randomUUID();
            var built = new AtomicReference<CommandControl>();
            return new Instance(
                    parent,
                    sc -> {
                        var c = PseudoTerminal.of(command.apply(sc), id);
                        built.set(c);
                        return c;
                    },
                    () -> {
                        var c = built.get();
                        if (c != null) {
                            PseudoTerminal.stop(otherSession.get(), id, c.getElevationFunction());
                        }
                    });
        }
    }
}
