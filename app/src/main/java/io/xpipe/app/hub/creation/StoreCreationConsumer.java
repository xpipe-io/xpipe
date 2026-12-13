package io.xpipe.app.hub.creation;

import io.xpipe.app.storage.DataStoreEntry;

public interface StoreCreationConsumer {

    // Returns the entry in the storage that was added or updated, or null if nothing was stored
    DataStoreEntry consume(DataStoreEntry entry, boolean validated);
}
