package io.xpipe.app.editor;

import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.prefs.ExternalApplicationHelper;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.terminal.TerminalExitBehavior;
import io.xpipe.app.terminal.TerminalLaunch;

import javafx.beans.property.Property;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableValue;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.nio.file.Path;
import java.util.Locale;

@JsonTypeName("custom")
@Value
@Jacksonized
@Builder
public class CustomEditorType implements ExternalEditorType {

    @SuppressWarnings("unused")
    static OptionsBuilder createOptions(Property<CustomEditorType> property) {
        var command = new SimpleObjectProperty<>(property.getValue().getCommand());
        var inTerminal = new SimpleBooleanProperty(property.getValue().isInTerminal());
        return new OptionsBuilder()
                .nameAndDescription("customEditorCommand")
                .addComp(
                        new TextFieldComp(command)
                                .apply(struc -> struc.setPromptText("myeditor $FILE"))
                                .maxWidth(600),
                        command)
                .nameAndDescription("customEditorCommandInTerminal")
                .addToggle(inTerminal)
                .bind(
                        () -> CustomEditorType.builder()
                                .command(command.get())
                                .inTerminal(inTerminal.get())
                                .build(),
                        property);
    }

    String command;
    boolean inTerminal;

    @Override
    public String getWebsite() {
        return null;
    }

    @Override
    public void launch(Path file) throws Exception {
        if (command == null || command.isBlank()) {
            throw ErrorEventFactory.expected(new IllegalStateException("No custom editor command specified"));
        }

        var format = command.toLowerCase(Locale.ROOT).contains("$file") ? command : command + " $FILE";
        var toExecute = ExternalApplicationHelper.replaceVariableArgument(format, "FILE", file.toString(), true);
        if (inTerminal) {
            TerminalLaunch.builder()
                    .title(file.toString())
                    .localScript(sc -> new ShellScript(toExecute))
                    .logIfEnabled(false)
                    .preferTabs(false)
                    .exitBehavior(TerminalExitBehavior.pauseOnFailure())
                    .launch();
        } else {
            ExternalApplicationHelper.startAsync(toExecute);
        }
    }

    @Override
    public ObservableValue<String> toTranslatedString() {
        if (command == null || command.isBlank() || command.replace("$FILE", "").strip().contains(" ")) {
            return ExternalEditorType.super.toTranslatedString();
        }

        return new ReadOnlyStringWrapper(command);
    }
}
