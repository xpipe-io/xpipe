package io.xpipe.app.process;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;

@Value
@Builder(toBuilder = true)
@AllArgsConstructor
public class TerminalInitScriptConfig {

    String displayName;
    boolean clearScreen;
    TerminalInitFunction terminalSpecificCommands;
    boolean allowQuickLaunch;

    public static TerminalInitScriptConfig ofName(String name) {
        return new TerminalInitScriptConfig(name, true, TerminalInitFunction.none(), true);
    }
}
