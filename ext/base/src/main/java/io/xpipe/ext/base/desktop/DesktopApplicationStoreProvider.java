package io.xpipe.ext.base.desktop;

import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.creation.StoreCreationModel;
import io.xpipe.app.hub.entry.StoreEntryBadge;
import io.xpipe.app.hub.entry.StoreEntryInformation;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.hub.section.StoreSection;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreCategory;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.DataStoreProvider;
import io.xpipe.app.store.DataStoreUsageCategory;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.FailableRunnable;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.GuiDialog;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.Property;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;

import java.util.List;

public class DesktopApplicationStoreProvider implements DataStoreProvider {

    @Override
    public DocumentationLink getHelpLink() {
        return DocumentationLink.DESKTOP_APPLICATIONS;
    }

    @Override
    public FailableRunnable<Exception> launch(DataStoreEntry store) {
        return () -> {
            DesktopApplicationStore s = store.getStore().asNeeded();
            var baseEntry = s.getDesktop().get();
            var baseActivate = baseEntry.getProvider().activateAction(baseEntry);
            if (baseActivate != null) {
                baseActivate.run();
            }
            if (!s.getDesktop().getStore().supportsDesktopAccess()) {
                throw ErrorEventFactory.expected(new IllegalStateException(
                        "Connection " + baseEntry.getName() + " does not support desktop access"));
            }
            s.getDesktop().getStore().runDesktopApplication(DataStorage.get().getStoreEntryDisplayName(store), s);
        };
    }

    @Override
    public FailableRunnable<Exception> launchBrowser(
            BrowserFullSessionModel sessionModel, DataStoreEntry store, BooleanProperty busy) {
        return () -> {
            if (busy != null) {
                try (var ignored = new BooleanScope(busy).start()) {
                    launch(store).run();
                }
            } else {
                launch(store).run();
            }
        };
    }

    @Override
    public DataStoreCreationCategory getCreationCategory() {
        return DataStoreCreationCategory.DESKTOP;
    }

    @Override
    public DataStoreUsageCategory getUsageCategory() {
        return DataStoreUsageCategory.DESKTOP;
    }

    @Override
    public DataStoreEntryRef<?> getDisplayParent(DataStoreEntry store) {
        DesktopApplicationStore s = store.getStore().asNeeded();
        return s.getDesktop();
    }

    @Override
    public GuiDialog guiDialog(StoreCreationModel model, Property<DataStore> store) {
        DesktopApplicationStore st = (DesktopApplicationStore) store.getValue();
        var host = new SimpleObjectProperty<>(st.getDesktop());
        var path = new SimpleStringProperty(st.getPath() != null ? st.getPath().toString() : null);
        var args = new SimpleStringProperty(st.getArguments());
        return new OptionsBuilder()
                .nameAndDescription("desktopBase")
                .addComp(
                        new StoreChoiceComp<>(
                                model.getExistingEntry(),
                                host,
                                DesktopBaseStore.class,
                                desktopStoreDataStoreEntryRef ->
                                        desktopStoreDataStoreEntryRef.getStore().supportsDesktopAccess(),
                                StoreViewState.get().getAllConnectionsCategory(),
                                DataStoreCreationCategory.DESKTOP),
                        host)
                .nonNull()
                .nameAndDescription("desktopApplicationPath")
                .addString(path)
                .nonNull()
                .nameAndDescription("desktopApplicationArguments")
                .addString(args)
                .bind(
                        () -> {
                            return DesktopApplicationStore.builder()
                                    .desktop(host.get())
                                    .path(FilePath.parse(path.get() != null ? path.get().strip() : null))
                                    .arguments(args.get())
                                    .build();
                        },
                        store)
                .buildDialog();
    }

    @Override
    public String getDisplayIconFileName(DataStore store) {
        return "base:desktopApplication_icon.svg";
    }

    @Override
    public int getOrderPriority() {
        return 2;
    }

    @Override
    public DataStore defaultStore(DataStoreCategory category) {
        return DesktopApplicationStore.builder().build();
    }

    @Override
    public String getId() {
        return "desktopApplication";
    }

    @Override
    public List<Class<?>> getStoreClasses() {
        return List.of(DesktopApplicationStore.class);
    }

    @Override
    public StoreEntryInformation buildInformation(StoreSection section) {
        var st = (DesktopApplicationStore) section.getEntry().getStore();
        return StoreEntryInformation.of(
                StoreEntryBadge.ofCommand(st.getPath() + (st.getArguments() != null ? " " + st.getArguments() : "")));
    }
}
