package io.xpipe.app.core;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Optional;

@Getter
@AllArgsConstructor
public enum AppRunMode {
    DAEMON(false, true, false, false, false),
    CLI(true, false, false, false, true),
    // The AOT training runs both the daemon and the CLI executable
    AOT_TRAIN_DAEMON(false, true, true, true, false),
    AOT_TRAIN_CLI(true, false, true, true, true),
    HEAP_ANALYSIS(false, true, false, true, false),
    // The elevated process must not work with user-writable locations
    ELEVATED_EXEC(false, true, false, true, true);

    private final boolean cli;
    private final boolean daemon;
    private final boolean aotTrain;
    private final boolean unattended;
    // Only initialize the bare minimum and don't write any app data
    private final boolean minimal;

    static AppRunMode determine() {
        if (isPropertySet("isCli")) {
            return isPropertySet("aotTrainMode") ? AOT_TRAIN_CLI : CLI;
        }

        if (isPropertySet("elevatedExecMode")) {
            return ELEVATED_EXEC;
        }

        if (isPropertySet("aotTrainMode")) {
            return AOT_TRAIN_DAEMON;
        }

        if (isPropertySet("heapAnalysisMode")) {
            return HEAP_ANALYSIS;
        }

        return DAEMON;
    }

    private static boolean isPropertySet(String name) {
        return Optional.ofNullable(System.getProperty(AppNames.propertyName(name)))
                .map(Boolean::parseBoolean)
                .orElse(false);
    }
}
