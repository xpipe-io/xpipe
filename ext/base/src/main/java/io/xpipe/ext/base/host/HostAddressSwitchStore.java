package io.xpipe.ext.base.host;

import io.xpipe.app.store.HostAddressStore;

import java.util.Optional;

public interface HostAddressSwitchStore extends HostAddressStore {

    Optional<HostAddressSwitchStore> withAddress(String address);
}
