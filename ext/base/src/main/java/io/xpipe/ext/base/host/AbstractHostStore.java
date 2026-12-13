package io.xpipe.ext.base.host;

import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreDependencies;
import io.xpipe.app.store.NetworkTunnelStore;
import io.xpipe.app.util.HostAddress;
import io.xpipe.app.util.Validators;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;
import java.util.Optional;

@Value
@SuperBuilder(toBuilder = true)
@Jacksonized
@JsonTypeName("abstractHost")
public class AbstractHostStore implements DataStore, HostAddressSwitchStore, HostAddressGatewayStore {

    HostAddress host;
    DataStoreEntryRef<NetworkTunnelStore> gateway;

    @Override
    public List<DataStoreEntryRef<?>> getDependencies() {
        return DataStoreDependencies.of(gateway);
    }

    @Override
    public void checkComplete() throws Throwable {
        Validators.nonNull(host);
    }

    @Override
    public HostAddress getHostAddress() {
        return host != null ? host : HostAddress.empty();
    }

    @Override
    public Optional<HostAddressSwitchStore> withAddress(String address) {
        return Optional.of(toBuilder().host(getHostAddress().withValue(address)).build());
    }

    @Override
    public DataStoreEntryRef<NetworkTunnelStore> getTunnelGateway() {
        return gateway;
    }
}
