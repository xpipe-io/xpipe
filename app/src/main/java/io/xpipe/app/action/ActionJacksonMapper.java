package io.xpipe.app.action;

import io.xpipe.app.hub.action.*;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.UuidHelper;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;

public class ActionJacksonMapper {

    @SuppressWarnings("unchecked")
    public static <T extends AbstractAction> T parse(JsonNode tree) {
        if (!tree.isObject()) {
            return null;
        }

        var id = tree.get("id");
        if (id == null || !id.isString()) {
            return null;
        }

        var provider = ActionProvider.ALL.stream()
                .filter(actionProvider -> id.stringValue().equals(actionProvider.getId()))
                .findFirst();
        if (provider.isEmpty()) {
            return null;
        }

        var clazz = provider.get().getActionClass();
        if (clazz.isEmpty()) {
            return null;
        }

        var object = (ObjectNode) tree.deepCopy();
        var ref = object.get("ref");

        // URLs unwrap single-element lists, so a multi action with one ref arrives as a plain value
        if (ref != null && !ref.isArray() && MultiStoreAction.class.isAssignableFrom(clazz.get())) {
            ref = JsonNodeFactory.instance.arrayNode().add(ref);
        }

        var reader = JacksonMapper.getDefault()
                .readerFor(clazz.get())
                .with(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY);

        if (ref != null && !ref.isArray() && StoreAction.class.isAssignableFrom(clazz.get())) {
            validateRef(provider.get(), ref);
            var action = reader.readValue(object);
            return (T) action;
        }

        var makeBatch = ref != null && ref.isArray() && !MultiStoreAction.class.isAssignableFrom(clazz.get());
        if (makeBatch) {
            if (ref.size() == 0) {
                return null;
            }

            // The parallel flag belongs to the batch, not to the individual actions
            var parallelNode = object.remove("parallel");
            var parallel = parallelNode != null && parallelNode.asBoolean();

            var batchActions = new ArrayList<StoreAction<DataStore>>();
            object.remove("ref");
            for (JsonNode batchRef : ref) {
                validateRef(provider.get(), batchRef);
                object.set("ref", batchRef);
                var action = reader.readValue(object);
                batchActions.add((StoreAction<DataStore>) action);
            }
            return (T) BatchStoreAction.builder()
                    .actions(batchActions)
                    .parallel(parallel)
                    .build();
        }

        var makeMulti = ref != null && ref.isArray() && MultiStoreAction.class.isAssignableFrom(clazz.get());
        if (makeMulti) {
            for (JsonNode singleRef : ref) {
                validateRef(provider.get(), singleRef);
            }
            object.remove("ref");
            object.set("refs", ref);
            var action = reader.readValue(object);
            return (T) action;
        }

        return null;
    }

    private static void validateRef(ActionProvider provider, JsonNode node) {
        if (!node.isString()) {
            throw ErrorEventFactory.expected(new IllegalArgumentException("Invalid store id: " + node));
        }

        var ref = node.stringValue();
        var uuid = UuidHelper.parse(ref);
        if (uuid.isEmpty()) {
            throw ErrorEventFactory.expected(new IllegalArgumentException("Invalid store id: " + ref));
        }

        var entry = DataStorage.get().getStoreEntryIfPresent(uuid.get());
        if (entry.isEmpty()) {
            throw ErrorEventFactory.expected(new IllegalArgumentException("Store not found for id: " + ref));
        }

        if (!entry.get().getValidity().isUsable()) {
            throw ErrorEventFactory.expected(new IllegalArgumentException(
                    "Store " + DataStorage.get().getStorePath(entry.get()) + " is incomplete"));
        }

        if (!isApplicable(provider, entry.get())) {
            throw ErrorEventFactory.expected(new IllegalArgumentException(
                    "Store " + DataStorage.get().getStorePath(entry.get()) + " is not applicable for action type"));
        }
    }

    public static boolean isApplicable(ActionProvider provider, DataStoreEntry entry) {
        if (provider instanceof HubLeafProvider<?> l
                && (!l.getApplicableClass().isAssignableFrom(entry.getStore().getClass())
                        || !l.isApplicable(entry.ref()))) {
            return false;
        }

        if (provider instanceof BatchHubProvider<?> h
                && (!h.getApplicableClass().isAssignableFrom(entry.getStore().getClass())
                        || !h.isActive(entry.ref())
                        || !h.isApplicable(entry.ref()))) {
            return false;
        }

        return true;
    }

    public static ObjectNode write(AbstractAction value) {
        if (value instanceof BatchStoreAction<?> b) {
            var arrayNode = JsonNodeFactory.instance.arrayNode();
            b.getActions().stream()
                    .map(a -> {
                        var tree = (ObjectNode) JacksonMapper.getDefault().valueToTree(a);
                        return tree.get("ref");
                    })
                    .forEach(n -> arrayNode.add(n));
            var tree = (ObjectNode)
                    JacksonMapper.getDefault().valueToTree(b.getActions().getFirst());
            tree.set("ref", arrayNode);
            tree.put("id", b.getActions().getFirst().getId());
            if (b.isParallel()) {
                tree.put("parallel", true);
            }
            return tree;
        }

        var tree = (ObjectNode) JacksonMapper.getDefault().valueToTree(value);
        var treeCopy = JsonNodeFactory.instance.objectNode();
        treeCopy.put("id", value.getId());
        tree.properties().forEach(p -> {
            treeCopy.set(p.getKey(), p.getValue());
        });

        if (value instanceof MultiStoreAction<?>) {
            var refs = treeCopy.get("refs");
            treeCopy.remove("refs");
            treeCopy.set("ref", refs);
            return treeCopy;
        }

        return treeCopy;
    }
}
