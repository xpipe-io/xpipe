package io.xpipe.app.util;

import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.core.AppInstallation;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.*;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.Advapi32;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;
import lombok.Getter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@Getter
public class ElevatedExec {

    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(20);
    private static final List<ElevatedExec> execs = new ArrayList<>();
    private static volatile boolean daemonRunning = false;

    @Getter
    private static volatile String secret;

    private static synchronized String startElevatedDaemonIfNeeded() throws Exception {
        if (daemonRunning) {
            return secret;
        }

        // This would show an UAC prompt while exiting
        if (AppOperationMode.isInShutdown()) {
            throw ErrorEventFactory.expected(
                    new IllegalStateException("Elevated operations can't be started while XPipe is shutting down"));
        }

        var bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        secret = HexFormat.of().formatHex(bytes);

        var cmd = AppInstallation.ofCurrent().getDaemonExecutablePath();
        ProcModuleProvider.get().runElevatedCommand(CommandBuilder.of().addFile(cmd)
                .addLiteral("-D" + AppNames.propertyName("dataDir") + "=" + AppProperties.get().getDataDir())
                .addLiteral("-D" + AppNames.propertyName("elevatedExecMode") + "=true")
                .addLiteral("-D" + AppNames.propertyName("beaconPort") + "=" + AppBeaconServer.get().getPort())
                .addLiteral("-D" + AppNames.propertyName("elevatedExecSecret") + "=" + secret)
                .addLiteral("-D" + AppNames.propertyName("elevatedExecParentPid") + "=" + ProcessHandle.current().pid())
                .sensitive());
        daemonRunning = true;
        return secret;
    }

    private static synchronized void markDaemonGone(String daemonSecret) {
        // Another thread might have already started a new daemon in the meantime
        if (daemonSecret.equals(secret)) {
            daemonRunning = false;
        }
    }

    public static boolean matchesSecret(String s) {
        var current = secret;
        return current != null
                && s != null
                && MessageDigest.isEqual(current.getBytes(StandardCharsets.UTF_8), s.getBytes(StandardCharsets.UTF_8));
    }

    public static ElevatedExec runElevated(ElevatedOperation operation) throws Exception {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            throw new UnsupportedOperationException("Elevated operations are only supported on Windows");
        }

        operation.validate();
        if (!canElevateInSameAccount()) {
            throw ErrorEventFactory.expected(new IllegalStateException(
                    "This action requires administrator privileges. Please run XPipe with an administrator account"));
        }
        var daemonSecret = startElevatedDaemonIfNeeded();

        var exec = scheduleElevated(operation);
        try {
            if (exec.getLatch().await(60, TimeUnit.SECONDS)) {
                return exec;
            }

            // If the daemon never picked it up, it is gone and has to be restarted next time
            if (exec.isScheduled()) {
                markDaemonGone(daemonSecret);
            }
            throw ErrorEventFactory.expected(new IllegalStateException("Elevated command did not complete in time"));
        } finally {
            synchronized (execs) {
                execs.remove(exec);
            }
        }
    }

    private static boolean canElevateInSameAccount() {
        var token = new WinNT.HANDLEByReference();
        if (!Advapi32.INSTANCE.OpenProcessToken(Kernel32.INSTANCE.GetCurrentProcess(), WinNT.TOKEN_QUERY, token)) {
            return false;
        }

        try {
            var type = new TokenElevationType();
            if (!Advapi32.INSTANCE.GetTokenInformation(
                    token.getValue(),
                    WinNT.TOKEN_INFORMATION_CLASS.TokenElevationType,
                    type,
                    type.size(),
                    new IntByReference())) {
                return false;
            }

            // Limited and full tokens only exist for administrators with UAC
            var tokenElevationTypeDefault = 1;
            if (type.value != tokenElevationTypeDefault) {
                return true;
            }

            // Otherwise, UAC would ask for the credentials of another account unless we are elevated already
            var elevation = new WinNT.TOKEN_ELEVATION();
            if (!Advapi32.INSTANCE.GetTokenInformation(
                    token.getValue(),
                    WinNT.TOKEN_INFORMATION_CLASS.TokenElevation,
                    elevation,
                    elevation.size(),
                    new IntByReference())) {
                return false;
            }
            return elevation.TokenIsElevated != 0;
        } finally {
            Kernel32.INSTANCE.CloseHandle(token.getValue());
        }
    }

    private static ElevatedExec scheduleElevated(ElevatedOperation operation) {
        var json = JacksonMapper.getDefault().writerFor(ElevatedOperation.class).writeValueAsString(operation);
        var id = UUID.randomUUID();
        var exec = new ElevatedExec(id, json, operation.isOutputSensitive());
        synchronized (execs) {
            execs.add(exec);
        }
        return exec;
    }

    public static void completeElevatedExec(UUID id, String stdout, String stderr, long exitCode) {
        var e = getElevatedExec(id);
        if (e.isEmpty()) {
            return;
        }

        e.get().stdout = stdout;
        e.get().stderr = stderr;
        e.get().exitCode = exitCode;
        e.get().latch.countDown();
    }

    public static Optional<ElevatedExec> getNextElevatedExec() {
        // Return regularly so that the daemon can check whether its parent is still alive
        var deadline = Instant.now().plus(POLL_TIMEOUT);
        // Sessions are also stopped with elevated operations in shutdown, so always check at least once
        do {
            Optional<ElevatedExec> e;
            synchronized (execs) {
                e = execs.stream().filter(x -> x.isScheduled()).findFirst();
                e.ifPresent(x -> x.getLatch().countDown());
            }
            if (e.isPresent()) {
                return e;
            } else {
                ThreadHelper.sleep(100);
            }
        } while (!AppOperationMode.isInShutdown() && Instant.now().isBefore(deadline));
        return Optional.empty();
    }

    public static Optional<ElevatedExec> getElevatedExec(UUID id) {
        synchronized (execs) {
            var e = execs.stream().filter(x -> x.getId().equals(id)).findFirst();
            return e;
        }
    }

    public ElevatedExec(UUID id, String operation, boolean outputSensitive) {
        this.id = id;
        this.operation = operation;
        this.outputSensitive = outputSensitive;
    }

    private final UUID id;
    private final String operation;
    private final boolean outputSensitive;
    private final CountDownLatch latch = new CountDownLatch(2);

    private String stdout;
    private String stderr;
    private long exitCode;

    public void throwIfFailed() throws ProcessOutputException {
        if (exitCode != 0) {
            // Some tools like sc.exe print their errors to stdout
            throw outputSensitive
                    ? ProcessOutputException.of(exitCode, stderr)
                    : ProcessOutputException.of(exitCode, stdout, stderr);
        }
    }

    private boolean isScheduled() {
        return latch.getCount() == 2;
    }

    public static class TokenElevationType extends Structure {
        public int value;

        @Override
        protected List<String> getFieldOrder() {
            return List.of("value");
        }
    }
}
