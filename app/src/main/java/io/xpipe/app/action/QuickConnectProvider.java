package io.xpipe.app.action;

import io.xpipe.app.hub.action.impl.OpenHubMenuLeafProvider;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.DataStore;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public interface QuickConnectProvider extends ActionProvider {

    static List<QuickConnectProvider> getAll() {
        return ActionProvider.ALL.stream()
                .map(actionProvider -> actionProvider instanceof QuickConnectProvider qcp ? qcp : null)
                .filter(Objects::nonNull)
                .toList();
    }

    static Optional<QuickConnectProvider> find(String input) {
        var lower = input.toLowerCase(Locale.ROOT);
        return ActionProvider.ALL.stream()
                .filter(actionProvider -> {
                    if (!(actionProvider instanceof QuickConnectProvider qcp)) {
                        return false;
                    }

                    var name = qcp.getName().toLowerCase(Locale.ROOT);
                    if (!lower.startsWith(name)) {
                        return false;
                    }

                    return lower.length() == name.length() || Character.isWhitespace(lower.charAt(name.length()));
                })
                .findFirst()
                .map(qcp -> (QuickConnectProvider) qcp);
    }

    String getName();

    Optional<DataStoreEntry> findExisting(DataStore store);

    DataStore createStore(String arguments, DataStore existing);

    String getPlaceholder();

    String getTemplate();

    boolean skipDialogIfPossible();

    default void open(DataStoreEntry e) {
        OpenHubMenuLeafProvider.Action.builder().ref(e.ref()).build().executeSync();
    }
}
