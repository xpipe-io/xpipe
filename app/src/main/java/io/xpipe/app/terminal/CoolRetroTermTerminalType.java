package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("coolRetroTerm")
@Builder
@Jacksonized
public class CoolRetroTermTerminalType extends ExternalTerminalType.SimplePathType {

    public CoolRetroTermTerminalType() {
        super("cool-retro-term", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public boolean useColoredTitle() {
        return false;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .add("-T")
                .addLiteral(configuration.getCleanTitle())
                .add("-e")
                .add(configuration.single().getDialectLaunchCommand());
    }
}
