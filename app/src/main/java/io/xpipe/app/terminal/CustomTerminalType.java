package io.xpipe.app.terminal;

import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.ExternalApplicationHelper;
import io.xpipe.app.prefs.ExternalApplicationType;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.util.Locale;

@JsonTypeName("custom")
@Value
@Jacksonized
@Builder
public class CustomTerminalType implements ExternalApplicationType, ExternalTerminalType {

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<CustomTerminalType> property) {
        var command = new SimpleObjectProperty<>(property.getValue().getCommand());
        return new OptionsBuilder()
                .nameAndDescription("customTerminalCommand")
                .addComp(
                        new TextFieldComp(command)
                                .apply(struc -> struc.setPromptText("myterminal -e $CMD"))
                                .maxWidth(600),
                        command)
                .bind(() -> CustomTerminalType.builder().command(command.get()).build(), property);
    }

    String command;

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        if (command == null || command.isBlank()) {
            throw ErrorEventFactory.expected(new IllegalStateException("No custom terminal command specified"));
        }

        var format = command.toLowerCase(Locale.ROOT).contains("$cmd") ? command : command + " $CMD";
        ExternalApplicationHelper.startAsync(ExternalApplicationHelper.replaceVariableArgument(
                format, "CMD", configuration.single().getScriptFile().toString(), true));
    }

    @Override
    public boolean isAvailable() {
        return true;
    }
}
