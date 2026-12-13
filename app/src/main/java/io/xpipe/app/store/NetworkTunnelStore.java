package io.xpipe.app.store;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.util.HostAddress;
import io.xpipe.app.util.ValidationException;

import java.util.HashSet;
import java.util.Optional;

public interface NetworkTunnelStore extends DataStore, SelfReferentialStore {

    static void checkTunnelable(DataStoreEntryRef<?> ref) throws ValidationException {
        if (!(ref.getStore() instanceof NetworkTunnelStore t)) {
            throw new ValidationException(
                    AppI18n.get("parentHostDoesNotSupportTunneling", ref.get().getName()));
        }

        var unsupported = t.getUnsupportedParent();
        if (unsupported.isPresent()) {
            // A parent that supports tunneling is only returned if the parents form a loop
            var key = unsupported.get().getStore() instanceof NetworkTunnelStore
                    ? "parentHostLoop"
                    : "parentHostDoesNotSupportTunneling";
            throw new ValidationException(AppI18n.get(key, unsupported.get().get().getName()));
        }
    }

    DataStoreEntryRef<?> getNetworkParent();

    boolean requiresTunnel();

    default HostAddress getTunnelHostName() {
        return HostAddress.empty();
    }

    default Optional<DataStoreEntryRef<?>> getUnsupportedParent() {
        DataStoreEntryRef<NetworkTunnelStore> current = getSelfEntry().ref();
        var visited = new HashSet<DataStoreEntryRef<?>>();
        visited.add(current);
        while (true) {
            var p = current.getStore().getNetworkParent();
            if (p == null) {
                return Optional.empty();
            }

            if (!visited.add(p)) {
                return Optional.of(p);
            }

            if (p.getStore() instanceof NetworkTunnelStore) {
                current = p.asNeeded();
            } else {
                return Optional.of(p);
            }
        }
    }

    default boolean isLocallyTunnelable() {
        return getUnsupportedParent().isEmpty();
    }

    NetworkTunnelStoreSession createTunnelSession(int localPort, int remotePort, String address);
}
