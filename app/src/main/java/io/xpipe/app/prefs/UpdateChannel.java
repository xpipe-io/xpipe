package io.xpipe.app.prefs;

import io.xpipe.app.update.AppDistributionType;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum UpdateChannel implements PrefsChoiceValue {
    ALL("updateChannelAll", "all"),
    STABLE("updateChannelStable", "stable") {
        @Override
        public boolean isSelectable() {
            return AppDistributionType.get().getUpdateHandler().supportsSpecificReleaseInstallation();
        }
    },
    SECURITY("updateChannelSecurity", "security"),
    NONE("updateChannelNone", "none");

    private final String id;
    private final String apiValue;

    public boolean isEnabled() {
        return this != NONE;
    }

    // Manual checks should always look for normal releases, even if the automatic checks are restricted
    public static UpdateChannel forManualCheck() {
        var pref = AppPrefs.get() != null ? AppPrefs.get().updateChannel().getValue() : null;
        return pref == STABLE ? STABLE : ALL;
    }
}
