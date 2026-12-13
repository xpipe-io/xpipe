package io.xpipe.app.terminal;

import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("guake")
@Builder
@Jacksonized
public class GuakeTerminalType extends ExternalTerminalType.SimplePathType {

    public GuakeTerminalType() {
        super("guake", true);
    }

    @Override
    public int getProcessHierarchyOffset() {
        return 1;
    }

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.TABBED;
    }

    @Override
    public String getWebsite() {
        return "https://github.com/Guake/guake";
    }

    @Override
    public boolean useColoredTitle() {
        return true;
    }

    @Override
    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        return CommandBuilder.of()
                .add("-n", "~")
                .add("-r")
                .addLiteral(configuration.getColoredTitle())
                .add("-e")
                .addFile(configuration.single().getScriptFile());
    }
}
