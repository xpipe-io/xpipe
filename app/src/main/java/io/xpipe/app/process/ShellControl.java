package io.xpipe.app.process;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.StatefulDataStore;
import io.xpipe.app.util.FailableConsumer;
import io.xpipe.app.util.FailableFunction;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.LicensedFeature;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import lombok.NonNull;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

public interface ShellControl extends ProcessControl {

    void setLastActivity(Instant v);

    boolean isInactive(Duration max);

    void setExitTimeout(int timeout);

    void setUser(String user);

    boolean isExiting();

    boolean isInitializing();

    void setDumbOpen(ShellOpenFunction openFunction);

    void setTerminalOpen(ShellOpenFunction openFunction);

    void writeLine(String line) throws IOException;

    void writeLine(String line, boolean log) throws IOException;

    boolean isSubShellActive();

    void setSubShellActive(boolean active);

    default void waitForSubShellExit() {
        while (isSubShellActive()) {
            ThreadHelper.sleep(10);
        }
    }

    ShellView view();

    Optional<ShellControl> getParentControl();

    ShellTtyState getTtyState();

    void setNonInteractive();

    boolean isInteractive();

    ElevationHandler getElevationHandler();

    void setElevationHandler(ElevationHandler ref);

    void closeStdout() throws IOException;

    List<UUID> getExitUuids();

    void setWorkingDirectory(WorkingDirectoryFunction workingDirectory);

    Optional<DataStore> getSourceStore();

    Optional<UUID> getSourceStoreId();

    ShellControl withSourceStore(DataStore store);

    ParentSystemAccess getParentSystemAccess();

    void setParentSystemAccess(ParentSystemAccess access);

    ParentSystemAccess getLocalSystemAccess();

    boolean isLocal();

    default boolean canHaveSubshells() {
        return true;
    }

    String getOsName();

    ReentrantLock getLock();

    void requireLicensedFeature(LicensedFeature f);

    ShellDialect getOriginalShellDialect();

    void setOriginalShellDialect(ShellDialect dialect);

    ShellControl onInit(FailableConsumer<ShellControl, Exception> pc);

    default <T extends ShellStoreState> ShellControl withShellStateInit(StatefulDataStore<T> store) {
        return onInit(shellControl -> {
            var or = shellControl.getOriginalShellDialect();
            var oldState = store.getState();
            var newState = oldState.toBuilder()
                    .shellDialect(or.isMarkerDialect() ? oldState.getShellDialect() : or)
                    .ttyState(or.isMarkerDialect() ? oldState.getTtyState() : shellControl.getTtyState())
                    .running(true);
            if (shellControl.getOsType() != null) {
                newState.osType(shellControl.getOsType());
            }
            if (shellControl.getOsName() != null) {
                newState.osName(shellControl.getOsName());
            }
            store.setState(newState.build().asNeeded());
        });
    }

    default <T extends ShellStoreState> ShellControl withShellStateFail(StatefulDataStore<T> store) {
        return onStartupFail(t -> {
            // Ugly
            if (t.getClass().getSimpleName().equals("LicenseRequiredException")) {
                return;
            }

            var s = store.getState().toBuilder().running(false).build();
            store.setState(s.asNeeded());
        });
    }

    ShellControl onExit(Consumer<ShellControl> pc);

    ShellControl onKill(Runnable pc);

    ShellControl onStartupFail(Consumer<Throwable> t);

    ShellControl withExceptionConverter(ProcessExceptionConverter converter);

    ShellControl start() throws Exception;

    @Override
    LocalProcessInputStream getStdout();

    @Override
    LocalProcessOutputStream getStdin();

    @Override
    LocalProcessInputStream getStderr();

    void checkLicenseOrThrow();

    String prepareIntermediateTerminalOpen(
            TerminalInitFunction content, TerminalInitScriptConfig config, WorkingDirectoryFunction workingDirectory)
            throws Exception;

    FilePath getSystemTemporaryDirectory();

    FilePath getSubTemporaryDirectory();

    default CommandControl osascriptCommand(String script) {
        var delimiter = UUID.randomUUID().toString();
        return command(String.format("""
                                     osascript - "$@" << '%s'
                                     %s
                                     %s
                                     """, delimiter, script, delimiter));
    }

    default String executeSimpleStringCommand(String command) throws Exception {
        return command(command).readStdoutOrThrow();
    }

    default boolean executeSimpleBooleanCommand(String command) throws Exception {
        return command(command).discardAndCheckExit();
    }

    default void executeSimpleCommand(CommandBuilder command) throws Exception {
        command(command).discardOrThrow();
    }

    default void executeSimpleCommand(String command) throws Exception {
        command(command).discardOrThrow();
    }

    ShellControl withSecurityPolicy(ShellSecurityPolicy policy);

    ShellSecurityPolicy getEffectiveSecurityPolicy();

    String buildElevatedCommand(
            CommandConfiguration input, String prefix, UUID requestId, CountDown countDown, String user)
            throws Exception;

    void restart() throws Exception;

    OsType.Any getOsType();

    ShellControl elevated(ElevationFunction elevationFunction);

    ShellControl withInitSnippet(ShellTerminalInitCommand snippet, boolean append);

    Optional<ShellControl> getActiveReplacementBackgroundSession() throws Exception;

    default ShellControl subShell(@NonNull ShellDialect type) {
        var o = new ShellOpenFunction() {

            @Override
            public CommandBuilder prepareWithoutInitCommand() {
                return CommandBuilder.of().addAll(sc -> type.getLaunchCommand().loginCommand(sc.getOsType()));
            }

            @Override
            public CommandBuilder prepareWithInitCommand(@NonNull String command) {
                return CommandBuilder.ofString(command);
            }
        };
        var s = subShell();
        s.setDumbOpen(o);
        s.setTerminalOpen(o);
        s.setParentSystemAccess(ParentSystemAccess.identity());
        return s;
    }

    default ShellControl identicalDialectSubShell() {
        var o = new ShellOpenFunction() {

            @Override
            public CommandBuilder prepareWithoutInitCommand() {
                return CommandBuilder.of()
                        .addAll(sc -> sc.getShellDialect().getLaunchCommand().loginCommand(sc.getOsType()));
            }

            @Override
            public CommandBuilder prepareWithInitCommand(@NonNull String command) {
                return CommandBuilder.ofString(command);
            }
        };
        var sc = subShell();
        sc.setDumbOpen(o);
        sc.setTerminalOpen(o);
        sc.withSourceStore(getSourceStore().orElse(null));
        sc.setParentSystemAccess(ParentSystemAccess.identity());
        return sc;
    }

    default ShellControl elevateIfNeeded(ElevationFunction function) throws Exception {
        if (function.apply(this)) {
            return identicalDialectSubShell().elevated(ElevationFunction.elevated(function.getPrefix()));
        } else {
            return new StubShellControl(this);
        }
    }

    default void enforcePowershell(FailableConsumer<ShellControl, Exception> sc) throws Exception {
        if (ShellDialects.isPowershell(this)) {
            sc.accept(this);
        } else {
            try (var sub = subShell(ShellDialects.POWERSHELL).start()) {
                sc.accept(sub);
            }
        }
    }

    default <T> T enforceDialect(@NonNull ShellDialect type, FailableFunction<ShellControl, T, Exception> sc)
            throws Exception {
        if (type.equals(getShellDialect())) {
            return sc.apply(this);
        } else {
            try (var sub = subShell(type).start()) {
                return sc.apply(sub);
            }
        }
    }

    ShellControl subShell();

    default Optional<String> executeRobustBootstrapCommand(String command) throws Exception {
        return getShellDialect().executeRobustBootstrapOutputCommand(this, command);
    }

    default CommandControl command(String command) {
        return command(CommandBuilder.ofFunction(ignored -> command));
    }

    default CommandControl command(ShellScript command) {
        return command(CommandBuilder.of().add(command.getValue()));
    }

    default CommandControl command(Consumer<CommandBuilder> builder) {
        var b = CommandBuilder.of();
        builder.accept(b);
        return command(b);
    }

    CommandControl command(CommandBuilder builder);

    void exitAndWait() throws IOException;

    default void finalize(boolean force) {
        if (!getLock().tryLock()) {
            killExternal();
            return;
        }

        try {
            if (isSubShellActive()) {
                killExternal();
                return;
            }

            if (force) {
                kill();
                return;
            }

            try {
                exitAndWait();
                var parent = getParentControl();
                while (parent.isPresent()) {
                    parent.get().exitAndWait();
                    parent = parent.get().getParentControl();
                }
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().handle();
                kill();
            }
        } finally {
            getLock().unlock();
        }
    }

    SudoCache getSudoCache();
}
