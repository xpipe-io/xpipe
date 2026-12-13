package io.xpipe.app.action;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

public interface LauncherUrlProvider extends ActionProvider {

    static Optional<LauncherUrlProvider> find(String url) {
        return ActionProvider.ALL.stream()
                .filter(actionProvider -> actionProvider instanceof LauncherUrlProvider lup
                        && url.toLowerCase(Locale.ROOT).startsWith(lup.getScheme().toLowerCase(Locale.ROOT) + ":"))
                .findFirst()
                .map(lup -> (LauncherUrlProvider) lup);
    }

    default boolean executeInPlace() {
        return false;
    }

    String getScheme();

    AbstractAction createAction(URI uri) throws Exception;
}
