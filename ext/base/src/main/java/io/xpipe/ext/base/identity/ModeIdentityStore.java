package io.xpipe.ext.base.identity;

import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.identity.IdentityMode;
import io.xpipe.app.identity.SshIdentityStrategy;
import io.xpipe.app.identity.UsernameStrategy;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.secret.SecretRetrievalStrategy;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@SuperBuilder
@JsonTypeName("modeIdentity")
@Jacksonized
@Value
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class ModeIdentityStore extends GroupIdentityStore {

    List<UUID> identities;

    // Identity mode id to identity uuid. Entries of modes that are currently not available are kept
    Map<String, UUID> modes;

    public static boolean isKnownMode(String id) {
        // The agent mode is only temporarily unavailable when no agent is configured
        return id.equals(IdentityMode.AGENT.getId()) || IdentityMode.getById(id).isPresent();
    }

    // An existing assignment to the agent mode has to stay visible and removable without a configured agent
    public static List<IdentityMode> getShownModes(Map<String, UUID> modes) {
        var all = new ArrayList<>(IdentityMode.getAll());
        if (!all.contains(IdentityMode.AGENT) && modes != null && modes.containsKey(IdentityMode.AGENT.getId())) {
            all.add(1, IdentityMode.AGENT);
        }
        return all;
    }

    public static IdentityMode getCurrentMode() {
        return StoreViewState.get() != null
                ? StoreViewState.get().getIdentityMode().getValue()
                : IdentityMode.DEFAULT;
    }

    @Override
    public List<UUID> getIdentityUuids() {
        return identities != null ? identities : List.of();
    }

    public Optional<DataStoreEntryRef<IdentityStore>> getForMode(IdentityMode mode) {
        if (modes == null) {
            return Optional.empty();
        }

        var uuid = modes.get(mode.getId());
        if (uuid != null && getIdentityUuids().contains(uuid)) {
            return getIfAvailable(uuid);
        }

        if (mode.getId().equals(IdentityMode.DEFAULT.getId())) {
            return Optional.empty();
        }

        return getForMode(IdentityMode.DEFAULT);
    }

    public Optional<DataStoreEntryRef<IdentityStore>> getEffective() {
        return getForMode(getCurrentMode());
    }

    private DataStoreEntryRef<IdentityStore> getEffectiveOrThrow() {
        var mode = getCurrentMode();
        var found = getForMode(mode);
        if (found.isPresent()) {
            return found.get();
        }
        throw ErrorEventFactory.expected(new IllegalStateException("No available identity for identity mode "
                + mode.getDisplayName().getValue() + " in mode-based identity " + getSelfEntry().getName()));
    }

    @Override
    public String toSummary() {
        var effective = getEffective();
        if (effective.isPresent()) {
            return effective.get().getStore().toSummary() + " ["
                    + effective.get().get().getName() + "]";
        } else {
            return "?";
        }
    }

    @Override
    public String getName() {
        return getEffective().map(ref -> ref.getStore().getName()).orElse(null);
    }

    @Override
    public void checkComplete() throws ValidationException {
        checkNoSelfReference();
        Validators.nonNull(getForMode(IdentityMode.DEFAULT).orElse(null));
        for (var uuid : getIdentityUuids()) {
            var assigned = modes != null
                    && modes.entrySet().stream()
                            .anyMatch(e -> e.getValue().equals(uuid) && isKnownMode(e.getKey()));
            if (!assigned) {
                var name = DataStorage.get()
                        .getStoreEntryIfPresent(uuid)
                        .map(e -> e.getName())
                        .orElse(uuid.toString());
                throw new ValidationException("Identity " + name + " is not assigned to any identity mode");
            }
        }
    }

    @Override
    public DataStoreEntryRef<IdentityStore> getCustomEditTarget() {
        return getEffective().orElse(null);
    }

    @Override
    public UsernameStrategy getUsername() {
        return getEffectiveOrThrow().getStore().getUsername();
    }

    @Override
    public SecretRetrievalStrategy getPassword() {
        return getEffectiveOrThrow().getStore().getPassword();
    }

    @Override
    public SshIdentityStrategy getSshIdentity() {
        return getEffectiveOrThrow().getStore().getSshIdentity();
    }

    @Override
    public DataStore withUpdatedPrincipals() {
        return this;
    }
}
