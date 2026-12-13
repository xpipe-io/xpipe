package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("cosmicTerm")
@Builder
@Jacksonized
public class CosmicTermTerminalType extends ExternalTerminalType.SimplePathType {

    public CosmicTermTerminalType() {
        super("cosmic-term", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public String getWebsite() {
        return "https://github.com/pop-os/cosmic-term";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of().add("-e").addFile(configuration.single().getScriptFile());
    }
}
