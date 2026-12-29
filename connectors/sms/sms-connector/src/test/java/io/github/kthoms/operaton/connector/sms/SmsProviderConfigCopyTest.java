/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.sms.provider.SmsProvider;
import io.github.kthoms.operaton.connector.sms.provider.SmsProviders;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The registry validates and keeps a snapshot of the caller's {@link SmsProviderConfig}: a later setter call or
 * property refresh on the caller's object must not reach the provider (for example by switching off the callback
 * signature check or pointing the status callback at a plain-http host).
 */
class SmsProviderConfigCopyTest {

    /** Every instance field must be copied, or the registry would run with that field's default instead. */
    @Test
    void copyCarriesEveryInstanceField() throws IllegalAccessException {
        SmsProviderConfig original = new SmsProviderConfig();
        SmsProviderConfig defaults = new SmsProviderConfig();
        int fields = 0;
        for (Field field : SmsProviderConfig.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            Object changed = nonDefault(field, field.get(defaults));
            assertThat(changed).as(field.getName()).isNotEqualTo(field.get(defaults));
            field.set(original, changed);
            fields++;
        }

        SmsProviderConfig copy = original.copy();

        assertThat(copy).isNotSameAs(original);
        assertThat(fields).isEqualTo(20);
        for (Field field : SmsProviderConfig.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                field.setAccessible(true);
                assertThat(field.get(copy)).as(field.getName()).isEqualTo(field.get(original));
            }
        }
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotChangeWhatTheProviderUses() throws IllegalAccessException {
        SmsProviderConfig original = TestProviders.vonage("https://rest.example.test");
        SmsProviderRegistry registry = new SmsProviderRegistry(Map.of("v", original), null);

        original.setSignatureSecret(null);
        original.setAllowUnsignedCallbacks(true);
        original.setCallbackUrl(URI.create("http://evil.example.test/cb"));
        original.setRequestTimeout(Duration.ofHours(1));

        SmsProviderRegistry.Entry entry = registry.entry("v");
        SmsProviderConfig used = providerConfig(entry);
        assertThat(used).isNotSameAs(original);
        for (SmsProviderConfig config : new SmsProviderConfig[] {used, entry.config()}) {
            assertThat(config.getSignatureSecret()).isEqualTo(TestProviders.VONAGE_SIGNATURE_SECRET);
            assertThat(config.isAllowUnsignedCallbacks()).isFalse();
            assertThat(config.getCallbackUrl()).isEqualTo(TestProviders.callbackUrl("vonage"));
            assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(5));
        }

        // the entry hands out a copy: changing it does not reach the provider either
        entry.config().setSignatureSecret(null);
        assertThat(providerConfig(registry.entry("v")).getSignatureSecret())
                .isEqualTo(TestProviders.VONAGE_SIGNATURE_SECRET);
    }

    @Test
    void aProviderCreatedDirectlyKeepsACopyOfTheCallersConfig() throws IllegalAccessException {
        SmsProviderConfig original = TestProviders.vonage("https://rest.example.test");
        SmsProvider provider = SmsProviders.create("v", original, Clock.systemUTC());

        original.setSignatureSecret(null);
        original.setCallbackUrl(URI.create("http://evil.example.test/cb"));

        SmsProviderConfig used = providerConfig(provider);
        assertThat(used).isNotSameAs(original);
        assertThat(used.getSignatureSecret()).isEqualTo(TestProviders.VONAGE_SIGNATURE_SECRET);
        assertThat(used.getCallbackUrl()).isEqualTo(TestProviders.callbackUrl("vonage"));
    }

    /** The configuration object the provider itself holds and reads on every call. */
    private static SmsProviderConfig providerConfig(SmsProviderRegistry.Entry entry) throws IllegalAccessException {
        return providerConfig(entry.provider());
    }

    private static SmsProviderConfig providerConfig(SmsProvider provider) throws IllegalAccessException {
        for (Field field : provider.getClass().getDeclaredFields()) {
            if (field.getType() == SmsProviderConfig.class) {
                field.setAccessible(true);
                return (SmsProviderConfig) field.get(provider);
            }
        }
        throw new IllegalStateException("provider " + provider.getClass() + " has no SmsProviderConfig field");
    }

    private static Object nonDefault(Field field, Object defaultValue) {
        Class<?> type = field.getType();
        if (type == String.class) {
            return "changed-" + field.getName();
        }
        if (type == URI.class) {
            return URI.create("https://changed.example.test/" + field.getName());
        }
        if (type == Duration.class) {
            return Duration.ofMillis(4321);
        }
        if (type == boolean.class) {
            return !(boolean) defaultValue;
        }
        throw new IllegalStateException("not implemented: a non-default value for a field of type " + type);
    }
}
