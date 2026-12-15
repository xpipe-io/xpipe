package io.xpipe.ext.base.service;

import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.*;
import io.xpipe.app.util.HostAddress;
import io.xpipe.app.util.HostHelper;
import io.xpipe.app.util.LicenseProvider;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;
import io.xpipe.ext.base.host.HostAddressGatewayStore;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.SneakyThrows;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.net.URI;

@SuperBuilder(toBuilder = true)
@Getter
@EqualsAndHashCode
@ToString
public abstract class AbstractServiceStore
        implements SingletonSessionStore<NetworkTunnelStoreSession>, DataStore, StartOnInitStore {

    private final Integer remotePort;
    private final Integer localPort;
    private final ServiceProtocolType serviceProtocolType;

    public abstract boolean shouldTunnel();

    public abstract HostAddress getAddress();

    public abstract DataStoreEntryRef<NetworkTunnelStore> getGateway();

    public abstract DataStoreEntryRef<HostAddressStore> getHost();

    public boolean licenseRequired() {
        return true;
    }

    @Override
    public boolean canAutomaticallyStart() {
        return requiresTunnel();
    }

    @Override
    public void checkComplete() throws Throwable {
        // We do not require the host to be complete
        if (getHost() != null && !(getHost().asNeeded().getStore() instanceof LocalStore)) {
            Validators.isType(getHost(), HostAddressStore.class);
        }
        Validators.nonNull(remotePort);
        Validators.nonNull(serviceProtocolType);
        if (getHost() == null) {
            Validators.nonNull(getAddress());
        }

        if (serviceProtocolType.hasScheme()) {
            var addr = serviceProtocolType.formatAddress(getOpenTargetUrl());
            if (addr != null) {
                try {
                    URI.create(addr);
                } catch (IllegalArgumentException e) {
                    throw new ValidationException(e.getMessage());
                }
            }
        }
    }

    public String getOpenTargetUrl() {
        var s = getSession();
        if (s == null) {
            var address = getAddress() != null ? getAddress().get() : null;

            if (address == null
                    && (getHost().getStore() instanceof HostAddressGatewayStore g)
                    && !(getHost().getStore() instanceof NetworkTunnelStore)) {
                address = g.getHostAddress().get();
            }

            if (address == null && (getHost().getStore() instanceof NetworkTunnelStore t)) {
                var h = t.getTunnelHostName();
                address = !h.isEmpty() ? h.get() : null;
            }

            if (address == null) {
                address = "localhost";
            }

            return ServiceAddressRotation.getRotatedLocalhost(address + ":" + getRemotePort());
        }

        return ServiceAddressRotation.getRotatedLocalhost("localhost:" + s.getLocalPort());
    }

    public boolean requiresTunnel() {
        if (getAddress() != null) {
            var gateway = getGateway();
            if (gateway != null) {
                return gateway.getStore().requiresTunnel();
            } else {
                return false;
            }
        }

        if (getHost() == null) {
            return false;
        }

        if (!(getHost().asNeeded().getStore() instanceof HostAddressStore)) {
            return false;
        }

        if (!getHost().get().getValidity().isUsable()) {
            return false;
        }

        if (getHost().getStore() instanceof HostAddressGatewayStore g
                && !(getHost().getStore() instanceof NetworkTunnelStore)) {
            var gw = g.getTunnelGateway();
            return gw != null && gw.getStore().requiresTunnel();
        }

        if (!(getHost().getStore() instanceof NetworkTunnelStore t)) {
            return false;
        }

        if (!t.isLocallyTunnelable()) {
            var parent = t.getNetworkParent();
            if (parent == null || !(parent.getStore() instanceof NetworkTunnelStore nts)) {
                return false;
            }

            return shouldTunnel() && nts.requiresTunnel();
        } else {
            return shouldTunnel() && t.requiresTunnel();
        }
    }

    @Override
    @SneakyThrows
    public NetworkTunnelStoreSession newSession() {
        if (getAddress() != null) {
            if (getGateway() == null || !getGateway().getStore().isLocallyTunnelable()) {
                return null;
            }
        }

        if (getHost() != null) {
            if (getHost().asNeeded().getStore() instanceof LocalStore) {
                return null;
            }

            if (!getHost().get().getValidity().isUsable()) {
                return null;
            }

            if (!(getHost().getStore() instanceof NetworkTunnelStore)
                    && getHost().getStore() instanceof HostAddressGatewayStore g) {
                if (g.getTunnelGateway() == null
                        || !g.getTunnelGateway().getStore().requiresTunnel()
                        || !g.getTunnelGateway().getStore().isLocallyTunnelable()) {
                    return null;
                }
            } else if (getHost().getStore() instanceof NetworkTunnelStore t) {
                if (!t.isLocallyTunnelable()) {
                    var parent = t.getNetworkParent();
                    if (!(parent.getStore() instanceof NetworkTunnelStore)) {
                        return null;
                    }
                }

                if (!shouldTunnel()) {
                    return null;
                }
            } else {
                return null;
            }
        }

        var f = LicenseProvider.get().getFeature("services");
        if (licenseRequired() && !f.isSupported()) {
            var active = DataStorage.get().getStoreEntries().stream()
                    .filter(dataStoreEntry -> dataStoreEntry.getStore() instanceof AbstractServiceStore a
                            && a != this
                            && a.licenseRequired()
                            && a.isSessionRunning())
                    .count();
            if (active > 0) {
                f.throwIfUnsupported();
            }
        }

        var l = localPort != null ? localPort : HostHelper.findRandomOpenPortOnAllLocalInterfaces();

        if (getAddress() != null) {
            var gateway = getGateway();
            return gateway.getStore().createTunnelSession(l, remotePort, getAddress().get());
        }

        if (getHost().getStore() instanceof NetworkTunnelStore t) {
            var parent = t.getNetworkParent();
            if (!t.isLocallyTunnelable() && parent.getStore() instanceof NetworkTunnelStore nts) {
                getHost().getStore().refreshHostAddressOrThrow();
                var h = t.getTunnelHostName();
                return nts.createTunnelSession(l, remotePort, !h.isEmpty() ? h.get() : "localhost");
            }

            return t.createTunnelSession(l, remotePort, "localhost");
        }

        var g = (HostAddressGatewayStore) getHost().getStore();
        return g.getTunnelGateway()
                .getStore()
                .createTunnelSession(l, remotePort, g.getHostAddress().get());
    }

    @Override
    public Class<?> getSessionClass() {
        return NetworkTunnelStoreSession.class;
    }

    @Override
    public void startOnInit() throws Exception {
        startSessionIfNeeded();
    }
}
