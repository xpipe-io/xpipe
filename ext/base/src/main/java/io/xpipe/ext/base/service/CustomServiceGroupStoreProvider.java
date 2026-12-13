package io.xpipe.ext.base.service;

import io.xpipe.app.storage.DataStoreCategory;
import io.xpipe.app.store.DataStore;

import java.util.List;

public class CustomServiceGroupStoreProvider extends AbstractServiceGroupStoreProvider {

    @Override
    public DataStore defaultStore(DataStoreCategory category) {
        return CustomServiceGroupStore.builder().build();
    }

    @Override
    public String getId() {
        return "customServiceGroup";
    }

    @Override
    public List<Class<?>> getStoreClasses() {
        return List.of(CustomServiceGroupStore.class);
    }
}
