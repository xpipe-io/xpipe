package io.xpipe.app.secret;

import io.xpipe.app.storage.DataStoreAccessScope;
import io.xpipe.app.util.AesSecretValue;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.SecretValue;

import lombok.Value;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.*;
import java.util.stream.Collectors;

public class MultiPrincipalSecret {

    public static boolean matches(JsonNode node) {
        return node.isObject() && node.has("secrets") && node.size() == 1;
    }

    @Value
    private static class Entry {

        EncryptionPrincipal principal;
        String encrypted;
        int iteration;
        EncryptionToken token;
    }

    private final InPlaceSecretValue secret;

    private final List<Entry> entries;

    private MultiPrincipalSecret(List<Entry> entries, InPlaceSecretValue secret) {
        this.entries = Collections.unmodifiableList(entries);
        this.secret = secret;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof MultiPrincipalSecret that)) {
            return false;
        }
        return Objects.equals(entries, that.entries);
    }

    @Override
    public int hashCode() {
        return Objects.hash(entries);
    }

    @Override
    public String toString() {
        return "<encrypted secret> {\n"
                + entries.stream()
                        .map(entry -> "  " + entry.getPrincipal().getName() + ": " + entry.getIteration())
                        .collect(Collectors.joining("\n"))
                + "\n}";
    }

    public int getMaxIteration() {
        return entries.stream().mapToInt(Entry::getIteration).max().orElse(0);
    }

    public Set<EncryptionPrincipal> getEncryptionPrincipals() {
        return entries.stream().map(entry -> entry.getPrincipal()).collect(Collectors.toSet());
    }

    public DataStoreAccessScope getScope() {
        return DataStoreAccessScope.of(getEncryptionPrincipals());
    }

    public boolean isAnyAccessible() {
        return secret != null;
    }

    public boolean isScopeValid() {
        var currentIteration = getCurrentIteration();
        return entries.stream()
                .allMatch(entry -> !entry.getPrincipal().isAccessible()
                        || (entry.getToken().matches(entry.getPrincipal()) && !isOutdated(entry, currentIteration)));
    }

    // The iteration of the secret we decrypted, which is the newest one that is accessible
    private int getCurrentIteration() {
        return entries.stream()
                .filter(entry -> entry.getPrincipal().isAccessible())
                .mapToInt(Entry::getIteration)
                .max()
                .orElse(0);
    }

    // When someone without access to a principal changes the secret, the entry of that principal keeps the old secret.
    // Anyone with access to it should encrypt the current secret for it again
    private boolean isOutdated(Entry entry, int currentIteration) {
        return secret != null && entry.getPrincipal().isAccessible() && entry.getIteration() < currentIteration;
    }

    public boolean supportsScopeEncryption(DataStoreAccessScope scope) {
        for (EncryptionPrincipal principal : scope.getPrincipals()) {
            if (!principal.isAccessible()) {
                var available = entries.stream()
                        .filter(entry -> entry.getPrincipal().equals(principal))
                        .findFirst();
                if (available.isEmpty()) {
                    return false;
                }
            }
        }

        return true;
    }

    public static MultiPrincipalSecret deserialize(JsonNode tree) {
        if (!tree.isObject()) {
            return null;
        }

        var obj = (ObjectNode) tree;
        var secretTree = obj.get("secrets");
        if (secretTree == null || !secretTree.isArray()) {
            return null;
        }

        InPlaceSecretValue maxAccessibleSecret = null;
        int maxAccessibleIteration = 0;

        var entries = new ArrayList<Entry>();
        var handler = DataStorageAccessHandler.getInstance();
        for (JsonNode jsonNode : secretTree) {
            var secretNode = jsonNode.get("secret");
            var uuidNode = jsonNode.get("principal");
            var iterationNode = jsonNode.get("iteration");
            var tokenNode = jsonNode.get("token");
            if (secretNode == null || uuidNode == null || iterationNode == null || tokenNode == null) {
                continue;
            }

            var uuid = JacksonMapper.getDefault().treeToValue(uuidNode, UUID.class);
            var iteration = iterationNode.intValue();
            var token = JacksonMapper.getDefault().treeToValue(tokenNode, EncryptionToken.class);

            var p = handler.getEncryptionPrincipal(uuid);
            if (p.isEmpty()) {
                continue;
            }

            var entry = new Entry(p.get(), secretNode.stringValue(), iteration, token);
            if (!p.get().isAccessible()) {
                entries.add(entry);
            } else {
                var tokenMatches = token.matches(p.get());
                if (!tokenMatches) {
                    continue;
                }

                entries.add(entry);
                var secret = PrincipalSecretValue.builder()
                        .principal(entry.getPrincipal().getUuid())
                        .encryptedValue(entry.getEncrypted())
                        .build();
                var secretValid = secret.getSecret().length != 0;
                if (secretValid) {
                    if (iteration > maxAccessibleIteration) {
                        maxAccessibleIteration = iteration;
                        maxAccessibleSecret = secret.inPlace();
                    }
                }
            }
        }

        if (entries.isEmpty()) {
            return null;
        }

        return new MultiPrincipalSecret(entries, maxAccessibleSecret);
    }

    public static MultiPrincipalSecret of(SecretValue internalSecret, Set<EncryptionPrincipal> principals) {
        for (EncryptionPrincipal principal : principals) {
            if (!principal.isAccessible()) {
                throw new IllegalArgumentException("Principal " + principal.getName() + " is not accessible");
            }
        }

        var l = new ArrayList<Entry>();
        for (EncryptionPrincipal principal : principals) {
            var enc = AesSecretValue.encrypt(internalSecret.getSecret(), principal.getSecretKey());
            l.add(new Entry(principal, enc.getEncryptedValue(), 1, EncryptionToken.of(principal)));
        }
        return new MultiPrincipalSecret(l, internalSecret.inPlace());
    }

    public MultiPrincipalSecret with(InPlaceSecretValue secret, DataStoreAccessScope scope) {
        if (!supportsScopeEncryption(scope)) {
            throw new IllegalArgumentException("Scope " + scope + " is not supported");
        }

        var secretUnchanged = secret == null
                || (this.secret != null && Arrays.equals(secret.getSecret(), this.secret.getSecret()));
        if (secretUnchanged && getScope().equals(scope) && isScopeValid()) {
            return this;
        }

        var currentIteration = getCurrentIteration();
        // An unchanged secret keeps the iteration of the current secret, so that it does not win over a newer secret
        // that someone else might have set in an entry we can't access
        var newIteration = secretUnchanged ? currentIteration : getMaxIteration() + 1;
        var l = new ArrayList<Entry>();
        for (EncryptionPrincipal principal : scope.getPrincipals()) {
            var existingEntry = entries.stream()
                    .filter(entry -> entry.getPrincipal().equals(principal))
                    .findFirst();

            // Keep existing entry if possible if not accessible
            if (!principal.isAccessible()) {
                if (existingEntry.isPresent()) {
                    l.add(existingEntry.get());
                }
                continue;
            }

            if (existingEntry.isPresent()) {
                var principalUnchanged = existingEntry.get().getToken().matches(principal);
                if (secretUnchanged && principalUnchanged && isOutdated(existingEntry.get(), currentIteration)) {
                    l.add(new Entry(
                            principal,
                            AesSecretValue.encrypt(this.secret.getSecret(), principal.getSecretKey())
                                    .getEncryptedValue(),
                            newIteration,
                            existingEntry.get().getToken()));
                    continue;
                }

                var keep = secretUnchanged && principalUnchanged;

                if (!keep && secret == null) {
                    throw new IllegalArgumentException("No secret available to encrypt");
                }

                l.add(new Entry(
                        principal,
                        keep
                                ? existingEntry.get().getEncrypted()
                                : AesSecretValue.encrypt(secret.getSecret(), principal.getSecretKey())
                                        .getEncryptedValue(),
                        keep ? existingEntry.get().getIteration() : newIteration,
                        keep ? existingEntry.get().getToken() : EncryptionToken.of(principal)));
            } else {
                if (secret == null) {
                    throw new IllegalArgumentException("No secret available to encrypt");
                }

                var enc = AesSecretValue.encrypt(secret.getSecret(), principal.getSecretKey());
                l.add(new Entry(principal, enc.getEncryptedValue(), newIteration, EncryptionToken.of(principal)));
            }
        }

        // Without a new secret, the accessible entries still contain the current one
        var effectiveSecret = secret != null ? secret : this.secret;
        var accessible = l.stream().anyMatch(entry -> entry.getPrincipal().isAccessible());
        return new MultiPrincipalSecret(l, accessible ? effectiveSecret : null);
    }

    public JsonNode serialize() {
        var ar = JsonNodeFactory.instance.arrayNode();
        for (var e : entries) {
            var node = JsonNodeFactory.instance.objectNode();
            node.put("name", e.getPrincipal().getName());
            node.put("principal", e.getPrincipal().getUuid().toString());
            node.put("iteration", e.getIteration());
            node.put("secret", e.getEncrypted());
            node.set("token", JacksonMapper.getDefault().valueToTree(e.getToken()));
            ar.add(node);
        }

        var secretsNode = JsonNodeFactory.instance.objectNode();
        secretsNode.set("secrets", ar);
        return secretsNode;
    }

    public MultiPrincipalSecret withUpdatedPrincipals() {
        if (!isAnyAccessible()) {
            throw new IllegalStateException("Secret is not accessible");
        }

        var scope = getScope();
        var targetScope = DataStoreAccessScope.getTargetScope(scope);
        return with(secret, targetScope);
    }

    public InPlaceSecretValue getInternalSecret() {
        return secret;
    }
}
