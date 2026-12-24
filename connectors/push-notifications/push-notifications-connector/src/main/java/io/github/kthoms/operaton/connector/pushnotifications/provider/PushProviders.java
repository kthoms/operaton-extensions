/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.provider;

import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import io.github.kthoms.operaton.connector.pushnotifications.PushProviderConfig;
import io.github.kthoms.operaton.connector.pushnotifications.Sleeper;
import java.time.Clock;

/** Creates the provider of a validated configuration. */
public final class PushProviders {

    private PushProviders() {}

    /**
     * The provider for {@code config}, with its credentials read and checked.
     *
     * @throws PushNotificationsException when the credentials are not usable
     */
    public static PushProvider create(String name, PushProviderConfig config, Clock clock, Sleeper sleeper) {
        return switch (config.providerId()) {
            case PushProviderConfig.FCM -> new FcmProvider(name, config, clock, sleeper);
            case PushProviderConfig.APNS -> new ApnsProvider(name, config, clock, sleeper);
            default ->
                throw new PushNotificationsException("Push provider configuration '" + name
                        + "' has the unknown provider '" + config.getProvider() + "'");
        };
    }
}
