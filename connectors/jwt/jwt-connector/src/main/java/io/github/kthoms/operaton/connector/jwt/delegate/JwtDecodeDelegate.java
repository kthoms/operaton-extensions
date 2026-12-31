/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.delegate;

import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;

/**
 * The {@code JavaDelegate} alternative to the connector {@code jwt-decode}: same parameters, results
 * as process variables {@code <resultPrefix><Name>} (see {@link AbstractJwtDelegate}).
 *
 * <p><b>The values are not verified.</b> Nobody checked the signature, the expiry, the issuer or the
 * audience: anyone can write any claim into a token. The default prefix is therefore {@code
 * jwtUnverified} ({@code jwtUnverifiedSubject}, {@code jwtUnverifiedClaimsJson}, ...), never the {@code
 * jwt} of the verifying delegates, so a later task that reads {@code jwtSubject} cannot pick up an
 * unverified value by accident. Do not make decisions that matter on these variables; verify the token
 * with {@code jwt-verify} instead.
 */
public class JwtDecodeDelegate extends AbstractJwtDelegate {

    /** Finds the keys through the engine that runs the task. */
    public JwtDecodeDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public JwtDecodeDelegate(JwtKeyRegistry registry) {
        super("decode", registry, JwtKeyRegistry.DECODE_RESULT_PREFIX);
    }
}
