package io.xpipe.app.webtop;

import io.xpipe.app.core.AppDisplayScale;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.process.PropertiesFormatsParser;
import io.xpipe.app.update.AppDistributionType;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.LocalExec;
import lombok.Getter;

import java.time.Duration;
import java.util.Optional;

public class WebtopDisplayScale {

    @Getter
    private static Integer startupScale;

    public static void init() {
        if (AppDistributionType.get() != AppDistributionType.WEBTOP) {
            return;
        }

        startupScale = queryScale().orElse(null);

        GlobalTimer.scheduleUntil(Duration.ofSeconds(5), true, () -> {
            try {
                var scale = queryScale();
                if (scale.isEmpty() || scale.get().equals(startupScale)) {
                    return false;
                }

                // The scale can only be applied on startup
                AppPrefs.get().getRequiresRestart().set(true);
                return true;
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).handle();
                return true;
            }
        });
    }

    private static Optional<Integer> queryScale() {
        var out = LocalExec.readStdoutIfPossible("xrdb", "-query");
        if (out.isEmpty()) {
            return Optional.empty();
        }

        var found = PropertiesFormatsParser.parse(out.get(), ":").get("Xft.dpi");
        if (found == null) {
            return Optional.empty();
        }

        try {
            var dpi = Double.parseDouble(found.strip());
            return Optional.of(AppDisplayScale.snapUiScale((int) Math.round(dpi / 96.0 * 100.0)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
