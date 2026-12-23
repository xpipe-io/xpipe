package io.xpipe.app.secret;

import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.SecretReference;
import io.xpipe.app.util.AskpassAlert;
import io.xpipe.app.util.SecretValue;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

public interface SecretQuery {

    static SecretQuery confirmElevationIfNeeded(SecretQuery original, boolean needed) {
        if (!needed) {
            return original;
        }

        return confirmElevation(original);
    }

    private static boolean isSameSecret(SecretValue a, SecretValue b) {
        var aChars = a.getSecret();
        var bChars = b.getSecret();
        try {
            return Arrays.equals(aChars, bChars);
        } finally {
            Arrays.fill(aChars, (char) 0);
            Arrays.fill(bChars, (char) 0);
        }
    }

    static SecretQuery confirmElevation(SecretQuery original) {
        return new SecretQuery() {

            @Override
            public Optional<SecretQueryResult> retrieveCache(String prompt, SecretReference reference) {
                var found = SecretQuery.super.retrieveCache(prompt, reference);
                if (found.isEmpty()) {
                    return Optional.empty();
                }

                var ask = AppPrefs.get().alwaysConfirmElevation().getValue();
                if (!ask) {
                    return found;
                }

                var inPlace = found.get().getSecret().inPlace();
                var confirmed = AskpassAlert.queryRaw(prompt, inPlace, true);
                // Results from the cache are not cached again, so a corrected secret would otherwise be forgotten
                if (confirmed.getState() == SecretQueryState.NORMAL
                        && confirmed.getSecret() != null
                        && !isSameSecret(found.get().getSecret(), confirmed.getSecret())) {
                    SecretManager.cache(reference, confirmed.getSecret(), cacheDuration());
                }
                return Optional.of(confirmed);
            }

            @Override
            public SecretQueryResult query(String prompt, boolean forceFocus) {
                var r = original.query(prompt, forceFocus);
                if (r.getState() != SecretQueryState.NORMAL) {
                    return r;
                }

                // Don't confirm if we already had user interaction
                var ask = AppPrefs.get().alwaysConfirmElevation().getValue() && !original.requiresUserInteraction();
                if (!ask) {
                    return r;
                }

                var inPlace = r.getSecret().inPlace();
                return AskpassAlert.queryRaw(prompt, inPlace, true);
            }

            @Override
            public Duration cacheDuration() {
                return original.cacheDuration();
            }

            @Override
            public boolean retryOnFail() {
                return original.retryOnFail();
            }

            @Override
            public boolean requiresUserInteraction() {
                return original.requiresUserInteraction()
                        || AppPrefs.get().alwaysConfirmElevation().getValue();
            }
        };
    }

    static SecretQuery prompt(boolean cache) {
        return new SecretQuery() {
            @Override
            public SecretQueryResult query(String prompt, boolean forceFocus) {
                return AskpassAlert.queryRaw(prompt, null, forceFocus);
            }

            @Override
            public Duration cacheDuration() {
                return cache ? null : Duration.ZERO;
            }

            @Override
            public boolean retryOnFail() {
                return true;
            }

            @Override
            public boolean requiresUserInteraction() {
                return true;
            }
        };
    }

    default Optional<SecretQueryResult> retrieveCache(String prompt, SecretReference reference) {
        var r = SecretManager.get(reference);
        return r.map(secretValue -> new SecretQueryResult(secretValue, SecretQueryState.NORMAL));
    }

    SecretQueryResult query(String prompt, boolean forceFocus);

    // Only this part of the secret is cached, one-time parts are added afterwards in complete()
    default SecretQueryResult queryCacheable(String prompt, boolean forceFocus) {
        return query(prompt, forceFocus);
    }

    default SecretQueryResult complete(SecretQueryResult cacheable, String prompt, boolean forceFocus) {
        return cacheable;
    }

    Duration cacheDuration();

    boolean retryOnFail();

    boolean requiresUserInteraction();

    default boolean respectDontCacheSetting() {
        return true;
    }
}
