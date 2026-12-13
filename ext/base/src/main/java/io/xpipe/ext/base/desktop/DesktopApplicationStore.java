package io.xpipe.ext.base.desktop;

import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.store.DataStoreDependencies;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import lombok.extern.jackson.Jacksonized;

import java.util.List;

@Value
@SuperBuilder
@Jacksonized
@JsonTypeName("desktopApplication")
public class DesktopApplicationStore implements DataStore {

    DataStoreEntryRef<DesktopBaseStore> desktop;
    FilePath path;
    String arguments;

    @Override
    public List<DataStoreEntryRef<?>> getDependencies() {
        return DataStoreDependencies.of(desktop);
    }

    @Override
    public void checkComplete() throws Throwable {
        Validators.nonNull(desktop);
        Validators.isType(desktop, DesktopBaseStore.class);
        desktop.checkComplete();
        if (!desktop.getStore().supportsDesktopAccess()) {
            throw new ValidationException("Connection " + desktop.get().getName() + " does not support desktop access");
        }
        Validators.nonNull(path);
    }
}
