package io.xpipe.app.issue;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.FailableSupplier;
import io.xpipe.app.util.Hyperlinks;
import io.xpipe.app.util.LicenseProvider;

public interface ErrorAction {

    static ErrorAction openDocumentation(String link) {
        return translated("openDocumentation", () -> {
            Hyperlinks.open(link);
            return false;
        });
    }

    static ErrorAction openSettings(String category) {
        return translated("openSettings", () -> {
            AppPrefs.get().selectCategory(category);
            return true;
        });
    }

    static ErrorAction translated(String key, FailableSupplier<Boolean> r) {
        return new ErrorAction() {
            @Override
            public String getName() {
                return AppI18n.get(key);
            }

            @Override
            public String getDescription() {
                return AppI18n.get(key + "Description");
            }

            @Override
            public boolean handle(ErrorEvent event) throws Exception {
                return r.get();
            }
        };
    }

    static IgnoreAction ignore() {
        return new IgnoreAction();
    }

    String getName();

    String getDescription();

    boolean handle(ErrorEvent event) throws Exception;

    class IgnoreAction implements ErrorAction {
        @Override
        public String getName() {
            return AppI18n.get("ignoreError");
        }

        @Override
        public String getDescription() {
            return AppI18n.get("ignoreErrorDescription");
        }

        @Override
        public boolean handle(ErrorEvent event) {
            // Check the property manually to also handle cases where AppProperties init fails
            if (!event.isReportable()
                    || !Boolean.getBoolean("io.xpipe.app.fullVersion")
                    || (AppProperties.get() != null && AppProperties.get().isDevelopmentEnvironment())
                    || (LicenseProvider.get() != null && !LicenseProvider.get().shouldReportError())) {
                return true;
            }

            // An explicit user report or an earlier automatic send already included this event
            if (ReportErrorHandler.wasSent(event)) {
                return true;
            }

            if (!ReportErrorHandler.claimDebouncedSend(event)) {
                return true;
            }

            ReportErrorHandler.getInstance().handle(event);
            return true;
        }
    }
}
