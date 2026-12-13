package io.xpipe.app.core.check;

import io.xpipe.app.core.AppNames;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.OsType;

public class AppUserEnvironmentCheck {

    public static void check() {
        if (OsType.ofLocal() != OsType.LINUX) {
            return;
        }

        var user = System.getProperty("user.name");
        var envUser = System.getenv("USER");
        if (user == null || user.equals("?") || envUser == null || envUser.equals(user)) {
            return;
        }

        ErrorEventFactory.fromMessage(AppNames.ofCurrent().getName() + " is running as user " + user
                        + ", but the environment variable $USER is set to " + envUser + "."
                        + " This usually happens when switching users with su without starting a login shell,"
                        + " which keeps the session environment of " + envUser + "."
                        + " This can cause " + AppNames.ofCurrent().getName() + " to create files owned by " + user
                        + " in directories of " + envUser + ", e.g. in $XDG_RUNTIME_DIR."
                        + " Please switch users with su - or sudo -i instead.")
                .expected()
                .handle();
    }
}
