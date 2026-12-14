package io.xpipe.app.util;

import io.xpipe.app.browser.file.BrowserFileInput;
import io.xpipe.app.browser.file.BrowserFileOutput;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.storage.DataStoreEntry;

import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.ShellAPI;
import com.sun.jna.platform.win32.User32;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

public class FileOpener {

    public static void openInTextEditor(String localFile) {
        var editor = AppPrefs.get().externalEditor().getValue();
        if (editor == null) {
            return;
        }

        var path = Path.of(localFile);
        try {
            path = path.toRealPath();
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e)
                    .description("Unable to resolve link")
                    .expected()
                    .handle();
            return;
        }

        try {
            editor.launch(path);
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(
                            "Unable to launch editor "
                                    + editor.toTranslatedString().getValue()
                                    + ".\nMaybe try to use a different editor in the settings.",
                            e)
                    .expected()
                    .handle();
        }
    }

    public static void openWithAnyApplication(String localFile) {
        try {
            switch (OsType.ofLocal()) {
                case OsType.Windows ignored -> {
                    // See https://learn.microsoft.com/en-us/windows/win32/api/shellapi/ns-shellapi-shellexecuteinfoa
                    var struct = new ShellAPI.SHELLEXECUTEINFO();
                    struct.fMask = 0x100 | 0xC;
                    struct.lpVerb = "openas";
                    struct.lpFile = localFile;
                    struct.nShow = User32.SW_SHOWDEFAULT;
                    Shell32.INSTANCE.ShellExecuteEx(struct);

                    // This solution does not support spaces in file names
                    // var cmd = CommandBuilder.of().add("rundll32.exe", "shell32.dll,OpenAs_RunDLL", localFile);
                    // LocalShell.getShell().executeSimpleCommand(cmd);
                }
                case OsType.Linux ignored -> {
                    throw new UnsupportedOperationException();
                }
                case OsType.MacOs ignored -> {
                    throw new UnsupportedOperationException();
                }
            }
        } catch (Throwable e) {
            ErrorEventFactory.fromThrowable("Unable to open file " + localFile, e)
                    .handle();
        }
    }

    public static void openInDefaultApplication(String localFile) {
        try (var pc = LocalShell.getShell().start()) {
            if (pc.getOsType() == OsType.WINDOWS) {
                if (pc.getShellDialect() == ShellDialects.POWERSHELL) {
                    pc.command(CommandBuilder.of().add("Invoke-Item").addCmdletFile(localFile))
                            .execute();
                } else {
                    pc.command(CommandBuilder.of().add("start").addQuoted("").addFile(localFile))
                            .execute();
                }
            } else if (pc.getOsType() == OsType.LINUX) {
                pc.command(CommandBuilder.of().add("xdg-open").addFile(localFile))
                        .execute();
            } else {
                pc.command(CommandBuilder.of().add("open").addFile(localFile)).execute();
            }
        } catch (Exception e) {
            // A failing opener command usually means that no application is associated with the file type
            var event = ErrorEventFactory.fromThrowable("Unable to open file " + localFile, e);
            if (e instanceof ProcessOutputException) {
                event.expected();
            }
            event.handle();
        }
    }

    public static void openReadOnlyString(String input) {
        if (input == null) {
            input = "";
        }

        var id = UUID.randomUUID();
        String s = input;
        FileBridge.get()
                .openIO(
                        id.toString(),
                        id,
                        null,
                        () -> BrowserFileInput.of(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8))),
                        null,
                        v -> openInTextEditor(v));
    }

    public static void openString(String keyName, Object key, String input, Consumer<String> output) {
        if (input == null) {
            input = "";
        }

        String s = input;
        FileBridge.get()
                .openIO(
                        keyName,
                        key,
                        null,
                        () -> BrowserFileInput.of(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8))),
                        (size) -> {
                            return new BrowserFileOutput() {
                                @Override
                                public Optional<DataStoreEntry> target() {
                                    return Optional.empty();
                                }

                                @Override
                                public boolean hasOutput() {
                                    return true;
                                }

                                @Override
                                public OutputStream open() {
                                    return new ByteArrayOutputStream(s.length()) {
                                        @Override
                                        public void close() throws IOException {
                                            super.close();
                                            output.accept(new String(toByteArray(), StandardCharsets.UTF_8));
                                        }
                                    };
                                }

                                @Override
                                public void beforeTransfer() {}

                                @Override
                                public void onFinish() {}
                            };
                        },
                        file -> openInTextEditor(file));
    }
}
