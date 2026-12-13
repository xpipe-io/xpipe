package io.xpipe.app.beacon;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;

import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public class AppBeaconCache {

    private final Set<BeaconShellSession> shellSessions = new HashSet<>();

    public synchronized Set<BeaconShellSession> getShellSessions() {
        return Set.copyOf(shellSessions);
    }

    public synchronized Optional<BeaconShellSession> findShellSession(UUID uuid) {
        return findShellSession(uuid, null);
    }

    public synchronized Optional<BeaconShellSession> findShellSession(UUID uuid, UUID owner) {
        return shellSessions.stream()
                .filter(beaconShellSession -> beaconShellSession.getEntry().getUuid().equals(uuid)
                        && Objects.equals(beaconShellSession.getOwner(), owner))
                .findFirst();
    }

    public void removeAndCloseShellSession(UUID uuid) throws Exception {
        removeAndCloseShellSession(uuid, null);
    }

    public void removeAndCloseShellSession(UUID uuid, UUID owner) throws Exception {
        var found = findShellSession(uuid, owner);
        if (found.isEmpty()) {
            throw new BeaconClientException("No active shell session known for id " + uuid);
        }

        synchronized (found.get().getEntry()) {
            try {
                found.get().getControl().close();
            } finally {
                synchronized (this) {
                    shellSessions.remove(found.get());
                }
            }
        }
    }

    public synchronized BeaconShellSession getRunningShellSession(UUID uuid) throws Exception {
        var found = findShellSession(uuid);
        if (found.isEmpty()) {
            throw new BeaconClientException("No active shell session known for id " + uuid);
        }

        var sc = found.get().getControl();
        if (!sc.isRunning(true) || sc.isAnyStreamClosed()) {
            throw new BeaconClientException(
                    "Shell session for " + uuid + " has exited. Start it again with /shell/start");
        }

        return found.get();
    }

    public BeaconShellSession getOrStart(DataStoreEntryRef<ShellStore> ref) throws Exception {
        return getOrStart(ref, false);
    }

    public BeaconShellSession getOrStart(DataStoreEntryRef<ShellStore> ref, boolean interactiveStart)
            throws Exception {
        return getOrStart(ref, null, interactiveStart);
    }

    public BeaconShellSession getOrStart(DataStoreEntryRef<ShellStore> ref, UUID owner, boolean interactiveStart)
            throws Exception {
        // Starting a session can take a while, so only block other calls for the same system
        synchronized (ref.get()) {
            var existing = findShellSession(ref.get().getUuid(), owner);
            if (existing.isPresent()) {
                var sc = existing.get().getControl();
                if (sc.isRunning(true) && !sc.isAnyStreamClosed()) {
                    return existing.get();
                }

                if (!interactiveStart) {
                    sc.restart();
                    return existing.get();
                }

                // A non-interactive restart can't ask for credentials, so start a new session instead
                synchronized (this) {
                    shellSessions.remove(existing.get());
                }
                sc.kill();
            }

            var session = new BeaconShellSession(ref.get(), ref.getStore().standaloneControl(), owner);
            if (!interactiveStart) {
                session.getControl().setNonInteractive();
            }
            session.getControl().start();
            // Interactive prompts are only allowed for the initial connection
            session.getControl().setNonInteractive();
            synchronized (this) {
                shellSessions.add(session);
            }
            return session;
        }
    }

    // Closing a session can take a while, e.g. if the connection is stuck
    public void closeShellSessions(UUID owner) {
        Set<BeaconShellSession> owned;
        synchronized (this) {
            owned = new HashSet<>();
            shellSessions.removeIf(s -> owner.equals(s.getOwner()) && owned.add(s));
        }
        for (var session : owned) {
            try {
                session.getControl().close();
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).expected().omit().handle();
                session.getControl().kill();
            }
        }
    }
}
