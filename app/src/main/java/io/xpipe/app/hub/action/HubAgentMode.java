package io.xpipe.app.hub.action;

import io.xpipe.app.agent.AgentLaunchConfig;
import io.xpipe.app.agent.AgentLauncher;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.CommandControl;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.store.RawShellSessionStore;
import io.xpipe.app.terminal.TerminalLaunch;
import io.xpipe.app.util.FailableConsumer;
import io.xpipe.app.util.FailableFunction;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.FilePath;

import javafx.beans.value.ObservableValue;

import java.util.List;

public class HubAgentMode {

    public static boolean isActive() {
        return StoreViewState.get() != null && StoreViewState.get().getAgentMode().get();
    }

    public static boolean launchesAgent(DataStoreEntryRef<?> ref) {
        if (!isActive() || AppPrefs.get().agent().getValue() == null) {
            return false;
        }

        return supportsAgent(ref) && !AgentLauncher.isInteractionDisabled(ref.get());
    }

    // Systems that can't run commands, e.g. serial consoles, are used through an interactive session to their command line
    public static boolean supportsAgent(DataStoreEntryRef<?> ref) {
        return ref.getStore() instanceof ShellStore
                || (ref.getStore() instanceof RawShellSessionStore r && r.requiresRawShellSession());
    }

    public static ObservableValue<String> name(
            DataStoreEntryRef<?> ref, ObservableValue<String> normal, String agentKey) {
        if (AgentLauncher.isInteractionDisabled(ref.get())) {
            return normal;
        }

        return StoreViewState.get()
                .getAgentMode()
                .flatMap(agentMode -> agentMode ? AppI18n.observable(agentKey) : normal);
    }

    public static void launch(List<? extends DataStoreEntryRef<?>> refs) throws Exception {
        var config = AgentLaunchConfig.builder().checkConnection(true).showTutorial(true);
        for (var ref : refs) {
            config.entry(ref.get());
        }
        AgentLauncher.launch(config.build());
    }

    // The agent operates on the host that the logs command runs on
    public static void launchLogs(DataStoreEntryRef<?> host, String subject, CommandControl command)
            throws Exception {
        var sc = command.getParent();
        var commandLine = command.getTerminalCommand().buildFull(sc);
        if (command.getElevationFunction().apply(sc)) {
            commandLine = "sudo " + commandLine;
        }

        AgentLauncher.launch(AgentLaunchConfig.builder()
                .entry(host.get())
                .showTutorial(true)
                .initialPrompt("Follow the logs of " + subject
                        + " by running the command below with the run_async_command tool. "
                        + "Read its output with the get_async_command_status tool. As the command never finishes by itself, "
                        + "only wait a few seconds for the initial output. "
                        + "Keep the command running, so that you can check its output again for new log entries "
                        + "whenever the user asks about them. "
                        + "Only stop it if the user doesn't need the logs anymore. "
                        + "The command to follow the logs is:\n\n" + commandLine)
                .build());
    }

    // The agent works with the console through an interactive session, which runs in its own session to the host
    public static void launchConsole(
            DataStoreEntryRef<?> ref,
            DataStoreEntryRef<? extends ShellStore> host,
            String subject,
            FailableFunction<ShellControl, CommandControl, Exception> command)
            throws Exception {
        var raw = RawShellSessionStore.Instance.inPseudoTerminal(
                host.getStore().standaloneControl(), () -> host.getStore().getOrStartSession(), command);
        AgentLauncher.launch(AgentLaunchConfig.builder()
                .entry(ref.get())
                .rawShellSession(ref.get().getUuid(), raw)
                .showTutorial(true)
                .initialPrompt("The already opened interactive session of this system is connected to the console of "
                        + subject + ". Check that it works by reading its output with the get_async_command_status tool. "
                        + "If it doesn't show anything yet, send a line break to get a prompt. "
                        + "If the console requires a login, get the credentials with the get_credentials tool. "
                        + "Then wait for further instructions.")
                .build());
    }

    public static void launchInDirectory(
            DataStoreEntryRef<?> ref, FilePath directory, FailableConsumer<TerminalLaunch, Exception> launcher)
            throws Exception {
        AgentLauncher.launch(
                AgentLaunchConfig.builder()
                        .entry(ref.get())
                        .directory(directory)
                        .checkConnection(true)
                        .showTutorial(true)
                        .build(),
                launcher);
    }

}
