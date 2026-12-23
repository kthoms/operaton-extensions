/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * The {@link PushNotificationsPlugin} for a shared engine that registers plugins by class name in {@code
 * bpm-platform.xml}, where a plugin's {@code <properties>} are plain values and cannot describe the provider map. Its
 * no-arg constructor builds <strong>one</strong> provider configuration from environment variables:
 *
 * <ul>
 *   <li>{@code PUSH_PROVIDER_NAME}: the configuration's name, default {@code default}
 *   <li>{@code PUSH_PROVIDER}: required, {@code fcm} or {@code apns}
 *   <li>fcm: {@code FCM_SERVICE_ACCOUNT_JSON}, the content of the service account key file (required)
 *   <li>apns: {@code APNS_KEY} (the content of the {@code .p8} key), {@code APNS_KEY_ID}, {@code APNS_TEAM_ID}, {@code
 *       APNS_TOPIC} (all required) and {@code APNS_ENVIRONMENT} ({@code production}, the default, or {@code sandbox})
 *   <li>{@code PUSH_TEST_BASE_URL}: optional, tests only, see the README
 * </ul>
 *
 * <p>A missing or blank required variable stops the engine from starting; the message names the variable and never a
 * value. Every other setting keeps its default; for more than one provider or other settings write a subclass that
 * calls {@link #setProviders(Map)}.
 */
public class EnvPushNotificationsPlugin extends PushNotificationsPlugin {

    /** The environment variable naming the provider configuration. */
    public static final String NAME_VARIABLE = "PUSH_PROVIDER_NAME";

    /** The environment variable choosing {@code fcm} or {@code apns}. */
    public static final String PROVIDER_VARIABLE = "PUSH_PROVIDER";

    /** Reads {@link System#getenv(String)}. */
    public EnvPushNotificationsPlugin() {
        this(System::getenv);
    }

    /**
     * Reads the given environment; for tests.
     *
     * @param environment returns the value of a variable, or {@code null} when it is not set
     * @throws PushNotificationsException when a required variable is missing or blank
     */
    protected EnvPushNotificationsPlugin(Function<String, String> environment) {
        Objects.requireNonNull(environment, "environment");
        String name = optional(environment, NAME_VARIABLE);
        setProviders(Map.of(name == null ? "default" : name, configuration(environment)));
    }

    private static PushProviderConfig configuration(Function<String, String> environment) {
        String provider = required(environment, PROVIDER_VARIABLE).toLowerCase(java.util.Locale.ROOT);
        PushProviderConfig config = new PushProviderConfig();
        config.setProvider(provider);
        switch (provider) {
            case PushProviderConfig.FCM ->
                config.setServiceAccountJson(required(environment, "FCM_SERVICE_ACCOUNT_JSON"));
            case PushProviderConfig.APNS -> {
                config.setPrivateKey(required(environment, "APNS_KEY"));
                config.setKeyId(required(environment, "APNS_KEY_ID"));
                config.setTeamId(required(environment, "APNS_TEAM_ID"));
                config.setTopic(required(environment, "APNS_TOPIC"));
                String apnsEnvironment = optional(environment, "APNS_ENVIRONMENT");
                if (apnsEnvironment != null) {
                    config.setEnvironment(apnsEnvironment);
                }
            }
            default ->
                throw new PushNotificationsException(PROVIDER_VARIABLE + " must be fcm or apns (environment variable)");
        }
        config.setTestBaseUrl(optional(environment, "PUSH_TEST_BASE_URL"));
        return config;
    }

    private static String required(Function<String, String> environment, String variable) {
        String value = optional(environment, variable);
        if (value == null) {
            throw new PushNotificationsException("The environment variable " + variable
                    + " is required by EnvPushNotificationsPlugin and is not set");
        }
        return value;
    }

    private static String optional(Function<String, String> environment, String variable) {
        String value = environment.apply(variable);
        return value == null || value.isBlank() ? null : value.strip();
    }
}
