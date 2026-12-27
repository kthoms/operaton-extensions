/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import io.github.kthoms.operaton.connector.pushnotifications.TestSupport.RecordingSleeper;
import java.time.Duration;

/** Builds the provider configurations of {@code operaton.cfg.xml} from the port of the in-JVM WireMock server. */
public final class EngineConfigs {

    static final RecordingSleeper SLEEPER = new RecordingSleeper();

    private EngineConfigs() {}

    private static String base() {
        return System.getProperty(AbstractPushEngineTest.PORT_PROPERTY);
    }

    public static PushProviderConfig fcm() {
        return TestSupport.fcm(base());
    }

    /** A configuration that gives up on a stalled answer after half a second. */
    public static PushProviderConfig fcmSlow() {
        PushProviderConfig config = TestSupport.fcm(base());
        config.setRequestTimeout(Duration.ofMillis(500));
        config.setMaxCallDuration(Duration.ofSeconds(2));
        return config;
    }

    /** A configuration of its own whose OAuth2 token no other test has cached. */
    public static PushProviderConfig fcmOauth() {
        return TestSupport.fcm(base());
    }

    public static PushProviderConfig apns() {
        return TestSupport.apns(base());
    }

    public static Sleeper sleeper() {
        return SLEEPER;
    }
}
