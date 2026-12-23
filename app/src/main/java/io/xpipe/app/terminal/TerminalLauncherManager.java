package io.xpipe.app.terminal;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.beacon.BeaconServerException;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.process.*;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.FilePath;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class TerminalLauncherManager {

    private static final SequencedMap<UUID, TerminalLaunchRequest> entries = new LinkedHashMap<>();
    private static final Set<UUID> quickLaunchDisabledStores = ConcurrentHashMap.newKeySet();

    public static void init() {
        TerminalView.get().addListener(new TerminalView.Listener() {
            @Override
            public void onSessionClosed(TerminalView.ShellSession session) {
                synchronized (entries) {
                    var affectedEntry = entries.remove(session.getRequest());
                    if (affectedEntry == null) {
                        return;
                    }

                    affectedEntry.abort();
                }
            }
        });
    }

    public static void submitAsync(
            UUID request, ProcessControl processControl, TerminalInitScriptConfig config, FilePath directory) {
        // The terminal calls the CLI to query the launch
        if (AppBeaconServer.get() != null) {
            AppBeaconServer.get().refreshAuthFile();
        }

        synchronized (entries) {
            var req = entries.get(request);
            if (req == null) {
                req = new TerminalLaunchRequest(request, processControl, config, directory);
                entries.put(request, req);
            } else {
                req.setResult(null);
            }

            var allowQuickLaunch = getSourceStoreId(processControl)
                    .map(id -> !quickLaunchDisabledStores.contains(id))
                    .orElse(true);
            req.setupRequestAsync(allowQuickLaunch);
        }
    }

    private static Optional<UUID> getSourceStoreId(ProcessControl processControl) {
        return processControl instanceof ShellControl sc ? sc.getSourceStoreId() : Optional.empty();
    }

    public static Path sshLaunchExchange() throws BeaconClientException, BeaconServerException {
        TerminalLaunchRequest last;
        synchronized (entries) {
            var all = entries.values().stream().toList();
            last = !all.isEmpty() ? all.getLast() : null;
            if (last == null) {
                throw new BeaconClientException("Unknown launch request");
            }
        }
        return last.waitForCompletion();
    }

    @SuppressWarnings("unused")
    public static boolean isCompletedSuccessfully(UUID request) {
        synchronized (entries) {
            var req = entries.get(request);
            return req.getResult() instanceof TerminalLaunchResult.ResultSuccess;
        }
    }

    public static void registerPid(UUID request, long pid) throws BeaconClientException {
        TerminalLaunchRequest req;
        synchronized (entries) {
            req = entries.get(request);
        }
        if (req == null) {
            return;
        }
        var byPid = ProcessHandle.of(pid);
        if (byPid.isEmpty()) {
            throw new BeaconClientException("Unable to find terminal child process " + pid);
        }
        var shell = byPid.get()
                .parent()
                .orElseThrow(() -> new BeaconClientException("Unable to find parent shell process of " + pid));
        if (req.getShellPid() != -1 && shell.pid() != req.getShellPid()) {
            throw new BeaconClientException("Wrong launch context");
        }
        req.setShellPid(shell.pid());
    }

    public static void verifyPid(UUID request, long pid) throws BeaconClientException {
        TerminalLaunchRequest req;
        synchronized (entries) {
            req = entries.get(request);
        }

        if (req != null && req.getShellPid() != -1 && req.getShellPid() != 0) {
            ProcessHandle current = ProcessHandle.of(pid).orElseThrow(() -> new BeaconClientException("Unknown process " + pid));
            while ((current = current.parent().orElse(null)) != null) {
                if (current.pid() == req.getShellPid()) {
                    return;
                }
            }
        }
        throw new BeaconClientException("Wrong launch context");
    }

    public static void exitExchange(UUID request, int exitCode) {
        TerminalLaunchRequest req;
        synchronized (entries) {
            req = entries.get(request);
        }
        if (req == null) {
            return;
        }

        var storeId = getSourceStoreId(req.getProcessControl());
        if (exitCode == 0) {
            storeId.ifPresent(quickLaunchDisabledStores::remove);
        } else {
            // A quick launch only connects within the terminal, where we can't handle any connection errors
            storeId.ifPresent(quickLaunchDisabledStores::add);
        }
    }

    public static void waitExchange(UUID request) throws BeaconServerException {
        TerminalLaunchRequest req;
        synchronized (entries) {
            req = entries.get(request);
        }
        if (req == null) {
            return;
        }

        if (req.isSetupCompleted()) {
            submitAsync(req.getRequest(), req.getProcessControl(), req.getConfig(), req.getWorkingDirectory());
        }
        try {
            req.waitForCompletion();
            getSourceStoreId(req.getProcessControl()).ifPresent(quickLaunchDisabledStores::remove);
        } finally {
            req.setSetupCompleted(true);
        }
    }

    public static Path launchExchange(UUID request, Long pid) throws BeaconClientException, BeaconServerException {
        synchronized (entries) {
            var e = entries.values().stream()
                    .filter(entry -> entry.getRequest().equals(request))
                    .findFirst()
                    .orElse(null);
            if (e == null) {
                // It seems like that some terminals might enter a restart loop to try to start an older process again
                // This would spam XPipe continuously with launch requests if we returned an error here
                // Therefore, we just return a new local shell session
                TrackEvent.withTrace("Unknown launch request")
                        .tag("request", request.toString())
                        .handle();
                try (var sc = LocalShell.getShell().start()) {
                    var defaultShell = sc.getShellDialect();
                    var shellExec = defaultShell.getExecutableName();
                    var script = ScriptHelper.createExecScript(
                            sc,
                            sc.getShellDialect()
                                            .getEchoCommand(
                                                    "Unknown "
                                                            + AppNames.ofCurrent()
                                                                    .getName() + " launch request",
                                                    false)
                                    + "\n" + shellExec);
                    return Path.of(script.toString());
                } catch (Exception ex) {
                    throw new BeaconServerException(ex);
                }
            }

            if (pid != null) {
                TerminalLauncherManager.verifyPid(request, pid);
            }

            if (!(e.getResult() instanceof TerminalLaunchResult.ResultSuccess)) {
                throw new BeaconClientException("Invalid launch request state " + request);
            }

            return ((TerminalLaunchResult.ResultSuccess) e.getResult()).getTargetScript();
        }
    }

    public static List<String> externalExchange(DataStoreEntryRef<ShellStore> ref, List<String> arguments)
            throws BeaconClientException, BeaconServerException {
        var request = UUID.randomUUID();
        ShellControl session;
        try {
            session = ref.getStore().standaloneControl();
        } catch (Exception e) {
            throw new BeaconServerException(e);
        }

        // These prepend scripts, not append
        TerminalPromptManager.configurePromptScript(session);
        ProcModuleProvider.get().withDefaultScripts(session);

        ProcessControl control;
        if (arguments.size() > 0) {
            control = session.command(CommandBuilder.of().addAll(arguments));
        } else {
            control = session;
        }

        var config = new TerminalInitScriptConfig(ref.get().getName(), false, TerminalInitFunction.none(), true);
        submitAsync(request, control, config, null);
        waitExchange(request);
        var script = launchExchange(request, null);
        try (var sc = LocalShell.getShell().start()) {
            var runCommand = ProcModuleProvider.get()
                    .getEffectiveLocalDialect()
                    .getOpenScriptCommand(script.toString())
                    .buildBaseParts(sc);
            var cleaned = runCommand.stream()
                    .map(s -> {
                        if (s.startsWith("\"") && s.endsWith("\"")) {
                            s = s.substring(1, s.length() - 1);
                        } else if (s.startsWith("'") && s.endsWith("'")) {
                            s = s.substring(1, s.length() - 1);
                        }
                        return s;
                    })
                    .toList();
            return cleaned;
        } catch (Exception e) {
            throw new BeaconServerException(e);
        }
    }
}
