/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;

/** Reads tokens in the tests. */
final class SignedJWTs {

    private SignedJWTs() {}

    static JWSHeader header(String token) {
        try {
            return SignedJWT.parse(token).getHeader();
        } catch (ParseException e) {
            throw new AssertionError("not a signed JWT", e);
        }
    }
}
