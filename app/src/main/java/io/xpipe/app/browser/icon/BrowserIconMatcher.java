package io.xpipe.app.browser.icon;

import io.xpipe.app.util.FilePath;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

public class BrowserIconMatcher {

    private final Set<String> names = new HashSet<>();
    private final Set<String> extensions = new HashSet<>();
    private final Set<String> suffixes = new HashSet<>();

    private BrowserIconMatcher() {}

    public static BrowserIconMatcher ofNames(Collection<String> tokens) {
        var m = new BrowserIconMatcher();
        m.names.addAll(tokens);
        return m;
    }

    // Bare tokens can be both an extension and a full file name like makefile.
    // Tokens with an inner dot like component.ts or .drawio.png are matched as suffixes.
    public static BrowserIconMatcher ofFileTokens(Collection<String> tokens) {
        var m = ofNames(tokens);
        for (var t : tokens) {
            var dotted = t.startsWith(".") ? t : "." + t;
            if (t.indexOf('.', 1) != -1) {
                m.suffixes.add(dotted);
            } else {
                m.extensions.add(dotted);
            }
        }
        return m;
    }

    // Exact names win over suffixes, longer suffixes win over shorter ones, and both win over plain extensions
    public static <T> T findBest(List<T> types, Function<T, BrowserIconMatcher> matcher, FilePath path) {
        for (var t : types) {
            if (matcher.apply(t).matchesName(path)) {
                return t;
            }
        }

        T bestSuffix = null;
        var bestSuffixLength = 0;
        for (var t : types) {
            var length = matcher.apply(t).getMatchingSuffixLength(path);
            if (length > bestSuffixLength) {
                bestSuffix = t;
                bestSuffixLength = length;
            }
        }
        if (bestSuffix != null) {
            return bestSuffix;
        }

        for (var t : types) {
            if (matcher.apply(t).matchesExtension(path)) {
                return t;
            }
        }

        return null;
    }

    public boolean matches(FilePath path) {
        return matchesName(path) || getMatchingSuffixLength(path) > 0 || matchesExtension(path);
    }

    public boolean matchesName(FilePath path) {
        return names.contains(path.getFileName().toLowerCase(Locale.ROOT));
    }

    public int getMatchingSuffixLength(FilePath path) {
        var name = path.getFileName().toLowerCase(Locale.ROOT);
        var max = 0;
        for (var suffix : suffixes) {
            if (name.endsWith(suffix) && suffix.length() > max) {
                max = suffix.length();
            }
        }
        return max;
    }

    public boolean matchesExtension(FilePath path) {
        var ext = path.getExtension();
        return ext.isPresent() && extensions.contains("." + ext.get().toLowerCase(Locale.ROOT));
    }
}
