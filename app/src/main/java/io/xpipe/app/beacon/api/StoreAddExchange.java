package io.xpipe.app.beacon.api;

import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.beacon.BeaconInterface;
import io.xpipe.app.beacon.BeaconRequestHandler;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreProvider;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.ValidationException;

import com.sun.net.httpserver.HttpExchange;
import lombok.Builder;
import lombok.NonNull;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

public class StoreAddExchange extends BeaconInterface<StoreAddExchange.Request> {

    @Override
    public String getPath() {
        return "/store/add";
    }

    @Override
    public List<String> getPathAliases() {
        return List.of("/connection/add");
    }

    @Override
    public Object handle(HttpExchange exchange, Request msg) throws Throwable {
        DataStore store;
        try {
            store = JacksonMapper.getDefault().treeToValue(msg.getData(), DataStore.class);
        } catch (JacksonException ex) {
            throw new BeaconClientException(
                    "Unable to parse store data: " + BeaconRequestHandler.formatRequestParseError(ex));
        }
        if (store == null) {
            throw new BeaconClientException("Unable to parse store data into valid store");
        }

        var category = msg.getCategory() != null
                ? DataStorage.get()
                        .getStoreCategoryIfPresent(msg.getCategory())
                        .orElseThrow(() ->
                                new BeaconClientException("Category with id " + msg.getCategory() + " does not exist"))
                : null;

        var foundStore = DataStorage.get().getStoreEntryIfPresent(store, false);
        if (foundStore.isPresent()) {
            return Response.builder().store(foundStore.get().getUuid()).build();
        }

        var foundName = DataStorage.get().getStoreEntries().stream()
                .filter(e -> e.getName().equalsIgnoreCase(msg.getName()))
                .filter(e -> category == null || category.getUuid().equals(e.getCategoryUuid()))
                .findFirst();
        // Only allow updates for the same type of store
        var updatedEntry = foundName.filter(e ->
                e.getStore() != null && e.getStore().getClass().equals(store.getClass()));

        var entry = DataStoreEntry.createNew(msg.getName(), store);
        entry.setCategoryUuid(
                updatedEntry.isPresent()
                        ? updatedEntry.get().getCategoryUuid()
                        : category != null
                                ? category.getUuid()
                                : DataStorage.get()
                                        .getTargetCategory(DataStoreProvider.byStore(store), store, null)
                                        .getUuid());
        // Updates have to be validated in the same way as new entries before they replace the existing store
        try {
            DataStorage.get().addStoreEntryInProgress(entry);
            if (msg.getValidate()) {
                entry.validateOrThrow();
            } else {
                store.checkComplete();
            }
        } catch (Throwable ex) {
            if (ex instanceof ValidationException) {
                ErrorEventFactory.expected(ex);
            } else if (ex instanceof StackOverflowError) {
                // Cycles in connection graphs can fail hard but are expected
                ErrorEventFactory.expected(ex);
            }
            throw ex;
        } finally {
            DataStorage.get().removeStoreEntryInProgress(entry);
        }

        if (updatedEntry.isPresent()) {
            DataStorage.get().updateEntryStore(updatedEntry.get(), store);
            return Response.builder().store(updatedEntry.get().getUuid()).build();
        }

        DataStorage.get().addStoreEntryIfNotPresent(entry);

        // Explicitly assign category
        if (category != null) {
            DataStorage.get().moveEntryToCategory(entry, category);
        }

        return Response.builder().store(entry.getUuid()).build();
    }

    @Override
    public Object getSynchronizationObject() {
        return DataStorage.get();
    }

    @Jacksonized
    @Builder
    @Value
    public static class Request {
        @NonNull
        String name;

        @NonNull
        JsonNode data;

        @NonNull
        Boolean validate;

        UUID category;
    }

    @Jacksonized
    @Builder
    @Value
    public static class Response {
        @NonNull
        UUID store;
    }
}
