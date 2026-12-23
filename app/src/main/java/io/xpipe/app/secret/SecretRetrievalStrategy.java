package io.xpipe.app.secret;

import io.xpipe.app.util.ValidationException;

import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.ArrayList;
import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface SecretRetrievalStrategy {

    static List<Class<?>> getClasses() {
        var l = new ArrayList<>(getBaseClasses());
        l.add(SecretMfaStrategy.class);
        return l;
    }

    // One-time codes only make sense for logins, not for things like key passphrases
    static List<Class<?>> getBaseClasses() {
        var l = new ArrayList<Class<?>>();
        l.add(SecretNoneStrategy.class);
        l.add(SecretInPlaceStrategy.class);
        l.add(SecretPromptStrategy.class);
        l.add(SecretPasswordManagerStrategy.class);
        l.add(SecretCustomCommandStrategy.class);
        return l;
    }

    default void checkComplete() throws ValidationException {}

    default SecretQuery query() {
        return query(SecretQueryType.BASE);
    }

    SecretQuery query(SecretQueryType type);

    default boolean expectsQuery() {
        return expectsQuery(SecretQueryType.BASE);
    }

    default boolean expectsQuery(SecretQueryType type) {
        return true;
    }
}
