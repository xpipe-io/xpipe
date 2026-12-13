package io.xpipe.ext.base.host;

import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.creation.StoreCreationModel;
import io.xpipe.app.hub.entry.StoreEntryBadge;
import io.xpipe.app.hub.entry.StoreEntryInformation;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.hub.section.StoreSection;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStoreCategory;
import io.xpipe.app.store.*;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.GuiDialog;

import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;

import java.util.List;

public class AbstractHostStoreProvider implements CountGroupStoreProvider {

    @Override
    public DocumentationLink getHelpLink() {
        return DocumentationLink.ABSTRACT_HOSTS;
    }

    @Override
    public int getOrderPriority() {
        return 2;
    }

    @Override
    public DataStoreCreationCategory getCreationCategory() {
        return DataStoreCreationCategory.NETWORK;
    }

    @Override
    public DataStoreUsageCategory getUsageCategory() {
        return DataStoreUsageCategory.GROUP;
    }

    @Override
    public GuiDialog guiDialog(StoreCreationModel model, Property<DataStore> store) {
        AbstractHostStore st = store.getValue().asNeeded();

        var host = new SimpleObjectProperty<>(st.getHost());
        var gateway = new SimpleObjectProperty<>(st.getTunnelGateway());

        return new OptionsBuilder()
                .sub(HostAddressChoice.builder()
                        .nameKey("abstractHostAddress")
                        .addressProperty(host)
                        .allowMutation(true)
                        .allowMultiple(true)
                        .build()
                        .build())
                .nameAndDescription("abstractHostGateway")
                .addComp(
                        new StoreChoiceComp<>(
                                model.getExistingEntry(),
                                gateway,
                                NetworkTunnelStore.class,
                                null,
                                StoreViewState.get().getAllConnectionsCategory(),
                                DataStoreCreationCategory.HOST),
                        gateway)
                .bind(
                        () -> {
                            return AbstractHostStore.builder()
                                    .host(host.getValue())
                                    .gateway(gateway.getValue())
                                    .build();
                        },
                        store)
                .buildDialog();
    }

    @Override
    public StoreEntryInformation buildInformation(StoreSection section) {
        var st = (AbstractHostStore) section.getEntry().getStore();
        return StoreEntryInformation.of(StoreEntryBadge.ofStaticAddress(st.getHost() != null ? st.getHost().get() : null));
    }

    @Override
    public String getDisplayIconFileName(DataStore store) {
        return "base:abstractHost_icon.svg";
    }

    @Override
    public DataStore defaultStore(DataStoreCategory category) {
        return AbstractHostStore.builder().build();
    }

    @Override
    public String getId() {
        return "abstractHost";
    }

    @Override
    public List<Class<?>> getStoreClasses() {
        return List.of(AbstractHostStore.class);
    }

    @Override
    public String getCountTranslationKey() {
        return "Connection";
    }
}
