package io.xpipe.app.rdp;

import io.xpipe.app.ext.AuthModuleProvider;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.SecretValue;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

public class RdpWindowsCredentials {

    private static final int CRED_TYPE_GENERIC = 1;
    private static final int CRED_PERSIST_SESSION = 1;

    private static final Set<String> storedCredentials = new HashSet<>();

    public static void reset() {
        synchronized (storedCredentials) {
            for (String s : storedCredentials) {
                AuthModuleProvider.get().deleteWindowsCredential(s, CRED_TYPE_GENERIC);
            }
            storedCredentials.clear();
        }
    }

    // Stores the credentials of the configuration and deletes them again after a timeout
    public static Set<String> storeForLaunch(RdpLaunchConfig configuration) {
        var storedTargets = new HashSet<String>();
        if (configuration.getPassword() != null) {
            String target = "TERMSRV/" + configuration.getHost();
            if (store(target, configuration.getUsername(), configuration.getPassword())) {
                storedTargets.add(target);
            }
        }

        var gateway = configuration.getGateway();
        if (gateway != null && gateway.getPassword() != null) {
            String target = gateway.getHost();
            if (store(target, gateway.getUsername(), gateway.getPassword())) {
                storedTargets.add(target);
            }
        }

        for (String storedTarget : storedTargets) {
            GlobalTimer.delay(
                    () -> {
                        delete(storedTarget);
                    },
                    Duration.ofSeconds(120));
        }
        return storedTargets;
    }

    private static boolean store(String target, String username, SecretValue password) {
        synchronized (storedCredentials) {
            // Don't overwrite and later delete a credential the user created themselves
            if (!storedCredentials.contains(target)
                    && AuthModuleProvider.get()
                            .getWindowsCredential(target, CRED_TYPE_GENERIC)
                            .isPresent()) {
                return false;
            }

            AuthModuleProvider.get()
                    .setWindowsCredential(target, CRED_TYPE_GENERIC, CRED_PERSIST_SESSION, username, password);
            storedCredentials.add(target);
            return true;
        }
    }

    // A credential the user creates for this target afterward must not be treated as ours
    private static void delete(String target) {
        synchronized (storedCredentials) {
            AuthModuleProvider.get().deleteWindowsCredential(target, CRED_TYPE_GENERIC);
            storedCredentials.remove(target);
        }
    }
}
