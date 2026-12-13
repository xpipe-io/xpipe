package io.xpipe.app.process;

import io.xpipe.app.store.DataStore;
import io.xpipe.app.util.FailableConsumer;

import java.util.function.Consumer;

public class StubShellControl extends WrapperShellControl {

    public StubShellControl(ShellControl parent) {
        super(parent);
    }

    @Override
    public ShellControl onInit(FailableConsumer<ShellControl, Exception> pc) {
        super.onInit(pc);
        return this;
    }

    @Override
    public ShellControl onExit(Consumer<ShellControl> pc) {
        super.onExit(pc);
        return this;
    }

    @Override
    public ShellControl onKill(Runnable pc) {
        super.onKill(pc);
        return this;
    }

    @Override
    public ShellControl onStartupFail(Consumer<Throwable> t) {
        super.onStartupFail(t);
        return this;
    }

    @Override
    public ShellControl withSourceStore(DataStore store) {
        super.withSourceStore(store);
        return this;
    }

    @Override
    public ShellControl withExceptionConverter(ProcessExceptionConverter converter) {
        super.withExceptionConverter(converter);
        return this;
    }

    @Override
    public ShellControl withSecurityPolicy(ShellSecurityPolicy policy) {
        super.withSecurityPolicy(policy);
        return this;
    }

    @Override
    public ShellControl elevated(ElevationFunction elevationFunction) {
        super.elevated(elevationFunction);
        return this;
    }

    @Override
    public ShellControl withInitSnippet(ShellTerminalInitCommand snippet, boolean append) {
        super.withInitSnippet(snippet, append);
        return this;
    }

    @Override
    public void close() {}

    @Override
    public ShellControl start() throws Exception {
        super.start();
        return this;
    }

    @Override
    public boolean canHaveSubshells() {
        return parent.canHaveSubshells();
    }
}
