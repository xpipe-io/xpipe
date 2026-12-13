package io.xpipe.app.util;

import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.process.ShellDialects;

import org.apache.commons.lang3.exception.ExceptionUtils;

import java.nio.file.Files;
import java.nio.file.Path;

public class Deobfuscator {

    public static String deobfuscateToString(Throwable t) {
        String stackTrace = ExceptionUtils.getStackTrace(t);
        stackTrace = stackTrace.replaceAll("\tat .+/(.+)", "\tat $1");

        try {
            if (!canDeobfuscate()) {
                return stackTrace;
            }

            var file = AppLocalTemp.createTempFile(AppNames.ofCurrent().getKebapName() + "-stacktrace", ".txt");
            Files.writeString(file, stackTrace);
            String out;
            int code;
            try {
                var proc = new ProcessBuilder(
                                "retrace." + (OsType.ofLocal() == OsType.WINDOWS ? "bat" : "sh"),
                                System.getenv(AppNames.ofMain().getUppercaseName() + "_MAPPING"),
                                file.toString())
                        .redirectErrorStream(true);
                var active = proc.start();
                out = new String(active.getInputStream().readAllBytes()).replaceAll("\r\n", "\n");
                code = active.waitFor();
            } finally {
                Files.deleteIfExists(file);
            }
            if (code == 0) {
                return out;
            } else {
                System.err.println("Deobfuscation failed: " + out);
            }
        } catch (Exception ex) {
            System.err.println("Deobfuscation failed");
            return stackTrace;
        }

        return stackTrace;
    }

    private static boolean canDeobfuscate() {
        if (!System.getenv().containsKey("XPIPE_MAPPING")) {
            return false;
        }

        var file = Path.of(System.getenv("XPIPE_MAPPING"));
        if (!Files.exists(file)) {
            return false;
        }

        if (AppProperties.get() == null || AppProperties.get().isDevelopmentEnvironment()) {
            return false;
        }

        // We probably can't run .bat scripts in this case
        if (OsType.ofLocal() == OsType.WINDOWS
                && ProcModuleProvider.get() != null
                && ProcModuleProvider.get().getEffectiveLocalDialect() != ShellDialects.CMD) {
            return false;
        }

        if (OsType.ofLocal() == OsType.WINDOWS) {
            var reg = WindowsRegistry.local()
                    .readStringValueIfPresent(
                            WindowsRegistry.HKEY_CURRENT_USER,
                            "Software\\Policies\\Microsoft\\Windows\\System",
                            "DisableCMD");
            if (reg.isPresent() && reg.get().equals("1")) {
                return false;
            }
        }

        return true;
    }
}
