package io.xpipe.ext.base.service;

import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.creation.StoreComboChoiceComp;
import io.xpipe.app.hub.creation.StoreCreationModel;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreCategory;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.HostAddressStore;
import io.xpipe.app.store.LocalStore;
import io.xpipe.app.store.NetworkTunnelStore;
import io.xpipe.app.util.GuiDialog;
import io.xpipe.app.util.HostAddress;
import io.xpipe.ext.base.host.AbstractHostStore;
import io.xpipe.ext.base.host.HostAddressGatewayStore;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.util.List;

public class CustomServiceStoreProvider extends AbstractServiceStoreProvider {

    @Override
    public DataStoreEntryRef<?> getSyntheticParent(DataStoreEntry store) {
        var c = (CustomServiceStore) store.getStore();
        if (c.getHost() == null || c.getHost().getStore() instanceof AbstractHostStore) {
            return null;
        }

        return super.getSyntheticParent(store);
    }

    @Override
    public DataStoreEntryRef<?> getDisplayParent(DataStoreEntry store) {
        var c = (CustomServiceStore) store.getStore();
        if (c.getHost() != null && c.getHost().getStore() instanceof AbstractHostStore) {
            return c.getHost();
        }

        return super.getDisplayParent(store);
    }

    @Override
    public int getOrderPriority() {
        return -1;
    }

    @Override
    public DataStoreCreationCategory getCreationCategory() {
        return DataStoreCreationCategory.SERVICE;
    }

    @Override
    public GuiDialog guiDialog(StoreCreationModel model, Property<DataStore> store) {
        CustomServiceStore st = store.getValue().asNeeded();

        var comboHost = new SimpleObjectProperty<>(StoreComboChoiceComp.ComboValue.of(st.getAddress(), st.getHost()));
        var gateway = new SimpleObjectProperty<>(st.getGateway());
        var hideGateway = BindingsHelper.map(comboHost, c -> c == null || c.getRef() != null);
        comboHost.addListener((obs, o, n) -> {
            if (n != null && n.getRef() != null) {
                gateway.setValue(null);
            }
        });

        var localPort = new SimpleObjectProperty<>(st.getLocalPort());
        var remotePort = new SimpleObjectProperty<>(st.getRemotePort());
        var serviceProtocolType = new SimpleObjectProperty<>(st.getServiceProtocolType());
        serviceProtocolType.addListener((obs, o, n) -> {
            // Editing the path also creates a new value of the same type, which should not fill a cleared port again
            if (remotePort.get() != null || n == null || (o != null && o.getClass() == n.getClass())) {
                return;
            }

            if (n instanceof ServiceProtocolType.Http) {
                remotePort.set(80);
            } else if (n instanceof ServiceProtocolType.Https) {
                remotePort.set(443);
            }
        });
        var tunnelToLocalhost =
                new SimpleBooleanProperty(st.getTunnelToLocalhost() != null ? st.getTunnelToLocalhost() : true);
        var hideTunnelToLocalhost = Bindings.createBooleanBinding(
                () -> {
                    return comboHost.get() == null
                            || comboHost.get().getRef() == null
                            || (comboHost.get().getRef().getStore() instanceof HostAddressGatewayStore g
                                    && g.getTunnelGateway() != null
                                    && !(g.getTunnelGateway().getStore() instanceof LocalStore));
                },
                comboHost);
        var hideLocalPort = Bindings.createBooleanBinding(
                () -> {
                    if (comboHost.get() == null) {
                        return true;
                    }

                    // Manual addresses are only tunneled through a gateway, regardless of the toggle
                    if (comboHost.get().getRef() == null) {
                        return gateway.get() == null;
                    }

                    return !tunnelToLocalhost.get();
                },
                comboHost,
                gateway,
                tunnelToLocalhost);

        var hostChoice = new StoreComboChoiceComp<>(
                hostStore -> {
                    HostAddress addr = hostStore.getHostAddress();
                    return addr != null && !addr.isEmpty() ? addr.get() : null;
                },
                model.getExistingEntry(),
                comboHost,
                HostAddressStore.class,
                n -> true,
                StoreViewState.get().getAllConnectionsCategory(),
                false);
        var gatewayChoice = new StoreChoiceComp<>(
                model.getExistingEntry(),
                gateway,
                NetworkTunnelStore.class,
                ref -> !ref.get().equals(DataStorage.get().local()),
                StoreViewState.get().getAllConnectionsCategory(),
                true,
                DataStoreCreationCategory.HOST);

        var q = new OptionsBuilder()
                .nameAndDescription("serviceHost")
                .addComp(hostChoice, comboHost)
                .nonNull()
                .nameAndDescription("gateway")
                .addComp(gatewayChoice, gateway)
                .hide(hideGateway)
                .nameAndDescription("serviceRemotePort")
                .addInteger(remotePort)
                .nonNull()
                .sub(ServiceProtocolTypeHelper.choice(serviceProtocolType), serviceProtocolType)
                .nonNull()
                .nameAndDescription("tunnelToLocalhost")
                .addToggle(tunnelToLocalhost)
                .hide(hideTunnelToLocalhost)
                .nameAndDescription("serviceLocalPort")
                .addInteger(localPort)
                .hide(hideLocalPort)
                .bind(
                        () -> {
                            return CustomServiceStore.builder()
                                    .address(
                                            comboHost.get() != null
                                                    ? comboHost.get().getManualHost()
                                                    : null)
                                    .host(
                                            comboHost.get() != null
                                                    ? comboHost.get().getRef()
                                                    : null)
                                    .gateway(gateway.get())
                                    .localPort(localPort.get())
                                    .remotePort(remotePort.get())
                                    .serviceProtocolType(serviceProtocolType.get())
                                    .tunnelToLocalhost(tunnelToLocalhost.get())
                                    .build();
                        },
                        store);
        return q.buildDialog();
    }

    @Override
    public DataStore defaultStore(DataStoreCategory category) {
        return CustomServiceStore.builder().build();
    }

    @Override
    public String getId() {
        return "customService";
    }

    @Override
    public List<Class<?>> getStoreClasses() {
        return List.of(CustomServiceStore.class);
    }
}
