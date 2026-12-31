/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;

/** Gives the tests the JDK Ed25519 signer and verifier for a JWK, to compare them with RFC 8037. */
public final class Ed25519Probe {

    private Ed25519Probe() {}

    public static JWSSigner signer(String jwk) {
        return Ed25519Jdk.signer(KeyMaterial.fromJwk(jwk).privateKey());
    }

    public static JWSVerifier verifier(String jwk) {
        return Ed25519Jdk.verifier(KeyMaterial.fromJwk(jwk).publicKey());
    }
}
