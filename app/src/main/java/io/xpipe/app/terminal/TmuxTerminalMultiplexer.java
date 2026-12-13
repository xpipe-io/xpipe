package io.xpipe.app.terminal;

import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.ExecutableLookup;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellScript;
import io.xpipe.app.util.OsType;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.extern.jackson.Jacksonized;

import java.util.ArrayList;
import java.util.List;

@Builder
@Jacksonized
@JsonTypeName("tmux")
public class TmuxTerminalMultiplexer implements TerminalMultiplexer {

    @Override
    public boolean requiresUnixEnvironment() {
        return true;
    }

    @Override
    public boolean isSupported() throws Exception {
        if (OsType.ofLocal() == OsType.WINDOWS) {
            var p = TerminalProxyManager.getProxy();
            return p.isPresent() && p.get().view().findProgram("tmux").isPresent();
        } else {
            return LocalShell.getShell().view().findProgram("tmux").isPresent();
        }
    }

    @Override
    public List<WebtopApp> getRequiredWebtopApps() {
        return List.of(WebtopApp.TMUX);
    }

    @Override
    public boolean supportsSplitView() {
        return true;
    }

    @Override
    public String getDocsLink() {
        return "https://github.com/tmux/tmux/wiki/Getting-Started";
    }

    @Override
    public boolean shouldSelect() throws Exception {
        return LocalShell.getShell().view().findProgram("tmux").isPresent();
    }

    @Override
    public void checkSupported(ShellControl sc) throws Exception {
        ExecutableLookup.isInPathOrThrow(sc, "tmux");
    }

    @Override
    public ShellScript launchForExistingSession(ShellControl control, TerminalLaunchConfiguration config) {
        // These commands run in the background shell, so new panes would otherwise use its working directory
        var cwd = TerminalMultiplexer.getPaneDirectory(control)
                .map(dir -> " -c " + control.getShellDialect().literalArgument(dir))
                .orElse("");
        var l = new ArrayList<String>();
        var firstCommand =
                config.getPanes().getFirst().getDialectLaunchCommand().buildSimple();
        l.add("tmux new-window -t '=xpipe:'" + cwd + " -n " + control.getShellDialect().literalArgument(config.getColoredTitle()) + " "
                + control.getShellDialect().literalArgument(firstCommand));

        if (config.getPanes().size() > 1) {
            for (int i = 1; i < config.getPanes().size(); i++) {
                var iCommand =
                        config.getPanes().get(i).getDialectLaunchCommand().buildSimple();
                l.add("tmux split-window -t '=xpipe:'" + cwd + " " + control.getShellDialect().literalArgument(iCommand));
            }

            var splitStrategy = AppPrefs.get().terminalSplitStrategy().getValue();
            var layoutName = splitStrategy == TerminalSplitStrategy.HORIZONTAL
                    ? "even-horizontal"
                    : splitStrategy == TerminalSplitStrategy.VERTICAL ? "even-vertical" : "tiled";
            l.add("tmux select-layout -t '=xpipe:' " + layoutName);
        }

        return ShellScript.lines(l);
    }

    @Override
    public ShellScript launchNewSession(ShellControl control, TerminalLaunchConfiguration config) {
        var l = new ArrayList<String>();
        var firstCommand =
                config.getPanes().getFirst().getDialectLaunchCommand().buildSimple();
        l.addAll(List.of(
                "tmux kill-session -t '=xpipe' >/dev/null 2>&1",
                "tmux new-session -d -s xpipe",
                "tmux rename-window -t '=xpipe:' " + control.getShellDialect().literalArgument(config.getColoredTitle()),
                "tmux send-keys -t '=xpipe:' "
                        + control.getShellDialect().literalArgument(" clear; " + firstCommand + "; exit") + " Enter"));

        if (config.getPanes().size() > 1) {
            for (int i = 1; i < config.getPanes().size(); i++) {
                var iCommand =
                        config.getPanes().get(i).getDialectLaunchCommand().buildSimple();
                l.add("tmux split-window -t '=xpipe:' " + control.getShellDialect().literalArgument(iCommand));
            }

            var splitStrategy = AppPrefs.get().terminalSplitStrategy().getValue();
            var layoutName = splitStrategy == TerminalSplitStrategy.HORIZONTAL
                    ? "even-horizontal"
                    : splitStrategy == TerminalSplitStrategy.VERTICAL ? "even-vertical" : "tiled";
            l.add("tmux select-layout -t '=xpipe:' " + layoutName);
        }

        l.add("tmux attach -d -t '=xpipe'");

        return ShellScript.lines(l);
    }
}
