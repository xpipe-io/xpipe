package io.xpipe.app.core.check;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.OsType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

public class AppWindowsTempCheck {

    private static boolean isValidDirectory(String dir) {
        if (dir == null || dir.isBlank()) {
            return false;
        }

        try {
            return Files.isDirectory(Path.of(dir));
        } catch (InvalidPathException e) {
            return false;
        }
    }

    // Invalid paths can contain invisible control characters, which would make the path look valid in the message
    private static String printable(String s) {
        if (s == null) {
            return "<not set>";
        }

        var sb = new StringBuilder();
        s.codePoints().forEach(c -> {
            if (Character.isISOControl(c)) {
                sb.append(String.format("\\u%04X", c));
            } else {
                sb.appendCodePoint(c);
            }
        });
        return sb.toString();
    }

    public static void check() {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            return;
        }

        // AppSystemInfo skips invalid values, so we also have to check what the JDK itself uses.
        // The JDK determines java.io.tmpdir once on startup from %TMP% or %TEMP% and caches it,
        // so it can't be fixed at runtime anymore
        var jdkTemp = System.getProperty("java.io.tmpdir");
        var appTemp = AppSystemInfo.ofWindows().getTemp().toString();
        if (isValidDirectory(jdkTemp) && isValidDirectory(appTemp)) {
            return;
        }

        var invalid = !isValidDirectory(jdkTemp) ? jdkTemp : appTemp;
        ErrorEventFactory.fromThrowable(new IOException("The temporary directory " + printable(invalid)
                        + " is invalid or does not exist. Please make sure that the environment variables %TMP% and"
                        + " %TEMP% are both valid and point to an existing directory.\n\n%TMP%: "
                        + printable(System.getenv("TMP")) + "\n%TEMP%: " + printable(System.getenv("TEMP"))))
                .expected()
                .handle();
    }
}
