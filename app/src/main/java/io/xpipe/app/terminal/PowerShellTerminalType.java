package io.xpipe.app.terminal;

import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellDialects;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

@JsonTypeName("powershell")
@Builder
@Jacksonized
public class PowerShellTerminalType implements ExternalApplicationType.PathApplication, TrackableTerminalType {

    @Override
    public TerminalDockMode getDockMode() {
        return TerminalDockMode.WITH_BORDER;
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
    public boolean supportsEscapes() {
        return false;
    }

    @Override
    public void launch(TerminalLaunchConfiguration configuration) throws Exception {
        launch(toCommand(configuration));
    }

    @Override
    public int getProcessHierarchyOffset() {
        var powershell = ShellDialects.isPowershell(LocalShell.getDialect());
        return powershell ? -1 : 0;
    }

    protected CommandBuilder toCommand(TerminalLaunchConfiguration configuration) {
        var pane = configuration.single();
        if (pane.getScriptDialect() == ShellDialects.POWERSHELL) {
            return CommandBuilder.of()
                    .add("-ExecutionPolicy", "Bypass")
                    .add("-File")
                    .addQuoted(pane.getScriptFile().toString());
        }

        return CommandBuilder.of()
                .add("-ExecutionPolicy", "Bypass")
                .add("-EncodedCommand")
                .add(sc -> {
                    var base64 = Base64.getEncoder()
                            .encodeToString(
                                    pane.getDialectLaunchCommand().buildBase(sc).getBytes(StandardCharsets.UTF_16LE));
                    return "\"" + base64 + "\"";
                });
    }

    @Override
    public String getExecutable() {
        return "powershell.exe";
    }

    @Override
    public boolean detach() {
        return true;
    }
}
