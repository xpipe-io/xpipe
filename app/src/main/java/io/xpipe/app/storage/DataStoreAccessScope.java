package io.xpipe.app.storage;

import io.xpipe.app.secret.DataStorageAccessHandler;
import io.xpipe.app.secret.EncryptionPrincipal;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.*;
import java.util.stream.Collectors;

@EqualsAndHashCode
@Getter
@ToString
public class DataStoreAccessScope {

    private static Set<EncryptionPrincipal> treeSet(Set<EncryptionPrincipal> set) {
        var treeSet = new TreeSet<>(Comparator.comparing(EncryptionPrincipal::getUuid));
        treeSet.addAll(set);
        return treeSet;
    }

    public static DataStoreAccessScope merge(List<DataStoreAccessScope> scopes) {
        // Unrestricted scopes don't limit the result. The encryption principal is not part of any restricted scope,
        // so including them would result in nothing matching
        var effectiveScopes =
                scopes.stream().filter(s -> s.isAccessSubRestricted()).toList();
        if (effectiveScopes.isEmpty()) {
            return scopes.stream().allMatch(s -> s.equals(vault())) ? vault() : encryption();
        }

        var matching = DataStorageAccessHandler.getInstance().getAllEncryptionPrincipals().stream()
                .filter(encryptionPrincipal -> {
                    return effectiveScopes.stream()
                            .allMatch(s -> s.getPrincipals().contains(encryptionPrincipal));
                })
                .collect(Collectors.toSet());
        // A single explicit scope is enough to not widen the result
        var derived = effectiveScopes.stream().allMatch(s -> s.isDerived());
        var principals = !matching.isEmpty() ? matching : Set.of(EncryptionPrincipal.inaccessible());
        return derived ? new Derived(principals) : new DataStoreAccessScope(principals);
    }

    public static DataStoreAccessScope union(List<DataStoreAccessScope> scopes) {
        if (scopes.isEmpty() || scopes.stream().anyMatch(s -> !s.isAccessSubRestricted())) {
            return encryption();
        }

        var principals =
                scopes.stream().flatMap(s -> s.getPrincipals().stream()).collect(Collectors.toSet());
        return new Derived(principals);
    }

    public static DataStoreAccessScope getTargetScope(DataStoreAccessScope scope) {
        if (scope == null) {
            return null;
        }

        var newPrincipals = scope.getPrincipals().stream()
                .map(encryptionPrincipal -> {
                    return getTargetPrincipal(scope, encryptionPrincipal);
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var target = new DataStoreAccessScope(newPrincipals);
        return scope.isDerived() && target.isAccessSubRestricted() ? new Derived(target.getPrincipals()) : target;
    }

    private static EncryptionPrincipal getTargetPrincipal(DataStoreAccessScope scope, EncryptionPrincipal principal) {
        if (!principal.isAccessible()) {
            return principal;
        }

        var handler = DataStorageAccessHandler.getInstance();
        var vaultPrincipal = handler.getFallbackPrincipal();

        var encryptPrincipal = handler.getEncryptAllPrincipal();
        // If we can't access the encryption principal, just keep it
        if (!encryptPrincipal.isAccessible()) {
            return principal;
        }

        var isVault = vaultPrincipal.equals(principal);
        var exists = handler.getAllEncryptionPrincipals().contains(principal);

        // We have a valid non-vault principal, we can keep that
        if (!isVault && exists) {
            return principal;
        }

        // A used principal got deleted, reencrypt with encryption key if we have no other access
        // or just remove the principal if we still have access
        if (!exists) {
            var hasOtherSubs =
                    scope.getPrincipals().stream().anyMatch(p -> !p.equals(principal) && p.isSubRestricted());
            return hasOtherSubs ? null : encryptPrincipal;
        }

        // We are using a vault key and have a custom encryption key
        // available, so use that one instead
        return encryptPrincipal;
    }

    public static DataStoreAccessScope vault() {
        return new DataStoreAccessScope(
                Set.of(DataStorageAccessHandler.getInstance().getFallbackPrincipal()));
    }

    public static DataStoreAccessScope encryption() {
        return new DataStoreAccessScope(
                Set.of(DataStorageAccessHandler.getInstance().getEncryptAllPrincipal()));
    }

    public static DataStoreAccessScope of(Set<EncryptionPrincipal> encryptionPrincipals) {
        return new DataStoreAccessScope(encryptionPrincipals);
    }

    // Combined from other entries, so it can contain principals that no single user has access to.
    // If it can't be encrypted for, it is widened instead of narrowed to not lock out the other principals.
    // Equal to a normal scope with the same principals, as a scope read from a secret would otherwise never match
    private static class Derived extends DataStoreAccessScope {

        private Derived(Set<EncryptionPrincipal> principals) {
            super(principals);
        }

        @Override
        public boolean isDerived() {
            return true;
        }
    }

    private final Set<EncryptionPrincipal> principals;

    private DataStoreAccessScope(Set<EncryptionPrincipal> principals) {
        if (principals.isEmpty()) {
            throw new IllegalArgumentException("Principals must not be empty");
        }

        var vault = DataStorageAccessHandler.getInstance().getFallbackPrincipal();
        var encrypt = DataStorageAccessHandler.getInstance().getEncryptAllPrincipal();
        if (principals.contains(vault)) {
            this.principals = treeSet(Set.of(vault));
        } else if (principals.contains(encrypt)) {
            this.principals = treeSet(Set.of(encrypt));
        } else {
            this.principals = treeSet(principals);
        }
    }

    public boolean isDerived() {
        return false;
    }

    public boolean isAccessSubRestricted() {
        var all = this.equals(encryption()) || this.equals(vault());
        return !all;
    }

    public boolean isAnyAccessible() {
        return principals.stream().anyMatch(EncryptionPrincipal::isAccessible);
    }

    public boolean isAllAccessible() {
        return principals.stream().allMatch(EncryptionPrincipal::isAccessible);
    }
}
