package io.xpipe.app.process;

import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.util.FailableSupplier;
import io.xpipe.app.util.LocalExec;
import io.xpipe.app.util.OsType;

public class ExecutableLookup {

    public static void isInPathOrThrow(ShellControl processControl, String executable) throws Exception {
        isInPathOrThrow(processControl, executable, null);
    }

    public static void isInPathOrThrow(ShellControl processControl, String executable, String displayName)
            throws Exception {
        isInPathOrThrow(processControl, executable, displayName, null);
    }

    public static void isInPathOrThrow(
            ShellControl processControl, String executable, String displayName, DataStoreEntry connection)
            throws Exception {
        if (processControl.view().findProgram(executable).isEmpty()) {
            throw NotInPathExceptionBuilder.of(processControl, executable)
                    .displayName(displayName)
                    .connection(connection)
                    .build();
        }
    }

    public static void isSupported(
            FailableSupplier<Boolean> supplier,
            ShellControl sc,
            String executable,
            String displayName,
            DataStoreEntry connection)
            throws Exception {
        if (!supplier.get()) {
            throw NotInPathExceptionBuilder.of(sc, executable)
                    .displayName(displayName)
                    .connection(connection)
                    .build();
        }
    }

    public static boolean isInLocalPath(String executable) throws Exception {
        if (OsType.ofLocal() == OsType.WINDOWS) {
            return LocalExec.findProgramInWindowsPath(executable).isPresent();
        }

        try (var sc = LocalShell.getShell().start()) {
            return sc.view().findProgram(executable).isPresent();
        }
    }

    public static void isInLocalPathOrThrow(String displayName, String executable) throws Exception {
        if (isInLocalPath(executable)) {
            return;
        }

        throw NotInPathExceptionBuilder.of(LocalShell.getShell(), executable)
                .displayName(displayName)
                .build();
    }
}
