package io.xpipe.app.vnc;

import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.ExternalApplicationHelper;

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
public class CustomVncClient implements ExternalVncClient {

    String command;

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<CustomVncClient> property) {
        var command = new SimpleObjectProperty<>(property.getValue().getCommand());
        return new OptionsBuilder()
                .nameAndDescription("customVncCommand")
                .addComp(
                        new TextFieldComp(command)
                                .apply(struc -> struc.setPromptText("myvncclient $ADDRESS"))
                                .maxWidth(600),
                        command)
                .bind(() -> CustomVncClient.builder().command(command.get()).build(), property);
    }

    @Override
    public void checkAvailable() throws Exception {
        checkCommandSpecified();
        ExternalApplicationHelper.checkExecutable(command);
    }

    private void checkCommandSpecified() {
        if (command == null || command.isBlank()) {
            throw ErrorEventFactory.expected(new IllegalStateException("No custom VNC command specified"));
        }
    }

    @Override
    public void launch(VncLaunchConfig configuration) throws Exception {
        checkCommandSpecified();

        var address = configuration.getBracketedHost() + ":" + configuration.getPort();
        var format = command.toLowerCase(Locale.ROOT).contains("$address") ? command : command + " $ADDRESS";
        var toExecute = ExternalApplicationHelper.replaceVariableArgument(format, "ADDRESS", address, true);
        ExternalApplicationHelper.startAsync(toExecute);
    }

    @Override
    public boolean supportsPasswordPassing() {
        return false;
    }

    @Override
    public String getWebsite() {
        return null;
    }
}
