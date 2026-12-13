package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("terminology")
@Builder
@Jacksonized
public class TerminologyTerminalType extends ExternalTerminalType.SimplePathType {

    public TerminologyTerminalType() {
        super("terminology", true);
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW_OR_TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://github.com/borisfaure/terminology";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .addIf(!configuration.isPreferTabs(), "-s")
                .add("-T")
                .addLiteral(configuration.getColoredTitle())
                .add("-2")
                .add("-e")
                .addFile(configuration.single().getScriptFile());
    }
}
