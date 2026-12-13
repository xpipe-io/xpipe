package io.xpipe.ext.base.service;

import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStoreDependencies;
import io.xpipe.app.store.HostAddressStore;
import io.xpipe.app.store.NetworkTunnelStore;
import io.xpipe.app.util.HostAddress;
import io.xpipe.ext.base.host.AbstractHostStore;
import io.xpipe.ext.base.host.AbstractHostTransformStore;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@SuperBuilder(toBuilder = true)
@Getter
@Jacksonized
@JsonTypeName("customService")
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public final class CustomServiceStore extends AbstractServiceStore implements AbstractHostTransformStore {

    private final DataStoreEntryRef<HostAddressStore> host;
    private final HostAddress address;
    private final DataStoreEntryRef<NetworkTunnelStore> gateway;
    private final Boolean tunnelToLocalhost;

    @Override
    public List<DataStoreEntryRef<?>> getDependencies() {
        return DataStoreDependencies.of(host, gateway);
    }

    @Override
    public void checkComplete() throws Throwable {
        super.checkComplete();
        if (gateway != null) {
            gateway.checkComplete();
        }
    }

    @Override
    public boolean canConvertToAbstractHost() {
        return host == null;
    }

    @Override
    public AbstractHostStore createAbstractHostStore() {
        return AbstractHostStore.builder().host(address).gateway(gateway).build();
    }

    @Override
    public AbstractHostTransformStore withNewParent(DataStoreEntryRef<AbstractHostStore> newParent) {
        return toBuilder()
                .address(null)
                .gateway(null)
                .host(newParent.asNeeded())
                .build();
    }

    @Override
    public boolean shouldTunnel() {
        return tunnelToLocalhost == null || tunnelToLocalhost;
    }
}
