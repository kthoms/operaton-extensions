/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.provider;

import io.github.kthoms.operaton.connector.sms.internal.Forms;
import io.github.kthoms.operaton.connector.sms.internal.Signatures;
import java.util.HexFormat;
import java.util.Map;

/** Signs callbacks the way the providers do, for tests in other packages. */
public final class TestSignatures {

    private TestSignatures() {}

    /** X-Twilio-Signature for a form-encoded callback to {@code url}. */
    public static String twilio(String authToken, String url, String formBody) {
        return TwilioProvider.signature(authToken, url, Forms.decode(formBody));
    }

    /** Vonage {@code sig} over the parameters. */
    public static String vonage(String method, String secret, Map<String, String> parameters) {
        return VonageProvider.signature(method, secret, parameters);
    }

    /** X-Sms-Signature of the generic gateway. */
    public static String gateway(String secret, String body) {
        return "sha256=" + HexFormat.of().formatHex(Signatures.hmac("HmacSHA256", secret, body));
    }
}
