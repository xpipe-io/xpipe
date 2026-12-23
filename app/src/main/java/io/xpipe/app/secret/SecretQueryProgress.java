package io.xpipe.app.secret;

import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.CountDown;
import io.xpipe.app.process.SecretReference;
import io.xpipe.app.util.SecretValue;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Getter
public class SecretQueryProgress {

    private final UUID requestId;
    private final UUID storeId;
    private final List<SecretQuery> suppliers;
    private final SecretQuery fallback;
    private final List<SecretQueryFilter> filters;
    private final List<SecretQueryFormatter> formatters;
    private final List<String> seenAllPrompts;
    private final List<String> seenHandledPrompts;
    private final CountDown countDown;
    private final boolean interactive;
    private final boolean forceFocus;
    private SecretQueryState state = SecretQueryState.NORMAL;

    public SecretQueryProgress(
            @NonNull UUID requestId,
            @NonNull UUID storeId,
            @NonNull List<SecretQuery> suppliers,
            @NonNull SecretQuery fallback,
            @NonNull List<SecretQueryFilter> filters,
            @NonNull List<SecretQueryFormatter> formatters,
            @NonNull CountDown countDown,
            boolean interactive,
            boolean forceFocus) {
        this.requestId = requestId;
        this.storeId = storeId;
        this.suppliers = new ArrayList<>(suppliers);
        this.fallback = fallback;
        this.filters = filters;
        this.formatters = formatters;
        this.countDown = countDown;
        this.interactive = interactive;
        this.forceFocus = forceFocus;
        this.seenAllPrompts = new ArrayList<>();
        this.seenHandledPrompts = new ArrayList<>();
    }

    public synchronized void preAdvance(int count) {
        for (int i = 0; i < count; i++) {
            seenHandledPrompts.addFirst(null);
            suppliers.addFirst(SecretQuery.prompt(false));
        }
    }

    public synchronized void abort(SecretQueryState state) {
        this.state = state;
    }

    public synchronized SecretValue process(String prompt) {
        // Cancel early
        if (state != SecretQueryState.NORMAL) {
            return null;
        }

        for (var formatter : formatters) {
            var r = formatter.format(prompt);
            if (r.isPresent()) {
                prompt = r.get();
            }
        }

        var seenBeforeFilter = seenAllPrompts.contains(prompt);
        if (!seenBeforeFilter) {
            seenAllPrompts.add(prompt);
        }

        for (SecretQueryFilter filter : filters) {
            var o = filter.filter(this, prompt, seenBeforeFilter);
            // A filter that handles a prompt on its own can abort the request, e.g. if its dialog was cancelled
            // The prompt must not be passed on to the password queries in that case
            if (state != SecretQueryState.NORMAL) {
                return null;
            }
            if (o.isPresent()) {
                return o.get();
            }
        }

        var seenBefore = seenHandledPrompts.contains(prompt);
        if (!seenBefore) {
            seenHandledPrompts.add(prompt);
        }

        var firstSeenIndex = seenHandledPrompts.indexOf(prompt);
        if (firstSeenIndex >= suppliers.size()) {
            // Check whether we can have user inputs
            if (!interactive && fallback.requiresUserInteraction()) {
                state = SecretQueryState.NON_INTERACTIVE;
                return null;
            }

            SecretQueryResult r;
            countDown.pause();
            try {
                r = fallback.query(prompt, forceFocus);
            } finally {
                countDown.resume();
            }

            if (r.getState() != SecretQueryState.NORMAL) {
                state = r.getState();
                return null;
            }
            return r.getSecret();
        }

        var ref = new SecretReference(storeId, firstSeenIndex);
        var sup = suppliers.get(firstSeenIndex);
        var shouldCache = shouldCache(sup, prompt);
        // If a code was queried after the password, the code might have been wrong instead of the password
        // Such code prompts can be handled by a filter, in which case they are not part of the handled prompts
        var lastSeen = seenAllPrompts.getLast();
        var codeSeenAfter = !lastSeen.equals(prompt) && SecretManager.isMfaCodePrompt(lastSeen);
        var wasLastPrompt = firstSeenIndex == seenHandledPrompts.size() - 1 && !codeSeenAfter;

        // Check whether we can have user inputs
        if (!interactive && sup.requiresUserInteraction()) {
            state = SecretQueryState.NON_INTERACTIVE;
            return null;
        }

        // Clear cache if secret was wrong/queried again
        // Check whether this is actually the last prompt seen as it might happen that
        // previous prompts get rolled back again when one further down is wrong
        if (seenBefore && shouldCache && wasLastPrompt) {
            SecretManager.clear(ref);
        }

        // If we supplied a wrong secret and cannot retry, cancel the entire request
        if (seenBefore && wasLastPrompt && !sup.retryOnFail()) {
            state = SecretQueryState.FIXED_SECRET_WRONG;
            return null;
        }

        if (shouldCache) {
            Optional<SecretQueryResult> cached;
            countDown.pause();
            try {
                cached = sup.retrieveCache(prompt, ref);
            } finally {
                countDown.resume();
            }
            if (cached.isPresent()) {
                if (cached.get().getState() != SecretQueryState.NORMAL) {
                    state = cached.get().getState();
                    return null;
                }

                return complete(sup, cached.get(), prompt);
            }
        }

        SecretQueryResult r;
        countDown.pause();
        try {
            r = sup.queryCacheable(prompt, forceFocus);
        } finally {
            countDown.resume();
        }

        if (r.getState() != SecretQueryState.NORMAL) {
            state = r.getState();
            return null;
        }

        if (shouldCache) {
            SecretManager.cache(ref, r.getSecret(), sup.cacheDuration());
        }
        return complete(sup, r, prompt);
    }

    private SecretValue complete(SecretQuery query, SecretQueryResult cacheable, String prompt) {
        SecretQueryResult r;
        countDown.pause();
        try {
            r = query.complete(cacheable, prompt, forceFocus);
        } finally {
            countDown.resume();
        }

        if (r.getState() != SecretQueryState.NORMAL) {
            state = r.getState();
            return null;
        }
        return r.getSecret();
    }

    private boolean shouldCache(SecretQuery query, String prompt) {
        var hasDuration = query.cacheDuration() == null || query.cacheDuration().isPositive();
        var shouldCache = hasDuration
                && !SecretManager.disableCachingForPrompt(prompt)
                && (!query.respectDontCacheSetting()
                        || !AppPrefs.get().dontCachePasswords().get());
        return shouldCache;
    }
}
