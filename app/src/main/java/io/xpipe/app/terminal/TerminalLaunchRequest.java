package io.xpipe.app.terminal;

import io.xpipe.app.beacon.BeaconServerException;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.ProcessControl;
import io.xpipe.app.process.ScriptHelper;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.TerminalInitScriptConfig;
import io.xpipe.app.process.WorkingDirectoryFunction;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.ThreadHelper;

import lombok.Setter;
import lombok.Value;
import lombok.experimental.NonFinal;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

@Value
public class TerminalLaunchRequest {

    UUID request;
    ProcessControl processControl;
    TerminalInitScriptConfig config;
    FilePath workingDirectory;

    @Setter
    @NonFinal
    long shellPid;

    @Setter
    @NonFinal
    TerminalLaunchResult result;

    @Setter
    @NonFinal
    boolean setupCompleted;

    @NonFinal
    CountDownLatch latch;

    public TerminalLaunchRequest(
            UUID request, ProcessControl processControl, TerminalInitScriptConfig config, FilePath workingDirectory) {
        this.request = request;
        this.processControl = processControl;
        this.config = config;
        this.workingDirectory = workingDirectory;
        this.shellPid = -1;
    }

    public Path waitForCompletion() throws BeaconServerException {
        while (true) {
            if (latch.getCount() > 0) {
                ThreadHelper.sleep(10);
                continue;
            }

            if (getResult() == null) {
                throw ErrorEventFactory.expected(new BeaconServerException("Launch request aborted"));
            }

            var r = getResult();
            if (r instanceof TerminalLaunchResult.ResultFailure failure) {
                var t = failure.getThrowable();
                throw new BeaconServerException(t);
            }

            return ((TerminalLaunchResult.ResultSuccess) r).getTargetScript();
        }
    }

    public void setupRequestAsync(boolean allowQuickLaunch) {
        if (latch == null || latch.getCount() == 0) {
            latch = new CountDownLatch(1);
        }
        // A restart or reconnect should keep the output of the previous session visible
        var clearScreen = config.isClearScreen() && !setupCompleted;
        ThreadHelper.runAsync(() -> {
            setupRequest(allowQuickLaunch, clearScreen);
            latch.countDown();
        });
    }

    public void abort() {
        latch.countDown();
    }

    private void setupRequest(boolean allowQuickLaunch, boolean clearScreen) {
        var wd = new WorkingDirectoryFunction() {

            @Override
            public boolean isFixed() {
                return true;
            }

            @Override
            public boolean isSpecified() {
                return workingDirectory != null;
            }

            @Override
            public FilePath apply(ShellControl shellControl) {
                if (workingDirectory == null) {
                    return null;
                }

                return workingDirectory;
            }
        };

        var usedConfig = config.toBuilder()
                .allowQuickLaunch(allowQuickLaunch && config.isAllowQuickLaunch())
                .clearScreen(clearScreen)
                .build();
        try {
            var openCommand = processControl.prepareTerminalOpen(usedConfig, wd);
            var file = ScriptHelper.createLocalExecScript(openCommand);
            setResult(new TerminalLaunchResult.ResultSuccess(file.asLocalPath()));
        } catch (Exception e) {
            setResult(new TerminalLaunchResult.ResultFailure(e));
        }
    }
}
