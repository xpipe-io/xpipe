package io.xpipe.app.terminal;

import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

@JsonTypeName("foot")
@Builder
@Jacksonized
public class FootTerminalType implements ExternalTerminalType, ExternalApplicationType.LinuxApplication {

    @Override
    public TerminalOpenFormat getOpenFormat() {
        return TerminalOpenFormat.NEW_WINDOW;
    }

    @Override
    public String getWebsite() {
        return "https://codeberg.org/dnkl/foot";
    }

    @Override
    public boolean useColoredTitle() {
        return false;
    }

    @Override
    public boolean supportsEscapes() {
        return false;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        var toExecute = CommandBuilder.of()
                .add("--title")
                .addLiteral(configuration.getColoredTitle())
                .addFile(configuration.single().getScriptFile());
        launch(toExecute);
    }

    @Override
    public String getFlatpakId() {
        return "page.codeberg.dnkl.foot";
    }

    @Override
    public String getExecutable() {
        return "foot";
    }

    @Override
    public boolean detach() {
        return true;
    }
}
