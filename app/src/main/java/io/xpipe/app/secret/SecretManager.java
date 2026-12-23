package io.xpipe.app.secret;

import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.process.CountDown;
import io.xpipe.app.process.SecretReference;
import io.xpipe.app.util.SecretValue;
import lombok.Value;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public class SecretManager {

    @Value
    private static class CachedValue {

        SecretValue value;
        Instant expiry;
    }

    private static final Map<SecretReference, CachedValue> secrets = new HashMap<>();
    private static final Set<SecretQueryProgress> progress = new HashSet<>();

    public static synchronized Optional<SecretQueryProgress> getProgress(UUID requestId, UUID storeId) {
        return progress.stream()
                .filter(secretQueryProgress ->
                        secretQueryProgress.getRequestId().equals(requestId)
                                && secretQueryProgress.getStoreId().equals(storeId))
                .findFirst();
    }

    public static synchronized Optional<SecretQueryProgress> getProgress(UUID requestId) {
        return progress.stream()
                .filter(secretQueryProgress ->
                        secretQueryProgress.getRequestId().equals(requestId))
                .findFirst();
    }

    public static synchronized SecretQueryProgress expectAskpass(
            UUID request,
            UUID storeId,
            List<SecretQuery> suppliers,
            SecretQuery fallback,
            List<SecretQueryFilter> filters,
            List<SecretQueryFormatter> formatters,
            CountDown countDown,
            boolean interactive,
            boolean forceFocus) {
        var p = new SecretQueryProgress(
                request, storeId, suppliers, fallback, filters, formatters, countDown, interactive, forceFocus);
        // Clear old ones in case we restarted a session
        clearSecretProgress(request);
        progress.add(p);
        return p;
    }

    public static synchronized void clearSecretProgress(UUID request) {
        progress.removeIf(
                secretQueryProgress -> secretQueryProgress.getRequestId().equals(request));
    }

    public static boolean disableCachingForPrompt(String prompt) {
        var l = prompt.toLowerCase(Locale.ROOT);
        // 2FA
        if (l.contains("passcode") || l.contains("verification code")) {
            return true;
        }

        // SSH host key trust prompt
        if (l.contains("authenticity of host") || l.contains("please type 'yes', 'no' or the fingerprint")) {
            return true;
        }

        return false;
    }

    public static boolean isMfaCodePrompt(String prompt) {
        // Connection, user, and host names can contain any of the terms below
        // The format is [name] [ssh] (user@host) prompt for ssh and [name] prompt or [name] [sudo] prompt for sudo
        // The server can also use brackets in its own prompt text
        var sshPrefix = "[ssh] ";
        var start = prompt.indexOf(sshPrefix);
        var l = (start != -1
                        ? prompt.substring(start + sshPrefix.length())
                        : prompt.replaceFirst("^(\\[[^\\]]*] )+", ""))
                .strip()
                .replaceFirst("^\\([^)]*@[^)]*\\) ", "")
                .toLowerCase(Locale.ROOT)
                .replace("one-time password", "otp")
                .replace("one time password", "otp");

        // Prompts like "Password & verification code" expect the password as well
        if (l.contains("password") || l.contains("passphrase")) {
            return false;
        }

        var terms = List.of(
                "code",
                "otp",
                "2fa",
                "mfa",
                "token",
                "one-time",
                "authenticator",
                "second factor",
                "yubikey for",
                "new pin");
        return terms.stream().anyMatch(l::contains);
    }

    public static SecretValue retrieve(
            SecretRetrievalStrategy strategy, String prompt, UUID secretId, int sub, boolean interactive) {
        return retrieve(strategy, SecretQueryType.BASE, prompt, secretId, sub, interactive);
    }

    public static SecretValue retrieve(
            SecretRetrievalStrategy strategy,
            SecretQueryType type,
            String prompt,
            UUID secretId,
            int sub,
            boolean interactive) {
        if (!strategy.expectsQuery(type)) {
            return null;
        }

        var uuid = UUID.randomUUID();
        var p = expectAskpass(
                uuid,
                secretId,
                List.of(strategy.query(type)),
                SecretQuery.prompt(false),
                List.of(),
                List.of(),
                CountDown.of(),
                interactive,
                false);
        try {
            p.preAdvance(sub);
            return p.process(prompt);
        } finally {
            completeRequest(uuid);
        }
    }

    public static synchronized List<SecretQueryProgress> completeRequest(UUID request) {
        var found = progress.stream()
                .filter(secretQueryProgress ->
                        secretQueryProgress.getRequestId().equals(request))
                .toList();

        if (progress.removeAll(found)) {
            TrackEvent.withTrace("Completed secret request")
                    .tag("uuid", request)
                    .handle();
            return found;
        } else {
            return List.of();
        }
    }

    public static synchronized void clearAll(UUID id) {
        secrets.entrySet()
                .removeIf(secretReferenceSecretValueEntry ->
                        secretReferenceSecretValueEntry.getKey().getSecretId().equals(id));
    }

    public static synchronized void moveReferences(UUID oldId, UUID newId) {
        if (oldId.equals(newId)) {
            return;
        }

        var oldSecrets = secrets.entrySet().stream()
                .filter(e -> e.getKey().getSecretId().equals(oldId))
                .collect(Collectors.toSet());
        secrets.entrySet().removeAll(oldSecrets);

        for (Map.Entry<SecretReference, CachedValue> e : oldSecrets) {
            var newRef = new SecretReference(newId, e.getKey().getSubId());
            secrets.put(newRef, e.getValue());
        }
    }

    public static synchronized void clear(SecretReference ref) {
        secrets.remove(ref);
    }

    public static synchronized void cache(SecretReference ref, SecretValue value, Duration duration) {
        secrets.put(ref, new CachedValue(value, duration != null && duration.isPositive() ? Instant.now().plus(duration) : null));
    }

    public static synchronized Optional<SecretValue> get(SecretReference ref) {
        var found = secrets.get(ref);
        if (found != null && found.getExpiry() != null && found.getExpiry().isBefore(Instant.now())) {
            secrets.remove(ref);
            return Optional.empty();
        }

        return Optional.ofNullable(found != null ? found.getValue() : null);
    }
}
