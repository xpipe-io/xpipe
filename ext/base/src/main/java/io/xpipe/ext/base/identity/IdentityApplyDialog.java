package io.xpipe.ext.base.identity;

import io.xpipe.app.browser.BrowserFullSessionModel;
import io.xpipe.app.browser.file.BrowserFileOpener;
import io.xpipe.app.comp.BaseRegionBuilder;
import io.xpipe.app.comp.RegionBuilder;
import io.xpipe.app.comp.base.*;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.hub.creation.StoreChoiceComp;
import io.xpipe.app.hub.list.StoreViewState;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.platform.BindingsHelper;
import io.xpipe.app.platform.LabelGraphic;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.PlatformThread;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.DataStoreCreationCategory;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.BooleanScope;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.ThreadHelper;

import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.geometry.Insets;

import atlantafx.base.theme.Styles;
import lombok.Data;

import java.util.List;
import java.util.Locale;

public class IdentityApplyDialog {

    @Data
    private static class SystemState {

        public static SystemState of(ShellControl sc, IdentityStore identity) throws Exception {
            var s = new SystemState();
            s.init(sc, identity);
            return s;
        }

        boolean inAuthorizedKeys;
        boolean userMismatch;
        boolean keyTypeUnsupported;
        boolean keyAuthEnabled;
        boolean keyAuthInMethods;
        boolean passwordAuthEnabled;
        boolean passwordAuthInMethods;
        boolean rootLoginEnabled;
        boolean mightRequireAdministratorAuthorizedKeys;
        boolean caKeysConfigured;

        FilePath configFile;
        FilePath authorizedKeysFile;

        private void init(ShellControl sc, IdentityStore identity) throws Exception {
            var hasPassword =
                    identity.getPassword() != null && identity.getPassword().expectsQuery();
            var hasIdentity = identity.getSshIdentity() != null
                    && identity.getSshIdentity().getPublicKeyStrategy() != null;

            configFile = getSystemConfigPath(sc);
            authorizedKeysFile = getAuthorizedKeysFile(sc);

            var configContent = getSshdConfigContent(sc);
            keyAuthEnabled = isSet(configContent, "PubkeyAuthentication", "yes", true, false);
            passwordAuthEnabled = isSet(configContent, "PasswordAuthentication", "yes", true, false);
            // without-password is the deprecated alias of prohibit-password
            var rootKeyLoginOnly = isSet(configContent, "PermitRootLogin", "prohibit-password", true, false)
                    || isSet(configContent, "PermitRootLogin", "without-password", true, false);
            // A key still works for root if only the password login is prohibited
            var passwordOnly = hasPassword
                    && (identity.getSshIdentity() == null
                            || !identity.getSshIdentity().providesKey());
            rootLoginEnabled = isSet(configContent, "PermitRootLogin", "yes", !passwordOnly, false)
                    || (!passwordOnly && rootKeyLoginOnly);
            keyAuthInMethods = isSet(configContent, "AuthenticationMethods", "publickey", true, false);
            passwordAuthInMethods = isSet(configContent, "AuthenticationMethods", "password", true, false);
            mightRequireAdministratorAuthorizedKeys = sc.getOsType() == OsType.WINDOWS
                    && isSet(configContent, "Match", "Group administrators", false, false)
                    && isSet(configContent, "AuthorizedKeysFile", "administrators_authorized_keys", false, false);
            caKeysConfigured = isSet(configContent, "TrustedUserCaKeys", null, false, false);

            userMismatch = hasIdentity && isUserMismatch(sc, identity);
            if (!hasIdentity) {
                inAuthorizedKeys = true;
                return;
            }

            String[] split;
            try {
                split = identity.getSshIdentity()
                        .getPublicKeyStrategy()
                        .retrievePublicKey()
                        .strip()
                        .split("\\s+");
            } catch (Exception e) {
                if (!userMismatch) {
                    throw e;
                }

                // The mismatch warning should still be shown if the key is not available
                ErrorEventFactory.fromThrowable(e).omit().expected().handle();
                return;
            }
            keyTypeUnsupported = split.length > 1 && isKeyTypeUnsupported(sc, split[0]);

            if (!userMismatch) {
                var authorizedKeysContent = getAuthorizedKeysContent(sc);
                var keyData = split.length > 1 ? split[1] : split[0];

                // The key data is case-sensitive, and can be preceded by options and separated by any whitespace
                inAuthorizedKeys = authorizedKeysContent
                        .lines()
                        .filter(line -> !line.strip().startsWith("#"))
                        .anyMatch(line -> List.of(line.strip().split("\\s+")).contains(keyData));
            }
        }

        // Querying sshd itself requires root, so assume that the installed client has the same version
        private boolean isKeyTypeUnsupported(ShellControl sc, String keyType) throws Exception {
            var supported = sc.command(CommandBuilder.of().add("ssh", "-Q", "key"))
                    .readStdoutIfPossible()
                    .orElse("");
            return !supported.isBlank()
                    && supported.lines().noneMatch(s -> s.strip().equals(keyType));
        }

        // The authorized_keys file of the session user is of no use for an identity of another user
        private boolean isUserMismatch(ShellControl sc, IdentityStore identity) throws Exception {
            var identityUser = identity.getUsername().getFixedUsername();
            if (identityUser.isEmpty()) {
                return false;
            }

            var sessionUser = sc.view().user();
            if (sc.getOsType() != OsType.WINDOWS) {
                return !identityUser.get().equals(sessionUser);
            }

            // Windows users can be specified with their domain
            var name = identityUser.get().replaceFirst("^.*\\\\", "").replaceFirst("@.*$", "");
            return !name.equalsIgnoreCase(sessionUser);
        }

        private FilePath getSystemConfigPath(ShellControl sc) throws Exception {
            if (sc.getOsType() == OsType.WINDOWS) {
                return sc.view().windowsProgramData().join("ssh", "sshd_config");
            }

            return FilePath.of("/etc/ssh/sshd_config");
        }

        private FilePath getAuthorizedKeysFile(ShellControl sc) throws Exception {
            var v = sc.view();
            var authorizedKeysFile = v.userHome().join(".ssh", "authorized_keys");
            return authorizedKeysFile;
        }

        private String getAuthorizedKeysContent(ShellControl sc) throws Exception {
            var v = sc.view();
            var authorizedKeysContent = v.fileExists(authorizedKeysFile) ? v.readTextFile(authorizedKeysFile) : "";
            return authorizedKeysContent;
        }

        private String getSshdConfigContent(ShellControl sc) throws Exception {
            var v = sc.view();
            var configContent = v.fileExists(configFile) ? v.readTextFile(configFile) : "";
            return configContent;
        }

        private boolean isSet(String config, String name, String value, boolean notFoundDef, boolean notSpecifiedDef) {
            var found = config.lines()
                    .filter(s -> {
                        return !s.strip().startsWith("#");
                    })
                    .filter(s -> {
                        return s.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT));
                    })
                    .toList();
            if (found.isEmpty()) {
                return notFoundDef;
            }

            if (value != null) {
                for (String line : found) {
                    var matches = line.toLowerCase(Locale.ROOT).contains(value.toLowerCase(Locale.ROOT));
                    if (matches) {
                        return true;
                    }
                }

                return notSpecifiedDef;
            } else {
                return true;
            }
        }
    }

    private static void addPublicKey(SystemState systemState, ShellControl sc, String publicKey) throws Exception {
        var v = sc.view();
        var authorizedKeysFile = systemState.getAuthorizedKeysFile();
        createSshDirectory(sc, authorizedKeysFile.getParent());
        String authorizedKeysContent;
        if (v.fileExists(authorizedKeysFile)) {
            var text = v.readTextFile(authorizedKeysFile).strip();
            authorizedKeysContent = text.isBlank() ? publicKey + "\n" : text + "\n" + publicKey + "\n";
        } else {
            authorizedKeysContent = publicKey + "\n";
        }
        v.writeTextFile(authorizedKeysFile, authorizedKeysContent);
        if (sc.getOsType() != OsType.WINDOWS) {
            sc.command(CommandBuilder.of().add("chmod", "600").addFile(authorizedKeysFile))
                    .execute();
        }
    }

    private static void createSshDirectory(ShellControl sc, FilePath dir) throws Exception {
        var v = sc.view();
        if (v.directoryExists(dir)) {
            return;
        }

        v.mkdir(dir);
        if (sc.getOsType() != OsType.WINDOWS) {
            // sshd rejects the keys if the umask made the directory writable for others
            sc.command(CommandBuilder.of().add("chmod", "700").addFile(dir)).execute();
        }
    }

    private static BaseRegionBuilder<?, ?> success() {
        var graphic = new LabelGraphic.IconGraphic("mdi2c-checkbox-marked-outline");
        return new LabelComp(AppI18n.observable("valid"), new ReadOnlyObjectWrapper<>(graphic))
                .style(Styles.SUCCESS)
                .fontLg();
    }

    private static BaseRegionBuilder<?, ?> warning() {
        var graphic = new LabelGraphic.IconGraphic("mdi2a-alert-box-outline");
        return new LabelComp(AppI18n.observable("warning"), new ReadOnlyObjectWrapper<>(graphic))
                .style(Styles.WARNING)
                .fontLg();
    }

    private static BaseRegionBuilder<?, ?> fail(BaseRegionBuilder<?, ?> fixComp) {
        var graphic = new LabelGraphic.IconGraphic("mdi2c-close-box-outline");
        var label = new LabelComp(AppI18n.observable("notValid"), new ReadOnlyObjectWrapper<>(graphic))
                .style(Styles.DANGER);
        label.fontLg();
        if (fixComp != null) {
            var hbox = new HorizontalComp(List.of(label, fixComp, RegionBuilder.hspacer()));
            hbox.spacing(10);
            return hbox;
        } else {
            return label;
        }
    }

    private static BaseRegionBuilder<?, ?> createAuthorizedKeysOptions(
            Property<DataStoreEntryRef<ShellStore>> system,
            ObjectProperty<SystemState> systemState,
            IdentityStore identity,
            BooleanProperty busy) {
        var showUserMismatch = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null && s.isUserMismatch();
        });
        var showKeyTypeUnsupported = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null && s.isKeyTypeUnsupported();
        });
        var showAuthorizedHost = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null && !s.isUserMismatch() && s.isInAuthorizedKeys();
        });
        var showAddAuthorizedHost = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null && !s.isUserMismatch() && !s.isInAuthorizedKeys();
        });

        var editButton = new ButtonComp(AppI18n.observable("identityApplyEditAuthorizedKeysButton"), () -> {
                    ThreadHelper.runFailableAsync(() -> {
                        BooleanScope.executeExclusive(busy, () -> {
                            var sc = system.getValue().getStore().getOrStartSession();
                            var file = systemState.get().getAuthorizedKeysFile();
                            var model = BrowserFullSessionModel.DEFAULT.openFileSystemSync(
                                    system.getValue(), null, m -> file.getParent(), null, false);
                            var found = model.findFile(file);
                            if (found.isEmpty()) {
                                createSshDirectory(sc, file.getParent());
                                model.getFileSystem().touch(file);
                                if (sc.getOsType() != OsType.WINDOWS) {
                                    sc.command(CommandBuilder.of()
                                                    .add("chmod", "600")
                                                    .addFile(file))
                                            .execute();
                                }
                                model.refreshSync();
                                found = model.findFile(file);
                            }
                            if (found.isPresent()) {
                                BrowserFileOpener.openInTextEditor(model, found.get());
                            }
                        });
                    });
                })
                .padding(new Insets(4, 8, 4, 8));

        var addButton = new ButtonComp(AppI18n.observable("identityApplyAuthorizedHostButton"), () -> {
                    ThreadHelper.runFailableAsync(() -> {
                        BooleanScope.executeExclusive(busy, () -> {
                            var target = system.getValue();
                            var sc = target.getStore().getOrStartSession();
                            addPublicKey(
                                    systemState.get(),
                                    sc,
                                    identity.getSshIdentity()
                                            .getPublicKeyStrategy()
                                            .retrievePublicKey());
                            var loaded = SystemState.of(sc, identity);
                            PlatformThread.runLaterIfNeeded(() -> {
                                if (system.getValue() == target) {
                                    systemState.setValue(loaded);
                                }
                            });
                        });
                    });
                })
                .padding(new Insets(4, 8, 4, 8));

        var options = new OptionsBuilder()
                .nameAndDescription("identityApplyUserMismatch")
                .addComp(warning())
                .hide(showUserMismatch.not())
                .nameAndDescription("identityApplyKeyTypeUnsupported")
                .addComp(warning())
                .hide(showKeyTypeUnsupported.not())
                .nameAndDescription("identityApplyAuthorizedHost")
                .addComp(success())
                .hide(showAuthorizedHost.not())
                .nameAndDescription("identityApplyAuthorizedHost")
                .addComp(fail(addButton))
                .hide(showAddAuthorizedHost.not())
                .nameAndDescription("identityApplyEditAuthorizedKeys")
                .addComp(editButton)
                .hide(showUserMismatch);

        return options.buildComp().hide(Bindings.isNull(systemState));
    }

    private static BaseRegionBuilder<?, ?> createConfigOptions(
            Property<DataStoreEntryRef<ShellStore>> system,
            Property<SystemState> systemState,
            IdentityStore identity,
            BooleanProperty busy) {
        var showCaWarning = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null
                    && identity.getSshIdentity() != null
                    && identity.getSshIdentity().providesKey()
                    && s.isCaKeysConfigured();
        });
        var showAdminWarning = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null
                    && identity.getSshIdentity() != null
                    && identity.getSshIdentity().providesKey()
                    && s.isMightRequireAdministratorAuthorizedKeys();
        });
        var showPasswordEnabledWarning = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null
                    && (identity.getPassword() == null
                            || !identity.getPassword().expectsQuery())
                    && s.isPasswordAuthEnabled()
                    && s.isPasswordAuthInMethods();
        });
        var showPasswordDisabledWarning = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null
                    && identity.getPassword() != null
                    && identity.getPassword().expectsQuery()
                    && (!s.isPasswordAuthEnabled() || !s.isPasswordAuthInMethods());
        });
        var showKeyEnabledWarning = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null
                    && (identity.getSshIdentity() == null
                            || !identity.getSshIdentity().providesKey())
                    && s.keyAuthEnabled
                    && s.keyAuthInMethods;
        });
        var showKeyDisabledWarning = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null
                    && identity.getSshIdentity() != null
                    && identity.getSshIdentity().providesKey()
                    && (!s.keyAuthEnabled || !s.keyAuthInMethods);
        });
        var showRootDisabledWarning = BindingsHelper.mapBoolean(systemState, s -> {
            return s != null
                    && identity.getUsername()
                            .getFixedUsername()
                            .map(u -> u.equals("root"))
                            .orElse(false)
                    && !s.rootLoginEnabled;
        });
        var showConfigSection = showKeyEnabledWarning
                .or(showRootDisabledWarning)
                .or(showPasswordEnabledWarning)
                .or(showPasswordDisabledWarning)
                .or(showKeyDisabledWarning)
                .or(showAdminWarning)
                .or(showCaWarning);

        var editButton = new ButtonComp(AppI18n.observable("identityApplyEditConfigButton"), () -> {
                    ThreadHelper.runFailableAsync(() -> {
                        BooleanScope.executeExclusive(busy, () -> {
                            var file = systemState.getValue().getConfigFile();
                            var model = BrowserFullSessionModel.DEFAULT.openFileSystemSync(
                                    system.getValue(), null, m -> file.getParent(), null, false);
                            var found = model.findFile(file);
                            if (found.isEmpty()) {
                                return;
                            }
                            BrowserFileOpener.openInTextEditor(model, found.get());
                        });
                    });
                })
                .padding(new Insets(4, 8, 4, 8));

        var options = new OptionsBuilder()
                .nameAndDescription("identityApplyConfigCaConfigured")
                .addComp(warning())
                .hide(showCaWarning.not())
                .nameAndDescription("identityApplyConfigPasswordEnabled")
                .addComp(warning())
                .hide(showPasswordEnabledWarning.not())
                .nameAndDescription("identityApplyConfigPasswordDisabled")
                .addComp(warning())
                .hide(showPasswordDisabledWarning.not())
                .nameAndDescription("identityApplyConfigKeyEnabled")
                .addComp(warning())
                .hide(showKeyEnabledWarning.not())
                .nameAndDescription("identityApplyConfigKeyDisabled")
                .addComp(warning())
                .hide(showKeyDisabledWarning.not())
                .nameAndDescription("identityApplyConfigRootDisabledWarning")
                .addComp(fail(null))
                .hide(showRootDisabledWarning.not())
                .nameAndDescription("identityApplyConfigAdminWarning")
                .documentationLink(
                        "https://learn.microsoft.com/en-us/windows-server/administration/openssh/openssh_keymanagement#administrative-user")
                .addComp(warning())
                .hide(showAdminWarning.not())
                .nameAndDescription("identityApplyEditConfig")
                .addComp(editButton)
                .buildComp()
                .hide(showConfigSection.not());
        return options;
    }

    public static void show(DataStoreEntryRef<IdentityStore> identity) {
        var busy = new SimpleBooleanProperty();
        var system = new SimpleObjectProperty<DataStoreEntryRef<ShellStore>>();
        var systemState = new SimpleObjectProperty<SystemState>();
        var showSetIdentityButton = new SimpleBooleanProperty();
        var showIdentityAlreadySet = new SimpleBooleanProperty();
        system.addListener((observable, oldValue, newValue) -> {
            systemState.setValue(null);
            showSetIdentityButton.set(false);
            showIdentityAlreadySet.set(false);

            if (newValue == null) {
                return;
            }

            ThreadHelper.runFailableAsync(() -> {
                BooleanScope.executeExclusive(busy, () -> {
                    var sc = newValue.getStore().getOrStartSession();
                    var loaded = SystemState.of(sc, identity.getStore());
                    var switchable = newValue.getStore() instanceof IdentitySwitchStore;
                    var alreadySet = newValue.getStore() instanceof IdentitySwitchStore iss
                            && iss.getIdentity() != null
                            && iss.getIdentity().unwrap().equals(identity.getStore());
                    PlatformThread.runLaterIfNeeded(() -> {
                        // The selection might have changed while this system was loading
                        if (system.get() != newValue) {
                            return;
                        }

                        systemState.setValue(loaded);
                        showSetIdentityButton.set(switchable && !alreadySet);
                        showIdentityAlreadySet.set(alreadySet);
                    });
                });
            });
        });

        var systemChoice =
                new StoreChoiceComp<>(
                        null,
                        system,
                        ShellStore.class,
                        null,
                        StoreViewState.get().getAllConnectionsCategory(),
                        DataStoreCreationCategory.HOST) {

                    @Override
                    protected String toName(DataStoreEntry entry) {
                        if (entry == null) {
                            return null;
                        }

                        return DataStorage.get().getStoreEntryDisplayName(entry) + " -> "
                                + identity.getStore().toSummary();
                    }
                };
        var systemChoiceBusy = new LoadingOverlayComp(systemChoice, busy, false);

        var applyButton = new ButtonComp(AppI18n.observable("identityApplySetStoreIdentityButton"), () -> {
            var target = system.get();
            if (DataStorage.get().getEffectiveReadOnlyState(target.get())) {
                ErrorEventFactory.fromMessage(
                                "Unable to edit " + target.get().getName() + " as it is read-only")
                        .expected()
                        .handle();
                return;
            }

            // Updating the store closes the running session of the system, which can take a while
            ThreadHelper.runFailableAsync(() -> {
                BooleanScope.executeExclusive(busy, () -> {
                    DataStorage.get()
                            .updateEntryStore(
                                    target.get(),
                                    ((IdentitySwitchStore) target.getStore())
                                            .withIdentity(new IdentityValue.Ref(identity)));
                    PlatformThread.runLaterIfNeeded(() -> {
                        if (system.get() == target) {
                            showSetIdentityButton.set(false);
                            showIdentityAlreadySet.set(true);
                        }
                    });
                });
            });
        });
        applyButton.padding(new Insets(4, 8, 4, 8));

        var options = new OptionsBuilder()
                .nameAndDescription("identityApplyTargetHost")
                .documentationLink(DocumentationLink.IDENTITY_APPLY)
                .addComp(systemChoiceBusy, system)
                .addComp(createAuthorizedKeysOptions(system, systemState, identity.getStore(), busy))
                .addComp(createConfigOptions(system, systemState, identity.getStore(), busy))
                .nameAndDescription("identityApplySetStoreIdentity")
                .addComp(success())
                .hide(showIdentityAlreadySet.not())
                .nameAndDescription("identityApplySetStoreIdentity")
                .addComp(fail(applyButton))
                .hide(showSetIdentityButton.not());

        var modal = ModalOverlay.of(
                "identityApplyTitle", options.buildComp().prefWidth(600).prefHeight(500));
        modal.persist();
        modal.addButton(ModalButton.cancel());
        modal.addButton(ModalButton.ok().augment(button -> {
            button.disableProperty().bind(PlatformThread.sync(busy));
        }));
        modal.show();
    }
}
