package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("lxterminal")
@Builder
@Jacksonized
public class LxTerminalType extends ExternalTerminalType.SimplePathType {

    public LxTerminalType() {
        super("lxterminal", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public String getWebsite() {
        return "https://github.com/lxde/lxterminal";
    }

    @Override
    public boolean useColoredTitle() {
        return false;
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
