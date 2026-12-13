package io.xpipe.app.identity;

import io.xpipe.app.storage.DataStoreAccessScope;
import io.xpipe.app.util.ContextualFileReference;

public interface KeyFileIdentityStrategy extends SshIdentityStrategy {

    ContextualFileReference getFile();

    // Returns the strategy for the synced key file, or this one if the file was not synced
    KeyFileIdentityStrategy syncFile(DataStoreAccessScope scope);
}
