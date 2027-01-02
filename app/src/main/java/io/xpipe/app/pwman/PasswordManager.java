package io.xpipe.app.pwman;

import io.xpipe.app.core.AppProperties;
import io.xpipe.app.ext.AuthModuleProvider;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.prefs.PrefsCapabilities;
import io.xpipe.app.prefs.PrefsCapability;
import io.xpipe.app.prefs.PrefsCapabilityProvider;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.secret.InPlaceSecretValue;
import io.xpipe.app.util.Checkable;
import io.xpipe.app.util.LombokHelper;
import io.xpipe.app.util.SecretValue;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.webtop.WebtopApp;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.FieldDefaults;

import java.nio.CharBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface PasswordManager<K extends PasswordManagerKey> extends PrefsCapabilityProvider, Checkable {

    @Override
    default PrefsCapabilities getCapabilities() {
        var listing = supportsList();
        var keys = supportsKeyConfiguration();
        return PrefsCapabilities.of(
                PrefsCapability.of("pwmanCapabilityListing", PrefsCapability.Type.of(listing)),
                PrefsCapability.of("pwmanCapabilitySshKeys", PrefsCapability.Type.of(keys))
        );
    }

    default PasswordManager<K> validated() {
        return this;
    }

    @Override
    default void checkComplete() throws ValidationException {}

    default boolean checkCompleteOrHandle() {
        try {
            checkComplete();
            return true;
        } catch (ValidationException e) {
            ErrorEventFactory.fromThrowable(e)
                    .expected()
                    .handle();
            return false;
        }
    }

    default void checkCompleteOrThrow() {
        try {
            checkComplete();
        } catch (ValidationException e) {
            throw ErrorEventFactory.expected(new IllegalStateException(e.getMessage(), e));
        }
    }

    default boolean supportsList() {
        return false;
    }

    default boolean supportsMultipleInstances() {
        return false;
    }

    default boolean preferListIds() {
        return false;
    }

    default boolean isSynchronous() {
        return false;
    }

    default List<ListEntry> listKeys() {
        return List.of();
    }

    default List<WebtopApp> getRequiredWebtopApps() {
        return List.of();
    }

    default String getId() {
        return LombokHelper.getJsonTypeId(getClass());
    }

    static boolean isPasswordManagerSshAgent(String s) {
        for (Class<?> c : AuthModuleProvider.get().getPasswordManagerClasses()) {
            var defValue = (PasswordManager<?>) LombokHelper.build(c);
            var config = defValue.getKeyConfiguration();
            if (config.getDefaultSocketLocation() != null
                    && config.getDefaultSocketLocation().toString().equals(s)) {
                return true;
            }
        }
        return false;
    }

    static PasswordManager<?> determineDefault(PasswordManager<?> existing) {
        if (existing != null) {
            return existing;
        }

        if (!AppProperties.get().isInitialLaunch()) {
            return null;
        }

        try {
            for (Class<?> c : AuthModuleProvider.get().getPasswordManagerClasses()) {
                var defValue = (PasswordManager<?>) LombokHelper.build(c);
                if (defValue.selectInitial()) {
                    return defValue.validated();
                }
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
        }
        return null;
    }

    K parseKey(String key);

    default Result query(String key) {
        try {
            return queryOrThrow(key);
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).handle();
            return null;
        }
    }

    // For callers that report the failure themselves
    default Result queryOrThrow(String key) throws Exception {
        if (key == null) {
            return null;
        }

        var parsed = parseKey(key);
        try {
            parsed.checkComplete();
        } catch (ValidationException e) {
            throw ErrorEventFactory.expected(e);
        }

        try {
            var r = query(parsed);
            if (r != null && r.getCredentials() != null && r.getCredentials().getPassword() != null) {
                var multiline = new AtomicBoolean();
                r.getCredentials().getPassword().withSecretValue(chars -> {
                    multiline.set(CharBuffer.wrap(chars).chars().anyMatch(c -> c == '\n' || c == '\r'));
                });
                if (multiline.get()) {
                    throw ErrorEventFactory.expected(new IllegalStateException("Password manager returned a password"
                            + " that spans multiple lines."
                            + "\n\n"
                            + "XPipe requires your password manager command to output only the raw password."
                            + " If the output includes any formatting, messages, or your password key either matched multiple entries or "
                            + "none,"
                            + " you will have to change the command and/or password key."));
                }
            }
            return r;
        } catch (Exception e) {
            var event =
                    ErrorEventFactory.fromThrowable(e).description("Unable to retrieve password manager entry " + key);
            // The CLI failed, e.g. because of a locked vault, a missing login or an unknown key
            if (e instanceof ProcessOutputException) {
                event.expected();
            }
            ErrorEventFactory.preconfigure(event);
            throw e;
        }
    }

    // Errors are thrown to be reported with the key, null is returned for cases that need no error, e.g. a pending login
    Result query(K key) throws Exception;

    String getKeyPlaceholder();

    String getWebsite();

    boolean supportsKeyConfiguration();

    PasswordManagerKeyConfiguration getKeyConfiguration();

    boolean selectInitial() throws Exception;

    default Duration getCacheDuration() {
        return Duration.ofSeconds(30);
    }

    default ShellControl getShell() throws Exception {
        return LocalShell.getInstance(getClass());
    }

    enum ListEntryType {
        UNKNOWN,
        LOGIN,
        KEY,
        BOTH
    }

    @Getter
    @FieldDefaults(level = AccessLevel.PRIVATE)
    @AllArgsConstructor
    class ListEntry {

        String entryTitle;
        String listTitle;
        String key;
        String internalId;
        ListEntryType type;
        List<String> urls;

        public boolean matches(String filter) {
            var lower = filter.toLowerCase(Locale.ROOT);
            return contains(listTitle, lower)
                    || contains(key, lower)
                    || (urls != null && urls.stream().anyMatch(url -> contains(url, lower)))
                    || (internalId != null && internalId.equalsIgnoreCase(filter));
        }

        private static boolean contains(String s, String lowerFilter) {
            return s != null && s.toLowerCase(Locale.ROOT).contains(lowerFilter);
        }
    }

    @Getter
    @FieldDefaults(level = AccessLevel.PRIVATE)
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    class Result {

        public static Result of(Credentials creds, SshKey sshKey) {
            if (creds == null && sshKey == null) {
                return null;
            }
            return new Result(creds, sshKey);
        }

        Credentials credentials;
        SshKey sshKey;
    }

    @Getter
    @FieldDefaults(level = AccessLevel.PRIVATE)
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    class SshKey {

        public static SshKey of(String publicKey, String privateKey) {
            if (publicKey == null && privateKey == null) {
                return null;
            }

            return new SshKey(publicKey, privateKey != null ? InPlaceSecretValue.of(privateKey) : null);
        }

        String publicKey;
        SecretValue privateKey;
    }

    @Getter
    @FieldDefaults(level = AccessLevel.PRIVATE)
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    class Credentials {

        public static Credentials of(String username, String password) {
            if (username == null && password == null) {
                return null;
            }

            return new Credentials(
                    username != null && !username.isEmpty() ? username : null,
                    password != null && !password.isEmpty() ? InPlaceSecretValue.of(password) : null);
        }

        String username;
        SecretValue password;
    }
}
