package io.xpipe.ext.base.identity;

import io.xpipe.app.identity.SshIdentityStrategy;
import io.xpipe.app.identity.UsernameStrategy;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.secret.SecretRetrievalStrategy;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.StatefulDataStore;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@SuperBuilder
@JsonTypeName("multiIdentity")
@Jacksonized
@Value
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class MultiIdentityStore extends GroupIdentityStore implements StatefulDataStore<MultiIdentityStoreState> {

    List<UUID> identities;

    @Override
    public List<UUID> getIdentityUuids() {
        return identities != null ? identities : List.of();
    }

    @Override
    public String toSummary() {
        var selected = getSelected();
        if (selected.isPresent()) {
            return selected.get().getStore().toSummary() + " ["
                    + selected.get().get().getName() + "]";
        } else {
            return "?";
        }
    }

    @Override
    public String getName() {
        return getSelected().map(ref -> ref.getStore().getName()).orElse(null);
    }

    public Optional<DataStoreEntryRef<IdentityStore>> getSelected() {
        var cached = getState().getSelected();
        if (cached != null) {
            var entry = DataStorage.get().getStoreEntryIfPresent(cached);
            if (entry.isPresent() && entry.get().getValidity().isUsable() && getIdentityUuids().contains(cached)) {
                return Optional.of(entry.get().ref());
            }
        }

        var fallback = getAvailableIdentities().stream().findFirst();
        if (fallback.isPresent()) {
            return fallback;
        }

        return Optional.empty();
    }

    public void select(DataStoreEntryRef<IdentityStore> entry) {
        if (!getAvailableIdentities().contains(entry)) {
            return;
        }

        setState(getState().toBuilder().selected(entry.get().getUuid()).build());
        DataStorage.get().finalizeWithDependencies(getSelfEntry());
        // Exclusively held identities show whether they are active
        getAvailableIdentities().forEach(ref -> ref.get().notifyUpdate(false, false));
    }

    private DataStoreEntryRef<IdentityStore> getSelectedOrThrow() {
        var found = getSelected();
        if (found.isPresent()) {
            return found.get();
        }
        throw ErrorEventFactory.expected(new IllegalStateException(
                "No available identity for multi identity " + getSelfEntry().getName()));
    }

    @Override
    public void checkComplete() throws ValidationException {
        checkNoSelfReference();
        Validators.nonNull(getSelected().orElse(null));
    }

    @Override
    public DataStoreEntryRef<IdentityStore> getCustomEditTarget() {
        return getSelected().orElse(null);
    }

    public UsernameStrategy getUsername() {
        return getSelectedOrThrow().getStore().getUsername();
    }

    @Override
    public SecretRetrievalStrategy getPassword() {
        return getSelectedOrThrow().getStore().getPassword();
    }

    @Override
    public SshIdentityStrategy getSshIdentity() {
        return getSelectedOrThrow().getStore().getSshIdentity();
    }

    @Override
    public Class<MultiIdentityStoreState> getStateClass() {
        return MultiIdentityStoreState.class;
    }

    @Override
    public DataStore withUpdatedPrincipals() {
        return this;
    }
}
