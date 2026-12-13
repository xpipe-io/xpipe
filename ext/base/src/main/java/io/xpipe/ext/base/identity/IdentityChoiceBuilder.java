package io.xpipe.ext.base.identity;

import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.ButtonComp;
import io.xpipe.app.comp.base.InputGroupComp;
import io.xpipe.app.comp.base.ModalButton;
import io.xpipe.app.comp.base.ModalOverlay;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.window.AppDialog;
import io.xpipe.app.ext.AuthModuleProvider;
import io.xpipe.app.ext.ProcModuleProvider;
import io.xpipe.app.identity.SshIdentityStrategy;
import io.xpipe.app.identity.SshIdentityStrategyChoiceConfig;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.secret.OptionalEncryptedValue;
import io.xpipe.app.secret.SecretRetrievalStrategy;
import io.xpipe.app.secret.SecretStrategyChoiceConfig;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreAccessScope;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.*;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableValue;

import lombok.Value;

import java.util.List;

@Value
public class IdentityChoiceBuilder {

    ObjectProperty<IdentityValue> identity;
    ObservableBooleanValue syncedBase;
    boolean allowCustomUserInput;
    boolean requireUserInput;
    boolean requirePassword;
    boolean keyInput;
    boolean requireKeyInput;
    boolean allowKeygen;
    String userChoiceTranslationKey;
    ObservableValue<String> passwordChoiceTranslationKey;
    ObservableValue<DataStoreEntryRef<ShellStore>> fileSystem;

    public IdentityChoiceBuilder(
            ObjectProperty<IdentityValue> identity,
            ObservableBooleanValue syncedBase,
            boolean allowCustomUserInput,
            boolean requireUserInput,
            boolean requirePassword,
            boolean keyInput,
            boolean requireKeyInput,
            boolean allowKeygen,
            String userChoiceTranslationKey,
            String passwordChoiceTranslationKey) {
        this(
                identity,
                syncedBase,
                allowCustomUserInput,
                requireUserInput,
                requirePassword,
                keyInput,
                requireKeyInput,
                allowKeygen,
                userChoiceTranslationKey,
                new ReadOnlyStringWrapper(passwordChoiceTranslationKey),
                new ReadOnlyObjectWrapper<>(DataStorage.get().local().ref()));
    }

    public IdentityChoiceBuilder(
            ObjectProperty<IdentityValue> identity,
            ObservableBooleanValue syncedBase,
            boolean allowCustomUserInput,
            boolean requireUserInput,
            boolean requirePassword,
            boolean keyInput,
            boolean requireKeyInput,
            boolean allowKeygen,
            String userChoiceTranslationKey,
            ObservableValue<String> passwordChoiceTranslationKey,
            ObservableValue<DataStoreEntryRef<ShellStore>> fileSystem) {
        this.syncedBase = syncedBase;
        this.identity = identity;
        this.allowCustomUserInput = allowCustomUserInput;
        this.requireUserInput = requireUserInput;
        this.requirePassword = requirePassword;
        this.keyInput = keyInput;
        this.requireKeyInput = requireKeyInput;
        this.allowKeygen = allowKeygen;
        this.userChoiceTranslationKey = userChoiceTranslationKey;
        this.passwordChoiceTranslationKey = passwordChoiceTranslationKey;
        this.fileSystem = fileSystem;

        addSyncCheckListener();
    }

    private void addSyncCheckListener() {
        var lastRef = new SimpleObjectProperty<>(identity.get() instanceof IdentityValue.Ref r ? r.getRef() : null);
        identity.addListener((observable, oldValue, newValue) -> {
            // A refresh clears the identity and sets it again, which should not ask a second time
            if (newValue == null) {
                return;
            }

            var newRef = newValue instanceof IdentityValue.Ref r ? r.getRef() : null;
            var refreshed = newRef != null && newRef.equals(lastRef.get());
            lastRef.set(newRef);
            if (refreshed) {
                return;
            }

            if (DataStorage.get().syncEnabled()
                    && syncedBase.getValue()
                    && newValue instanceof IdentityValue.Ref r
                    && r.unwrap() instanceof LocalIdentityStore) {
                var modal = ModalOverlay.of(
                        "unsyncedIdentityTitle",
                        AppDialog.dialogTextKey("unsyncedIdentityContent").prefWidth(800));
                modal.addButton(new ModalButton(
                        "documentation",
                        () -> {
                            DocumentationLink.IDENTITIES.open();
                        },
                        false,
                        false));
                modal.addButtonBarComp(RegionBuilder.hspacer());
                modal.addButton(new ModalButton(
                        "syncIdentity",
                        () -> {
                            Platform.runLater(() -> {
                                IdentityConvert.syncLocal(r.getRef().asNeeded(), false, updated -> {
                                    Platform.runLater(() -> {
                                        identity.set(null);
                                        identity.set(IdentityValue.Ref.builder()
                                                .ref(updated.asNeeded())
                                                .build());
                                    });
                                });
                            });
                        },
                        true,
                        false));
                modal.addButton(new ModalButton(
                        "convertToMulti",
                        () -> {
                            IdentityConvert.createMulti(r, true, created -> {
                                Platform.runLater(() -> {
                                    identity.set(IdentityValue.Ref.builder()
                                            .ref(created.asNeeded())
                                            .build());
                                });
                            });
                        },
                        true,
                        false));
                modal.addButton(new ModalButton("ignore", null, true, false));
                modal.show();
            }
        });
    }

    public static OptionsBuilder ssh(
            ObjectProperty<IdentityValue> identity, ObservableBooleanValue syncedBase, boolean requireUser) {
        var i = new IdentityChoiceBuilder(
                identity, syncedBase, true, requireUser, true, true, true, false, "identityChoice", "passwordAuthentication");
        return i.build();
    }

    public static OptionsBuilder container(ObjectProperty<IdentityValue> identity, ObservableBooleanValue syncedBase) {
        var i = new IdentityChoiceBuilder(
                identity, syncedBase, true, false, false, false, false, false, "customUsername", "customUsernamePassword");
        return i.build();
    }

    public static OptionsBuilder keyAuthChoice(
            Property<SshIdentityStrategy> identity, SshIdentityStrategyChoiceConfig config, boolean allowKeygen) {
        return OptionsChoiceBuilder.builder()
                .allowNull(false)
                .property(identity)
                .customConfiguration(config)
                .available(AuthModuleProvider.get().getSshIdentityStrategyClasses())
                .transformer(entryComboBox -> {
                    if (!allowKeygen) {
                        return entryComboBox;
                    }

                    var button = new ButtonComp(null, new LabelGraphic.IconGraphic("mdi2k-key-plus"), () -> {
                        ProcModuleProvider.get().showSshKeygenDialog(null, identity);
                    });
                    button.describe(d -> d.nameKey("generateKey"));
                    var comboComp = RegionBuilder.of(() -> entryComboBox);
                    var hbox = new InputGroupComp(List.of(comboComp, button));
                    hbox.setMainReference(comboComp);
                    return hbox.build();
                })
                .build()
                .build();
    }

    public OptionsBuilder build() {
        var user = new SimpleStringProperty();
        var pass = new SimpleObjectProperty<SecretRetrievalStrategy>();
        var identityStrategy = new SimpleObjectProperty<SshIdentityStrategy>();
        var ref = new SimpleObjectProperty<DataStoreEntryRef<IdentityStore>>();
        var inPlaceSelected = ref.isNull();
        var refSelected = ref.isNotNull();

        identity.subscribe(existing -> {
            user.set(
                    existing instanceof IdentityValue.InPlace inPlace
                            ? inPlace.unwrap().getUsername().get()
                            : null);
            pass.set(existing instanceof IdentityValue.InPlace inPlace ? inPlace.unwrap().getPassword() : null);
            identityStrategy.set(
                    existing instanceof IdentityValue.InPlace inPlace ? inPlace.unwrap().getSshIdentity() : null);
            ref.set(existing instanceof IdentityValue.Ref r ? r.getRef() : null);
        });

        var passwordChoice = OptionsChoiceBuilder.builder()
                .allowNull(false)
                .property(pass)
                .customConfiguration(
                        SecretStrategyChoiceConfig.builder().allowNone(true).build())
                .available(SecretRetrievalStrategy.getClasses())
                .build()
                .build();

        var options = new OptionsBuilder()
                .nameAndDescription(userChoiceTranslationKey)
                .documentationLink(DocumentationLink.IDENTITIES)
                .addComp(new IdentitySelectComp(ref, user, pass, identityStrategy, allowCustomUserInput, syncedBase), user)
                .nonNullIf(inPlaceSelected.and(new ReadOnlyBooleanWrapper(requireUserInput)))
                .name(Bindings.createStringBinding(
                        () -> {
                            return AppI18n.get(passwordChoiceTranslationKey.getValue());
                        },
                        passwordChoiceTranslationKey,
                        AppI18n.activeLanguage()))
                .description(Bindings.createStringBinding(
                        () -> {
                            return AppI18n.get(passwordChoiceTranslationKey.getValue() + "Description");
                        },
                        passwordChoiceTranslationKey,
                        AppI18n.activeLanguage()))
                .sub(passwordChoice, pass)
                .nonNullIf(inPlaceSelected.and(new ReadOnlyBooleanWrapper(requirePassword)))
                .hide(refSelected)
                .addProperty(ref);

        var sshIdentityChoiceConfig = SshIdentityStrategyChoiceConfig.builder()
                .allowKeyFileSync(true)
                .scopeCheck(() -> DataStoreAccessScope.encryption())
                .fileSystem(fileSystem)
                .build();

        if (keyInput) {
            options.name("keyAuthentication")
                    .description("keyAuthenticationDescription")
                    .documentationLink(DocumentationLink.SSH_KEYS)
                    .sub(keyAuthChoice(identityStrategy, sshIdentityChoiceConfig, allowKeygen), identityStrategy)
                    .nonNullIf(inPlaceSelected.and(new ReadOnlyBooleanWrapper(requireKeyInput)))
                    .hide(refSelected);
        }
        options.bind(
                () -> {
                    if (ref.get() != null) {
                        return IdentityValue.Ref.builder().ref(ref.get()).build();
                    } else {
                        var u = user.get();
                        var p = OptionalEncryptedValue.of(pass.get(), DataStoreAccessScope.encryption());
                        OptionalEncryptedValue<SshIdentityStrategy> i = keyInput
                                ? OptionalEncryptedValue.of(identityStrategy.get(), DataStoreAccessScope.encryption())
                                : null;
                        if (u == null && p == null && i == null) {
                            return null;
                        }

                        return IdentityValue.InPlace.builder()
                                .identityStore(LocalIdentityStore.builder()
                                        .username(u)
                                        .password(p)
                                        .sshIdentity(i)
                                        .build())
                                .build();
                    }
                },
                identity);
        return options;
    }
}
