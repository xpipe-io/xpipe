package io.xpipe.app.storage;

import io.xpipe.app.store.DataStore;
import io.xpipe.app.util.ValidationException;

import lombok.NonNull;

import java.util.Objects;

public class DataStoreEntryRef<T extends DataStore> {

    @NonNull
    private final DataStoreEntry entry;

    public DataStoreEntryRef(@NonNull DataStoreEntry entry) {
        this.entry = entry;
    }

    @Override
    public int hashCode() {
        return entry.getUuid().hashCode();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof DataStoreEntryRef<?> that)) {
            return false;
        }
        return Objects.equals(entry.getUuid(), that.entry.getUuid());
    }

    @Override
    public String toString() {
        return entry.getUuid().toString() + " / " + entry.getName();
    }

    public void checkComplete() throws Throwable {
        var store = getStore();
        if (store == null) {
            return;
        }

        // Checking the store of an entry on a cycle would recurse endlessly
        if (DataStorage.get() != null) {
            DataStorage.get().checkNoDependencyCycle(entry);
        }

        try {
            store.checkComplete();
        } catch (ValidationException e) {
            throw withSourceName(e);
        }
    }

    public ValidationException withSourceName(ValidationException e) {
        if (e.getMessage() == null) {
            return e;
        }

        // Not passed as the cause, as the error display would otherwise also show the original message
        var wrapped = new ValidationException(entry.getName() + ": " + e.getMessage());
        wrapped.setStackTrace(e.getStackTrace());
        return wrapped;
    }

    public DataStoreEntry get() {
        return entry;
    }

    public T getStore() {
        return entry.getStore() != null ? entry.getStore().asNeeded() : null;
    }

    @SuppressWarnings("unchecked")
    public <S extends DataStore> DataStoreEntryRef<S> asNeeded() {
        return (DataStoreEntryRef<S>) this;
    }
}
