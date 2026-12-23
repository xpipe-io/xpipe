package io.xpipe.app.secret;

import io.xpipe.app.comp.base.IntegratedTextAreaComp;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;

import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyObjectWrapper;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.time.Duration;

@JsonTypeName("customCommand")
@Builder
@Jacksonized
@Value
public class SecretCustomCommandStrategy implements SecretRetrievalStrategy {

    @SuppressWarnings("unused")
    public static OptionsBuilder createOptions(
            Property<SecretCustomCommandStrategy> p, SecretStrategyChoiceConfig config) {
        var options = new OptionsBuilder();
        var cmdProperty = options.map(p, SecretCustomCommandStrategy::getCommand);
        return options.nameAndDescription("customCommandValue")
                .addComp(
                        IntegratedTextAreaComp.script(
                                cmdProperty,
                                new ReadOnlyObjectWrapper<>(
                                        LocalShell.getDialect().getScriptFileEnding()),
                                true),
                        cmdProperty)
                .nonNull()
                .bind(
                        () -> {
                            return new SecretCustomCommandStrategy(cmdProperty.getValue());
                        },
                        p);
    }

    ShellScript command;

    @Override
    public void checkComplete() throws ValidationException {
        Validators.nonNull(command);
    }

    @Override
    public SecretQuery query(SecretQueryType type) {
        return new SecretQuery() {
            @Override
            public SecretQueryResult query(String prompt, boolean forceFocus) {
                if (command == null || command.getValue().isBlank()) {
                    ErrorEventFactory.fromMessage("No custom command specified")
                            .expected()
                            .handle();
                    return new SecretQueryResult(null, SecretQueryState.RETRIEVAL_FAILURE);
                }

                // Use a separate shell per query, as queries can run in parallel and the command can change the shell state
                try (var sc = LocalShell.getInstance()) {
                    var out = sc.command(command).sensitive().readStdoutOrThrow();
                    if (out.isEmpty() || out.lines().count() > 1) {
                        ErrorEventFactory.fromMessage((out.isEmpty()
                                                ? "Custom password command returned no output."
                                                : "Custom password command returned multiple lines of output.")
                                        + "\n\n"
                                        + "XPipe requires your command to output only the raw password.")
                                .expected()
                                .handle();
                        return new SecretQueryResult(null, SecretQueryState.RETRIEVAL_FAILURE);
                    }
                    return new SecretQueryResult(InPlaceSecretValue.of(out), SecretQueryState.NORMAL);
                } catch (Exception ex) {
                    // The command text is not included as it might contain secrets
                    var event = ErrorEventFactory.fromThrowable(
                            "Unable to retrieve password with the custom password command", ex);
                    if (ex instanceof ProcessOutputException) {
                        // A failing user command is not an XPipe issue
                        event.expected();
                    }
                    event.handle();
                    return new SecretQueryResult(null, SecretQueryState.RETRIEVAL_FAILURE);
                }
            }

            @Override
            public Duration cacheDuration() {
                return Duration.ofSeconds(30);
            }

            @Override
            public boolean retryOnFail() {
                return false;
            }

            @Override
            public boolean requiresUserInteraction() {
                return false;
            }
        };
    }
}
