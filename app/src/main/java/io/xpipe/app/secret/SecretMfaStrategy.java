package io.xpipe.app.secret;

import io.xpipe.app.comp.base.TextFieldComp;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.platform.OptionsBuilder;
import io.xpipe.app.platform.OptionsChoiceBuilder;
import io.xpipe.app.util.AskpassAlert;
import io.xpipe.app.util.ValidationException;
import io.xpipe.app.util.Validators;

import javafx.beans.binding.Bindings;
import javafx.beans.property.Property;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;

import java.time.Duration;

@JsonTypeName("passwordMfa")
@Builder
@Jacksonized
@Value
public class SecretMfaStrategy implements SecretRetrievalStrategy {

    @SuppressWarnings("unused")
    public static OptionsBuilder createOptions(Property<SecretMfaStrategy> p, SecretStrategyChoiceConfig config) {
        var options = new OptionsBuilder();
        var baseProperty = options.map(p, SecretMfaStrategy::getBase);
        var delimiterProperty = options.map(p, SecretMfaStrategy::getDelimiter);
        var noBase = Bindings.createBooleanBinding(
                () -> baseProperty.get() == null || !baseProperty.get().expectsQuery(), baseProperty);
        var baseChoice = OptionsChoiceBuilder.builder()
                .allowNull(false)
                .property(baseProperty)
                .customConfiguration(
                        SecretStrategyChoiceConfig.builder().allowNone(true).build())
                .available(SecretRetrievalStrategy.getBaseClasses())
                .build()
                .build();
        return options.nameAndDescription("mfaBasePassword")
                .sub(baseChoice, baseProperty)
                .nonNull()
                .nameAndDescription("mfaDelimiter")
                .addComp(
                        new TextFieldComp(delimiterProperty)
                                .apply(struc -> struc.promptTextProperty().bind(AppI18n.observable("none"))),
                        delimiterProperty)
                .hide(noBase)
                .bind(
                        () -> {
                            return new SecretMfaStrategy(baseProperty.get(),delimiterProperty.get());
                        },
                        p);
    }

    SecretRetrievalStrategy base;
    String delimiter;

    @Override
    public void checkComplete() throws ValidationException {
        Validators.nonNull(base);
        base.checkComplete();
    }

    @Override
    public boolean expectsQuery(SecretQueryType type) {
        return type == SecretQueryType.FULL || (base != null && base.expectsQuery());
    }

    @Override
    public SecretQuery query(SecretQueryType type) {
        var baseQuery = base != null ? base.query() : null;
        if (type == SecretQueryType.BASE) {
            return baseQuery;
        }

        return new SecretQuery() {
            @Override
            public SecretQueryResult query(String prompt, boolean forceFocus) {
                return complete(queryCacheable(prompt, forceFocus), prompt, forceFocus);
            }

            @Override
            public SecretQueryResult queryCacheable(String prompt, boolean forceFocus) {
                return baseQuery != null
                        ? baseQuery.query(prompt, forceFocus)
                        : new SecretQueryResult(InPlaceSecretValue.of(""), SecretQueryState.NORMAL);
            }

            @Override
            public SecretQueryResult complete(SecretQueryResult cacheable, String prompt, boolean forceFocus) {
                if (cacheable.getState() != SecretQueryState.NORMAL) {
                    return cacheable;
                }

                var code = AskpassAlert.queryRaw(
                        AppI18n.get("askpassMfaCode", prompt.strip().replaceFirst(":$", "")), null, forceFocus);
                if (code.getState() != SecretQueryState.NORMAL) {
                    return code;
                }

                var prefix = baseQuery != null
                        ? cacheable.getSecret().getSecretValue() + (delimiter != null ? delimiter : "")
                        : "";
                return new SecretQueryResult(
                        InPlaceSecretValue.of(
                                prefix + code.getSecret().getSecretValue().strip()),
                        SecretQueryState.NORMAL);
            }

            @Override
            public Duration cacheDuration() {
                return baseQuery != null ? baseQuery.cacheDuration() : Duration.ZERO;
            }

            @Override
            public boolean retryOnFail() {
                // The code might have been mistyped or expired
                return true;
            }

            @Override
            public boolean requiresUserInteraction() {
                return true;
            }

            @Override
            public boolean respectDontCacheSetting() {
                return baseQuery == null || baseQuery.respectDontCacheSetting();
            }
        };
    }
}
