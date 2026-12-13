package io.xpipe.ext.base.identity;

import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppLayoutModel;
import io.xpipe.app.hub.creation.StoreCreationModel;
import io.xpipe.app.hub.entry.StoreEntryWrapper;
import io.xpipe.app.identity.KeyFileIdentityStrategy;
import io.xpipe.app.identity.NoIdentityStrategy;
import io.xpipe.app.identity.SshIdentityStrategy;
import io.xpipe.app.identity.SshIdentityStrategyChoiceConfig;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.platform.Validator;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.prefs.DataStorageAccessType;
import io.xpipe.app.secret.*;
import io.xpipe.app.storage.*;
import io.xpipe.app.store.DataStore;
import io.xpipe.app.util.*;

import javafx.beans.property.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

public class SyncedIdentityStoreProvider extends IdentityStoreProvider {

    @Override
    public boolean allowCreation() {
        return DataStorageSyncHandler.getInstance().getSettings().isEnabled();
    }

    @Override
    public UUID getTargetCategory(DataStore store, UUID target) {
        var cat = DataStorage.get().getStoreCategoryIfPresent(target).orElseThrow();
        var inSynced = DataStorage.get().getCategoryParentHierarchy(cat).stream()
                .anyMatch(dataStoreCategory ->
                        dataStoreCategory.getUuid().equals(DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID));
        return inSynced ? target : DataStorage.SYNCED_IDENTITIES_CATEGORY_UUID;
    }

    @Override
    public GuiDialog guiDialog(StoreCreationModel model, Property<DataStore> store) {
        SyncedIdentityStore st = (SyncedIdentityStore) store.getValue();

        var user = new SimpleStringProperty(st.getUsername().get());
        var pass = new SimpleObjectProperty<>(st.getPassword());
        var identity = new SimpleObjectProperty<>(st.getSshIdentity());
        var scope = new SimpleObjectProperty<>(st.getAccessScope());

        var sshIdentityChoiceConfig = SshIdentityStrategyChoiceConfig.builder()
                .allowKeyFileSync(true)
                .scopeCheck(() -> scope.get())
                .build();

        var passwordChoice = OptionsChoiceBuilder.builder()
                .allowNull(false)
                .property(pass)
                .customConfiguration(
                        SecretStrategyChoiceConfig.builder().allowNone(true).build())
                .available(SecretRetrievalStrategy.getClasses())
                .build()
                .build();

        var roleBased = DataStorageAccessHandler.getInstance().isAccessRestricted()
                && DataStorageAccessHandler.getInstance().getType() == DataStorageAccessType.ROLE;
        var options = new OptionsBuilder()
                .nameAndDescription("username")
                .addString(user)
                .name("passwordAuthentication")
                .description("passwordAuthenticationDescription")
                .sub(passwordChoice, pass)
                .name("keyAuthentication")
                .description("keyAuthenticationDescription")
                .documentationLink(DocumentationLink.SSH_KEYS)
                .sub(IdentityChoiceBuilder.keyAuthChoice(identity, sshIdentityChoiceConfig, true), identity)
                .check(val -> Validator.create(val, AppI18n.observable("keyNotSynced"), identity, i -> {
                    var wrong = i instanceof KeyFileIdentityStrategy f
                            && f.getFile() != null
                            && !f.getFile().isInDataDirectory();
                    return !wrong;
                }))
                .name(roleBased ? "identityPerRole" : "identityPerRoleDisabled")
                .description("identityPerRoleDescription")
                .addComp(new DataStoreAccessScopeComp(scope), scope)
                .nonNull()
                .check(validator -> Validator.scopeValid(validator, scope))
                .bind(
                        () -> {
                            return SyncedIdentityStore.builder()
                                    .username(user.get())
                                    .password(
                                            st.getEncryptedPassword() != null
                                                    ? st.getEncryptedPassword().with(pass.get(), scope.get())
                                                    : OptionalEncryptedValue.of(pass.get(), scope.get()))
                                    .sshIdentity(
                                            st.getEncryptedSshIdentity() != null
                                                    ? st.getEncryptedSshIdentity()
                                                            .with(identity.get(), scope.get())
                                                    : OptionalEncryptedValue.of(identity.get(), scope.get()))
                                    .accessScope(scope.get())
                                    .build();
                        },
                        store);
        // The synced key file is only updated once the identity is saved, as a cancelled dialog must not change it
        return new GuiDialog(options, entry -> {
            if (entry.getStore() instanceof SyncedIdentityStore saved
                    && !saved.getAccessScope().equals(st.getAccessScope())) {
                applyScopeToKeyFile(saved);
            }
        });
    }

    private void applyScopeToKeyFile(SyncedIdentityStore store) {
        if (!(store.getSshIdentity() instanceof KeyFileIdentityStrategy f)
                || f.getFile() == null
                || !f.getFile().isInDataDirectory()) {
            return;
        }

        var source = Path.of(f.getFile().toAbsoluteFilePath(null).toString());
        var target = DataStorage.get()
                .getDataDir()
                .resolve("keys", f.getFile().toAbsoluteFilePath(null).getFileName());
        DataStorageSyncHandler.getInstance().addDataFile(source, target, store.getAccessScope());

        for (var candidate : SshIdentityStrategy.getPublicKeyPathCandidates(FilePath.of(source))) {
            var pub = candidate.asLocalPath();
            if (Files.exists(pub)) {
                var pubTarget =
                        DataStorage.get().getDataDir().resolve("keys", pub.getFileName().toString());
                DataStorageSyncHandler.getInstance().addDataFile(pub, pubTarget, store.getAccessScope());
            }
        }

        if (!DataStorageSyncHandler.getInstance().supportsSync()) {
            PlatformThread.runLaterIfNeeded(() -> {
                AppLayoutModel.get().selectSettings();
                AppPrefs.get().selectCategory("vaultSync");
            });
        }
    }

    @Override
    public String summaryString(StoreEntryWrapper wrapper) {
        if (!wrapper.getEntry().getAccessScope().isAccessSubRestricted()) {
            return super.summaryString(wrapper);
        }

        return (DataStorageAccessHandler.getInstance().getType() == DataStorageAccessType.ROLE
                ? AppI18n.get("roleIdentity")
                : AppI18n.get("userIdentity"));
    }

    @Override
    public DataStore defaultStore(DataStoreCategory category) {
        return SyncedIdentityStore.builder()
                .password(OptionalEncryptedValue.of(new SecretNoneStrategy(), DataStoreAccessScope.encryption()))
                .sshIdentity(OptionalEncryptedValue.of(new NoIdentityStrategy(), DataStoreAccessScope.encryption()))
                .accessScope(DataStoreAccessScope.encryption())
                .build();
    }

    @Override
    public String getId() {
        return "syncedIdentity";
    }

    @Override
    public List<Class<?>> getStoreClasses() {
        return List.of(SyncedIdentityStore.class);
    }
}
