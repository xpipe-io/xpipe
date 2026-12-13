package io.xpipe.app.process;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.util.OsType;

import lombok.NonNull;

import java.io.IOException;

public class NotInPathExceptionBuilder {

    private final ShellControl shellControl;
    private final String executable;
    private String displayName;
    // Resolved from the shell's source store if not set
    private DataStoreEntry connection;
    private String flatpakId;
    private String hint;
    private String link;

    private NotInPathExceptionBuilder(@NonNull ShellControl shellControl, @NonNull String executable) {
        this.shellControl = shellControl;
        this.executable = executable;
    }

    public static NotInPathExceptionBuilder of(ShellControl shellControl, String executable) {
        return new NotInPathExceptionBuilder(shellControl, executable);
    }

    public static boolean isNixOs(ShellControl sc) {
        var name = sc.getOsName();
        return sc.getOsType() == OsType.LINUX && name != null && name.startsWith("NixOS");
    }

    public NotInPathExceptionBuilder displayName(String displayName) {
        this.displayName = displayName;
        return this;
    }

    public NotInPathExceptionBuilder connection(DataStoreEntry connection) {
        this.connection = connection;
        return this;
    }

    public NotInPathExceptionBuilder flatpakId(String flatpakId) {
        this.flatpakId = flatpakId;
        return this;
    }

    public NotInPathExceptionBuilder hint(String hint) {
        this.hint = hint;
        return this;
    }

    public NotInPathExceptionBuilder link(String link) {
        this.link = link;
        return this;
    }

    public IOException build() {
        var ex = new IOException(createMessage());
        var event = ErrorEventFactory.fromThrowable(ex).expected();
        if (link != null) {
            event.link(link);
        }
        ErrorEventFactory.preconfigure(event);
        return ex;
    }

    private String createMessage() {
        var local = shellControl.isLocal();
        var system = local ? null : connection != null ? connection : findSourceEntry();

        var program = displayName != null && !displayName.equalsIgnoreCase(executable)
                ? AppI18n.get("notInPathNamedProgram", displayName, executable)
                : AppI18n.get("notInPathProgram", executable);

        String notFound;
        if (flatpakId != null) {
            notFound = AppI18n.get("notInPathFlatpak", program, flatpakId);
        } else if (local) {
            notFound = AppI18n.get("notInPathLocal", program);
        } else if (system != null) {
            notFound = AppI18n.get("notInPathRemote", program, system.getName());
        } else {
            notFound = AppI18n.get("notInPathRemoteUnknown", program);
        }

        var nixOs = isNixOs(shellControl);
        var advice = AppI18n.get(
                nixOs
                        ? (local ? "notInPathNixOsLocalAdvice" : "notInPathNixOsRemoteAdvice")
                        : (local ? "notInPathLocalAdvice" : "notInPathRemoteAdvice"));

        var b = new StringBuilder(notFound);
        if (hint != null) {
            b.append(" ").append(hint);
        }
        b.append("\n\n").append(advice);
        return b.toString();
    }

    private DataStoreEntry findSourceEntry() {
        return shellControl
                .getSourceStoreId()
                .flatMap(id -> DataStorage.get().getStoreEntryIfPresent(id))
                .orElse(null);
    }
}
