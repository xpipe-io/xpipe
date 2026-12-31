package io.xpipe.app.prefs;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.util.LombokHelper;

public interface PrefsValue {

    default boolean isAvailable() {
        return true;
    }

    // An incomplete custom command only fails here, as an unavailable value can be replaced with the default on startup
    default void checkAvailable() throws Exception {
        if (!isAvailable()) {
            var name = AppI18n.get(LombokHelper.getJsonTypeId(getClass()));
            throw ErrorEventFactory.expected(new IllegalStateException(name + " is not installed"));
        }
    }

    default boolean isSelectable() {
        return true;
    }
}
