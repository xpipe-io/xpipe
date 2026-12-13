package io.xpipe.ext.base.identity;

import io.xpipe.app.secret.EncryptionPrincipal;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreAccessScope;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.util.ValidationException;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@SuperBuilder
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Getter
public abstract class GroupIdentityStore extends IdentityStore {

    public static boolean isExclusivelyHeld(DataStoreEntryRef<IdentityStore> ref) {
        return getExclusiveHolder(ref).isPresent();
    }

    public static Optional<DataStoreEntryRef<GroupIdentityStore>> getExclusiveHolder(
            DataStoreEntryRef<IdentityStore> ref) {
        var uuid = ref.get().getUuid();
        // Check the raw uuid list first, getAvailableIdentities() does a storage lookup per identity
        var exclusiveHolder = DataStorage.get().getStoreEntries().stream()
                .filter(entry -> entry.getValidity() != DataStoreEntry.Validity.LOAD_FAILED
                        && entry.getStore() instanceof GroupIdentityStore g
                        && g.getExclusive() != null
                        && g.getExclusive()
                        && g.getIdentityUuids().contains(uuid)
                        && g.getAvailableIdentities().contains(ref))
                // The entries have no order, so multiple exclusive holders would otherwise result in a random one
                .min(Comparator.comparing(entry -> entry.getUuid()));

        // Check for loops
        if (exclusiveHolder.isPresent()) {
            var deps = DataStorage.get().getDependencies(ref.get());
            if (deps.contains(exclusiveHolder.get().ref())) {
                return Optional.empty();
            }
        }

        return exclusiveHolder.map(entry -> entry.ref());
    }

    private final Boolean exclusive;

    public abstract List<UUID> getIdentityUuids();

    @Override
    public boolean filterAsInaccessible() {
        var identities = getIdentityUuids();
        if (identities.isEmpty()) {
            return false;
        }

        var inaccessibleCount = identities.stream()
                .filter(uuid -> DataStorage.get().getInaccessibleEntry(uuid).isPresent())
                .count();
        if (inaccessibleCount == 0) {
            return false;
        }

        var notFoundCount = identities.stream()
                .filter(uuid -> DataStorage.get().getInaccessibleEntry(uuid).isEmpty()
                        && DataStorage.get().getStoreEntryIfPresent(uuid).isEmpty())
                .count();
        return identities.size() == inaccessibleCount + notFoundCount;
    }

    // Accessible to everyone who can access at least one of the identities.
    // Requiring access to all of them could result in a scope that nobody can access
    @Override
    public DataStoreAccessScope getAccessScope() {
        var visited = new HashSet<UUID>();
        if (hasSelfEntry()) {
            visited.add(getSelfEntry().getUuid());
        }
        return getAccessScope(visited);
    }

    private DataStoreAccessScope getAccessScope(Set<UUID> visited) {
        var principals = new HashSet<EncryptionPrincipal>();
        for (var uuid : getIdentityUuids()) {
            if (!visited.add(uuid)) {
                continue;
            }

            var entry = DataStorage.get()
                    .getStoreEntryIfPresent(uuid)
                    .or(() -> DataStorage.get().getInaccessibleEntry(uuid));
            if (entry.isEmpty()) {
                continue;
            }

            var scope = entry.get().getStore() instanceof GroupIdentityStore g
                    ? g.getAccessScope(visited)
                    : entry.get().getAccessScope();
            if (!scope.isAccessSubRestricted()) {
                return DataStoreAccessScope.encryption();
            }
            principals.addAll(scope.getPrincipals());
        }
        return !principals.isEmpty() ? DataStoreAccessScope.of(principals) : DataStoreAccessScope.encryption();
    }

    protected Optional<DataStoreEntryRef<IdentityStore>> getIfAvailable(UUID uuid) {
        if (uuid == null) {
            return Optional.empty();
        }

        return DataStorage.get()
                .getStoreEntryIfPresent(uuid)
                .filter(e -> e.getValidity().isUsable())
                .map(e -> e.ref());
    }

    public List<DataStoreEntryRef<IdentityStore>> getAvailableIdentities() {
        return getIdentityUuids().stream()
                .map(uuid -> getIfAvailable(uuid))
                .flatMap(Optional::stream)
                .toList();
    }

    public boolean areAllIdentitiesAccessible() {
        return getAvailableIdentities().size() == getIdentityUuids().size();
    }

    public boolean areAnyChildrenLocal() {
        return getAvailableIdentities().stream().anyMatch(ref -> DataStorage.get()
                .isInLocalIdentities(ref.get()));
    }

    public boolean hasNestedGroupIdentities() {
        return getAvailableIdentities().stream().anyMatch(ref -> ref.getStore() instanceof GroupIdentityStore);
    }

    public boolean areAllChildrenLocal() {
        var available = getAvailableIdentities();
        return !available.isEmpty()
                && available.stream().allMatch(ref -> DataStorage.get().isInLocalIdentities(ref.get()));
    }

    public boolean areAllChildrenSynced() {
        var available = getAvailableIdentities();
        return !available.isEmpty()
                && available.stream().allMatch(ref -> DataStorage.get().isInSyncedIdentities(ref.get()));
    }

    @Override
    public List<DataStoreEntryRef<?>> getDependencies() {
        return getAvailableIdentities().stream()
                .<DataStoreEntryRef<?>>map(DataStoreEntryRef::asNeeded)
                .toList();
    }

    protected void checkNoSelfReference() throws ValidationException {
        // An incomplete entry is not available to its parents, which breaks the delegation loop
        if (hasSelfEntry() && containsIdentity(getSelfEntry().getUuid(), new HashSet<>())) {
            throw new ValidationException("Identity contains itself");
        }
    }

    // Follows the raw uuids instead of the available identities, as those depend on the validity that this determines
    private boolean containsIdentity(UUID uuid, Set<UUID> visited) {
        for (var child : getIdentityUuids()) {
            if (child.equals(uuid)) {
                return true;
            }

            if (!visited.add(child)) {
                continue;
            }

            var store = DataStorage.get()
                    .getStoreEntryIfPresent(child)
                    .map(e -> e.getStore())
                    .orElse(null);
            if (store instanceof GroupIdentityStore g && g.containsIdentity(uuid, visited)) {
                return true;
            }
        }
        return false;
    }
}
