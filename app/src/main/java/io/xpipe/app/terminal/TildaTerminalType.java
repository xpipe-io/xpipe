package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("tilda")
@Builder
@Jacksonized
public class TildaTerminalType extends ExternalTerminalType.SimplePathType {

    public TildaTerminalType() {
        super("tilda", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://github.com/lanoxx/tilda";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of().add("-c").addFile(configuration.single().getScriptFile());
    }
}
