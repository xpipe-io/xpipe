package io.xpipe.app.issue;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.process.ShellSpawnException;
import io.xpipe.app.util.OsType;

import java.lang.reflect.InvocationTargetException;
import java.net.ConnectException;
import java.nio.channels.UnresolvedAddressException;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public class ErrorEventFactory {

    private static final Map<Throwable, ErrorEvent.ErrorEventBuilder> EVENT_BASES = new IdentityHashMap<>();

    public static ErrorEvent.ErrorEventBuilder fromThrowable(Throwable t) {
        var b = retrieveBuilder(t);
        return b;
    }

    public static ErrorEvent.ErrorEventBuilder fromThrowable(String msg, Throwable t) {
        var b = retrieveBuilder(t);
        return b.description(msg);
    }

    public static ErrorEvent.ErrorEventBuilder fromMessage(String msg) {
        return ErrorEvent.builder().description(msg);
    }

    public static <T extends Throwable> T expectedIfContains(T t, String... s) {
        return expectedIf(
                t,
                t.getMessage() != null
                        && Arrays.stream(s).map(string -> string.toLowerCase(Locale.ROOT)).anyMatch(string -> t.getMessage()
                                .toLowerCase(Locale.ROOT)
                                .contains(string)));
    }

    public static <T extends Throwable> T expectedIf(T t, boolean b) {
        if (b) {
            preconfigure(fromThrowable(t).expected());
        }
        return t;
    }

    public static <T extends Throwable> T expected(T t) {
        preconfigure(fromThrowable(t).expected());
        return t;
    }

    public static synchronized void preconfigure(ErrorEvent.ErrorEventBuilder event) {
        var found = EVENT_BASES.get(event.getThrowable());
        if (found != null) {
            found.apply(event);
            return;
        }

        EVENT_BASES.put(event.getThrowable(), event);
    }

    public static String formatThrowableMessage(Throwable t) {
        if (t instanceof AccessDeniedException ade) {
            return "Access is denied: " + ade.getMessage();
        }

        if (t instanceof NoSuchFileException nsfe) {
            return "No such file: " + nsfe.getMessage();
        }

        if (t instanceof FileAlreadyExistsException faee) {
            return "File already exists: " + faee.getMessage();
        }

        if (t instanceof InvalidPathException ipe) {
            return "Invalid file path: " + ipe.getMessage();
        }

        if (t instanceof UnsatisfiedLinkError ule && ule.getMessage() != null) {
            // Don't include full PATH variable in message
            return ule.getMessage().split(":")[0];
        }

        if (t instanceof InvocationTargetException ite && ite.getCause() != null && ite.getCause() != t) {
            return formatThrowableMessage(ite.getCause());
        }

        if (t instanceof ExceptionInInitializerError eiie && eiie.getCause() != null && eiie.getCause() != t) {
            return "Failed to initialize class: " + formatThrowableMessage(eiie.getCause());
        }

        if (t instanceof ClassNotFoundException && t.getMessage() != null) {
            return "Class not found: " + t.getMessage();
        }

        if (t instanceof NoClassDefFoundError && t.getMessage() != null) {
            if (t.getMessage().startsWith("Could not initialize class")) {
                return t.getMessage();
            }

            return "Class definition not found: " + t.getMessage().replace('/', '.');
        }

        if (t instanceof UnresolvedAddressException) {
            return "Unable to resolve host address";
        }

        if (t instanceof ConnectException ce && t.getMessage() == null) {
            if (ce.getCause() != t && ce.getCause() instanceof ConnectException sce && sce.getCause() != null && sce.getCause() != t) {
                return "Connection failed: " + formatThrowableMessage(sce.getCause());
            } else {
                return "Connection failed";
            }
        }

        if (t.getMessage() == null) {
            return AppI18n.get("errorTypeOccurred", t.getClass().getSimpleName());
        }

        return t.getMessage();
    }

    private static synchronized ErrorEvent.ErrorEventBuilder retrieveBuilder(Throwable t) {
        var b = EVENT_BASES.remove(t);
        if (b == null) {
            b = ErrorEvent.builder().throwable(t);
        }

        for (Throwable pre : ErrorEvent.getThrowableChain(t)) {
            var found = EVENT_BASES.get(pre);
            if (found != null) {
                b.apply(found);
            }
        }

        // Indicates that the session is scheduled to end and new processes won't be started
        if (OsType.ofLocal() == OsType.WINDOWS
                && t instanceof ProcessOutputException pex
                && pex.getExitCode() == -1073741205) {
            b.expected();
        }

        // On Linux shutdown, active file descriptors are getting closed. This breaks shell commands
        if (OsType.ofLocal() == OsType.LINUX
                && AppOperationMode.isInShutdown()
                && t instanceof IllegalStateException ise
                && "Parent stream is closed".equals(ise.getMessage())) {
            b.expected();
        }

        // On logoff / OS shutdown, the OS might have already killed our local shell processes
        if (AppOperationMode.isInShutdownHook()
                && t instanceof IllegalStateException ise
                && "Parent shell exited".equals(ise.getMessage())) {
            b.expected();
        }

        // Writing to a killed shell fails with a broken pipe, whose message depends on the system language
        if (AppOperationMode.isInShutdownHook() && t instanceof IOException) {
            b.expected();
        }

        // And starting a new one in their place can fail as well
        if (AppOperationMode.isInShutdownHook() && t instanceof ShellSpawnException) {
            b.expected();
        }

        if (OsType.ofLocal() == OsType.WINDOWS
                && t != null
                && t.getMessage() != null
                && t.getMessage().contains("The cloud file provider is not running")) {
            b.description(
                    "The OneDrive cloud file provider is not running. Verify that your cloud storage is working and you are logged in.");
            b.expected();
        }

        if (t instanceof IOException
                && t.getMessage() != null
                && (t.getMessage().contains("No space left on device")
                        || t.getMessage().contains("There is not enough space on the disk"))) {
            b.expected();
        }

        if (t instanceof FileSystemException) {
            b.expected();
        }

        // Only happens with modified or mixed class files, not with a proper build
        if (ErrorEvent.getThrowableChain(t).stream().anyMatch(e -> e instanceof AbstractMethodError)) {
            b.expected();
        }

        return b;
    }
}
