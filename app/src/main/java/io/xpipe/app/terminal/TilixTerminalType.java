package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("tilix")
@Builder
@Jacksonized
public class TilixTerminalType extends ExternalTerminalType.SimplePathType {

    public TilixTerminalType() {
        super("tilix", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public String getWebsite() {
        return "https://gnunn1.github.io/tilix-web/";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .add("-t")
                .addLiteral(configuration.getColoredTitle())
                .add("-e")
                .addFile(configuration.single().getScriptFile());
    }
}
