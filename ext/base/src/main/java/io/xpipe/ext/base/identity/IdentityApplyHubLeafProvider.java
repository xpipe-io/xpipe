package io.xpipe.ext.base.identity;

import io.xpipe.app.action.AbstractAction;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.hub.action.HubLeafProvider;
import io.xpipe.app.hub.action.StoreAction;
import io.xpipe.app.hub.action.StoreActionCategory;
import io.xpipe.app.hub.creation.StoreCreationDialog;
import io.xpipe.app.identity.NoIdentityStrategy;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.storage.DataStoreEntryRef;

import javafx.beans.value.ObservableValue;

import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

public class IdentityApplyHubLeafProvider implements HubLeafProvider<IdentityStore> {

    @Override
    public StoreActionCategory getCategory() {
        return StoreActionCategory.OPEN;
    }

    @Override
    public boolean isMajor() {
        return true;
    }

    @Override
    public boolean isApplicable(DataStoreEntryRef<IdentityStore> o) {
        if (o.getStore() instanceof GroupIdentityStore) {
            return false;
        }

        return o.getStore().getSshIdentity() == null
                || o.getStore().getSshIdentity().supportsIdentityApply();
    }

    @Override
    public ObservableValue<String> getName(DataStoreEntryRef<IdentityStore> store) {
        return AppI18n.observable("applyIdentityToHost");
    }

    @Override
    public LabelGraphic getIcon(DataStoreEntryRef<IdentityStore> store) {
        return new LabelGraphic.IconGraphic("mdi2e-export");
    }

    @Override
    public Class<?> getApplicableClass() {
        return IdentityStore.class;
    }

    @Override
    public AbstractAction createAction(DataStoreEntryRef<IdentityStore> ref) {
        return Action.builder().ref(ref).build();
    }

    @Override
    public String getId() {
        return "applyIdentity";
    }

    @Jacksonized
    @SuperBuilder
    public static class Action extends StoreAction<IdentityStore> {

        @Override
        public void executeImpl() {
            if (ref.getStore().getSshIdentity() != null
                    && !(ref.getStore().getSshIdentity() instanceof NoIdentityStrategy)
                    && ref.getStore().getSshIdentity().getPublicKeyStrategy() == null) {
                AppDialog.information("identityApplyMissingPublicKey");
                var toEdit = ref.getStore().getCustomEditTarget();
                if (toEdit == null) {
                    toEdit = ref;
                }
                StoreCreationDialog.showEdit(toEdit.get());
                return;
            }

            IdentityApplyDialog.show(ref);
        }
    }
}
