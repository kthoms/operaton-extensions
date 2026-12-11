/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.provider;

import io.github.kthoms.operaton.connector.sms.SmsProviderConfig;
import java.time.Clock;

/** Creates the provider of a configuration. */
public final class SmsProviders {

    private SmsProviders() {}

    /**
     * Validates a copy of {@code config} and creates its provider from that copy, so a later change of the caller's
     * object never reaches the provider.
     *
     * @throws io.github.kthoms.operaton.connector.sms.SmsException when the configuration is invalid
     */
    public static SmsProvider create(String name, SmsProviderConfig callerConfig, Clock clock) {
        SmsProviderConfig config = callerConfig.copy();
        config.validate(name);
        return switch (config.providerId()) {
            case SmsProviderConfig.TWILIO -> new TwilioProvider(name, config);
            case SmsProviderConfig.VONAGE -> new VonageProvider(name, config, clock);
            case SmsProviderConfig.HTTP -> new HttpGatewayProvider(name, config);
            default -> throw new IllegalStateException("validate() accepted provider '" + config.getProvider() + "'");
        };
    }
}
