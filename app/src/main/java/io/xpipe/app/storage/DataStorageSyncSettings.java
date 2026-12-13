package io.xpipe.app.storage;

import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.SyncMode;

import lombok.Value;

@Value
public class DataStorageSyncSettings {

    boolean enabled;
    String remote;
    SyncMode syncMode;

    public static DataStorageSyncSettings ofPrefs() {
        var prefs = AppPrefs.get();
        return new DataStorageSyncSettings(
                prefs.enableGitStorage().get(),
                prefs.storageGitRemote().getValue(),
                prefs.syncMode().getValue());
    }
}
