package io.xpipe.app.terminal;

import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.ExternalApplicationType;
import io.xpipe.app.util.ControllableWindowProcess;
import io.xpipe.app.util.ControllableWindowsProcess;
import io.xpipe.app.util.NativeWinWindowControl;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import lombok.Getter;
import lombok.Value;

import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

public class TerminalView {

    private static TerminalView INSTANCE;
    private final List<ShellSession> sessions = new ArrayList<>();
    private final List<TerminalSession> terminalInstances = new ArrayList<>();
    private final List<Listener> listeners = new ArrayList<>();
    private final Map<UUID, UUID> substitutions = new HashMap<>();

    public synchronized void addSubstitution(UUID request, UUID target) {
        substitutions.put(request, target);
    }

    public static void focus(TerminalSession term) {
        if (term instanceof TerminalView.ControllableTerminalSession c) {
            c.getControllable().show();
            c.getControllable().focus();
        } else {
            if (OsType.ofLocal() == OsType.MACOS) {
                // Just focus the app, this is correct most of the time
                var terminalType = AppPrefs.get().terminalType().getValue();
                if (terminalType instanceof ExternalApplicationType.MacApplication m) {
                    m.focus();
                }
            }
        }
    }

    public static void init() {
        var instance = new TerminalView();
        ThreadHelper.createPlatformThread("terminal-view", true, () -> {
                    while (true) {
                        instance.tick();
                        ThreadHelper.sleep(500);
                    }
                })
                .start();
        INSTANCE = instance;
    }

    public static TerminalView get() {
        return INSTANCE;
    }

    public synchronized List<ShellSession> getSessions() {
        return new ArrayList<>(sessions);
    }

    public synchronized List<TerminalSession> getTerminalInstances() {
        return new ArrayList<>(terminalInstances);
    }

    public synchronized void addListener(Listener listener) {
        this.listeners.add(listener);
    }

    public synchronized void removeListener(Listener listener) {
        this.listeners.remove(listener);
    }

    public synchronized void open(UUID request, long pid) {
        var substitution = substitutions.get(request);
        if (substitution != null) {
            var substitutedSession = sessions.stream()
                    .filter(shellSession -> {
                        return shellSession.getRequest().equals(substitution);
                    })
                    .findFirst();
            if (substitutedSession.isEmpty()) {
                return;
            }

            TrackEvent.withTrace("Substituted shell session opened")
                    .tag("request", request.toString())
                    .handle();
            var session = new ShellSession(
                    request,
                    substitutedSession.get().getShell(),
                    substitutedSession.get().getTerminal());
            sessions.add(session);
            forListeners(listener -> listener.onSessionOpened(session));
            return;
        }

        var processHandle = ProcessHandle.of(pid);
        if (processHandle.isEmpty() || !processHandle.get().isAlive()) {
            return;
        }

        var shell = processHandle.get().parent();
        TrackEvent.withTrace("Shell session opened")
                .tag("pid", shell.map(p -> p.pid()).orElse(-1L))
                .handle();
        if (shell.isEmpty()) {
            return;
        }

        var terminal = getTerminalProcess(shell.get());
        TrackEvent.withTrace("Terminal session opened")
                .tag("pid", terminal.map(p -> p.pid()).orElse(-1L))
                .tag("exec", terminal.flatMap(p -> p.info().command()).orElse("?"))
                .handle();
        if (terminal.isEmpty()) {
            return;
        }

        var tv = createTerminalSession(terminal.get(), shell.get());
        if (tv.isEmpty()) {
            return;
        }

        if (!terminalInstances.contains(tv.get())) {
            terminalInstances.add(tv.get());
            forListeners(listener -> listener.onTerminalOpened(tv.get()));
        }

        var session = new ShellSession(request, shell.get(), tv.get());
        sessions.add(session);
        forListeners(listener -> listener.onSessionOpened(session));

        TrackEvent.withTrace("Shell session opened in terminal instance")
                .tag("terminalPid", terminal.get().pid())
                .handle();
    }

    private void forListeners(Consumer<Listener> consumer) {
        var copy = new ArrayList<>(listeners);
        copy.forEach(consumer);
    }

    private Optional<TerminalSession> createTerminalSession(ProcessHandle terminalProcess, ProcessHandle shell) {
        var type = AppPrefs.get().terminalType().getValue();
        return switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> Optional.of(new TerminalSession(terminalProcess, type));
            case OsType.MacOs ignored -> Optional.of(new TerminalSession(terminalProcess, type));
            case OsType.Windows ignored -> {
                var controls = NativeWinWindowControl.byPid(terminalProcess.pid());
                if (controls.isEmpty()) {
                    // Some terminals might delay the window show
                    ThreadHelper.sleep(1000);
                    controls = NativeWinWindowControl.byPid(terminalProcess.pid());
                    if (controls.isEmpty()) {
                        yield Optional.empty();
                    }
                }

                yield Optional.of(new ControllableTerminalSession(
                        terminalProcess,
                        type,
                        new ControllableWindowsProcess(terminalProcess, controls.getFirst()),
                        shell.info().startInstant().orElseGet(Instant::now)));
            }
        };
    }

    private Optional<ProcessHandle> getTerminalProcess(ProcessHandle shell) {
        var t = AppPrefs.get().terminalType().getValue();
        if (!(t instanceof TrackableTerminalType trackableTerminalType)) {
            return Optional.empty();
        }

        var off = trackableTerminalType.getProcessHierarchyOffset();
        var current = Optional.of(shell);
        for (int i = 0; i < 1 + off; i++) {
            current = current.flatMap(processHandle -> processHandle.parent());
        }
        return current;
    }

    public synchronized Optional<ShellSession> findSession(long pid) {
        var proc = ProcessHandle.of(pid);
        while (true) {
            if (proc.isEmpty()) {
                return Optional.empty();
            }

            var finalProc = proc;
            var found = TerminalView.get().getSessions().stream()
                    .filter(session -> session.getShell().equals(finalProc.get()))
                    .findFirst();
            if (found.isPresent()) {
                return found;
            }

            proc = proc.get().parent();
        }
    }

    public synchronized void tick() {
        for (ShellSession session : new ArrayList<>(sessions)) {
            var alive = session.shell.isAlive() && session.getTerminal().isRunning();
            if (!alive) {
                sessions.remove(session);
                substitutions.remove(session.getRequest());
                forListeners(listener -> listener.onSessionClosed(session));
            }
        }

        for (TerminalSession terminalInstance : new ArrayList<>(terminalInstances)) {
            var alive = terminalInstance.isRunning()
                    && sessions.stream()
                            .anyMatch(shellSession -> shellSession.getTerminal().equals(terminalInstance));
            if (!alive) {
                terminalInstances.remove(terminalInstance);
                TrackEvent.withTrace("Terminal session is dead")
                        .tag("pid", terminalInstance.getTerminalProcess().pid())
                        .handle();
                forListeners(listener -> listener.onTerminalClosed(terminalInstance));
            }
        }
    }

    public interface Listener {

        default void onSessionOpened(ShellSession session) {}

        default void onSessionClosed(ShellSession session) {}

        default void onTerminalOpened(TerminalSession instance) {}

        default void onTerminalClosed(TerminalSession instance) {}
    }

    @Value
    public static class ShellSession {
        UUID request;
        ProcessHandle shell;
        TerminalSession terminal;
    }

    @Getter
    public static class TerminalSession {

        protected final ProcessHandle terminalProcess;
        protected final ExternalTerminalType terminalType;

        protected TerminalSession(ProcessHandle terminalProcess, ExternalTerminalType terminalType) {
            this.terminalProcess = terminalProcess;
            this.terminalType = terminalType;
        }

        public boolean isRunning() {
            return terminalProcess.isAlive();
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof TerminalSession that)) {
                return false;
            }
            return Objects.equals(terminalProcess.pid(), that.terminalProcess.pid());
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(terminalProcess.pid());
        }
    }

    @Getter
    public static class ControllableTerminalSession extends TerminalSession {

        private final ControllableWindowProcess controllable;
        private final Instant shellStart;

        protected ControllableTerminalSession(
                ProcessHandle terminalProcess,
                ExternalTerminalType terminalType,
                ControllableWindowProcess controllable,
                Instant shellStart) {
            super(terminalProcess, terminalType);
            this.controllable = controllable;
            this.shellStart = shellStart;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof ControllableTerminalSession that)) {
                return false;
            }
            return Objects.equals(terminalProcess.pid(), that.terminalProcess.pid())
                    && Objects.equals(controllable.getRawHandle(), that.controllable.getRawHandle());
        }

        @Override
        public int hashCode() {
            return Objects.hash(terminalProcess.pid(), controllable.getRawHandle());
        }

        @Override
        public boolean isRunning() {
            return super.isRunning() && !controllable.isDestroyed();
        }

        public boolean manageBorders() {
            return terminalType != null
                    && terminalType instanceof TrackableTerminalType t
                    && t.getDockMode() == TerminalDockMode.BORDERLESS;
        }
    }
}
