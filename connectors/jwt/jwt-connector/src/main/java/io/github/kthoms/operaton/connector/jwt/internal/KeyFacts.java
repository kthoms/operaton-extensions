/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.jwk.Curve;
import java.security.Key;
import java.security.interfaces.ECKey;
import java.security.interfaces.EdECKey;
import java.security.interfaces.RSAKey;
import java.util.Locale;

/**
 * What an algorithm needs to know about a key: its type, the EC curve, the RSA modulus size or the
 * secret length. Immutable.
 */
record KeyFacts(Kind kind, Curve curve, int rsaBits, int secretBytes) {

    /** The key types the connector supports. */
    enum Kind {
        RSA,
        EC,
        OCT,
        ED25519;

        String label() {
            return switch (this) {
                case RSA -> "an RSA key";
                case EC -> "an EC key";
                case OCT -> "a shared secret";
                case ED25519 -> "an Ed25519 key";
            };
        }
    }

    static KeyFacts secret(int length) {
        return new KeyFacts(Kind.OCT, null, 0, length);
    }

    /**
     * The facts of a JDK key.
     *
     * @throws IllegalArgumentException for a key type the connector does not support
     */
    static KeyFacts of(Key key) {
        if (key instanceof RSAKey rsa) {
            return new KeyFacts(Kind.RSA, null, rsa.getModulus().bitLength(), 0);
        }
        if (key instanceof ECKey ec) {
            Curve curve = Curve.forECParameterSpec(ec.getParams());
            if (!Curve.P_256.equals(curve) && !Curve.P_384.equals(curve) && !Curve.P_521.equals(curve)) {
                throw new IllegalArgumentException("an EC key on a curve other than P-256, P-384 and P-521");
            }
            return new KeyFacts(Kind.EC, curve, 0, 0);
        }
        if (key instanceof EdECKey ed) {
            if (!"Ed25519".equalsIgnoreCase(ed.getParams().getName())) {
                throw new IllegalArgumentException(
                        "an " + ed.getParams().getName() + " key (only Ed25519 is supported)");
            }
            return new KeyFacts(Kind.ED25519, null, 0, 0);
        }
        throw new IllegalArgumentException(
                "a key of type " + key.getAlgorithm().toUpperCase(Locale.ROOT) + " (supported: RSA, EC, Ed25519)");
    }

    String describe() {
        return switch (kind) {
            case RSA -> "an RSA key of " + rsaBits + " bits";
            case EC -> "an EC key on " + curve.getName();
            case OCT -> "a shared secret of " + secretBytes + " bytes";
            case ED25519 -> "an Ed25519 key";
        };
    }
}
